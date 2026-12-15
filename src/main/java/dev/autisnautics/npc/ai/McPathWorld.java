package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.path.PathWorld;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2FloatOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Classifies blocks for the search. Reads only already-loaded chunks (never loads one), caches every answer
 * for the duration of one search, and keeps its maps between searches to avoid allocation.
 */
final class McPathWorld implements PathWorld {
    /** Longest a bot will spend breaking one block that is in its way. */
    private static final float MAX_BREAK_TICKS = 160f;

    private ServerLevel level;
    private Player bot;
    private boolean allowBreak, allowPlace;
    private int minY, maxY;
    private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
    private final Long2ByteOpenHashMap types = new Long2ByteOpenHashMap();
    private final Long2FloatOpenHashMap breaks = new Long2FloatOpenHashMap();
    private final Reference2FloatOpenHashMap<BlockState> stateBreak = new Reference2FloatOpenHashMap<>();
    private LevelChunk lastChunk;
    private long lastChunkKey;

    McPathWorld() {
        types.defaultReturnValue((byte) -1);
        breaks.defaultReturnValue(-1f);
        stateBreak.defaultReturnValue(-1f);
    }

    void reset(ServerLevel level, Player bot, boolean allowBreak, boolean allowPlace) {
        this.level = level;
        this.bot = bot;
        this.allowBreak = allowBreak;
        this.allowPlace = allowPlace && InventoryHelper.scaffoldSlot(bot) >= 0;
        this.minY = level.getMinBuildHeight();
        this.maxY = level.getMaxBuildHeight();
        types.clear();
        breaks.clear();
        stateBreak.clear();
        lastChunk = null;
        lastChunkKey = Long.MIN_VALUE;
    }

    void release() {
        level = null;
        bot = null;
        lastChunk = null;
    }

    @Override
    public boolean canPlace() {
        return allowPlace;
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
        if (y < minY) return DANGER; // the void
        if (y >= maxY) return AIR;
        long key = BlockPos.asLong(x, y, z);
        byte t = types.get(key);
        if (t >= 0) return t;
        BlockState st = state(x, y, z);
        t = st == null ? UNLOADED : classify(st, x, y, z);
        types.put(key, t);
        return t;
    }

    private byte classify(BlockState st, int x, int y, int z) {
        if (st.isAir()) return AIR;
        Block b = st.getBlock();
        FluidState fluid = st.getFluidState();
        if (fluid.is(FluidTags.LAVA)) return DANGER;
        if (b instanceof BaseFireBlock || b == Blocks.CACTUS || b instanceof SweetBerryBushBlock || b == Blocks.POWDER_SNOW
            || b == Blocks.MAGMA_BLOCK || b == Blocks.WITHER_ROSE || b == Blocks.COBWEB
            || (b instanceof CampfireBlock && st.getValue(CampfireBlock.LIT))) {
            return DANGER;
        }
        if (st.is(BlockTags.CLIMBABLE)) return CLIMB;
        if ((b instanceof DoorBlock door && door.type().canOpenByHand()) || b instanceof FenceGateBlock) return DOOR;
        VoxelShape shape = st.getCollisionShape(level, mpos.set(x, y, z));
        if (shape.isEmpty()) {
            if (fluid.isEmpty()) return AIR;
            return fluid.is(FluidTags.WATER) ? WATER : DANGER; // unknown modded fluids: keep out
        }
        if (shape.max(Direction.Axis.Y) > 1.0) return TALL;
        return SOLID;
    }

    @Override
    public float breakTicks(int x, int y, int z) {
        if (!allowBreak) return INF;
        long key = BlockPos.asLong(x, y, z);
        float c = breaks.get(key);
        if (c >= 0) return c;
        c = computeBreak(x, y, z);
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
