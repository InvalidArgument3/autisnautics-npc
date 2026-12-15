package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.path.Goal;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/**
 * Script-mode controller. Each tick it clears the inputs, then lets exactly one behaviour drive them:
 * eating, fighting, or the standing order. Orders are plain data ({@link Order}), so a later LLM mode only
 * has to produce orders; it never touches inputs directly.
 */
public final class BotBrain {
    private static final int FOLLOW_START = 6, FOLLOW_STOP = 3;
    private static final int FOLLOW_GIVE_UP = 128;

    private final BotPlayer bot;
    public final Miner miner = new Miner();
    public final Navigator nav;
    public final Combat combat;
    public final Gatherer gatherer;

    @Nullable private LivingEntity threat;
    private int scanTimer;
    private boolean following;
    @Nullable private BlockPos followAnchor;
    private boolean toldTooFar;
    private int eatCooldown;
    private String lastSaid = "";
    private int lastSaidTick;

    public BotBrain(BotPlayer bot) {
        this.bot = bot;
        this.nav = new Navigator(bot, miner);
        this.combat = new Combat(bot, nav);
        this.gatherer = new Gatherer(bot, nav, miner, this);
    }

    private BotRecord rec() {
        return bot.record;
    }

    // ------------------------------------------------------------------ orders (the task-call API)

    /** Give the bot a new order. Commands, the staff and (later) LLM mode all come through here. */
    public void accept(Order order) {
        rec().order = order;
        nav.stop();
        combat.reset();
        gatherer.reset();
        threat = null;
        following = false;
        followAnchor = null;
        toldTooFar = false;
    }

    /** Current order is done or impossible: report and go back to following the owner. */
    void finish(Component report) {
        say(report);
        Order o = rec().order;
        accept(o.type == Order.Type.ATTACK && o.resume != null ? o.resume : Order.follow());
    }

    public void say(Component msg) {
        String key = msg.getString();
        if (key.equals(lastSaid) && bot.tickCount - lastSaidTick < 200) return;
        lastSaid = key;
        lastSaidTick = bot.tickCount;
        BotManager.get().tell(rec(), msg);
    }

    public void onWake() {
        nav.stop();
        combat.reset();
        gatherer.reset();
        threat = null;
        following = false;
    }

    public void onDeath(DamageSource source) {
        nav.stop();
        say(Component.translatable("autisnautics_npc.msg.died", source.getLocalizedDeathMessage(bot)));
    }

    // ------------------------------------------------------------------ tick

    public void tick() {
        bot.xxa = 0;
        bot.zza = 0;
        bot.setJumping(false);
        bot.setShiftKeyDown(false);
        bot.setSprinting(false);

        if (eating()) return;

        Order o = rec().order;
        ServerPlayer owner = BotManager.get().onlineOwner(rec());
        if (owner != null && owner.level() != bot.level()) owner = null;

        LivingEntity target = null;
        if (o.type == Order.Type.ATTACK) {
            Entity e = bot.serverLevel().getEntity(o.target);
            if (!(e instanceof LivingEntity le) || !le.isAlive() || e.distanceToSqr(bot) > 96 * 96) {
                finish(Component.translatable("autisnautics_npc.msg.target_gone"));
                return;
            }
            target = le;
        } else {
            if (--scanTimer <= 0) {
                scanTimer = 10;
                threat = findThreat(o, owner);
            }
            if (threat != null && (!threat.isAlive() || threat.distanceToSqr(bot) > 32 * 32 || !combat.isThreat(threat, owner))) threat = null;
            target = threat;
        }

        if (target != null) {
            following = false;
            combat.tick(target);
            return;
        }

        switch (o.type) {
            case FOLLOW -> follow(owner);
            case STAY -> holdPosition(o.pos, 1.5);
            case GOTO -> goTo(o.pos);
            case GUARD -> holdPosition(o.pos, 3.0);
            case GATHER -> gatherer.tick(o);
            default -> { }
        }
    }

    @Nullable
    private LivingEntity findThreat(Order o, @Nullable ServerPlayer owner) {
        return switch (o.type) {
            case GUARD -> combat.findThreat(Vec3.atCenterOf(o.pos), o.radius + 4, owner);
            case FOLLOW -> combat.findThreat(owner != null ? owner.position() : bot.position(), 12, owner);
            case GATHER -> combat.findThreat(bot.position(), 8, owner);
            default -> combat.findThreat(bot.position(), 6, owner); // stay / goto: only what comes close
        };
    }

    private void follow(@Nullable ServerPlayer owner) {
        if (owner == null) {
            nav.stop();
            return;
        }
        double d = bot.distanceTo(owner);
        if (d > FOLLOW_GIVE_UP) {
            if (!toldTooFar) say(Component.translatable("autisnautics_npc.msg.too_far"));
            toldTooFar = true;
            nav.stop();
            return;
        }
        toldTooFar = false;
        double dy = Math.abs(bot.getY() - owner.getY());
        // a ledge above or a pit below the owner is not "next to" them, however close in 3D
        if (!following && (d > FOLLOW_START || dy >= FOLLOW_STOP && owner.onGround())) following = true;
        if (following && d < FOLLOW_STOP && bot.onGround()) {
            following = false;
            nav.stop();
        }
        if (!following) {
            Look.at(bot, owner.getX(), owner.getEyeY(), owner.getZ());
            return;
        }
        BlockPos at = owner.blockPosition();
        if (followAnchor == null || followAnchor.distSqr(at) > 9 || nav.state() == Navigator.State.FAILED || nav.state() == Navigator.State.ARRIVED) {
            followAnchor = at;
            nav.moveTo(Goal.feet(owner.getX(), owner.getY(), owner.getZ(), 2.5), at.asLong() ^ bot.tickCount);
        }
        nav.tick();
    }

    private void holdPosition(BlockPos pos, double slack) {
        Vec3 c = Vec3.atBottomCenterOf(pos);
        if (bot.position().distanceToSqr(c) <= slack * slack) {
            if (nav.busy()) nav.stop();
            return;
        }
        Navigator.State s = nav.moveTo(Goal.feet(c.x, c.y, c.z, 0.6), pos.asLong());
        if (s == Navigator.State.FAILED) {
            say(Component.translatable("autisnautics_npc.msg.cant_reach", pos.toShortString()));
            nav.stop();
        }
        nav.tick();
    }

    private void goTo(BlockPos pos) {
        Vec3 c = Vec3.atBottomCenterOf(pos);
        Navigator.State s = nav.moveTo(Goal.feet(c.x, c.y, c.z, 0.6), pos.asLong());
        if (s == Navigator.State.ARRIVED) {
            say(Component.translatable("autisnautics_npc.msg.arrived"));
            accept(Order.stay(bot.blockPosition()));
            return;
        }
        if (s == Navigator.State.FAILED) {
            say(Component.translatable("autisnautics_npc.msg.cant_reach", pos.toShortString()));
            accept(Order.stay(bot.blockPosition()));
            return;
        }
        nav.tick();
    }

    // ------------------------------------------------------------------ needs

    /** Eats like a player: select the food, hold use until done. True while eating. */
    private boolean eating() {
        if (bot.isUsingItem()) {
            return bot.getUseItem().get(net.minecraft.core.component.DataComponents.FOOD) != null;
        }
        if (eatCooldown > 0) {
            eatCooldown--;
            return false;
        }
        int food = bot.getFoodData().getFoodLevel();
        boolean hungry = food <= 14 || (food < 20 && bot.getHealth() < bot.getMaxHealth() - 4 && threat == null);
        if (!hungry) return false;
        int slot = InventoryHelper.foodSlot(bot);
        if (slot < 0) {
            eatCooldown = 200;
            if (food <= 6) say(Component.translatable("autisnautics_npc.msg.hungry"));
            return false;
        }
        InventoryHelper.select(bot, slot);
        ItemStack stack = bot.getMainHandItem();
        bot.gameMode.useItem(bot, bot.serverLevel(), stack, InteractionHand.MAIN_HAND);
        eatCooldown = 20;
        return bot.isUsingItem();
    }
}
