package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/**
 * Deposit into and withdraw from a container, through its own screen: anything a player can open and shift-click
 * works, including modded chests. What is in the bot's backpack is hauled too.
 */
final class Hauler {
    private static final int CLICK_EVERY = 2;

    private final BotPlayer bot;
    private final Navigator nav;
    private final BotBrain brain;
    private boolean open;
    private int wait, tries;

    Hauler(BotPlayer bot, Navigator nav, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.brain = brain;
    }

    void reset() {
        if (open) Clicks.close(bot);
        open = false;
        wait = 0;
        tries = 0;
    }

    /** "minecraft:iron_ingot" or "#c:ingots"; null for a bad id. */
    @Nullable
    static Predicate<ItemStack> parse(String spec) {
        boolean tag = spec.startsWith("#");
        ResourceLocation id = ResourceLocation.tryParse(tag ? spec.substring(1) : spec);
        if (id == null) return null;
        if (tag) {
            TagKey<Item> key = TagKey.create(Registries.ITEM, id);
            return s -> s.is(key);
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        return item == null ? null : s -> s.is(item);
    }

    void tick(Order o) {
        boolean in = o.type == Order.Type.DEPOSIT;
        Predicate<ItemStack> which = o.blocks != null ? parse(o.blocks) : in ? Packs::isGoods : s -> true;
        if (which == null) {
            brain.finish(Component.translatable("autisnautics_npc.msg.unknown_block", o.blocks));
            return;
        }
        if (!Protection.canUse(bot, o.pos)) {
            brain.finish(Component.translatable("autisnautics_npc.msg.container_claimed", o.pos.toShortString()));
            return;
        }
        if (open && bot.containerMenu == bot.inventoryMenu) open = false; // closed by walking off, a fight, the block breaking
        if (!open) {
            if (!bot.canInteractWithBlock(o.pos, -0.5)) {
                Navigator.State s = nav.moveTo(Target.near(Vec3.atCenterOf(o.pos), 3.5), o.pos.asLong());
                if (s == Navigator.State.FAILED || s == Navigator.State.ARRIVED && !bot.canInteractWithBlock(o.pos, 0.5)) {
                    brain.finish(Component.translatable("autisnautics_npc.msg.cant_reach", o.pos.toShortString()));
                    return;
                }
                if (s != Navigator.State.ARRIVED) {
                    nav.tick();
                    return;
                }
            }
            nav.stop();
            if (--wait > 0) return;
            if (tries++ > 3 || bot.level().getBlockState(o.pos).isAir()) {
                brain.finish(Component.translatable("autisnautics_npc.msg.cant_open", bot.level().getBlockState(o.pos).getBlock().getName()));
                return;
            }
            open = Clicks.open(bot, o.pos) && hasStorage(bot.containerMenu);
            if (!open) Clicks.close(bot);
            wait = open ? 4 : 10;
            return;
        }
        if (--wait > 0) return;
        wait = CLICK_EVERY;
        int left = o.count > 0 ? o.count - o.progress : Integer.MAX_VALUE;
        int moved = left <= 0 ? 0 : in ? putOne(which, left) : takeOne(which, left);
        o.progress += moved;
        if (moved > 0) return;
        boolean done = left <= 0 || in && Clicks.find(bot, bot.containerMenu, which) == null;
        Clicks.close(bot);
        open = false;
        String key = in ? done ? "deposited" : "container_full" : o.progress > 0 || done ? "withdrew" : "withdrew_none";
        brain.finish(Component.translatable("autisnautics_npc.msg." + key, o.progress, o.pos.toShortString()));
    }

    private boolean hasStorage(AbstractContainerMenu menu) {
        for (Slot s : menu.slots) if (!Clicks.own(bot, s)) return true;
        return false;
    }

    private int putOne(Predicate<ItemStack> which, int left) {
        AbstractContainerMenu menu = bot.containerMenu;
        for (Slot s : menu.slots) {
            if (!Clicks.own(bot, s) || !s.hasItem() || !which.test(s.getItem())) continue;
            int moved;
            if (s.getItem().getCount() <= left) {
                moved = Clicks.shift(bot, menu, s);
            } else {
                moved = 0;
                for (Slot to : menu.slots) {
                    if (Clicks.own(bot, to) || !to.mayPlace(s.getItem())) continue;
                    if (to.hasItem() && (!ItemStack.isSameItemSameComponents(to.getItem(), s.getItem()) || to.getItem().getCount() + left > to.getMaxStackSize(to.getItem()))) continue;
                    moved = Clicks.move(bot, menu, s, to, left);
                    if (moved > 0) break;
                }
            }
            if (moved > 0) return moved;
        }
        return Packs.fetch(bot, which, Math.min(left, 64)) > 0 ? putOne(which, left) : 0;
    }

    private int takeOne(Predicate<ItemStack> which, int left) {
        AbstractContainerMenu menu = bot.containerMenu;
        for (Slot s : menu.slots) {
            if (Clicks.own(bot, s) || !s.hasItem() || !which.test(s.getItem()) || !s.mayPickup(bot)) continue;
            if (bot.getInventory().getFreeSlot() < 0 && !Packs.stowExtra(bot)) return 0;
            int moved;
            if (s.getItem().getCount() <= left) {
                moved = Clicks.shift(bot, menu, s);
            } else {
                Slot to = null;
                for (Slot t : menu.slots) if (Clicks.own(bot, t) && !t.hasItem() && t.mayPlace(s.getItem())) to = t;
                moved = to == null ? 0 : Clicks.move(bot, menu, s, to, left);
            }
            if (moved > 0) return moved;
        }
        return 0;
    }
}
