package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Contraptions;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.path.Costs;
import dev.autisnautics.npc.path.PathWorld;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2FloatOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Classifies blocks for the search. Reads only already-loaded chunks (never loads one), caches every answer
 * for the duration of one search, and keeps its maps between searches to avoid allocation.
 * <p>
 * A search runs in one frame: the world, or the plot of the ship the bot stands on. Cells that are empty in
 * that frame are then looked up in the others (nearby ships; the world, when on a ship) by sampling points of
 * the cell where they are right now. That is what lets one search lead from a dock onto a ship, across it, and
 * off again. Blocks of other frames are only walked on, never broken or built against, and on a ship the
 * pathfinder breaks and places nothing at all.
 * <p>
 * A cell of a moving frame only counts as something to stand on if it is there now and still will be when the
 * bot has had time to step or jump onto it.
 */
final class McPathWorld implements PathWorld {
    /** Longest a bot will spend breaking one block that is in its way. */
    private static final float MAX_BREAK_TICKS = 160f;
    /** How far around the straight line to the goal ships are considered. */
    private static final double SHIP_MARGIN = 24;
    /** Ticks a jump onto a moving ship takes. */
    private static final double LEAD = 15;

    private ServerLevel level;
    private BotPlayer bot;
    @Nullable private SubLevelAccess frame;
    private boolean allowBreak, allowPlace, canParkour;
    private int minY, maxY, maxFall;
    private boolean frameMoves, anyMoves;
    private double shiftX, shiftY, shiftZ;
    private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
    private final Long2ByteOpenHashMap types = new Long2ByteOpenHashMap();
    private final Long2FloatOpenHashMap breaks = new Long2FloatOpenHashMap();
    private final Long2ByteOpenHashMap chunkAccess = new Long2ByteOpenHashMap();
    private final Reference2FloatOpenHashMap<BlockState> stateBreak = new Reference2FloatOpenHashMap<>();
    private final List<SubLevelAccess> ships = new ArrayList<>();
    private final List<Entity> contraptions = new ArrayList<>();
    @Nullable private Entity sampled; // the contraption sample() looks at instead of a level
    private final Vector3d point = new Vector3d(), world = new Vector3d(), local = new Vector3d();
    private LevelChunk lastChunk;
    private long lastChunkKey;

    McPathWorld() {
        types.defaultReturnValue((byte) -1);
        breaks.defaultReturnValue(-1f);
        chunkAccess.defaultReturnValue((byte) -1);
        stateBreak.defaultReturnValue(-1f);
    }

    void reset(BotPlayer bot, @Nullable SubLevelAccess frame, Vec3 goalInWorld, boolean allowBreak, boolean allowPlace) {
        this.level = bot.serverLevel();
        this.bot = bot;
        this.frame = frame;
        this.allowBreak = allowBreak && frame == null;
        this.allowPlace = allowPlace && frame == null && InventoryHelper.scaffoldSlot(bot) >= 0;
        this.canParkour = bot.getFoodData().getFoodLevel() > 6;
        // a healthy bot may take up to two hearts of fall damage if there is no better way down
        this.maxFall = Costs.MAX_FALL + Mth.clamp((int) ((bot.getHealth() - 10) / 2.5), 0, 4);
        this.minY = level.getMinBuildHeight();
        this.maxY = level.getMaxBuildHeight();
        types.clear();
        breaks.clear();
        chunkAccess.clear();
        stateBreak.clear();
        ships.clear();
        Ships.collect(level, new AABB(bot.position(), goalInWorld).inflate(SHIP_MARGIN), ships);
        contraptions.clear();
        if (frame == null) Contraptions.collect(level, new AABB(bot.position(), goalInWorld).inflate(SHIP_MARGIN), contraptions);
        if (frame != null) ships.remove(frame);
        frameMoves = Ships.moving(frame);
        anyMoves = frameMoves && frame != null;
        for (int i = 0; i < ships.size() && !anyMoves; i++) anyMoves = Ships.moving(ships.get(i));
        for (int i = 0; i < contraptions.size() && !anyMoves; i++) anyMoves = Contraptions.moving(contraptions.get(i));
        lastChunk = null;
        lastChunkKey = Long.MIN_VALUE;
    }

    @Override
    public boolean stepFailed(int x, int y, int z, dev.autisnautics.npc.path.Move move) {
        return frame == null && bot.brain.nav.stepFailed(x, y, z, move);
    }

    /** Whether the answers of this search go out of date because something in it is moving. */
    boolean moving() {
        return anyMoves;
    }

    void release() {
        level = null;
        bot = null;
        frame = null;
        ships.clear();
        contraptions.clear();
        lastChunk = null;
    }

    @Override
    public boolean canPlace() {
        return allowPlace;
    }

    @Override
    public boolean canPlace(int x, int y, int z) {
        return allowPlace && (chunkFree(x, z) || Protection.canPlace(bot, new BlockPos(x, y, z)));
    }

    @Override
    public boolean canParkour() {
        return canParkour;
    }

    @Override
    public int maxFall() {
        return maxFall;
    }

    /** Whether nothing in this column's chunk is off limits (asked once per chunk and search). */
    private boolean chunkFree(int x, int z) {
        if (!Protection.active()) return true;
        long key = ((long) (x >> 4) << 32) | ((z >> 4) & 0xFFFFFFFFL);
        byte a = chunkAccess.get(key);
        if (a < 0) {
            a = (byte) (Protection.fullAccess(bot, x >> 4, z >> 4) ? 1 : 0);
            chunkAccess.put(key, a);
        }
        return a == 1;
    }

    private LevelChunk chunk(int x, int z) {
        long key = ((long) (x >> 4) << 32) | ((z >> 4) & 0xFFFFFFFFL);
        if (key != lastChunkKey) {
            lastChunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            lastChunkKey = key;
        }
        return lastChunk;
    }

    private BlockState state(int x, int y, int z) {
        LevelChunk c = chunk(x, z);
        return c == null ? null : c.getBlockState(mpos.set(x, y, z));
    }

    @Override
    public byte type(int x, int y, int z) {
        if (frame == null) {
            if (y < minY) return DANGER; // the void
            if (y >= maxY) return AIR;
        }
        long key = BlockPos.asLong(x, y, z);
        byte t = types.get(key);
        if (t >= 0) return t;
        BlockState st = state(x, y, z);
        if (st == null) t = frame == null ? UNLOADED : AIR; // past the edge of a ship's plot there is only the world
        else t = classify(st, x, y, z);
        if (t == AIR && (frame != null || !ships.isEmpty() || !contraptions.isEmpty())) t = otherFrames(x, y, z);
        types.put(key, t);
        return t;
    }

    private byte classify(BlockState st, int x, int y, int z) {
        if (st.isAir()) return AIR;
        if (isDanger(st)) return DANGER;
        if (st.is(BlockTags.CLIMBABLE)) return CLIMB;
        Block b = st.getBlock();
        if (b instanceof DoorBlock || b instanceof FenceGateBlock) {
            boolean byHand = !(b instanceof DoorBlock door) || door.type().canOpenByHand();
            if (st.getValue(BlockStateProperties.OPEN)) return DOOR;
            return byHand && (chunkFree(x, z) || Protection.canUse(bot, new BlockPos(x, y, z))) ? DOOR : SOLID;
        }
        VoxelShape shape = st.getCollisionShape(level, mpos.set(x, y, z));
        if (shape.isEmpty()) {
            FluidState fluid = st.getFluidState();
            if (fluid.isEmpty()) return AIR;
            return fluid.is(FluidTags.WATER) ? WATER : DANGER; // unknown modded fluids: keep out
        }
        double top = shape.max(Direction.Axis.Y);
        if (top > 1.0) return TALL;
        if (top <= Navigator.LOW_TOP) return LOW;
        return top <= 0.6 ? SLAB : SOLID;
    }

    private static boolean isDanger(BlockState st) {
        Block b = st.getBlock();
        return st.getFluidState().is(FluidTags.LAVA) || b instanceof BaseFireBlock || b == Blocks.CACTUS
            || b instanceof SweetBerryBushBlock || b == Blocks.POWDER_SNOW || b == Blocks.MAGMA_BLOCK || b == Blocks.WITHER_ROSE
            || b == Blocks.COBWEB || b instanceof CampfireBlock && st.getValue(CampfireBlock.LIT);
    }

    // ------------------------------------------------------------------ the other frames

    private byte otherFrames(int x, int y, int z) {
        toWorld(x + 0.5, y + 0.5, z + 0.5);
        double wx = world.x, wy = world.y, wz = world.z;
        byte t = AIR;
        if (frame != null && !emptySection(wx, wy, wz)) t = sampleCell(null, x, y, z, frameMoves);
        for (int i = 0; i < ships.size() && t == AIR; i++) {
            BoundingBox3dc b = ships.get(i).boundingBox();
            if (wx < b.minX() - 1 || wx > b.maxX() + 1 || wy < b.minY() - 1 || wy > b.maxY() + 1 || wz < b.minZ() - 1 || wz > b.maxZ() + 1) continue;
            t = sampleCell(ships.get(i), x, y, z, anyMoves && (frameMoves || Ships.moving(ships.get(i))));
        }
        for (int i = 0; i < contraptions.size() && t == AIR; i++) {
            sampled = contraptions.get(i);
            if (sampled.getBoundingBox().inflate(1).contains(wx, wy, wz)) t = sampleCell(null, x, y, z, anyMoves);
            sampled = null;
        }
        return t;
    }

    private void toWorld(double x, double y, double z) {
        point.set(x, y, z);
        if (frame == null) world.set(point);
        else frame.logicalPose().transformPosition(point, world);
    }

    /** Quick way out for cells in mid-air, which is most of them around an airship. */
    private boolean emptySection(double wx, double wy, double wz) {
        int sy = Mth.floor(wy - 1) >> 4;
        if (sy != Mth.floor(wy + 1) >> 4) return false;
        LevelChunk c = level.getChunkSource().getChunkNow(Mth.floor(wx) >> 4, Mth.floor(wz) >> 4);
        if (c == null || wy < minY) return false;
        int i = c.getSectionIndexFromSectionY(sy);
        return i >= c.getSectionsCount() || c.getSection(i).hasOnlyAir();
    }

    private byte sampleCell(@Nullable SubLevelAccess source, int x, int y, int z, boolean moves) {
        byte now = sampleCell(source, x, y, z);
        if (!moves || now == AIR) return now;
        Vec3 w = new Vec3(world.x, world.y, world.z); // a corner of the cell, close enough
        Vec3 drift = Ships.motion(frame, w).subtract(sampled != null ? Contraptions.motion(sampled, w) : Ships.motion(source, w)).scale(LEAD);
        shiftX = drift.x;
        shiftY = drift.y;
        shiftZ = drift.z;
        byte later = sampleCell(source, x, y, z);
        shiftX = shiftY = shiftZ = 0;
        return later == AIR ? AIR : now;
    }

    /** What a cell of this search's frame holds of another frame, whose grid is shifted and turned against it. */
    private byte sampleCell(@Nullable SubLevelAccess source, int x, int y, int z) {
        byte center = sample(source, x + 0.5, y + 0.5, z + 0.5);
        if (center != AIR && center != SOLID) return center;
        boolean mid = center == SOLID || sampleAround(source, x, y + 0.55, z);
        boolean top = sample(source, x + 0.5, y + 0.95, z + 0.5) == SOLID || sampleAround(source, x, y + 0.95, z);
        if (mid) return top ? SOLID : SLAB;
        byte bottom = sample(source, x + 0.5, y + 0.05, z + 0.5);
        if (bottom != AIR && bottom != SOLID) return bottom;
        if (bottom == SOLID || sampleAround(source, x, y + 0.05, z)) return RAISED;
        return top ? SOLID : AIR;
    }

    /** The body is 0.6 wide, so something off the middle of the cell still blocks or carries it. */
    private boolean sampleAround(@Nullable SubLevelAccess source, int x, double y, int z) {
        return sample(source, x + 0.25, y, z + 0.25) == SOLID || sample(source, x + 0.75, y, z + 0.25) == SOLID
            || sample(source, x + 0.25, y, z + 0.75) == SOLID || sample(source, x + 0.75, y, z + 0.75) == SOLID;
    }

    /** AIR, SOLID, WATER, CLIMB, DANGER or UNLOADED at one point of this search's frame. */
    private byte sample(@Nullable SubLevelAccess source, double fx, double fy, double fz) {
        toWorld(fx, fy, fz);
        world.add(shiftX, shiftY, shiftZ);
        if (sampled != null) return sampleContraption();
        if (source == null) local.set(world);
        else source.logicalPose().transformPositionInverse(world, local);
        int x = Mth.floor(local.x), y = Mth.floor(local.y), z = Mth.floor(local.z);
        if (source == null && y < minY) return DANGER;
        LevelChunk c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (c == null) return source == null ? UNLOADED : AIR;
        BlockState st = c.getBlockState(mpos.set(x, y, z));
        if (st.isAir()) return AIR;
        if (isDanger(st)) return DANGER;
        if (st.is(BlockTags.CLIMBABLE)) return CLIMB;
        VoxelShape shape = st.getCollisionShape(level, mpos);
        if (shape.isEmpty()) return st.getFluidState().isEmpty() ? AIR : st.getFluidState().is(FluidTags.WATER) ? WATER : DANGER;
        double h = local.y - y;
        return h >= shape.min(Direction.Axis.Y) && h <= shape.max(Direction.Axis.Y) ? SOLID : AIR;
    }

    private byte sampleContraption() {
        Vec3 p = Contraptions.toLocal(sampled, new Vec3(world.x, world.y, world.z));
        int y = Mth.floor(p.y);
        BlockPos at = new BlockPos(Mth.floor(p.x), y, Mth.floor(p.z));
        BlockState st = Contraptions.block(sampled, at);
        if (st == null || st.isAir()) return AIR;
        if (isDanger(st)) return DANGER;
        VoxelShape shape = st.getCollisionShape(EmptyBlockGetter.INSTANCE, at);
        if (shape.isEmpty()) return AIR;
        double h = p.y - y;
        return h >= shape.min(Direction.Axis.Y) && h <= shape.max(Direction.Axis.Y) ? SOLID : AIR;
    }

    // ------------------------------------------------------------------ breaking

    @Override
    public float breakTicks(int x, int y, int z) {
        if (!allowBreak) return INF;
        long key = BlockPos.asLong(x, y, z);
        float c = breaks.get(key);
        if (c >= 0) return c;
        c = computeBreak(x, y, z);
        if (c < INF && !chunkFree(x, z) && !Protection.canBreak(bot, new BlockPos(x, y, z))) c = INF;
        breaks.put(key, c);
        return c;
    }

    private float computeBreak(int x, int y, int z) {
        BlockState st = state(x, y, z);
        if (st == null || st.isAir()) return INF;
        if (st.hasBlockEntity() || st.is(NpcTags.NEVER_BREAK)) return INF; // chests, machines, anything with data
        // breaking next to a fluid floods the path
        for (Direction d : Direction.values()) {
            if (d == Direction.DOWN) continue;
            BlockState n = state(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ());
            if (n != null && !n.getFluidState().isEmpty()) return INF;
        }
        float perState = stateBreak.getFloat(st);
        if (perState < 0) {
            float hardness = st.getDestroySpeed(level, mpos.set(x, y, z));
            if (hardness < 0) {
                perState = INF;
            } else if (hardness == 0) {
                perState = 1f;
            } else {
                float progress = InventoryHelper.bestSpeed(bot, st) / hardness / (InventoryHelper.canHarvest(bot, st) ? 30f : 100f);
                float ticks = (float) Math.ceil(1f / progress);
                perState = ticks > MAX_BREAK_TICKS ? INF : ticks;
            }
            stateBreak.put(st, perState);
        }
        if (perState == INF) return INF;
        BlockState above = state(x, y + 1, z);
        if (above != null && above.getBlock() instanceof FallingBlock) return perState * 3; // sand/gravel will drop in
        return perState;
    }
}
