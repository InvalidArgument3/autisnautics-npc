package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.think.Metrics;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Finds the nearest block a bot could mine. Cheap: whole chunk sections without the block are skipped through their
 * palette, nearer sections are looked at first, and the work is spread over several ticks. Never loads a chunk.
 */
final class BlockFinder {
    /** Looking through a section costs this many times more than skipping it. */
    private static final int BUDGET = 64, SCAN_COST = 16;
    private static final double REACH_UP = 3;

    /**
     * @param column  look at all heights, not only within the radius
     * @param buried  also take blocks that have to be dug free, if none lies open much nearer
     * @param natural take logs only from trees, not from houses
     * @param toUse   to be used where it stands, not mined
     */
    record Mode(boolean column, boolean buried, boolean natural, boolean toUse) {
        static final Mode ORDER = new Mode(false, false, false, false);
        static final Mode MATERIAL = new Mode(true, true, true, false);
        static final Mode SURFACE = new Mode(true, false, true, false);
        static final Mode STATION = new Mode(false, false, false, true);
    }

    private final BotPlayer bot;
    final LongOpenHashSet blacklist = new LongOpenHashSet();
    @Nullable private List<long[]> sections;
    private int index;
    private BlockPos anchor = BlockPos.ZERO;
    private int radius;
    private Mode mode = Mode.ORDER;
    @Nullable private Predicate<BlockState> predicate;
    private final Reference2BooleanOpenHashMap<BlockState> harvestable = new Reference2BooleanOpenHashMap<>();
    @Nullable private BlockPos best;
    private double bestScore;
    @Nullable private BlockState tooHard;

    BlockFinder(BotPlayer bot) {
        this.bot = bot;
    }

    void reset() {
        sections = null;
        blacklist.clear();
    }

    boolean running() {
        return sections != null;
    }

    /** What was found; null if nothing. */
    @Nullable
    BlockPos result() {
        return best;
    }

    /** A block that was passed over because the bot has no tool that gets anything out of it. */
    @Nullable
    BlockState tooHard() {
        return tooHard;
    }

    void start(Predicate<BlockState> predicate, BlockPos anchor, int radius, Mode mode) {
        this.predicate = predicate;
        this.anchor = anchor;
        this.radius = radius;
        this.mode = mode;
        harvestable.clear();
        tooHard = null;
        best = null;
        bestScore = Double.MAX_VALUE;
        index = 0;
        List<long[]> secs = new ArrayList<>();
        int minS = SectionPos.blockToSectionCoord(anchor.getX() - radius), maxS = SectionPos.blockToSectionCoord(anchor.getX() + radius);
        int minZ = SectionPos.blockToSectionCoord(anchor.getZ() - radius), maxZ = SectionPos.blockToSectionCoord(anchor.getZ() + radius);
        int minB = bot.level().getMinBuildHeight(), maxB = bot.level().getMaxBuildHeight() - 1;
        int minY = SectionPos.blockToSectionCoord(mode.column ? minB : Math.max(minB, anchor.getY() - radius));
        int maxY = SectionPos.blockToSectionCoord(Math.min(maxB, anchor.getY() + radius));
        // distances are measured where the blocks are: in the ship's plot when gathering on a ship
        Vec3 from = Ships.toLocal(Ships.at(bot.level(), anchor), bot.position());
        for (int sx = minS; sx <= maxS; sx++) {
            for (int sy = minY; sy <= maxY; sy++) {
                for (int sz = minZ; sz <= maxZ; sz++) {
                    double cx = (sx << 4) + 8 - from.x, cy = (sy << 4) + 8 - from.y, cz = (sz << 4) + 8 - from.z;
                    secs.add(new long[]{sx, sy, sz, (long) (cx * cx + cy * cy + cz * cz)});
                }
            }
        }
        secs.sort((a, b) -> Long.compare(a[3], b[3]));
        sections = secs;
    }

    /** Looks at a few sections. True when finished. */
    boolean step() {
        long t = System.nanoTime();
        boolean done = look();
        BotManager.get().metrics.part(Metrics.Part.BLOCK_SCAN, t);
        return done;
    }

    private boolean look() {
        List<long[]> secs = sections;
        if (secs == null || predicate == null) return true;
        ServerLevel level = bot.serverLevel();
        int r2 = radius * radius;
        Vec3 from = Ships.toLocal(Ships.at(level, anchor), bot.getEyePosition());
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int work = BUDGET; work > 0 && index < secs.size(); work--) {
            long[] s = secs.get(index++);
            // nearest first: once a section's closest corner is farther than the best hit, we are done
            double nearest = Math.max(0, Math.sqrt(s[3]) - 13.9);
            if (best != null && nearest * nearest > bestScore) {
                index = secs.size();
                break;
            }
            int sx = (int) s[0], sy = (int) s[1], sz = (int) s[2];
            LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
            if (chunk == null) continue;
            int idx = chunk.getSectionIndexFromSectionY(sy);
            if (idx < 0 || idx >= chunk.getSectionsCount()) continue;
            LevelChunkSection section = chunk.getSection(idx);
            if (section.hasOnlyAir() || !section.maybeHas(predicate)) continue;
            work -= SCAN_COST - 1;
            int ox = sx << 4, oy = sy << 4, oz = sz << 4;
            for (int i = 0; i < 4096; i++) {
                int x = i & 15, z = i >> 4 & 15, y = i >> 8;
                BlockState st = section.getBlockState(x, y, z);
                if (!predicate.test(st)) continue;
                int wx = ox + x, wy = oy + y, wz = oz + z;
                int ax = wx - anchor.getX(), ay = mode.column ? 0 : wy - anchor.getY(), az = wz - anchor.getZ();
                if (ax * ax + ay * ay + az * az > r2) continue;
                double dx = wx + 0.5 - from.x, dy = wy + 0.5 - from.y, dz = wz + 0.5 - from.z;
                double d = dx * dx + dy * dy * 2 + dz * dz; // prefer blocks at eye level over digging down
                if (d >= bestScore) continue;
                if (!mode.toUse && !harvestable.computeIfAbsent(st, k -> InventoryHelper.canHarvest(bot, (BlockState) k))) {
                    tooHard = st;
                    continue;
                }
                m.set(wx, wy, wz);
                if (blacklist.contains(m.asLong())) continue;
                int open = open(level, m);
                if (open == 0 && !mode.buried && !mode.toUse) continue;
                if (open < 2 && !mode.toUse) {
                    double b = Math.sqrt(d) * 2 + 6; // digging is slower than walking, and so is anything under water
                    d = b * b;
                    if (d >= bestScore) continue;
                } else if (!mode.toUse && wy > from.y + REACH_UP && high(level, m)) {
                    double b = Math.sqrt(d) * 2 + 24; // a branch in the air: any block within reach of the ground is better
                    d = b * b;
                    if (d >= bestScore) continue;
                }
                if (!(mode.toUse ? Protection.canUse(bot, m) : Protection.canBreak(bot, m)) || mode.natural && st.is(BlockTags.LOGS) && !onTree(level, m)) continue;
                bestScore = d;
                best = m.immutable();
            }
        }
        if (index < secs.size()) return false;
        sections = null;
        return true;
    }

    /** Out of reach from the ground below it, so that the bot would have to build its way up. */
    static boolean high(ServerLevel level, BlockPos pos) {
        BlockPos.MutableBlockPos p = pos.mutable();
        for (int i = 0; i < 6; i++) {
            p.move(0, -1, 0);
            BlockState st = level.getBlockState(p);
            if (!st.is(BlockTags.LOGS) && !(st.getBlock() instanceof LeavesBlock) && !st.getCollisionShape(level, p).isEmpty()) return false;
        }
        return true;
    }

    /** The bot could not get to this block: nor will it get to those around it that are no lower. */
    void giveUpAround(BlockPos pos) {
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-2, 0, -2), pos.offset(2, 3, 2))) blacklist.add(p.asLong());
    }

    /** 2: has a free side, 1: only towards water, 0: shut in. */
    private static int open(ServerLevel level, BlockPos pos) {
        int best = 0;
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (!level.isLoaded(n)) continue; // never load a chunk just to look at it
            BlockState st = level.getBlockState(n);
            if (!st.getCollisionShape(level, n).isEmpty() || st.getFluidState().is(FluidTags.LAVA)) continue;
            if (st.getFluidState().isEmpty()) return 2;
            best = 1;
        }
        return best;
    }

    /** A log is part of a tree when going up it there are leaves that grew there. */
    private static boolean onTree(ServerLevel level, BlockPos log) {
        BlockPos.MutableBlockPos p = log.mutable(), n = new BlockPos.MutableBlockPos();
        for (int up = 0; up < 24; up++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    n.set(p.getX() + dx, p.getY() + (dx == 0 && dz == 0 ? 1 : 0), p.getZ() + dz);
                    if (!level.isLoaded(n)) continue;
                    BlockState s = level.getBlockState(n);
                    if (s.getBlock() instanceof LeavesBlock && s.hasProperty(LeavesBlock.PERSISTENT) && !s.getValue(LeavesBlock.PERSISTENT)
                        || s.is(BlockTags.WART_BLOCKS)) return true;
                }
            }
            if (!level.getBlockState(p.move(0, 1, 0)).is(BlockTags.LOGS)) return false;
        }
        return false;
    }
}
