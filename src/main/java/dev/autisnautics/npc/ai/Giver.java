package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/**
 * Hands carried items to a receiver within 3 blocks: a bot of the same owner gets them straight into its
 * inventory (what does not fit stays with the giver), a real player gets them dropped at their feet.
 * Each stack leaves and arrives in the same tick, so nothing is doubled or lost. Modelled on {@link Hauler}.
 */
final class Giver {
    private static final int CLICK_EVERY = 2;

    private final BotPlayer bot;
    private final Navigator nav;
    private final BotBrain brain;
    private int wait;

    Giver(BotPlayer bot, Navigator nav, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.brain = brain;
    }

    void reset() {
        wait = 0;
    }

    void tick(Order o) {
        Predicate<ItemStack> which = o.blocks != null ? Hauler.parse(o.blocks) : null;
        if (which == null) {
            brain.finish(Component.translatable("autisnautics_npc.msg.unknown_block", o.blocks), true);
            return;
        }
        Entity receiver = receiver(o);
        if (receiver instanceof ServerPlayer player) brain.givingTo(player);
        if (receiver == null) {
            brain.finish(Component.translatable("autisnautics_npc.msg.give_gone"), true);
            return;
        }
        if (bot.distanceTo(receiver) > 3.0) {
            Navigator.State s = nav.moveTo(Target.near(receiver.position(), 3.0), o.target.getMostSignificantBits());
            if (s == Navigator.State.FAILED) {
                brain.finish(Component.translatable("autisnautics_npc.msg.cant_reach", receiver.getName().getString()), true);
                return;
            }
            if (s != Navigator.State.ARRIVED) {
                nav.tick();
                return;
            }
        }
        nav.stop();
        Look.at(bot, receiver.getX(), receiver.getEyeY(), receiver.getZ());
        if (--wait > 0) return;
        wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3);
        int left = o.count > 0 ? o.count - o.progress : Integer.MAX_VALUE;
        int moved = left > 0 ? transfer(which, receiver, left) : 0;
        o.progress += moved;
        if (moved > 0 && o.progress < (o.count > 0 ? o.count : Integer.MAX_VALUE)) return;
        boolean done = o.count <= 0 || o.progress >= o.count;
        boolean failed = !done && o.progress == 0 || receiver instanceof BotPlayer && !done && !hasRoom(receiver, which);
        brain.finish(Component.translatable("autisnautics_npc.msg.give_done", o.progress, receiver.getName().getString()),
            failed && o.progress < (o.count > 0 ? o.count : 1));
    }

    /** The receiver entity, or null when it is gone, asleep, another owner's bot, or this bot itself. */
    @Nullable
    private Entity receiver(Order o) {
        if (o.target == null || o.target.equals(bot.getUUID())) return null;
        net.minecraft.world.entity.player.Player player = bot.serverLevel().getPlayerByUUID(o.target);
        if (player != null && !(player instanceof BotPlayer)) return player;
        BotRecord r = BotManager.get().byId(o.target);
        if (r == null || r.entity == null || !r.entity.isAlive() || !r.owner.equals(bot.record.owner)) return null;
        return r.entity;
    }

    /** One stack's worth per call where possible; returns how many items actually changed hands. */
    private int transfer(Predicate<ItemStack> which, Entity receiver, int left) {
        for (int i = 0; i < bot.getInventory().getContainerSize(); i++) {
            ItemStack slot = bot.getInventory().getItem(i);
            if (slot.isEmpty() || !which.test(slot)) continue;
            int n = Math.min(left, slot.getCount());
            ItemStack moving = slot.copyWithCount(n);
            int arrived;
            if (receiver instanceof BotPlayer other) {
                other.getInventory().add(moving); // moving shrinks by what fit
                arrived = n - moving.getCount();
                if (arrived <= 0) return 0; // full: keep the rest and finish below
            } else {
                arrived = n;
                bot.drop(moving, false);
            }
            slot.shrink(arrived);
            return arrived;
        }
        return 0;
    }

    private boolean hasRoom(Entity receiver, Predicate<ItemStack> which) {
        if (!(receiver instanceof BotPlayer other)) return false;
        // room left if any slot is empty (or could stack, which add() would have used): mirror a plain check
        for (int i = 0; i < other.getInventory().getContainerSize(); i++)
            if (other.getInventory().getItem(i).isEmpty()) return true;
        return false;
    }
}
