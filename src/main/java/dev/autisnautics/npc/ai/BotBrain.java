package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.compat.Contraptions;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Radiation;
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

    public final dev.autisnautics.npc.llm.Behavior behavior;
    public final dev.autisnautics.npc.llm.Practice practice;
    private final BotPlayer bot;
    @javax.annotation.Nullable public dev.autisnautics.npc.compat.HarnessDrill activeDrill;
    final CliffWork cliff = new CliffWork();
    public final Miner miner = new Miner();
    final ReachGrip reachGrip=new ReachGrip();
    public final Navigator nav;
    public final Combat combat;
    public final Gatherer gatherer;
    public final Crafter crafter;
    public final dev.autisnautics.npc.compat.Training training = new dev.autisnautics.npc.compat.Training();
    private final Fishing fishing;
    private final Hauler hauler;
    private final Builder builder;
    private final Giver giver;
    private final Sorter sorter;
    private final Seating seating;
    private final Breath breath;
    private final Support support;

    @Nullable private LivingEntity threat;
    private int scanTimer, ticks;
    private boolean following;
    @Nullable private Vec3 headingOrigin;
    private Vec3 heading = new Vec3(0, 0, 1);
    private int ordinaryUntil;
    private boolean settled; // stands where it was told to stay
    @Nullable private Vec3 followSpot; // native
    private int followRetry, retryTimer;
    private int nextTeleportTryTick;
    private boolean toldTooFar;
    private int eatCooldown;
    private String lastSaid = "";
    private int lastSaidTick;

    final Expedition expedition;

    public void guardExpeditionEdge() {
        if (expedition != null) expedition.guardEdge();
    }

    public BotBrain(BotPlayer bot) {
        expedition = Boolean.getBoolean("npc.expedition") ? new Expedition(bot) : null;
        this.bot = bot;
        practice=new dev.autisnautics.npc.llm.Practice(bot);
        behavior=new dev.autisnautics.npc.llm.Behavior(bot);
        this.nav = new Navigator(bot, miner);
        this.combat = new Combat(bot, nav);
        this.gatherer = new Gatherer(bot, nav, miner, this);
        this.crafter = new Crafter(bot, nav, miner, this);
        this.fishing = new Fishing(bot);
        this.hauler = new Hauler(bot, nav, this);
        this.builder = new Builder(bot, nav, miner, gatherer, this);
        this.giver = new Giver(bot, nav, this);
        this.sorter = new Sorter(bot, nav, this);
        this.seating = new Seating(bot, nav);
        this.support = new Support(bot, nav, combat);
        this.breath = new Breath(bot, nav);
    }

    private BotRecord rec() {
        return bot.record;
    }

    private TeamGoal team;
    private int slot;
    private Order batch, standing;

    public boolean availableForTeam() {
        return team == null && !rec().currentWork().active() && behavior.idle() && rec().order.standing() == rec().order && !stuckPending;
    }

    public void joinTeam(TeamGoal goal, int index) {
        if (team == goal) return;
        rec().team = goal;
        rec().teamSlot = index;
        team = goal;
        slot = index;
        standing = rec().order;
    }

    private boolean inBatch(Order order) {
        for (; order != null; order = order.resume)
            if (order == batch) return true;
        return false;
    }

    public Order checkpointOrder() {
        return batch != null && inBatch(rec().order) ? standing : rec().order;
    }

    public int batchProgress() {
        if (batch == null) return 0;
        if (batch.type == Order.Type.CRAFT) crafter.inventoryProgress(batch);
        return batch.progress;
    }

    boolean delivering(Order o) { return team != null && batch == o && o.type == Order.Type.DEPOSIT; }

    public void suspendTeam() {
        if (team == null) return;
        team.release(slot, batchProgress());
        rec().order = checkpointOrder();
        if (rec().order != standing) rec().team = null;
        batch = null;
        team = null;
    }

    // A same-ID crafting recipe is a cheap hint. Actual inventory changes decide credit.
    private int recipeYield(String item) {
        var id = net.minecraft.resources.ResourceLocation.parse(item);
        var recipe = bot.serverLevel().getRecipeManager().byKey(id).orElse(null);
        if (recipe == null || !(recipe.value() instanceof net.minecraft.world.item.crafting.CraftingRecipe craft)) return 1;
        var output = craft.getResultItem(bot.registryAccess());
        return output.is(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id)) ? output.getCount() : 1;
    }

    private void workTeam() {
        if (team == null) return;
        long now = bot.level().getGameTime();
        if (batch != null && inBatch(rec().order)) {
            if (delivering(batch) && !team.destination().dimension().equals(bot.level().dimension().location().toString()))
                accept(Order.stay(bot.blockPosition()));
            return;
        }
        if (batch != null || rec().order != standing) {
            team.release(slot, batchProgress());
            team.abandon(slot);
            rec().team = null;
            team = null;
            batch = null;
            return;
        }
        if (team.cargo(slot) > 0) {
            if (!team.beginDelivery(slot)) return;
            var port=team.destination();
            if (!port.dimension().equals(bot.level().dimension().location().toString())) {
                team.abandon(slot);
                say(Component.literal("Wrong dimension for team delivery. Kept the goods."));
                return;
            }
            batch=Order.deposit(BlockPos.of(port.pos()),team.item,team.cargo(slot),standing);
            accept(batch);
            return;
        }
        if (team.finished()) {
            say(Component.literal("Team goal ended with " + team.remaining() + " outstanding " + team.item + (team.missed()>0 ? ", "+team.missed()+" undelivered" : "")));
            rec().team = null;
            team = null;
            return;
        }
        int count = team.claim(slot, now, recipeYield(team.item));
        if (count > 0) {
            batch = Order.craft(team.item, count, Ships.nativeBlock(bot), NpcConfig.CRAFT_SEARCH_RADIUS.get(), standing);
            crafter.inventoryProgress(batch);
            accept(batch);
        }
    }

    // ------------------------------------------------------------------ orders (the task-call API)

    /** Give the bot a new order. Commands, the staff and (later) LLM mode all come through here. */
    public void accept(Order order) {
        rec().watches.changing(order);
        behavior.changed(order);
        if (team != null && order != standing && !inBatch(order)) {
            team.release(slot, batchProgress());
            team.abandon(slot);
            rec().team = null;
            team = null;
            batch = null;
        }
        training.trainer.cancel();
        rec().trainingPlan=""; rec().trainingHome=null; rec().trainingMember=null;
        action = "order accepted";
        BotManager.get().claims.releaseAll(bot.getUUID());
        activeTarget = null;
        stuckPending = false;
        rec().order = order;
        rec().formation = null;
        headingOrigin = null;
        ordinaryUntil = 0;
        if (!nav.island.active() && bot.isPassenger() && bot.record.order.type != Order.Type.SIT) bot.stopRiding();
        nav.stop();
        combat.reset();
        reachGrip.release(bot);
        gatherer.reset();
        crafter.reset();
        fishing.reset();
        hauler.reset();
        builder.reset();
        giver.reset();
        sorter.reset();
        seating.reset();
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
        finish(report, false);
    }

    /** Ticks that must pass between two stuck asks (one per minute). */
    public int stuckAskIntervalTicks = 1200;
    private int stuckRow;
    private long lastStuckAskAt = Long.MIN_VALUE / 4;
    private boolean stuckPending;

    /**
     * A finish that reports failure. In llm mode (never for ATTACK) the bot asks the language service for a
     * new order instead of giving up, at most twice in a row without a success and at most once a minute;
     * the answer, when it comes, replaces the order (see BotManager). Otherwise this is {@link #finish(Component)}.
     */
    void finish(Component report, boolean failed) {
        BotManager.get().claims.releaseAll(bot.getUUID());
        say(report);
        Order o = rec().order;
        if(!failed && o.automatic) rec().routes.delivered(bot,o);
        if(o.supply && o.type==Order.Type.WITHDRAW && o.resume!=null && (o.resume.type==Order.Type.GATHER || o.resume.type==Order.Type.GOTO || o.resume.type==Order.Type.BUILD || o.resume.type==Order.Type.ATTACK)
                && o.progress>0 && ("minecraft:coal".equals(o.blocks) || "minecraft:charcoal".equals(o.blocks))) {
            // Only successful sources can be reused on the next batch. An empty
            // or unavailable source stays excluded for the rest of the order.
            o.resume.supplyAttempts.remove(o.blocks);
            o.resume.checkedHarnessSupply=true;
            dev.autisnautics.npc.compat.HarnessFuel.maintain(bot);
        }
        practice.finish(o,failed);
        if(behavior.finished(o,failed,report.getString())) return;
        if (failed) {
            if (!inBatch(o) && tryAskStuck(o, report)) return;
        } else {
            stuckRow = 0;
        }
        if (o == batch) {
            if (batch.type == Order.Type.DEPOSIT) {
                team.delivered(slot, batch.progress);
                if (team.cargo(slot)>0) {
                    say(Component.literal("Team delivery incomplete. "+team.cargo(slot)+" "+team.item+" undelivered."));
                    team.abandon(slot);
                }
            } else team.result(slot, !failed, bot.level().getGameTime(), batchProgress());
            batch = null;
        }
        accept(o.resume != null ? o.resume : Order.follow());
    }

    /** Is this on its way somewhere for somebody, so not the bot's to eat or build with. */
    boolean reserved(net.minecraft.world.item.ItemStack stack) {
        return sorter.reserved(stack);
    }

    private boolean tryAskStuck(Order o, Component report) {
        if (stuckPending || !rec().llmMode || o.type == Order.Type.ATTACK) return false;
        if (stuckRow >= 2) return false;
        if (bot.tickCount - lastStuckAskAt < stuckAskIntervalTicks) return false;
        ServerPlayer owner = BotManager.get().onlineOwner(rec());
        if (owner == null) return false;
        if (BotManager.get().ask(bot, owner, "I got stuck: " + report.getString()) != BotManager.AskResult.ASKED) return false;
        stuckRow++;
        lastStuckAskAt = bot.tickCount;
        stuckPending = true;
        return true;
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
        if (rec().team != null) joinTeam(rec().team, rec().teamSlot);
        if (bot.isPassenger() && bot.record.order.type != Order.Type.SIT) bot.stopRiding();
        nav.stop();
        combat.reset();
        reachGrip.release(bot);
        gatherer.reset();
        crafter.reset();
        fishing.reset();
        hauler.reset();
        builder.reset();
        giver.reset();
        sorter.reset();
        seating.reset();
        threat = null;
        following = false;
    }

    public void onDeath() {
        practice.death();
        BotManager.get().claims.releaseAll(bot.getUUID());
        cliff.stop(bot);
        if (activeDrill != null) activeDrill.stop(bot);
        fishing.reset();
        combat.reset();
        nav.stop();
    }

    // ------------------------------------------------------------------ tick

    /** Is fighting or has just seen somebody to fight. */
    public boolean fighting() {
        return combat.defending() || threat != null || rec().order.type == Order.Type.ATTACK;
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
    private int nextCombatGear, nextMiningGear;

    public int ticks() {
        return ticks;
    }

    /** @param elapsed ticks since the last time, more than one for a bot that idles far from everyone */
    private String action = "awaiting tick";
    private LivingEntity activeTarget;

    public String debugAction() {
        String wait = stuckPending ? " | stuck: awaiting LLM" :
            retryTimer > 0 ? " | hold failed, retry " + retryTimer :
            followRetry > 0 ? " | follow retry " + followRetry : "";
        String detail = switch (action) {
            case "crafter.tick" -> crafter.debugAction(rec().order);
            case "gatherer.tick" -> gatherer.debugAction(rec().order);
            default -> action;
        };
        // Leave space for name, path and mining diagnostics in the 512-character payload.
        return detail.substring(0, Math.min(180, detail.length())) + wait;
    }

    void givingTo(ServerPlayer receiver) {
        activeTarget = receiver;
    }

    @Nullable public LivingEntity debugTarget() {
        return activeTarget != null && activeTarget.isAlive() && activeTarget.level() == bot.level() ? activeTarget : null;
    }

    public void tick(int elapsed) {
        practice.tick(elapsed);
        behavior.tick();
        dev.autisnautics.npc.bot.TodoRunner.tick(bot, elapsed);
        workTeam();
        miner.releaseFinished(bot);
        ticks++;
        bot.xxa = 0;
        bot.zza = 0;
        bot.setJumping(false);
        bot.setShiftKeyDown(false);
        bot.setSprinting(false);

        if (expedition != null && expedition.tick()) return;
        if (nav.island.active()) {
            action = "riding Pokémon";
            if (!nav.island.tick(bot)) {
                nav.stop();
                var trip=rec().order;
                if(bot.onGround() && trip!=null && (trip.type==Order.Type.GATHER
                        || trip.type==Order.Type.GOTO && trip.pos!=null && !trip.pos.closerThan(bot.blockPosition(),3)))
                    trip.checkedHarnessSupply=false;
            }
            return;
        }
        // Keep control through descent. A workstation may be within arm's
        // reach several ticks before it is safe to stop thrust and interact.
        if (nav.flyingToWork()) {
            action="jetpack approach";
            nav.tick();
            return;
        }
        if (cliff.tick(bot)) return;
        nav.closeDoors();
        training.trainer.starterTick(bot,elapsed);
        boolean battling = training.tick(bot);
        activeTarget = null;
        if (breath.tick()) { practice.surfacing(); action = "breath.tick"; return; }
        if (ticks % 20 == 1) Radiation.protect(bot);
        if (combat.evadeMachinery()) { action = "avoid moving machine"; return; }
        if (combat.defend()) {
            following = false;
            action = "combat.defend";
            return;
        }

        action = "validate target";

        Order o = rec().order;
        ServerPlayer owner = BotManager.get().onlineOwner(rec());
        if (owner != null && owner.level() != bot.level()) owner = null;

        LivingEntity danger = combat.urgent(owner);
        if (danger != null && Radiation.treating(bot)) bot.stopUsingItem();
        if (support.tick(danger)) { action = "support.tick"; activeTarget = support.target(); return; }
        if (danger == null) {
            if (eating()) { practice.eating(); action = "eating"; return; }
        } else if (bot.isUsingItem() && bot.getUseItem().getFoodProperties(bot) != null) {
            bot.stopUsingItem();
        }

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
            if (danger != null) {
                threat = danger;
                scanTimer = 0;
            } else if ((scanTimer -= elapsed) <= 0) {
                scanTimer = practice.work().choose(10,7,6);
                long t = System.nanoTime();
                threat = findThreat(o, owner);
                BotManager.get().metrics.part(Metrics.Part.TARGETS, t);
            }
            if (threat != null && (!threat.isAlive() || threat.distanceToSqr(bot) > 32 * 32 || !combat.isThreat(threat, owner))) threat = null;
            target = threat;
        }

        if (target != null) {
            if (Radiation.treating(bot)) bot.stopUsingItem();
            following = false;
            if (o.type == Order.Type.FISH) fishing.interrupt();
            reachGrip.release(bot);
            action = "combat.tick";
            activeTarget = target;
            if (ticks >= nextCombatGear) {
                dev.autisnautics.npc.compat.Wearables.prepareHands(bot,true);
                nextCombatGear = ticks + practice.fighting().choose(40,24,30);
            }
            practice.engage(target);
            combat.tick(target);
            return;
        }
        combat.rest();
        if (battling) {
            nav.stop();
            action = "training";
            return;
        }
        if (Radiation.treating(bot) || danger == null && ticks % 20 == 1 && Radiation.treat(bot)) {
            nav.stop();
            action = "radiation treatment";
            return;
        }
        if (training.trainer.tick(bot)) {
            action = "training";
            return;
        }
        if((o.type==Order.Type.GOTO || o.type==Order.Type.GATHER || o.type==Order.Type.BUILD || o.type==Order.Type.ATTACK) && !o.checkedHarnessSupply
                && bot.onGround() && !bot.isPassenger() && bot.containerMenu==bot.inventoryMenu) {
            Order refill=rec().supplies.harnessSupply(bot,o);
            // A resumed trip may try the other fuel once if the first supply was empty.
            o.checkedHarnessSupply=refill==null;
            if(refill!=null) {
                accept(refill);
                return;
            }
        }
        if (o.type == Order.Type.STAY || o.type == Order.Type.FOLLOW || o.type == Order.Type.GUARD) {
            if (ticks % practice.work().choose(40,30,25) == 0) dev.autisnautics.npc.compat.Wearables.autoEquip(bot);
            Order delivery = rec().routes.poll(bot, o);
            if (delivery != null) {
                accept(delivery);
                return;
            }
        }

        switch (o.type) {
            case FOLLOW -> { action = "follow"; activeTarget = owner; follow(owner); }
            case STAY -> { action = "holdPosition"; holdPosition(o.pos, 1.5); }
            case GOTO -> { action = "goTo"; goTo(o.pos); }
            case GUARD -> { action = "holdPosition"; holdPosition(o.pos, 3.0); }
            case GATHER -> {
                if (ticks >= nextMiningGear) {
                    dev.autisnautics.npc.compat.Wearables.prepareHands(bot,false);
                    nextMiningGear = ticks + practice.work().choose(40,25,50);
                }
                action = "gatherer.tick";
                gatherer.tick(o);
            }
            case BANK_IN, BANK_OUT, BUY, SELL -> { action="vendor"; VendorPurchase.tick(bot,o); }
            case FISH -> { action = "fishing"; fishing.tick(o); }
            case BREED -> { action = "breed"; crafter.breed(o); }
            case CRAFT -> { action = "crafter.tick"; crafter.tick(o); }
            case DEPOSIT, WITHDRAW, ENCODE, INSTALL_PATTERN, ME_FLUID -> { action = "hauler.tick"; hauler.tick(o); }
            case BUILD -> { action = "builder.tick"; builder.tick(o); }
            case GIVE -> { action = "giver.tick"; giver.tick(o); }
            case SORT -> { action = "sorter.tick"; sorter.tick(o); }
            case SIT -> { action = "seating.tick"; seating.tick(o); }
            case SAY -> {
                say(Component.literal(o.blocks));
                accept(o.resume != null ? o.resume : Order.follow());
            }
            default -> { }
        }
    }

    @Nullable
    private LivingEntity findThreat(Order o, @Nullable ServerPlayer owner) {
        return switch (o.type) {
            case GUARD -> combat.findThreat(Ships.toWorld(bot.level(), Vec3.atCenterOf(o.pos)), o.radius + 4, owner);
            case FOLLOW -> combat.findThreat(owner != null ? owner.position() : bot.position(), 12, owner);
            case GATHER, CRAFT, BANK_IN, BANK_OUT, BUY, SELL, FISH, BREED, BUILD, GIVE, SORT, ENCODE, INSTALL_PATTERN, ME_FLUID -> combat.findThreat(bot.position(), 8, owner);
            default -> combat.findThreat(bot.position(), 6, owner); // stay / goto: only what comes close
        };
    }

    private void follow(@Nullable ServerPlayer owner) {
        if (owner == null || owner.level() != bot.level()) {
            nav.stop();
            return;
        }
        double d = bot.distanceTo(owner);
        double teleportDist = NpcConfig.FOLLOW_LEASH.get() + NpcConfig.FOLLOW_TELEPORT_SLACK.get();
        var deck=Ships.under(owner);
        boolean board=deck!=null && Ships.under(bot)!=deck;
        if ((board || d > teleportDist) && !owner.isSpectator() && owner.isAlive() && !bot.isPassenger() && !bot.isSleeping()) {
            if (bot.tickCount >= nextTeleportTryTick) {
                nextTeleportTryTick = bot.tickCount + 20;
                Vec3 spot = BotManager.findSafeTeleportSpot(bot.serverLevel(), owner, bot.getBoundingBox(), bot.getRandom());
                if (spot != null && !dev.autisnautics.npc.compat.LandClaims.barred(bot, BlockPos.containing(spot))) {
                    bot.teleportTo(spot.x, spot.y, spot.z);
                    bot.setDeltaMovement(Vec3.ZERO);
                    bot.fallDistance=0;
                    Ships.landed(bot,deck);
                    nav.stop();
                    following = true; // the landing spot can be 3-4 blocks out: walk the last bit
                    followSpot = null;
                    followRetry = 0;
                    toldTooFar = false;
                    BotManager.get().areas.release(rec());
                    return;
                }
            }
        }
        if (d > FOLLOW_GIVE_UP) {
            if (!toldTooFar) say(Component.translatable("autisnautics_npc.msg.too_far"));
            toldTooFar = true;
            nav.stop();
            return;
        }
        toldTooFar = false;
        if (rec().formation != null && followFormation(owner)) return;
        double dy = Math.abs(bot.getY() - owner.getY());
        // a ledge above or a pit below the owner is not "next to" them, however close in 3D
        if (!following && (board || d > practice.work().choose(FOLLOW_START,5,7) || dy >= FOLLOW_STOP && owner.onGround())) following = true;
        if (following && !board && d < FOLLOW_STOP && (dy < 1.5 || !owner.onGround()) && bot.onGround()) {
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
            if (++followRetry < (nav.state() == Navigator.State.FAILED ? practice.work().choose(40,25,50) : 10)) return; // do not search every tick for what is not there
            nav.invalidate();
        }
        followRetry = 0;
        nav.moveTo(Target.feet(followSpot, 2.0), owner.getId());
        nav.tick();
    }

    /** False delegates to ordinary follow, including during the five-second recovery window. */
    private boolean followFormation(ServerPlayer owner) {
        var ship = Ships.under(owner);
        Vec3 pos = Ships.toLocal(ship, owner.position());
        if (headingOrigin == null || Ships.at(bot.level(), headingOrigin) != ship) {
            headingOrigin = pos;
            Vec3 look = Ships.toLocal(ship, owner.position().add(owner.getLookAngle())).subtract(pos);
            heading = new Vec3(look.x, 0, look.z).normalize();
            if (heading.lengthSqr() < 0.5) heading = new Vec3(0, 0, 1);
        } else {
            Vec3 delta = pos.subtract(headingOrigin);
            if (delta.horizontalDistanceSqr() > 4) {
                heading = new Vec3(delta.x, 0, delta.z).normalize();
                headingOrigin = pos;
            }
        }
        if (bot.tickCount < ordinaryUntil) return false;
        if (ordinaryUntil != 0) {
            ordinaryUntil = 0;
            following = true; // retry the slot even from inside the start distance: ordinary follow may have left the bot just shy of it
            nav.stop();
        }
        int right = rec().formationRight, back = rec().formationBack;
        BlockPos slot = BlockPos.containing(pos.add(-heading.z * right - heading.x * back, 0,
            heading.x * right - heading.z * back));
        BlockPos feet = Formations.ground(bot.level(), slot);
        if (feet == null || Ships.at(bot.level(), feet) != ship || nav.state() == Navigator.State.FAILED) {
            ordinaryUntil = bot.tickCount + 100;
            nav.stop();
            following = false;
            return false;
        }
        Vec3 spot = Vec3.atBottomCenterOf(feet);
        double distance = bot.position().distanceToSqr(Ships.toWorld(ship, spot));
        if (distance > 9) following = true;
        if (distance <= 1 && bot.onGround()) following = false;
        if (!following) {
            nav.stop();
            Look.at(bot, owner.getX(), owner.getEyeY(), owner.getZ());
        } else {
            if (nav.state() == Navigator.State.ARRIVED) nav.invalidate();
            nav.moveTo(Target.feet(spot, 0.75), owner.getId());
            nav.tick();
        }
        return true;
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
            practice.finish(rec().order,true);
            if(behavior.finished(rec().order,true,"Unreachable "+pos.toShortString())) return;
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
        return of == null && bot.level().isLoaded(pos) && bot.level().getBlockState(pos.below()).isAir() && bot.level().getBlockState(pos).isAir();
    }

    private void goTo(BlockPos pos) {
        if(Ships.nativeBlock(bot).equals(pos) && bot.onGround() && behavior.finished(rec().order,false,"Arrived")) return;
        if (nav.shortcut(pos)) return;
        Navigator.State s = nav.moveTo(Target.feet(Vec3.atBottomCenterOf(pos), 0.6), pos.asLong());
        if (s == Navigator.State.ARRIVED) {
            practice.finish(rec().order,false);
            if(behavior.finished(rec().order,false,"Arrived")) return;
            say(Component.translatable("autisnautics_npc.msg.arrived"));
            accept(Order.stay(Ships.nativeBlock(bot)));
            return;
        }
        if (s == Navigator.State.FAILED) {
            practice.finish(rec().order,true);
            if(behavior.finished(rec().order,true,"Unreachable "+pos.toShortString())) return;
            say(Component.translatable("autisnautics_npc.msg.cant_reach", pos.toShortString()));
            accept(Order.stay(Ships.nativeBlock(bot)));
            return;
        }
        nav.tick();
    }

    // ------------------------------------------------------------------ needs

    /** Eats like a player: select the food, hold use until done. True while eating. */
    private boolean eating() {
        if (combat.busy()) {
            if (bot.getHealth() > 8) return false;
            // Release a drawn bow before checking item use. A swing can wait until we find food.
            if (bot.isUsingItem()) combat.reset();
        }
        if (bot.isUsingItem()) {
            return bot.getUseItem().getFoodProperties(bot) != null;
        }
        if (eatCooldown > 0) {
            eatCooldown--;
            return false;
        }
        int food = bot.getFoodData().getFoodLevel();
        float hurt = bot.getMaxHealth() - bot.getHealth();
        boolean dying = bot.getHealth() <= 8;
        // 18 is what it takes to heal; in a fight only eat when it matters
        boolean hungry = food <= practice.style("FOOD").choose(14,15,16) || food < 18 && hurt > 0 && threat == null || food < 20 && hurt > 4 && threat == null || food < 20 && dying;
        if (!hungry && !dying) return false;
        int slot = dying && !bot.hasEffect(net.minecraft.world.effect.MobEffects.REGENERATION)
            ? InventoryHelper.foodSlot(bot, true) : -1;
        if (slot < 0 && hungry) slot = InventoryHelper.foodSlot(bot, false);
        if (slot >= 0 && reserved(bot.getInventory().getItem(slot))) slot = -1;
        if (slot < 0) {
            eatCooldown = practice.style("FOOD").choose(200,120,160);
            if (food <= 6) say(Component.translatable("autisnautics_npc.msg.hungry"));
            return false;
        }
        if (combat.busy()) combat.reset();
        InventoryHelper.select(bot, slot);
        ItemStack stack = bot.getMainHandItem();
        bot.gameMode.useItem(bot, bot.serverLevel(), stack, InteractionHand.MAIN_HAND);
        eatCooldown = 20;
        return bot.isUsingItem();
    }
}
