package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.path.Costs;
import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Move;
import dev.autisnautics.npc.path.Path;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Follows a {@link Path} by setting the inputs a player's client would: look direction, forward, jump, sneak,
 * sprint; and by breaking, placing and opening blocks through the same server calls a client's packets make.
 * <p>
 * A path belongs to a frame: the world, or the plot of the ship the bot stood on when it searched. Node and bot
 * positions are compared in that frame, so a path across a moving ship stays valid while the ship moves. Only
 * looking happens in world coordinates.
 */
public final class Navigator {
    public enum State { IDLE, SEARCHING, MOVING, GRAPPLING, FLYING, ARRIVED, FAILED }

    /** Collision this low (carpet, thin snow, a closed trapdoor) is walked over. */
    static final double LOW_TOP = 0.2;

    private static final int MAX_STEP_TICKS = 160, MAX_DIG_TICKS = 1200;
    private static final int BAD_STEP_TICKS = 600;
    private static final int MAX_FAILURES = 4;
    private static final int MAX_PARTIALS = 40;
    /** How often to look again, once a second, for a way onto or off a moving ship. */
    private static final int PATIENCE = 60;
    /** Ticks between new searches for a goal that moves, while the old path is still being followed. */
    private static final int REFRESH_TICKS = 10;
    /** A way around this long (in ticks) makes a grapple worth trying first. */
    private static final int LONG_WAY = 250;
    private static final double REACH = 4.5;

    private final BotPlayer bot;
    private final Miner miner;
    final IslandTravel island = new IslandTravel();
    private final GrappleTravel grapple;
    private final PoweredFlight flight;
    private boolean attemptedFlight;
    @Nullable private HarnessRoute wallRoute;
    @Nullable private BlockPos lastWall;
    @Nullable private BlockPos lastHarnessLanding;
    private State state = State.IDLE;
    @Nullable private Target target;
    /** The goal as last searched for, and its position, in {@link #frame} coordinates. */
    @Nullable private Goal goal;
    private Vec3 goalPos = Vec3.ZERO;
    @Nullable private SubLevelAccess frame;
    private long goalKey = Long.MIN_VALUE;
    @Nullable private PathService.Request request;
    @Nullable private Path path;
    private Vec3 pos = Vec3.ZERO; // the bot's feet in the frame, updated each tick
    private int idx;
    /** Steps that did not work out: where they lead, and which moves (a bit each). */
    private final Long2IntOpenHashMap badSteps = new Long2IntOpenHashMap();
    private long lastBad;
    @Nullable private Move lastBadMove;
    private int badUntil;
    private int stepTicks, failures, partials, placeCooldown, placeFails, doorCooldown, sinceSearch;
    private int waitTicks;
    private boolean jumped, runUp, overMovingShip, strategic;
    private int loadWaitTicks;
    /** Walking back for a clear shot with the grapple; once per errand. */
    private boolean backingOff, backedOff;
    /** Where a jump is to end (native), and where that was in the frame a tick ago. */
    @Nullable private Vec3 landing;
    private Vec3 landingBefore = Vec3.ZERO;
    private final List<BlockPos> openedDoors = new ArrayList<>();
    private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
    /** May searches break blocks to get through? The builder turns this off while building (see docs B4). */
    public boolean mayBreak = true;
    private boolean scouting;
    private WaystoneTravel.Route shortcut;
    private int shortcutDeadline, retryShortcut, landingDeadline;

    /** True while approaching a stone or on the tick of travel. Leave the work order intact. */
    boolean shortcut(BlockPos destination) {
        // Waystones can land a player above the ground. Pathfinding from midair
        // can incorrectly mark the destination unreachable before the first step.
        if (bot.tickCount < landingDeadline && !bot.onGround() && !bot.isInWater()) return true;
        landingDeadline = 0;
        if (shortcut != null && (!shortcut.goal().equals(destination) || !bot.record.autoWaystones
                || bot.tickCount >= shortcutDeadline || bot.isPassenger())) {
            shortcut = null;
            stop();
            retryShortcut = bot.tickCount + 100;
        }
        if (!bot.record.autoWaystones || bot.tickCount < retryShortcut || bot.isPassenger()
                || state == State.GRAPPLING || state == State.FLYING) return false;
        if (shortcut == null) {
            if (bot.blockPosition().distSqr(destination) < 16 * 16 || Ships.at(bot.level(), destination) != null
                    || Ships.under(bot) != null) return false;
            retryShortcut = bot.tickCount + 40;
            var route = WaystoneTravel.find(bot, destination);
            if (route == null) return false;
            stop();
            shortcut = route;
            retryShortcut = 0;
            shortcutDeadline = bot.tickCount + 120;
        }
        BlockPos source = shortcut.from();
        if (!bot.canInteractWithBlock(source, 0)) {
            State approach = scoutTo(Target.near(Vec3.atCenterOf(source), 3), source.asLong());
            if (approach != State.FAILED && approach != State.ARRIVED) return true;
        }
        BlockPos destinationStone = shortcut.to();
        shortcut = null;
        stop();
        if (WaystoneTravel.use(bot, source, destinationStone) == null) {
            landingDeadline = bot.tickCount + 12;
            return true;
        }
        retryShortcut = bot.tickCount + 100;
        return false;
    }


    /** Speculative trips should not dig shortcuts or spend building materials. */
    State scoutTo(Target destination, long key) {
        scouting = true;
        try {
            State s = moveTo(destination, key);
            if (s != State.ARRIVED && s != State.FAILED) tick();
            return s;
        } finally {
            scouting = false;
        }
    }
    /** Told the world position of every block this navigator places (PILLAR, BRIDGE), for scaffold take-back. */
    @Nullable private java.util.function.Consumer<BlockPos> scaffoldListener;

    public void setScaffoldListener(@Nullable java.util.function.Consumer<BlockPos> listener) {
        this.scaffoldListener = listener;
    }

    Navigator(BotPlayer bot, Miner miner) {
        this.bot = bot;
        this.miner = miner;
        this.grapple = new GrappleTravel(bot);
        flight = new PoweredFlight(bot);
    }

    private String failureReason = "";

    public String debugProgress() {
        String step = path != null && idx < path.length()
            ? " " + (idx + 1) + "/" + path.length() + " " + path.move(idx) : "";
        return state + step + (state != State.IDLE && failures > 0 ? " | " + failureReason + " x" + failures : "")
            + (waitTicks > 0 ? " wait " + waitTicks : "");
    }

    public Vec3 debugDestination() {
        return target == null ? null : Ships.toWorld(bot.level(), target.pos());
    }

    public java.util.List<Vec3> debugPath() {
        var nodes = new java.util.ArrayList<Vec3>();
        if (path != null) for (int i = idx; i < Math.min(path.length(), idx + 48); i++)
            nodes.add(Ships.toWorld(frame, new Vec3(path.x[i] + .5, path.y[i] + .12, path.z[i] + .5)));
        return nodes;
    }

    /**
     * Bounded 1-chunk lookahead along the active path (or toward the goal) in the world frame.
     * Returns null when stationary or staying within the current chunk.
     */
    @Nullable
    public ChunkPos lookaheadChunk() {
        if (island.active()) return island.lookahead(bot);
        if (frame != null || (state != State.MOVING && state != State.SEARCHING && state != State.FLYING)) return null;
        ChunkPos cur = bot.chunkPosition();
        if (path != null && idx < path.length()) {
            int end = Math.min(path.length(), idx + 16);
            for (int i = idx; i < end; i++) {
                int cx = path.x[i] >> 4, cz = path.z[i] >> 4;
                if (cx != cur.x || cz != cur.z) {
                    return new ChunkPos(cur.x + Integer.signum(cx - cur.x), cur.z + Integer.signum(cz - cur.z));
                }
            }
            // A partial path may end at the loaded edge. Keep the scout's intended next chunk ticketed.
            if (!bot.record.order.scouting()) return null;
        }
        if (target != null) {
            Vec3 dest = Ships.toWorld(bot.level(),target.pos());
            int cx = net.minecraft.util.Mth.floor(dest.x) >> 4, cz = net.minecraft.util.Mth.floor(dest.z) >> 4;
            if (cx != cur.x || cz != cur.z) {
                return new ChunkPos(cur.x + Integer.signum(cx - cur.x), cur.z + Integer.signum(cz - cur.z));
            }
        }
        return null;
    }

    boolean flyingToWork() {
        return state==State.FLYING && target!=null && target.reach() && !island.active();
    }

    public State state() {
        return state;
    }

    boolean stepFailed(int x, int y, int z, Move m) {
        return !badSteps.isEmpty() && (badSteps.get(BlockPos.asLong(x, y, z)) >> m.ordinal() & 1) != 0;
    }

    /** Steps not to try again yet: where they lead, and which moves (a bit each). */
    Long2IntOpenHashMap badSteps() {
        return badSteps;
    }

    /** A jump that went wrong, or anything else that did so twice, is not tried again for a while. */
    private void remember(int x, int y, int z, Move m) {
        if (frame != null || m == Move.WALK || m == Move.DIAGONAL) return; // somebody was in the way
        long at = BlockPos.asLong(x, y, z);
        boolean again = at == lastBad && m == lastBadMove;
        lastBad = at;
        lastBadMove = m;
        if (m != Move.PARKOUR && !again) return;
        badSteps.put(at, badSteps.get(at) | 1 << m.ordinal());
        badUntil = bot.tickCount + BAD_STEP_TICKS;
    }

    public boolean busy() {
        return state == State.SEARCHING || state == State.MOVING || state == State.GRAPPLING || state == State.FLYING;
    }

    /**
     * Head for the target. Calls with the same key only update a moving target; another key is a new errand.
     * Either way the bot keeps walking its current path until a better one is found.
     */
    public State moveTo(Target t, long key) {
        target = t;
        if (bot.brain.practice.enabled()) bot.brain.practice.path(key,bot.position().distanceTo(Ships.toWorld(bot.level(),t.pos())));
        if (key != goalKey || state == State.IDLE) {
            boolean walking = state == State.MOVING && path != null;
            goalKey = key;
            attemptedFlight = false;
            lastHarnessLanding = null;
            lastWall = null;
            wallRoute = null;
            failures = 0;
            partials = 0;
            backedOff = false;
            if (walking && !backingOff) sinceSearch = Math.max(sinceSearch, REFRESH_TICKS); // looked at in the next tick
            else if (state != State.GRAPPLING) search();
        }
        if(state==State.ARRIVED || state==State.FAILED) bot.brain.practice.endRoute(state==State.ARRIVED);
        return state;
    }

    public void stop() {
        bot.brain.practice.cancelRoute();
        shortcut = null;
        wallRoute = null;
        if (request != null) BotManager.get().paths.cancel(bot);
        grapple.stop();
        bot.jetpacks.climb(false);
        request = null;
        path = null;
        target = null;
        goal = null;
        frame = null;
        goalKey = Long.MIN_VALUE;
        state = State.IDLE;
        waitTicks = 0;
        loadWaitTicks = 0;
        strategic = false;
        miner.reset(bot);
    }

    /** Forget the goal key so the next moveTo searches again even with the same key. */
    public void invalidate() {
        goalKey = Long.MIN_VALUE;
    }

    private void search() {
        if (bot.tickCount > badUntil) badSteps.clear();
        path = null;
        idx = 0;
        stepTicks = 0;
        waitTicks = 0;
        miner.reset(bot);
        backingOff = false;
        if (Ships.under(bot)==null && Ships.at(bot.level(),target.pos())==null && island.start(bot,target,grapple,hasHarness())) {
            state = island.active()?State.FLYING:State.GRAPPLING;
            return;
        }
        HarnessRoute pending = wallRoute;
        wallRoute = null;
        if (pending!=null) {
            if (bot.position().distanceTo(Vec3.atBottomCenterOf(pending.approach()))<0.85 && bot.onGround()
                    && hasHarness() && grapple.traverse(Vec3.atBottomCenterOf(pending.landing()))) {
                state = State.GRAPPLING;
                return;
            }
        } else if (Math.abs(target.pos().y-bot.getY())>=2 && hasHarness()
                && dev.autisnautics.npc.compat.HarnessClimb.available(bot)) {
            HarnessRoute route = HarnessRoute.plan(bot,target);
            if (route!=null && !route.landing().equals(lastWall)) {
                lastWall = route.landing();
                Vec3 start = Vec3.atBottomCenterOf(route.approach());
                if (bot.position().distanceTo(start)<0.65) {
                    if (grapple.traverse(Vec3.atBottomCenterOf(route.landing()))) {
                        state = State.GRAPPLING;
                        return;
                    }
                } else {
                    wallRoute = route;
                    backingOff = true;
                    submit(Target.feet(start,0.45));
                    state = State.SEARCHING;
                    return;
                }
            }
        }
        submit(target);
        state = State.SEARCHING;
    }

    private void submit(Target target) {
        ServerLevel level = bot.serverLevel();
        SubLevelAccess f = Ships.under(bot);
        if (f != frame) path = null; // its coordinates mean nothing in the new frame
        frame = f;
        pos = Ships.toLocal(frame, bot.position());
        goalPos = target.in(level, frame);
        goal = target.goal(level, frame, goalPos);
        BlockPos start = startNode();
        request = BotManager.get().paths.submit(bot, goal, frame, Ships.toWorld(frame, goalPos), start.getX(), start.getY(), start.getZ(),
            NpcConfig.ALLOW_BREAKING.get() && mayBreak && !scouting && wallRoute==null, NpcConfig.ALLOW_PLACING.get() && !scouting && wallRoute==null);
        sinceSearch = 0;
    }

    /** The cell the bot stands in: above a partial block it stands on (slab, soul sand), and on the ground if in mid-air. */
    private BlockPos startNode() {
        // a hair of rounding or tilt on a deck must not mean the block below
        BlockPos feet = BlockPos.containing(pos.x, pos.y + (frame == null ? 0.01 : 0.1), pos.z);
        if (!bot.level().isLoaded(feet)) return feet;
        BlockState st = bot.level().getBlockState(feet);
        VoxelShape shape = st.getCollisionShape(bot.level(), feet);
        if (!shape.isEmpty() && !st.is(BlockTags.CLIMBABLE) && !isDoor(st)) {
            double top = shape.max(Direction.Axis.Y);
            return top > LOW_TOP && feet.getY() + top <= pos.y + 0.1 ? feet.above() : feet;
        }
        if (!bot.onGround() && !bot.isInWater() && !st.is(BlockTags.CLIMBABLE)) {
            for (int d = 0; d < 4; d++) {
                if (hasCollision(feet.getX(), feet.getY() - d - 1, feet.getZ())) return feet.below(d);
            }
        }
        return feet;
    }

    public void tick() {
        if (island.active()) return;
        if (state == State.FLYING) {
            if (!flight.tick(target)) {
                bot.jetpacks.climb(false);
                if (flight.returned()) {
                    failureReason="flight route became unsafe";
                    state=State.FAILED;
                } else if (bot.onGround() && (target.reach() ? bot.getEyePosition() : bot.position()).distanceTo(Ships.toWorld(bot.level(),target.pos())) <= target.range()) {
                    state = State.ARRIVED;
                } else search();
            }
            return;
        }
        if (state == State.GRAPPLING) {
            if (!grapple.tick()) {
                failures = 0;
                // Let the brain service a low reserve before committing to the next crossing.
                var trip=bot.record.order;
                if(bot.onGround() && !bot.isPassenger() && trip!=null
                        && (trip.type==Order.Type.GOTO || trip.type==Order.Type.GATHER || trip.type==Order.Type.BUILD || trip.type==Order.Type.ATTACK)
                        && target!=null && Ships.toWorld(bot.level(),target.pos()).distanceToSqr(bot.position())>9
                        && bot.record.supplies.canRefuelHere(bot,trip)) {
                    trip.checkedHarnessSupply=false;
                    stop();
                    return;
                }
                search();
            }
            return;
        }
        if (state != State.SEARCHING && state != State.MOVING) return;
        // Never execute even one step from a search in the previous coordinate frame.
        if(Ships.under(bot)!=frame && (bot.onGround() || bot.isInWater() || Ships.under(bot)!=null)) {
            if(request!=null) BotManager.get().paths.cancel(bot);
            request=null;
            wallRoute=null;
            badSteps.clear();
            failures=partials=0;
            search();
            return;
        }
        pos = Ships.toLocal(frame, bot.position());
        if (waitTicks > 0) {
            if (--waitTicks == 0) search();
            return;
        }
        if (request != null && request.done()) {
            if (!searched()) return;
        }
        if (state == State.MOVING) {
            followTarget();
            if (state == State.MOVING && path != null) execute();
        }
    }

    /** Takes over a finished search. False if there is nothing to walk along now. */
    private boolean searched() {
        Path found = request.result();
        overMovingShip = request.moving();
        strategic = request.strategic();
        loadWaitTicks = 0;
        request = null;
        if (NpcDebug.ON) NpcDebug.log("{} path to {}{}: {}", bot.getGameProfile().getName(), goal, frame == null ? "" : " on a ship", found);
        boolean refresh = state == State.MOVING && path != null;
        if (found == null) {
            if (refresh) return true; // stay on the old path; its end decides
            if (backingOff) {
                search();
                return false;
            }
            if (tryPoweredTravel()) return false;
            noWay();
            return false;
        }
        if (!refresh && !backingOff && (!found.complete || found.cost > bot.brain.practice.travel().choose(LONG_WAY,190,310)) && tryPoweredTravel()) return false;
        if (found.length() < 2) {
            BlockPos s = startNode();
            path = null;
            if (backingOff) search();
            else state = goal.isGoal(s.getX(), s.getY(), s.getZ()) ? State.ARRIVED : State.FAILED;
            return false;
        }
        int at = 0;
        if (refresh) { // the bot has walked on since the search began: join the new path where it is now
            double best = Double.MAX_VALUE;
            for (int k = 0; k < Math.min(8, found.length() - 1); k++) {
                double dx = found.x[k] + 0.5 - pos.x, dy = found.y[k] - pos.y, dz = found.z[k] + 0.5 - pos.z;
                double d = dx * dx + dy * dy + dz * dz;
                if (d < best) {
                    best = d;
                    at = k;
                }
            }
        }
        path = found;
        enter(at + 1);
        state = State.MOVING;
        return true;
    }

    private void enter(int node) {
        idx = node;
        stepTicks = 0;
        placeFails = 0;
        jumped = false;
        runUp = false;
        landing = null;
        miner.reset(bot);
    }

    /** Searches again, without stopping, when the target has moved or the bot has stepped onto or off a ship. */
    private void followTarget() {
        if (++sinceSearch < bot.brain.practice.travel().choose(REFRESH_TICKS,6,14) || request != null || !bot.onGround() && !bot.isInWater() || miner.busy() || backingOff) return;
        Move m = path.move(idx);
        if (m == Move.PARKOUR || m == Move.PILLAR || m == Move.BRIDGE) return;
        if (strategic && sinceSearch >= 20 && bot.serverLevel().isLoaded(mpos.set(path.x[idx], path.y[idx], path.z[idx]))) {
            // Re-validate strategic route against newly loaded live terrain without stopping.
            submit(target);
            return;
        }
        if (overMovingShip && sinceSearch >= 2 * REFRESH_TICKS || target.in(bot.level(), frame).distanceToSqr(goalPos) > 1) submit(target);
    }

    boolean hasHarness() {
        return NpcConfig.USE_GRAPPLES.get() && dev.autisnautics.npc.compat.HarnessClimb.equipped(bot);
    }

    boolean hasMobilityGear() {
        if (!NpcConfig.USE_GRAPPLES.get()) return false;
        if (dev.autisnautics.npc.compat.HarnessClimb.equipped(bot)) return true;
        if (bot.jetpacks.ready(bot, 1) || bot.jetpacks.hasSpare(bot, 1)) return true;
        for (var t : dev.autisnautics.npc.compat.GrappleTool.TOOLS) if (t.ready(bot)) return true;
        return false;
    }

    // A short, complete walking path may still spend blocks. Aim at the first
    // real foothold after the scaffold, even when the final goal is far away.
    private boolean bypassScaffold(Path p) {
        if (frame != null || backingOff || !bot.onGround() || miner.busy() || !hasMobilityGear()) return false;
        for (int k = idx + 1; k < Math.min(p.length(), idx + 25); k++) {
            BlockPos feet = new BlockPos(p.x[k], p.y[k], p.z[k]);
            if (!bot.level().isLoaded(feet)) return false;
            if (!hasCollision(feet.getX(), feet.getY()-1, feet.getZ())) continue;
            if (feet.equals(lastHarnessLanding) || MachineFields.unsafeStep(bot, feet.getX(), feet.getY(), feet.getZ())
                    || !bot.level().noCollision(bot, bot.getBoundingBox().move(Vec3.atBottomCenterOf(feet).subtract(bot.position()))))
                return false;
            Vec3 landingVec = Vec3.atBottomCenterOf(feet);
            if (!attemptedFlight && flight.start(Target.feet(landingVec, 1.2))) {
                attemptedFlight = true;
                lastHarnessLanding = feet;
                if (request != null) BotManager.get().paths.cancel(bot);
                request = null;
                path = null;
                state = State.FLYING;
                return true;
            }
            if (!grapple.start(landingVec)) return false;
            lastHarnessLanding = feet;
            if (request != null) BotManager.get().paths.cancel(bot);
            request = null;
            path = null;
            state = State.GRAPPLING;
            return true;
        }
        return false;
    }

    private boolean tryPoweredTravel() {
        if (!attemptedFlight && target != null && flight.start(target)) {
            attemptedFlight = true;
            path = null;
            state = State.FLYING;
            return true;
        }
        if (target == null || !grapple.start(Ships.toWorld(bot.level(), target.pos()))) return false;
        path = null;
        state = State.GRAPPLING;
        return true;
    }

    /** Nothing found. Things may look different in a moment, above all if a ship is coming by. */
    private void noWay() {
        Vec3 back = backedOff ? null : grapple.roomFor(Ships.toWorld(bot.level(), target.pos()));
        if (back != null) {
            path = null;
            submit(Target.feet(back, 1.2));
            backedOff = true;
            backingOff = true;
            state = State.SEARCHING;
            return;
        }
        failureReason = "no route";
        boolean ship = overMovingShip || Ships.moving(Ships.at(bot.level(), target.pos()));
        if (++failures > (ship ? PATIENCE : MAX_FAILURES)) {
            state = State.FAILED;
            return;
        }
        waitTicks = ship ? 20 : bot.brain.practice.travel().choose(10,6,15);
        state = State.SEARCHING;
    }

    private void fail() {
        failureReason = "step failed";
        if (NpcDebug.ON) NpcDebug.log("{} step failed at idx {} pos {} (failures {})", bot.getGameProfile().getName(), idx, pos, failures + 1);
        if (path != null && idx < path.length()) remember(path.x[idx], path.y[idx], path.z[idx], path.move(idx));
        if (++failures > MAX_FAILURES || target == null) {
            state = State.FAILED;
            path = null;
        } else {
            search();
        }
    }

    // ------------------------------------------------------------------ execution

    private void execute() {
        Path p = path;
        int len = p.length();
        for (int k = idx; k < Math.min(idx + 4, len); k++) {
            if (atNode(p, k)) {
                enter(k + 1);
                break;
            }
            Move next = p.move(k);
            if (next == Move.PARKOUR || next == Move.PILLAR || next == Move.BRIDGE) break; // no skipping these
        }
        if (idx >= len) {
            BlockPos s = startNode();
            path = null;
            if (backingOff) {
                search();
            } else if (p.complete || goal.isGoal(s.getX(), s.getY(), s.getZ())) {
                state = request != null ? State.SEARCHING : State.ARRIVED; // a pending search means the target moved on
            } else if (++partials > MAX_PARTIALS) {
                state = State.FAILED;
            } else {
                search(); // partial path done: continue from here
            }
            return;
        }
        if (!p.complete && !backingOff && bot.onGround() && !miner.busy() && tryPoweredTravel()) return; // in range on the way to nowhere
        if (++stepTicks > (miner.busy() ? MAX_DIG_TICKS : bot.brain.practice.travel().choose(MAX_STEP_TICKS,120,200))) {
            fail();
            return;
        }
        int tx = p.x[idx], ty = p.y[idx], tz = p.z[idx];
        int px = p.x[idx - 1], py = p.y[idx - 1], pz = p.z[idx - 1];
        Move m = p.move(idx);
        if (m == Move.FALL && py - ty > Costs.MAX_FALL && bot.onGround() && frame == null && hasHarness()) {
            if (grapple.traverse(Vec3.atBottomCenterOf(new BlockPos(tx, ty, tz)))) {
                path = null;
                state = State.GRAPPLING;
                return;
            }
            if (py - ty > PathService.unaidedFall(bot)) { // the harness gave out since the path was planned
                fail();
                return;
            }
        }
        ChunkPos curChunk = bot.chunkPosition();
        boolean crossesChunk = frame == null && ((tx >> 4) != curChunk.x || (tz >> 4) != curChunk.z);
        if (frame == null && (!bot.serverLevel().isLoaded(mpos.set(tx, ty, tz)) || (crossesChunk && bot.record.lookaheadBlocked))) {
            bot.zza = 0;
            bot.setSprinting(false);
            if (bot.record.lookaheadBlocked || "blocked: ungenerated".equals(bot.record.areaState)) {
                failureReason = "ungenerated terrain";
                state = State.FAILED;
                path = null;
                return;
            }
            stepTicks = 0;
            if (++loadWaitTicks > MAX_STEP_TICKS) {
                failureReason = "chunk not loaded";
                fail();
            }
            return;
        }
        loadWaitTicks = 0;
        if (frame == null && (MachineFields.unsafeStep(bot, tx, ty, tz)
                || Snapshots.isDanger(bot.serverLevel().getBlockState(mpos.set(tx, ty, tz)))
                || Snapshots.isDanger(bot.serverLevel().getBlockState(mpos.set(tx, ty + 1, tz)))
                || Snapshots.isDanger(bot.serverLevel().getBlockState(mpos.set(tx, ty - 1, tz))))) {
            failureReason = "live hazard";
            search();
            return;
        }
        double ox = pos.x - (tx + 0.5), oz = pos.z - (tz + 0.5);
        double low = Math.min(py, ty) - 1.2, high = Math.max(py, ty) + 1.3;
        if (ox * ox + oz * oz > 36 || Math.abs(pos.y - ty) > 8 || bot.onGround() && (pos.y < low || pos.y > high)) {
            if (NpcDebug.ON) NpcDebug.log("{} off the path at {} ({} to {},{},{})", bot.getGameProfile().getName(), pos, m, tx, ty, tz);
            fail();
            return;
        }

        if ((m == Move.PILLAR || m == Move.BRIDGE) && stepTicks == 1 && bypassScaffold(p)) return;
        if (clearObstacles(m, px, py, pz, tx, ty, tz)) return;

        switch (m) {
            case PILLAR -> {
                pillar(px, py, pz);
                return;
            }
            case BRIDGE -> {
                if (ty > py) { // from the water
                    if (!hasCollision(tx, ty - 1, tz)) {
                        blockIntoWater(px, pz, tx, ty - 1, tz);
                        return;
                    }
                    walk(p, m, tx, ty, tz, py);
                    return;
                }
                if (!hasCollision(tx, ty - 1, tz)) {
                    bridge(px, py, pz, tx, ty, tz);
                    return;
                }
                bot.setShiftKeyDown(true);
            }
            case PARKOUR -> {
                leap(px, py, pz, tx, ty, tz);
                return;
            }
            case FALL, DIG_DOWN -> {
                if (!bot.onGround() && !bot.isInWater() && !bot.onClimbable()) {
                    steerInAir(tx + 0.5, ty, tz + 0.5);
                    return;
                }
            }
            default -> {
            }
        }
        walk(p, m, tx, ty, tz, py);
    }

    private boolean atNode(Path p, int k) {
        if (Math.floor(pos.x) != p.x[k] || Math.floor(pos.z) != p.z[k]) return false;
        double dy = pos.y - p.y[k];
        if (dy < -0.65 || dy > 0.7) return false; // floors may be half a block off the grid: slabs, other frames
        Move m = p.move(k);
        return bot.onGround() || bot.isInWater() || bot.onClimbable() || m == Move.SWIM || m == Move.CLIMB_UP || m == Move.CLIMB_DOWN;
    }

    private void walk(Path p, Move m, int tx, int ty, int tz, int py) {
        double cx = tx + 0.5, cz = tz + 0.5;
        double dx = cx - pos.x, dz = cz - pos.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        face(cx, ty, cz);
        float forward = (float) Math.min(1.0, Math.max(0.25, dist * 2.0));
        if (m == Move.CLIMB_DOWN && dist < 0.3) forward = 0;
        if (m == Move.DIG_DOWN && dist < 0.15) forward = 0;
        if (m == Move.FALL && py - ty > 1) forward = Math.min(forward, 0.5f); // step off, do not run off
        if (bot.isShiftKeyDown()) forward *= 0.3f; // what a client does to sneaking input
        bot.zza = forward;

        boolean jump = false;
        if (m == Move.ASCEND && dist < 1.4 && bot.onGround() && floorAt(tx, ty, tz) - pos.y > 0.6) jump = true;
        if (m == Move.CLIMB_UP) jump = true;
        if (bot.horizontalCollision && bot.onGround() && m != Move.CLIMB_DOWN && m != Move.DIG_DOWN && m != Move.FALL) jump = true;
        if (bot.isInWater() && (ty >= pos.y - 0.3 || bot.horizontalCollision && ty >= py && m != Move.SWIM)) jump = true; // a swimmer too high for a low passage has to sink
        bot.setJumping(jump);
        // what a client does when a swimmer holds the sneak key; drifting down takes more air than there is
        if (!jump && bot.isInWater() && ty < pos.y - 0.3) bot.setDeltaMovement(bot.getDeltaMovement().add(0, -0.04, 0));

        if ((m == Move.WALK || m == Move.DIAGONAL) && !bot.isShiftKeyDown() && bot.getFoodData().getFoodLevel() > 6 && straightAhead(p, ty)) {
            bot.setSprinting(true);
        }
    }

    /** Where the feet will stand in this cell. */
    private double floorAt(int x, int y, int z) {
        BlockPos below = mpos.set(x, y - 1, z);
        if (!bot.level().isLoaded(below)) return y;
        VoxelShape s = bot.level().getBlockState(below).getCollisionShape(bot.level(), below);
        return s.isEmpty() ? y : y - 1 + s.max(Direction.Axis.Y);
    }

    private boolean straightAhead(Path p, int y) {
        int end = Math.min(idx + 3, p.length());
        if (end - idx < 3) return false;
        for (int k = idx; k < end; k++) {
            Move m = p.move(k);
            if (p.y[k] != y || (m != Move.WALK && m != Move.DIAGONAL)) return false;
        }
        return true;
    }

    /** Look along the ground towards a point of the frame. */
    private void face(double x, double y, double z) {
        if (frame == null) {
            Look.face(bot, x, z);
        } else {
            Vec3 w = Ships.toWorld(frame, new Vec3(x, y, z));
            Look.face(bot, w.x, w.z);
        }
    }

    // ------------------------------------------------------------------ jumping gaps and falling

    /** Sprint-jump from one cell to another in a straight line over a gap. */
    private void leap(int px, int py, int pz, int tx, int ty, int tz) {
        int dx = Integer.signum(tx - px), dz = Integer.signum(tz - pz);
        int blocks = Math.abs(tx - px) + Math.abs(tz - pz);
        double ax = pos.x - (px + 0.5), az = pos.z - (pz + 0.5);
        double along = ax * dx + az * dz;            // past the middle of the take-off block
        double aside = Math.abs(ax * dz) + Math.abs(az * dx);
        if (!bot.onGround()) {
            bot.setSprinting(true);
            if (landing == null) {
                steerInAir(tx + 0.5, ty, tz + 0.5);
                return;
            }
            // the other side may be moving: aim for where it will be
            Vec3 at = Ships.toLocal(frame, Ships.toWorld(bot.level(), landing));
            Vec3 lead = at.subtract(landingBefore).scale(Air.ticks(pos.y - at.y, velocity().y));
            landingBefore = at;
            steerInAir(at.x + lead.x, at.y, at.z + lead.z);
            return;
        }
        if (jumped && along > blocks - 1.4) { // landed on the near edge: step to the middle
            face(tx + 0.5, ty, tz + 0.5);
            bot.zza = 0.6f;
            return;
        }
        Vec3 v = velocity();
        double speed = v.x * dx + v.z * dz;
        boolean far = blocks >= 4 || blocks == 3 && ty > py;
        if (aside > 0.2 && along < 0.4) {
            face(px + 0.5, py, pz + 0.5);
            bot.zza = 0.4f;
            return;
        }
        if (far && !runUp) {
            if (speed < 0.2 && along > -0.35 && !bot.horizontalCollision) { // take a short run-up, without leaving the block
                face(px + 0.5 - dx * 2, py, pz + 0.5 - dz * 2);
                bot.zza = 0.5f;
                return;
            }
            runUp = true;
        }
        face(tx + 0.5, ty, tz + 0.5);
        bot.zza = 1f;
        bot.setSprinting(true);
        double edge = far ? 0.6 : blocks == 3 ? 0.4 : 0.2;
        if (along >= edge || along + speed > 0.78) {
            bot.setJumping(true);
            jumped = true;
            landingBefore = new Vec3(tx + 0.5, ty, tz + 0.5);
            Vec3 above = Ships.toWorld(frame, landingBefore.add(0, 0.9, 0));
            BlockHitResult deck = bot.level().clip(new ClipContext(above, above.add(0, -2.2, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot));
            landing = deck.getType() == HitResult.Type.BLOCK && !deck.isInside() ? deck.getLocation() : null;
            if (landing != null) landingBefore = Ships.toLocal(frame, Ships.toWorld(bot.level(), landing));
        }
    }

    /** The bot's own motion per tick in the frame. */
    private Vec3 velocity() {
        Vec3 v = bot.getDeltaMovement();
        return frame == null ? v : Ships.toLocal(frame, bot.position().add(v)).subtract(pos);
    }

    /** Push against the drift so that the bot comes down in the middle of the cell. */
    private void steerInAir(double x, double y, double z) {
        Vec3 off = Air.miss(pos, velocity(), new Vec3(x, y, z));
        double ex = off.x, ez = off.z, miss = off.horizontalDistance();
        if (miss < 0.05) return;
        face(pos.x + ex, pos.y, pos.z + ez);
        bot.zza = (float) Math.min(1.0, miss * 4);
    }

    // ------------------------------------------------------------------ obstacles

    /** Breaks or opens what is in the way. True while busy with it. */
    private boolean clearObstacles(Move m, int px, int py, int pz, int tx, int ty, int tz) {
        if (px != tx || pz != tz) { // leaving a doorway sideways may need the door the other way round
            if (door(px, py, pz, px, pz, tx, tz)) return true;
        }
        return switch (m) {
            case ASCEND -> obstacle(px, py + 2, pz, px, pz, tx, tz) || obstacle(tx, ty, tz, px, pz, tx, tz) || obstacle(tx, ty + 1, tz, px, pz, tx, tz);
            case PILLAR, CLIMB_UP -> obstacle(tx, ty + 1, tz, px, pz, tx, tz);
            case DIG_DOWN -> obstacle(px, py - 1, pz, px, pz, tx, tz);
            case FALL -> (Math.floor(pos.x) != tx || Math.floor(pos.z) != tz) && pos.y > py - 0.7
                && (obstacle(tx, py + 1, tz, px, pz, tx, tz) || obstacle(tx, py, tz, px, pz, tx, tz));
            case CLIMB_DOWN, START, PARKOUR -> false;
            default -> obstacle(tx, ty + 1, tz, px, pz, tx, tz) || obstacle(tx, ty, tz, px, pz, tx, tz);
        };
    }

    private boolean obstacle(int x, int y, int z, int px, int pz, int tx, int tz) {
        ServerLevel level = bot.serverLevel();
        BlockPos at = mpos.set(x, y, z);
        if (!level.isLoaded(at)) return false;
        BlockState st = level.getBlockState(at);
        if (st.isAir() || st.is(BlockTags.CLIMBABLE)) return false;
        if (isDoor(st)) return door(x, y, z, px, pz, tx, tz);
        VoxelShape shape = st.getCollisionShape(level, at);
        if (shape.isEmpty() || shape.max(Direction.Axis.Y) <= LOW_TOP) return false;
        bot.zza = 0;
        bot.setSprinting(false);
        if (bot.isInWater()) bot.setJumping(true);
        // A growing plant or newly placed block can change the collision shape after planning.
        if (frame != null || scouting || !mayBreak || st.is(dev.autisnautics.npc.NpcTags.NEVER_BREAK)) {
            fail();
            return true;
        }
        if (miner.tick(bot, at.immutable())) return false;
        if (miner.failed()) {
            miner.reset(bot);
            fail();
        }
        return true;
    }

    private static boolean isDoor(BlockState st) {
        return st.getBlock() instanceof DoorBlock || st.getBlock() instanceof FenceGateBlock;
    }

    /**
     * A door only blocks one way: closed it lies across the direction it faces, open it lies along it. A gate
     * must simply be open. True while waiting for it.
     */
    private boolean door(int x, int y, int z, int px, int pz, int tx, int tz) {
        BlockPos at = mpos.set(x, y, z);
        if (!bot.level().isLoaded(at)) return false;
        BlockState st = bot.level().getBlockState(at);
        if (!isDoor(st)) return false;
        boolean open = st.getValue(BlockStateProperties.OPEN);
        boolean wanted = true;
        if (st.getBlock() instanceof DoorBlock) {
            Direction.Axis way = px != tx ? Direction.Axis.X : pz != tz ? Direction.Axis.Z : null;
            if (way == null) return false;
            wanted = st.getValue(BlockStateProperties.HORIZONTAL_FACING).getAxis() == way;
        }
        if (open == wanted) return false;
        bot.zza = 0;
        bot.setSprinting(false);
        if (doorCooldown-- > 0) return true;
        doorCooldown = 5;
        BlockPos door = at.immutable();
        if (!Protection.canUse(bot, door) || !toggle(door, st)) {
            fail();
            return true;
        }
        BlockPos base = doorBase(door, st);
        if (wanted && !openedDoors.contains(base)) openedDoors.add(base);
        return false;
    }

    private static BlockPos doorBase(BlockPos at, BlockState st) {
        return st.getBlock() instanceof DoorBlock
            && st.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER ? at.below() : at;
    }

    /** Right-click a door or gate with an empty-handed look at it. True if it moved. */
    private boolean toggle(BlockPos at, BlockState st) {
        Vec3 c = Vec3.atCenterOf(at);
        Vec3 w = Ships.toWorld(Ships.at(bot.level(), at), c);
        Look.at(bot, w.x, w.y, w.z);
        boolean sneaking = bot.isShiftKeyDown();
        bot.setShiftKeyDown(false);
        use(at, Direction.UP, c, false);
        bot.setShiftKeyDown(sneaking);
        BlockState now = bot.level().getBlockState(at);
        return now.getBlock() == st.getBlock() && now.getValue(BlockStateProperties.OPEN) != st.getValue(BlockStateProperties.OPEN);
    }

    /** Shut the doors this bot opened once it is through and nobody stands in them. Called every tick. */
    void closeDoors() {
        for (int i = openedDoors.size() - 1; i >= 0; i--) {
            BlockPos at = openedDoors.get(i);
            if (!bot.level().isLoaded(at)) {
                openedDoors.remove(i);
                continue;
            }
            BlockState st = bot.level().getBlockState(at);
            if (!isDoor(st) || !st.getValue(BlockStateProperties.OPEN)) {
                openedDoors.remove(i);
                continue;
            }
            SubLevelAccess ship = Ships.at(bot.level(), at);
            Vec3 c = Ships.toWorld(ship, Vec3.atCenterOf(at));
            double d = bot.getEyePosition().distanceTo(c);
            if (d > REACH) { // gone too fast: leave it, like anybody would
                openedDoors.remove(i);
                continue;
            }
            if (needed(at) || !bot.level().getEntitiesOfClass(LivingEntity.class, new AABB(c, c).inflate(0.8, 1, 0.8)).isEmpty()) continue;
            if (Protection.canUse(bot, at)) toggle(at, st);
            openedDoors.remove(i);
        }
    }

    private boolean needed(BlockPos door) {
        if (path == null) return false;
        for (int k = Math.max(0, idx - 1); k < Math.min(path.length(), idx + 4); k++) {
            if (path.x[k] == door.getX() && path.z[k] == door.getZ() && Math.abs(path.y[k] - door.getY()) <= 1) return k >= idx;
        }
        return false;
    }

    private boolean hasCollision(int x, int y, int z) {
        BlockPos at = mpos.set(x, y, z);
        return bot.level().isLoaded(at) && !bot.level().getBlockState(at).getCollisionShape(bot.level(), at).isEmpty();
    }

    // ------------------------------------------------------------------ placing

    private boolean selectScaffold() {
        int slot = InventoryHelper.scaffoldSlot(bot);
        if (slot < 0) return false;
        InventoryHelper.select(bot, slot);
        return true;
    }

    /** Jump and place a block under the feet at the top of the jump. */
    private void pillar(int px, int py, int pz) {
        double cx = px + 0.5, cz = pz + 0.5;
        double dx = cx - bot.getX(), dz = cz - bot.getZ();
        if (!selectScaffold()) {
            fail();
            return;
        }
        bot.setXRot(90f);
        if (dx * dx + dz * dz > 0.04 && bot.onGround()) {
            Look.face(bot, cx, cz);
            bot.setXRot(60f);
            bot.zza = 0.3f;
            return;
        }
        if (bot.onGround()) {
            bot.setJumping(true);
            return;
        }
        if (bot.getY() > py + 1.0 && placeCooldown-- <= 0) {
            placeCooldown = 3;
            BlockPos below = new BlockPos(px, py - 1, pz);
            if (!place(below, Direction.UP) && ++placeFails > 6) fail();
        }
    }

    /** Sneak at the edge and place a block against the side of the one we stand on. */
    private void bridge(int px, int py, int pz, int tx, int ty, int tz) {
        bot.setShiftKeyDown(true);
        if (!selectScaffold()) {
            fail();
            return;
        }
        BlockPos against = new BlockPos(px, py - 1, pz);
        Direction dir = Direction.fromDelta(tx - px, 0, tz - pz);
        if (dir == null || !hasCollision(px, py - 1, pz)) {
            fail();
            return;
        }
        Vec3 face = Vec3.atCenterOf(against).add(dir.getStepX() * 0.5, 0, dir.getStepZ() * 0.5);
        Look.at(bot, face.x, face.y, face.z);
        if (placeCooldown-- <= 0) {
            placeCooldown = 4;
            if (!place(against, dir) && ++placeFails > 6) fail();
        }
    }

    /** Stay afloat in one's own column and put a block into the water next to it, against a bank or the bottom. */
    private void blockIntoWater(int px, int pz, int x, int y, int z) {
        bot.setJumping(true);
        if (!selectScaffold()) {
            fail();
            return;
        }
        double dx = px + 0.5 - pos.x, dz = pz + 0.5 - pos.z;
        if (dx * dx + dz * dz > 0.02) {
            Look.face(bot, px + 0.5, pz + 0.5);
            bot.zza = 0.4f;
        }
        if (placeCooldown-- > 0) return;
        placeCooldown = 4;
        for (Direction d : Direction.values()) {
            if (d == Direction.UP || !hasCollision(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ())) continue;
            if (place(new BlockPos(x, y, z).relative(d), d.getOpposite())) return;
        }
        if (++placeFails > 12) fail();
    }

    private boolean place(BlockPos against, Direction face) {
        if(!dev.autisnautics.npc.compat.Protection.canPlace(bot,against.relative(face))) return false;
        ItemStackRef held = new ItemStackRef(bot);
        Vec3 hit = Vec3.atCenterOf(against).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        boolean wasSneaking = bot.isShiftKeyDown();
        bot.setShiftKeyDown(true); // like a player: sneak so a chest or table under us is not opened
        InteractionResult r = use(against, face, hit, true);
        bot.setShiftKeyDown(wasSneaking);
        boolean placed = r.consumesAction() && held.changed();
        if (placed && scaffoldListener != null) scaffoldListener.accept(against.relative(face));
        return placed;
    }

    private InteractionResult use(BlockPos pos, Direction face, Vec3 hit, boolean swing) {
        InteractionResult r = bot.gameMode.useItemOn(bot, bot.serverLevel(), bot.getMainHandItem(), InteractionHand.MAIN_HAND,
            new BlockHitResult(hit, face, pos, false));
        if (swing || r.shouldSwing()) bot.swing(InteractionHand.MAIN_HAND, true);
        return r;
    }

    /** Detects whether a placement used up the held item (the server accepted it). */
    private static final class ItemStackRef {
        private final BotPlayer bot;
        private final int count;
        private final net.minecraft.world.item.Item item;

        ItemStackRef(BotPlayer bot) {
            this.bot = bot;
            this.count = bot.getMainHandItem().getCount();
            this.item = bot.getMainHandItem().getItem();
        }

        boolean changed() {
            return bot.getMainHandItem().getItem() != item || bot.getMainHandItem().getCount() != count || bot.isCreative();
        }
    }
}
