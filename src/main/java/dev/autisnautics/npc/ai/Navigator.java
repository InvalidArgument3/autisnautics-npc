package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Move;
import dev.autisnautics.npc.path.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * Follows a {@link Path} by setting the inputs a player's client would: look direction, forward, jump, sneak,
 * sprint; and by breaking, placing and opening blocks through the same server calls a client's packets make.
 */
public final class Navigator {
    public enum State { IDLE, SEARCHING, MOVING, ARRIVED, FAILED }

    private static final int MAX_STEP_TICKS = 160;
    private static final int MAX_FAILURES = 4;
    private static final int MAX_PARTIALS = 40;

    private final BotPlayer bot;
    private final Miner miner;
    private State state = State.IDLE;
    @Nullable private Goal goal;
    private long goalKey = Long.MIN_VALUE;
    @Nullable private PathService.Request request;
    @Nullable private Path path;
    private int idx;
    private int stepTicks, failures, partials, placeCooldown, placeFails, doorCooldown;
    private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

    Navigator(BotPlayer bot, Miner miner) {
        this.bot = bot;
        this.miner = miner;
    }

    public State state() {
        return state;
    }

    public boolean busy() {
        return state == State.SEARCHING || state == State.MOVING;
    }

    /** Head for the goal. Calls with the same key keep the current path instead of searching again. */
    public State moveTo(Goal g, long key) {
        if (key != goalKey || state == State.IDLE) {
            goal = g;
            goalKey = key;
            failures = 0;
            partials = 0;
            search();
        }
        return state;
    }

    public void stop() {
        if (request != null) BotManager.get().paths.cancel(bot);
        request = null;
        path = null;
        goal = null;
        goalKey = Long.MIN_VALUE;
        state = State.IDLE;
        miner.reset(bot);
    }

    /** Forget the goal key so the next moveTo searches again even with the same key. */
    public void invalidate() {
        goalKey = Long.MIN_VALUE;
    }

    private void search() {
        path = null;
        idx = 0;
        stepTicks = 0;
        miner.reset(bot);
        BlockPos start = startNode();
        request = BotManager.get().paths.submit(bot, goal, start.getX(), start.getY(), start.getZ(),
            NpcConfig.ALLOW_BREAKING.get(), NpcConfig.ALLOW_PLACING.get());
        state = State.SEARCHING;
    }

    /** Feet block, moved up one if the bot stands on a partial block (slab, path, soul sand). */
    private BlockPos startNode() {
        BlockPos feet = BlockPos.containing(bot.getX(), bot.getY() + 0.01, bot.getZ());
        BlockState st = bot.level().getBlockState(feet);
        VoxelShape shape = st.getCollisionShape(bot.level(), feet);
        if (!shape.isEmpty() && !st.is(BlockTags.CLIMBABLE) && feet.getY() + shape.max(Direction.Axis.Y) <= bot.getY() + 0.05) {
            return feet.above();
        }
        return feet;
    }

    public void tick() {
        if (state == State.SEARCHING) {
            if (request == null || !request.done()) return;
            path = request.result();
            request = null;
            if (NpcDebug.ON) NpcDebug.log("{} path to {}: {}", bot.getGameProfile().getName(), goal, path);
            if (path == null) {
                fail();
                return;
            }
            if (path.length() < 2) {
                BlockPos s = startNode();
                state = goal.isGoal(s.getX(), s.getY(), s.getZ()) ? State.ARRIVED : State.FAILED;
                path = null;
                return;
            }
            idx = 1;
            stepTicks = 0;
            state = State.MOVING;
        }
        if (state == State.MOVING) execute();
    }

    private void fail() {
        if (NpcDebug.ON) NpcDebug.log("{} step failed at idx {} pos {} (failures {})", bot.getGameProfile().getName(), idx, bot.position(), failures + 1);
        if (++failures > MAX_FAILURES || goal == null) {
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
                idx = k + 1;
                stepTicks = 0;
                placeFails = 0;
                miner.reset(bot);
                break;
            }
        }
        if (idx >= len) {
            BlockPos s = startNode();
            if (p.complete || goal.isGoal(s.getX(), s.getY(), s.getZ())) {
                state = State.ARRIVED;
                path = null;
            } else if (++partials > MAX_PARTIALS) {
                state = State.FAILED;
                path = null;
            } else {
                search(); // partial path done: continue from here
            }
            return;
        }
        if (++stepTicks > MAX_STEP_TICKS) {
            fail();
            return;
        }
        int tx = p.x[idx], ty = p.y[idx], tz = p.z[idx];
        int px = p.x[idx - 1], py = p.y[idx - 1], pz = p.z[idx - 1];
        Move m = p.move(idx);
        double ox = bot.getX() - (tx + 0.5), oz = bot.getZ() - (tz + 0.5);
        if (ox * ox + oz * oz > 36 || Math.abs(bot.getY() - ty) > 6) {
            search(); // knocked off the path
            return;
        }

        if (clearObstacles(m, px, py, pz, tx, ty, tz)) return;

        switch (m) {
            case PILLAR -> {
                pillar(px, py, pz);
                return;
            }
            case BRIDGE -> {
                if (!hasCollision(tx, ty - 1, tz)) {
                    bridge(px, py, pz, tx, ty, tz);
                    return;
                }
                bot.setShiftKeyDown(true);
            }
            default -> {
            }
        }
        walk(p, m, tx, ty, tz, py);
    }

    private boolean atNode(Path p, int k) {
        if (Math.floor(bot.getX()) != p.x[k] || Math.floor(bot.getZ()) != p.z[k]) return false;
        double dy = bot.getY() - p.y[k];
        if (dy < -0.2 || dy > 0.7) return false;
        Move m = p.move(k);
        return bot.onGround() || bot.isInWater() || bot.onClimbable() || m == Move.SWIM || m == Move.CLIMB_UP || m == Move.CLIMB_DOWN;
    }

    private void walk(Path p, Move m, int tx, int ty, int tz, int py) {
        double cx = tx + 0.5, cz = tz + 0.5;
        double dx = cx - bot.getX(), dz = cz - bot.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        Look.face(bot, cx, cz);
        float forward = (float) Math.min(1.0, Math.max(0.25, dist * 2.0));
        if (m == Move.CLIMB_DOWN && dist < 0.3) forward = 0;
        if (bot.isShiftKeyDown()) forward *= 0.3f; // what a client does to sneaking input
        bot.zza = forward;

        boolean jump = false;
        if (m == Move.ASCEND && dist < 1.4 && bot.onGround()) jump = true;
        if (m == Move.CLIMB_UP) jump = true;
        if (bot.horizontalCollision && bot.onGround() && m != Move.CLIMB_DOWN) jump = true;
        if (bot.isInWater() && (ty >= bot.getY() - 0.3 || bot.horizontalCollision)) jump = true;
        bot.setJumping(jump);

        if ((m == Move.WALK || m == Move.DIAGONAL) && !bot.isShiftKeyDown() && bot.getFoodData().getFoodLevel() > 6 && straightAhead(p, ty)) {
            bot.setSprinting(true);
        }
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

    // ------------------------------------------------------------------ obstacles

    /** Breaks or opens what is in the way. True while busy with it. */
    private boolean clearObstacles(Move m, int px, int py, int pz, int tx, int ty, int tz) {
        return switch (m) {
            case ASCEND -> obstacle(px, py + 2, pz) || obstacle(tx, ty, tz) || obstacle(tx, ty + 1, tz);
            case PILLAR, CLIMB_UP -> obstacle(tx, ty + 1, tz);
            case DIG_DOWN -> obstacle(tx, ty, tz);
            case CLIMB_DOWN, START -> false;
            default -> obstacle(tx, ty + 1, tz) || obstacle(tx, ty, tz);
        };
    }

    private boolean obstacle(int x, int y, int z) {
        ServerLevel level = bot.serverLevel();
        BlockPos pos = mpos.set(x, y, z);
        BlockState st = level.getBlockState(pos);
        if (st.isAir() || st.is(BlockTags.CLIMBABLE)) return false;
        if (st.getBlock() instanceof DoorBlock || st.getBlock() instanceof FenceGateBlock) {
            if (st.getValue(BlockStateProperties.OPEN)) return false;
            if (doorCooldown-- <= 0) {
                doorCooldown = 10;
                use(pos.immutable(), Direction.UP, Vec3.atCenterOf(pos), false);
            }
            bot.zza = 0;
            return true;
        }
        if (st.getCollisionShape(level, pos).isEmpty()) return false;
        bot.zza = 0;
        bot.setSprinting(false);
        if (miner.tick(bot, pos.immutable())) return false;
        if (miner.failed()) {
            miner.reset(bot);
            fail();
        }
        return true;
    }

    private boolean hasCollision(int x, int y, int z) {
        BlockPos pos = mpos.set(x, y, z);
        return !bot.level().getBlockState(pos).getCollisionShape(bot.level(), pos).isEmpty();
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

    private boolean place(BlockPos against, Direction face) {
        ItemStackRef held = new ItemStackRef(bot);
        Vec3 hit = Vec3.atCenterOf(against).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        boolean wasSneaking = bot.isShiftKeyDown();
        bot.setShiftKeyDown(true); // like a player: sneak so a chest or table under us is not opened
        InteractionResult r = use(against, face, hit, true);
        bot.setShiftKeyDown(wasSneaking);
        return r.consumesAction() && held.changed();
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
