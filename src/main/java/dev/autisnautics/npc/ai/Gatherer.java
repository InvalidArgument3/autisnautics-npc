package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Mine every matching block near an anchor and pick up the drops. Finding blocks is cheap: whole chunk
 * sections without the block are skipped through their palette, nearer sections are scanned first, and the
 * scan is spread over several ticks.
 */
public final class Gatherer {
    private enum Phase { FIND, GOTO, MINE, COLLECT }

    private static final int SECTIONS_PER_TICK = 4;
    private static final int COLLECT_TICKS = 80;

    private final BotPlayer bot;
    private final Navigator nav;
    private final Miner miner;
    private final BotBrain brain;
    private Phase phase = Phase.FIND;
    @Nullable private String spec;
    @Nullable private Predicate<BlockState> predicate;
    @Nullable private BlockPos current;
    @Nullable private BlockPos lastMined;
    private int collectTicks;
    private final LongOpenHashSet blacklist = new LongOpenHashSet();
    private int blacklistAge;

    // incremental scan state
    @Nullable private List<long[]> scanSections;
    private int scanIndex;
    @Nullable private BlockPos scanBest;
    private double scanBestDist;

    Gatherer(BotPlayer bot, Navigator nav, Miner miner, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.miner = miner;
        this.brain = brain;
    }

    public void reset() {
        phase = Phase.FIND;
        current = null;
        scanSections = null;
        blacklist.clear();
    }

    /** Parses "minecraft:oak_log", "oak_log" or "#minecraft:logs". */
    @Nullable
    public static Predicate<BlockState> parse(String spec) {
        boolean tag = spec.startsWith("#");
        ResourceLocation id = ResourceLocation.tryParse(tag ? spec.substring(1) : spec);
        if (id == null) return null;
        if (tag) {
            TagKey<Block> key = TagKey.create(Registries.BLOCK, id);
            return s -> s.is(key);
        }
        Block b = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        if (b == null || b.defaultBlockState().isAir()) return null;
        return s -> s.is(b);
    }

    public void tick(Order o) {
        if (!o.blocks.equals(spec)) {
            spec = o.blocks;
            predicate = parse(spec);
            reset();
        }
        if (predicate == null) {
            brain.finish(Component.translatable("autisnautics_npc.msg.unknown_block", o.blocks));
            return;
        }
        if (phase == Phase.FIND && o.count > 0 && o.progress >= o.count) { // only after the last drop is collected
            brain.finish(Component.translatable("autisnautics_npc.msg.gather_done", o.progress, o.blocks));
            return;
        }
        if (InventoryHelper.isFull(bot)) {
            brain.finish(Component.translatable("autisnautics_npc.msg.inventory_full", o.progress, o.blocks));
            return;
        }
        if (++blacklistAge > 1200) {
            blacklistAge = 0;
            blacklist.clear();
        }
        ServerLevel level = bot.serverLevel();
        switch (phase) {
            case FIND -> {
                if (scanSections == null) startScan(o.pos, o.radius);
                if (!scanStep(level, o.pos, o.radius)) return;
                current = scanBest;
                scanSections = null;
                if (current == null) {
                    brain.finish(Component.translatable("autisnautics_npc.msg.gather_none", o.blocks, o.radius, o.progress));
                    return;
                }
                phase = Phase.GOTO;
            }
            case GOTO -> {
                if (!predicate.test(level.getBlockState(current))) {
                    phase = Phase.FIND;
                    return;
                }
                if (bot.canInteractWithBlock(current, -0.5) && bot.onGround()) {
                    nav.stop();
                    phase = Phase.MINE;
                    return;
                }
                Vec3 c = Vec3.atCenterOf(current);
                Navigator.State s = nav.moveTo(Target.near(c, 3.5), current.asLong());
                if (s == Navigator.State.FAILED || s == Navigator.State.ARRIVED && !bot.canInteractWithBlock(current, 0.5)) {
                    blacklist.add(current.asLong());
                    nav.stop();
                    phase = Phase.FIND;
                    return;
                }
                if (s == Navigator.State.ARRIVED) {
                    phase = Phase.MINE;
                    return;
                }
                nav.tick();
            }
            case MINE -> {
                if (!predicate.test(level.getBlockState(current))) {
                    phase = Phase.FIND;
                    return;
                }
                if (miner.tick(bot, current)) {
                    o.progress++;
                    lastMined = current;
                    collectTicks = 0;
                    phase = Phase.COLLECT;
                } else if (miner.failed()) {
                    miner.reset(bot);
                    blacklist.add(current.asLong());
                    phase = Phase.FIND;
                }
            }
            case COLLECT -> {
                if (++collectTicks > COLLECT_TICKS) {
                    nav.stop();
                    phase = Phase.FIND;
                    return;
                }
                if (collectTicks < 8) return; // let the drop settle
                ItemEntity item = nearestDrop(level, lastMined);
                if (item == null) {
                    nav.stop();
                    phase = Phase.FIND;
                    return;
                }
                nav.moveTo(Target.feet(Ships.nativePos(item), 0.9), item.getId());
                nav.tick();
                if (nav.state() == Navigator.State.ARRIVED || nav.state() == Navigator.State.FAILED) {
                    // walk straight onto it
                    Look.face(bot, item.getX(), item.getZ());
                    bot.zza = 0.5f;
                    nav.invalidate();
                }
            }
        }
    }

    @Nullable
    private ItemEntity nearestDrop(ServerLevel level, BlockPos around) {
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, AABB.ofSize(Ships.toWorld(level, Vec3.atCenterOf(around)), 13, 13, 13), e -> e.isAlive() && !e.getItem().isEmpty());
        ItemEntity best = null;
        double bd = Double.MAX_VALUE;
        for (ItemEntity e : items) {
            double d = e.distanceToSqr(bot);
            if (d < bd) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ scanning

    private void startScan(BlockPos anchor, int radius) {
        List<long[]> secs = new ArrayList<>();
        int minS = SectionPos.blockToSectionCoord(anchor.getX() - radius), maxS = SectionPos.blockToSectionCoord(anchor.getX() + radius);
        int minZ = SectionPos.blockToSectionCoord(anchor.getZ() - radius), maxZ = SectionPos.blockToSectionCoord(anchor.getZ() + radius);
        int lowY = Math.max(bot.level().getMinBuildHeight(), anchor.getY() - radius);
        int highY = Math.min(bot.level().getMaxBuildHeight() - 1, anchor.getY() + radius);
        int minY = SectionPos.blockToSectionCoord(lowY), maxY = SectionPos.blockToSectionCoord(highY);
        // distances are measured where the blocks are: in the ship's plot when gathering on a ship
        Vec3 from = Ships.toLocal(Ships.at(bot.level(), anchor), bot.position());
        double bx = from.x, by = from.y, bz = from.z;
        for (int sx = minS; sx <= maxS; sx++) {
            for (int sy = minY; sy <= maxY; sy++) {
                for (int sz = minZ; sz <= maxZ; sz++) {
                    double cx = (sx << 4) + 8 - bx, cy = (sy << 4) + 8 - by, cz = (sz << 4) + 8 - bz;
                    secs.add(new long[]{sx, sy, sz, (long) (cx * cx + cy * cy + cz * cz)});
                }
            }
        }
        secs.sort((a, b) -> Long.compare(a[3], b[3]));
        scanSections = secs;
        scanIndex = 0;
        scanBest = null;
        scanBestDist = Double.MAX_VALUE;
    }

    /** Scans a few sections. True when the scan is finished. */
    private boolean scanStep(ServerLevel level, BlockPos anchor, int radius) {
        List<long[]> secs = scanSections;
        int r2 = radius * radius;
        Vec3 from = Ships.toLocal(Ships.at(level, anchor), bot.getEyePosition());
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int n = 0; n < SECTIONS_PER_TICK && scanIndex < secs.size(); n++) {
            long[] s = secs.get(scanIndex++);
            // nearest-first: once a section's closest corner is farther than the best hit, we are done
            double sectionMin = Math.max(0, Math.sqrt(s[3]) - 13.9);
            if (scanBest != null && sectionMin * sectionMin > scanBestDist) {
                scanIndex = secs.size();
                break;
            }
            int sx = (int) s[0], sy = (int) s[1], sz = (int) s[2];
            LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
            if (chunk == null) continue;
            int idx = chunk.getSectionIndexFromSectionY(sy);
            if (idx < 0 || idx >= chunk.getSectionsCount()) continue;
            LevelChunkSection section = chunk.getSection(idx);
            if (section.hasOnlyAir() || !section.maybeHas(predicate)) continue;
            int ox = sx << 4, oy = sy << 4, oz = sz << 4;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState st = section.getBlockState(x, y, z);
                        if (!predicate.test(st)) continue;
                        int wx = ox + x, wy = oy + y, wz = oz + z;
                        int ax = wx - anchor.getX(), ay = wy - anchor.getY(), az = wz - anchor.getZ();
                        if (ax * ax + ay * ay + az * az > r2) continue;
                        double dx = wx + 0.5 - from.x, dy = wy + 0.5 - from.y, dz = wz + 0.5 - from.z;
                        double d = dx * dx + dy * dy * 2 + dz * dz; // prefer blocks at eye level over digging down
                        if (d >= scanBestDist) continue;
                        m.set(wx, wy, wz);
                        if (blacklist.contains(m.asLong()) || !exposed(level, m) || !Protection.canBreak(bot, m)) continue;
                        scanBestDist = d;
                        scanBest = m.immutable();
                    }
                }
            }
        }
        return scanIndex >= secs.size();
    }

    private static boolean exposed(ServerLevel level, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (!level.isLoaded(n)) continue; // never load a chunk just to look at it
            BlockState st = level.getBlockState(n);
            if (st.getCollisionShape(level, n).isEmpty()) return true;
        }
        return false;
    }
}
