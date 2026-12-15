package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.compat.Contraptions;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.think.Metrics;
import net.minecraft.world.entity.player.Player;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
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
    public final Crafter crafter;
    private final Hauler hauler;
    private final Breath breath;

    @Nullable private LivingEntity threat;
    private int scanTimer, ticks;
    private boolean following;
    private boolean settled; // stands where it was told to stay
    @Nullable private Vec3 followSpot; // native
    private int followRetry, retryTimer;
    private boolean toldTooFar;
    private int eatCooldown;
    private String lastSaid = "";
    private int lastSaidTick;

    public BotBrain(BotPlayer bot) {
        this.bot = bot;
        this.nav = new Navigator(bot, miner);
        this.combat = new Combat(bot, nav);
        this.gatherer = new Gatherer(bot, nav, miner, this);
        this.crafter = new Crafter(bot, nav, miner, this);
        this.hauler = new Hauler(bot, nav, this);
        this.breath = new Breath(bot, nav);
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
        crafter.reset();
        hauler.reset();
        threat = null;
        following = false;
        settled = false;
        followSpot = null;
        followRetry = 0;
        retryTimer = 0;
        toldTooFar = false;
    }

    /** Current order is done or impossible: report and go back to following the owner. */
    void finish(Component report) {
        say(report);
        Order o = rec().order;
        accept(o.resume != null ? o.resume : Order.follow());
    }

    public void say(Component msg) {
        String key = msg.getString();
        if (key.equals(lastSaid) && bot.tickCount - lastSaidTick < 200) return;
        lastSaid = key;
        lastSaidTick = bot.tickCount;
        BotManager.get().tell(rec(), msg);
    }

    /** How often it has had to break off what it did under water to breathe. */
    int dives() {
        return breath.dives();
    }

    /** Whatever it was waiting for an answer to will not be answered: ask again. */
    public void rethink() {
        nav.stop();
        gatherer.rethink();
        crafter.rethink();
    }

    public void onWake() {
        nav.stop();
        combat.reset();
        gatherer.reset();
        crafter.reset();
        hauler.reset();
        threat = null;
        following = false;
    }

    public void onDeath(DamageSource source) {
        nav.stop();
        say(Component.translatable("autisnautics_npc.msg.died", source.getLocalizedDeathMessage(bot)));
    }

    // ------------------------------------------------------------------ tick

    /** Is fighting or has just seen somebody to fight. */
    public boolean fighting() {
        return threat != null || rec().order.type == Order.Type.ATTACK;
    }

    /** Stands where it was told to, or waits for its owner to come back, and needs nothing. */
    public boolean idle() {
        if (fighting() || nav.state() != Navigator.State.IDLE || eatCooldown > 0 && eatCooldown < 20) return false;
        return switch (rec().order.type) {
            case STAY, GUARD -> settled && Ships.under(bot) == null && Contraptions.under(bot) == null;
            case FOLLOW -> BotManager.get().onlineOwner(rec()) == null;
            default -> false;
        };
    }

    /** How often it has thought so far. */
    public int ticks() {
        return ticks;
    }

    /** @param elapsed ticks since the last time, more than one for a bot that idles far from everyone */
    public void tick(int elapsed) {
        ticks++;
        bot.xxa = 0;
        bot.zza = 0;
        bot.setJumping(false);
        bot.setShiftKeyDown(false);
        bot.setSprinting(false);

        nav.closeDoors();
        if (breath.tick()) return;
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
            if (!Protection.canAttack(bot, le)) {
                finish(Component.translatable("autisnautics_npc.msg.target_protected", le.getDisplayName()));
                return;
            }
            if (le instanceof Player p && Teams.friends(bot, p)) {
                finish(Component.translatable("autisnautics_npc.msg.target_friend", le.getDisplayName()));
                return;
            }
            target = le;
        } else {
            if ((scanTimer -= elapsed) <= 0) {
                scanTimer = 10;
                long t = System.nanoTime();
                threat = findThreat(o, owner);
                BotManager.get().metrics.part(Metrics.Part.TARGETS, t);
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
            case CRAFT -> crafter.tick(o);
            case DEPOSIT, WITHDRAW -> hauler.tick(o);
            default -> { }
        }
    }

    @Nullable
    private LivingEntity findThreat(Order o, @Nullable ServerPlayer owner) {
        return switch (o.type) {
            case GUARD -> combat.findThreat(Ships.toWorld(bot.level(), Vec3.atCenterOf(o.pos)), o.radius + 4, owner);
            case FOLLOW -> combat.findThreat(owner != null ? owner.position() : bot.position(), 12, owner);
            case GATHER, CRAFT -> combat.findThreat(bot.position(), 8, owner);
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
        if (following && d < FOLLOW_STOP && (dy < 1.5 || !owner.onGround()) && bot.onGround()) {
            following = false;
            nav.stop();
        }
        if (!following) {
            Look.at(bot, owner.getX(), owner.getEyeY(), owner.getZ());
            return;
        }
        Vec3 spot = standingSpot(owner);
        if (spot != null) followSpot = spot;
        if (followSpot == null) return;
        if (nav.state() == Navigator.State.FAILED || nav.state() == Navigator.State.ARRIVED) {
            if (++followRetry < (nav.state() == Navigator.State.FAILED ? 40 : 10)) return; // do not search every tick for what is not there
            nav.invalidate();
        }
        followRetry = 0;
        nav.moveTo(Target.feet(followSpot, 2.0), owner.getId());
        nav.tick();
    }

    /** Where the owner stands, on a ship or not; for one who jumps or flies, the ground below. Null if there is none. */
    @Nullable
    private Vec3 standingSpot(ServerPlayer owner) {
        if (owner.onGround() || owner.isInWater() || owner.onClimbable() || Ships.under(owner) != null) return Ships.nativePos(owner);
        Vec3 p = owner.position();
        BlockHitResult hit = owner.level().clip(new ClipContext(p, p.add(0, -32, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, owner));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getLocation() : null;
    }

    private void holdPosition(BlockPos pos, double slack) {
        if (settled && floorBecameShip(pos)) {
            BlockPos here = Ships.nativeBlock(bot);
            Order o = rec().order;
            rec().order = o.type == Order.Type.GUARD ? Order.guard(here, o.radius) : Order.stay(here);
            nav.stop();
            return;
        }
        Vec3 c = Vec3.atBottomCenterOf(pos); // of a ship's block, if the order was given on a ship
        if (bot.position().distanceToSqr(Ships.toWorld(bot.level(), c)) <= slack * slack) {
            if (nav.state() != Navigator.State.IDLE) nav.stop();
            settled = true;
            return;
        }
        if (settled && Contraptions.under(bot) != null) return; // riding an elevator or the like: it is where it was told to be
        settled = false;
        if (retryTimer > 0) {
            retryTimer--;
            return;
        }
        Navigator.State s = nav.moveTo(Target.feet(c, 0.6), pos.asLong());
        if (s == Navigator.State.FAILED) {
            say(Component.translatable("autisnautics_npc.msg.cant_reach", pos.toShortString()));
            nav.stop();
            retryTimer = 100;
            return;
        }
        if (s == Navigator.State.ARRIVED) nav.stop(); // and since pushed or carried off: go back
        nav.tick();
    }

    /**
     * The deck the bot was told to stay on was assembled into a ship, or the ship was taken apart into blocks. The
     * place is the same to its owner, so the order moves along with the blocks.
     */
    private boolean floorBecameShip(BlockPos pos) {
        SubLevelAccess on = Ships.under(bot), of = Ships.at(bot.level(), pos);
        if (on == of) return on == null && Math.abs(pos.getX() - bot.getX()) > 1.0e6; // a plot that is gone
        return of == null && bot.level().getBlockState(pos.below()).isAir() && bot.level().getBlockState(pos).isAir();
    }

    private void goTo(BlockPos pos) {
        Navigator.State s = nav.moveTo(Target.feet(Vec3.atBottomCenterOf(pos), 0.6), pos.asLong());
        if (s == Navigator.State.ARRIVED) {
            say(Component.translatable("autisnautics_npc.msg.arrived"));
            accept(Order.stay(Ships.nativeBlock(bot)));
            return;
        }
        if (s == Navigator.State.FAILED) {
            say(Component.translatable("autisnautics_npc.msg.cant_reach", pos.toShortString()));
            accept(Order.stay(Ships.nativeBlock(bot)));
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
        float hurt = bot.getMaxHealth() - bot.getHealth();
        boolean dying = bot.getHealth() <= 8;
        // 18 is what it takes to heal; in a fight only eat when it matters
        boolean hungry = food <= 14 || food < 18 && hurt > 0 && threat == null || food < 20 && hurt > 4 && threat == null || food < 20 && dying;
        if (!hungry && !dying) return false;
        int slot = dying ? InventoryHelper.healingFoodSlot(bot) : -1;
        if (slot < 0 && hungry) slot = InventoryHelper.foodSlot(bot);
        if (slot < 0 && hungry && Packs.fetch(bot, InventoryHelper::goodFood, 8) > 0) slot = InventoryHelper.foodSlot(bot);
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
