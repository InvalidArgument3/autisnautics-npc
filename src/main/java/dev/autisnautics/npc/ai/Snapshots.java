package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.compat.DiggingClaws;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.path.PathWorld;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Kinds;
import dev.autisnautics.npc.think.Metrics;
import dev.autisnautics.npc.think.Section;
import dev.autisnautics.npc.think.Terrain;
import dev.autisnautics.npc.think.Tools;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.Tags;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Takes the snapshots that worker threads look at. All of it runs on the server thread; workers see only the finished
 * {@link Terrain}s, {@link Kinds} and {@link Tools}. Never loads a chunk.
 * <p>
 * A section is copied when a search first needs it and shared by all searches from then on. When a block in it changes
 * it is copied again at the end of the tick, so what a worker starts with is at most one tick old. Blocks whose shape
 * depends on more than their state are looked at in place, and everything is copied anew after half a minute in case
 * something changed blocks without telling the chunk.
 */
public final class Snapshots implements Dispatcher.Supplies {
    private static final int MAX_AGE = 600, FORGET_AFTER = 2400, MAX_TOOLS = 4096;
    /** Longest a bot will spend breaking one block that is in its way. */
    static final float MAX_BREAK_TICKS = 160f;

    private static final class View {
        final ServerLevel level;
        final Terrain terrain;
        final LongOpenHashSet changed = new LongOpenHashSet();

        View(ServerLevel level, Terrain terrain) {
            this.level = level;
            this.terrain = terrain;
        }
    }

    private record ToolSet(Tools tools, List<ItemStack> stacks, DiggingClaws claws) {}

    private final Metrics metrics;
    private final Kinds kinds = new Kinds();
    /** By block state id; 0 (air) for those not met yet. Workers read it for states they found in a published section. */
    private final char[] kindOf = new char[Block.BLOCK_STATE_REGISTRY.size()];
    private final List<BlockState> states = new ArrayList<>();
    private final BitSet shapedInPlace = new BitSet();
    private final Map<String, Integer> variants = new java.util.HashMap<>();
    private final Map<ServerLevel, View> views = new IdentityHashMap<>();
    private final ConcurrentHashMap<Integer, Terrain> terrains = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Tools> toolsById = new ConcurrentHashMap<>();
    private final Map<List<Object>, ToolSet> toolSets = new java.util.HashMap<>();
    private final Section air = new Section(1, Kinds.AIR);
    private long stamps = 10;
    private int tick;
    private long deadline;

    public Snapshots(Metrics metrics) {
        this.metrics = metrics;
        states.add(Blocks.AIR.defaultBlockState());
        states.add(Blocks.AIR.defaultBlockState());
    }

    public Kinds kinds() {
        return kinds;
    }

    /** Any thread. */
    @Nullable
    public Terrain terrain(int id) {
        return terrains.get(id);
    }

    /** Any thread. */
    @Nullable
    public Tools tools(int id) {
        return toolsById.get(id);
    }

    public int sections() {
        int n = 0;
        for (View v : views.values()) n += v.terrain.size();
        return n;
    }

    public int liveSections() {
        int n = 0;
        for (View v : views.values()) {
            for (Section s : v.terrain.all().values()) if (s != Section.UNLOADED && s.live) n++;
        }
        return n;
    }

    public int rememberedSections() {
        int n = 0;
        for (View v : views.values()) {
            for (Section s : v.terrain.all().values()) if (s != Section.UNLOADED && !s.live) n++;
        }
        return n;
    }

    private View view(ServerLevel level) {
        View v = views.get(level);
        if (v == null) {
            v = new View(level, new Terrain(views.size(), level.getMinBuildHeight(), level.getMaxBuildHeight()));
            v.terrain.now = tick;
            views.put(level, v);
            terrains.put(v.terrain.id, v.terrain);
        }
        return v;
    }

    public Terrain of(ServerLevel level) {
        return view(level).terrain;
    }

    // ------------------------------------------------------------------ keeping up with the world

    /** A block is another one now. Called for every change in every chunk, so it does next to nothing. */
    public void changed(ServerLevel level, BlockPos pos) {
        View v = views.get(level);
        if (v != null) v.changed.add(Section.key(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
    }

    /** A chunk has come or gone. Unloaded sections remain remembered for strategic routing until evicted or reloaded. */
    public void chunk(ServerLevel level, int cx, int cz, boolean loaded) {
        View v = views.get(level);
        if (v == null || v.terrain.size() == 0) return;
        for (int sy = level.getMinSection(); sy < level.getMaxSection(); sy++) {
            long key = Section.key(cx, sy, cz);
            Section s = v.terrain.get(key);
            if (s == null) continue;
            if (!loaded) {
                if (s == Section.UNLOADED) v.terrain.remove(key);
                else if (s.live) v.terrain.put(key, s.remembered());
            } else {
                if (s == Section.UNLOADED) v.terrain.remove(key);
                else if (!s.live) v.changed.add(key);
            }
        }
    }

    /** At the end of every tick, before answers are looked at: after this the snapshots show the world as it is. */
    public void update() {
        long t = System.nanoTime();
        tick++;
        deadline = t + NpcConfig.SNAPSHOT_MICROS_PER_TICK.get() * 1000L;
        for (View v : views.values()) {
            v.terrain.now = tick;
            if (v.changed.isEmpty()) continue;
            for (LongIterator it = v.changed.iterator(); it.hasNext(); ) {
                long key = it.nextLong();
                if (v.terrain.get(key) != null) take(v, key);
            }
            v.changed.clear();
        }
        if (tick % 200 == 0) forget();
        metrics.part(Metrics.Part.SNAPSHOTS, t);
    }

    private void forget() {
        int max = NpcConfig.SNAPSHOT_SECTIONS.get();
        // Evict stale remembered sections first so live terrain is never starved.
        for (int age = FORGET_AFTER * 4; sections() > max && age >= 20; age /= 3) {
            int before = tick - age;
            for (View v : views.values()) v.terrain.all().values().removeIf(s -> s != Section.UNLOADED && !s.live && s.used < before);
        }
        for (int age = FORGET_AFTER; ; age /= 3) {
            int before = tick - age;
            for (View v : views.values()) v.terrain.all().values().removeIf(s -> s != Section.UNLOADED && s.used < before);
            if (sections() <= max || age < 20) break;
        }
        for (View v : views.values()) if (tick % 2400 == 0) v.terrain.all().values().removeIf(s -> s == Section.UNLOADED);
    }

    /** Build the work list without requesting any chunk loads. Snapshot copying is still tick-budgeted. */
    public static long[] loadedSections(ServerLevel level, BlockPos center, int radius, boolean column) {
        var keys=new it.unimi.dsi.fastutil.longs.LongArrayList();
        int bottom=column ? level.getMinSection() : Math.max(level.getMinSection(),(center.getY()-radius)>>4);
        int top=Math.min(level.getMaxSection()-1,(center.getY()+radius)>>4);
        for(int x=(center.getX()-radius)>>4;x<=(center.getX()+radius)>>4;x++) {
            int dx=Math.max(0,Math.abs(16*x+8-center.getX())-8);
            for(int z=(center.getZ()-radius)>>4;z<=(center.getZ()+radius)>>4;z++) {
                int dz=Math.max(0,Math.abs(16*z+8-center.getZ())-8);
                if(dx*dx+dz*dz>radius*radius || level.getChunkSource().getChunkNow(x,z)==null) continue;
                for(int y=bottom;y<=top;y++) keys.add(Section.key(x,y,z));
            }
        }
        return keys.toLongArray();
    }

    @Override
    public int fetch(int terrain, long[] keys, int from) {
        View v = null;
        for (View w : views.values()) if (w.terrain.id == terrain) v = w;
        if (v == null) return keys.length;
        int i = from;
        long t = System.nanoTime();
        for (; i < keys.length; i++) {
            Section s = v.terrain.get(keys[i]);
            if (s != null) {
                // A FULL chunk can become visible after its load event. Recheck negative entries
                // without loading anything, or a boundary can remain impassable until eviction.
                if (s == Section.UNLOADED) {
                    if (v.level.getChunkSource().getChunkNow(Section.x(keys[i]), Section.z(keys[i])) == null) continue;
                } else if (!s.live) {
                    if (v.level.getChunkSource().getChunkNow(Section.x(keys[i]), Section.z(keys[i])) == null) {
                        s.used = tick;
                        continue;
                    }
                } else if (tick - s.taken < MAX_AGE) {
                    s.used = tick;
                    continue;
                }
            }
            if (i > from && System.nanoTime() > deadline) break; // one at least, or a slow server would never get there
            take(v, keys[i]);
        }
        metrics.part(Metrics.Part.SNAPSHOTS, t);
        return i;
    }

    private void take(View v, long key) {
        int sy = Section.y(key);
        LevelChunk chunk = v.level.getChunkSource().getChunkNow(Section.x(key), Section.z(key));
        Section s;
        if (chunk == null) {
            Section existing = v.terrain.get(key);
            if (existing != null && existing != Section.UNLOADED) {
                if (existing.live) v.terrain.put(key, existing.remembered());
                return;
            }
            v.terrain.put(key, Section.UNLOADED);
            return;
        }
        int i = chunk.getSectionIndexFromSectionY(sy);
        if (i < 0 || i >= chunk.getSectionsCount() || chunk.getSection(i).hasOnlyAir()) {
            Section prev = v.terrain.get(key);
            long stamp = prev != null && prev.live && prev.cells().palette().length == 1 && prev.cells().palette()[0] == Kinds.AIR ? prev.stamp : stamps++;
            s = new Section(stamp, air.cells(), true);
        } else {
            s = copy(v.level, chunk.getSection(i), key);
            metrics.snapshot();
        }
        s.taken = tick;
        s.used = tick;
        v.terrain.put(key, s);
    }

    private Section copy(ServerLevel level, LevelChunkSection section, long key) {
        boolean[] inPlace = new boolean[1];
        boolean whole = section.maybeHas(st -> { // goes through the palette; only a section without one says yes
            if (shapedInPlace.get(kind(st))) inPlace[0] = true;
            return false;
        });
        long stamp = stamps++;
        if (!whole && !inPlace[0]) {
            PalettedContainer<BlockState> states = section.getStates().copy();
            return new Section(stamp, () -> unpack(states));
        }
        char[] cells = new char[4096];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int ox = Section.x(key) << 4, oy = Section.y(key) << 4, oz = Section.z(key) << 4;
        for (int i = 0; i < 4096; i++) {
            int x = i & 15, y = i >> 8, z = i >> 4 & 15;
            BlockState st = section.getBlockState(x, y, z);
            int k = kind(st);
            cells[i] = (char) (shapedInPlace.get(k) ? variant(st, k, level, p.set(ox + x, oy + y, oz + z)) : k);
        }
        return new Section(stamp, Section.Cells.of(cells));
    }

    /** On a worker, from its own copy of the blocks. */
    private Section.Cells unpack(PalettedContainer<BlockState> states) {
        char[] cells = new char[4096];
        BlockState last = null;
        char k = 0;
        for (int i = 0; i < 4096; i++) {
            BlockState st = states.get(i & 15, i >> 8, i >> 4 & 15);
            if (st != last) {
                last = st;
                k = kindOf[Block.getId(st)];
            }
            cells[i] = k;
        }
        return Section.Cells.of(cells);
    }

    // ------------------------------------------------------------------ sorts of blocks

    public int kind(BlockState st) {
        int id = Block.getId(st);
        int k = kindOf[id];
        if (k != 0 || st.isAir() && !isDanger(st)) return k;
        boolean byPlace = st.getBlock().hasDynamicShape();
        k = add(st, EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (byPlace && kinds.type(k) != PathWorld.DANGER && kinds.type(k) != PathWorld.CLIMB) shapedInPlace.set(k);
        kindOf[id] = (char) k;
        return k;
    }

    /** A state of this kind. */
    public BlockState state(int kind) {
        return states.get(kind);
    }

    /** The kinds of all states met so far that a predicate picks, sorted. */
    public int[] kinds(java.util.function.Predicate<BlockState> which) {
        int[] out = new int[16];
        int n = 0;
        for (int k = 2; k < states.size(); k++) {
            if (!which.test(states.get(k))) continue;
            if (n == out.length) out = Arrays.copyOf(out, n * 2);
            out[n++] = k;
        }
        return Arrays.copyOf(out, n);
    }

    private int variant(BlockState st, int base, BlockGetter level, BlockPos pos) {
        byte type = classify(st, level, pos);
        if (type == kinds.type(base)) return base;
        return variants.computeIfAbsent(Block.getId(st) + " " + type, k -> add(st, level, pos.immutable()));
    }

    private int add(BlockState st, BlockGetter level, BlockPos pos) {
        byte type = classify(st, level, pos);
        Block b = st.getBlock();
        int f = 0;
        float hardness = hardness(st);
        if (st.hasBlockEntity() || st.is(NpcTags.NEVER_BREAK) || hardness < 0) f |= Kinds.NO_BREAK;
        if (!st.getFluidState().isEmpty()) f |= Kinds.FLUID;
        if (st.getFluidState().is(FluidTags.LAVA)) f |= Kinds.LAVA;
        if (b instanceof FallingBlock) f |= Kinds.FALLING;
        if ((b instanceof DoorBlock || b instanceof FenceGateBlock) && !st.getValue(BlockStateProperties.OPEN)) f |= Kinds.SHUT;
        if (shape(st, level, pos).isEmpty()) f |= Kinds.OPEN;
        if (st.is(BlockTags.LOGS)) f |= Kinds.LOG;
        if (st.is(Tags.Blocks.ORES)) f |= Kinds.ORE;
        if (b instanceof LeavesBlock) f |= Kinds.LEAVES;
        if (b instanceof LeavesBlock && st.hasProperty(LeavesBlock.PERSISTENT) && !st.getValue(LeavesBlock.PERSISTENT) || st.is(BlockTags.WART_BLOCKS)) f |= Kinds.GROWN;
        int k = kinds.add(type, f);
        states.add(st);
        for (ToolSet t : toolSets.values()) t.tools.add(breaking(t, st));
        return k;
    }

    private static VoxelShape shape(BlockState st, BlockGetter level, BlockPos pos) {
        try {
            return st.getCollisionShape(level, pos);
        } catch (RuntimeException e) { // a mod's block that cannot do without its block entity
            return net.minecraft.world.phys.shapes.Shapes.block();
        }
    }

    private static float hardness(BlockState st) {
        try {
            return st.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** What a cell with this block is to a body. The same for the search on the server thread, {@link McPathWorld}. */
    static byte classify(BlockState st, BlockGetter level, BlockPos pos) {
        if (isDanger(st)) return PathWorld.DANGER;
        if (st.isAir()) return PathWorld.AIR;
        if (st.is(BlockTags.CLIMBABLE)) return PathWorld.CLIMB;
        Block b = st.getBlock();
        if (b instanceof DoorBlock || b instanceof FenceGateBlock) {
            boolean byHand = !(b instanceof DoorBlock door) || door.type().canOpenByHand();
            return byHand || st.getValue(BlockStateProperties.OPEN) ? PathWorld.DOOR : PathWorld.SOLID;
        }
        VoxelShape shape = shape(st, level, pos);
        if (shape.isEmpty()) {
            if (st.getFluidState().isEmpty()) return PathWorld.AIR;
            return st.getFluidState().is(FluidTags.WATER) ? PathWorld.WATER : PathWorld.DANGER; // unknown modded fluids: keep out
        }
        double top = shape.max(Direction.Axis.Y);
        if (top > 1.0) return PathWorld.TALL;
        if (top <= Navigator.LOW_TOP) return PathWorld.LOW;
        return top <= 0.6 ? PathWorld.SLAB : PathWorld.SOLID;
    }

    public static boolean isDanger(BlockState st) {
        Block b = st.getBlock();
        // Apply the same unknown-fluid rule to movement, combat, flight and recall.
        var fluid = st.getFluidState();
        return st.is(dev.autisnautics.npc.NpcTags.MACHINES)
            || st.is(dev.autisnautics.npc.NpcTags.CONTACT_HAZARDS)
            || st.is(dev.autisnautics.npc.NpcTags.HOT_WHEN_LIT) && st.getOptionalValue(BlockStateProperties.LIT).orElse(true)
            || !fluid.isEmpty() && (!fluid.is(FluidTags.WATER) || fluid.is(FluidTags.LAVA))
            || b instanceof BaseFireBlock || b == Blocks.CACTUS
            || b instanceof SweetBerryBushBlock || b == Blocks.POWDER_SNOW || b == Blocks.MAGMA_BLOCK || b == Blocks.WITHER_ROSE
            || b == Blocks.COBWEB || b instanceof CampfireBlock && st.getValue(CampfireBlock.LIT);
    }

    // ------------------------------------------------------------------ tools

    /** The bot's tools as they are now. What enchantments and effects add is left out. */
    public Tools toolsOf(BotPlayer bot) {
        return toolsOf(bot, List.of());
    }

    Tools toolsOf(BotPlayer bot, List<ItemStack> extra) {
        List<Object> key = new ArrayList<>();
        List<ItemStack> stacks = new ArrayList<>();
        for (int i = 0; i < 36 + extra.size(); i++) {
            ItemStack s = i < 36 ? bot.getInventory().getItem(i) : extra.get(i-36);
            if (s.isEmpty() || s.isStackable() || s.getItem() instanceof net.minecraft.world.item.ArmorItem) continue;
            List<Object> one = Arrays.asList(BuiltInRegistries.ITEM.getId(s.getItem()), s.get(DataComponents.TOOL), InventoryHelper.nearlyBroken(s));
            if (key.contains(one)) continue;
            key.add(one);
            stacks.add(s);
        }
        key.sort(java.util.Comparator.comparingInt(Object::hashCode));
        var claws = DiggingClaws.snapshot(bot);
        key.add(claws);
        ToolSet t = toolSets.get(key);
        if (t == null) {
            if (toolSets.size() >= MAX_TOOLS) return toolSets.values().iterator().next().tools;
            t = new ToolSet(new Tools(toolSets.size()), stacks.stream().map(ItemStack::copy).toList(), claws);
            for (BlockState st : states) t.tools.add(breaking(t, st));
            toolSets.put(key, t);
            toolsById.put(t.tools.id, t.tools);
        }
        return t.tools;
    }

    /** As {@link Tools#add} wants it. */
    private static float breaking(ToolSet tools, BlockState st) {
        boolean needsTool = st.requiresCorrectToolForDrops(), harvest = !needsTool || tools.claws.harvests(st);
        float speed = 1, best = needsTool ? 0 : 1;
        for (ItemStack s : tools.stacks) {
            if (InventoryHelper.nearlyBroken(s) || needsTool && !s.isCorrectToolForDrops(st)) continue;
            harvest = true;
            float v = s.getDestroySpeed(st), score = v;
            if (score > best) {
                best = score;
                speed = Math.max(1, v);
            }
        }
        float hardness = hardness(st), ticks;
        if (hardness < 0) ticks = PathWorld.INF;
        else if (hardness == 0) ticks = 1;
        else ticks = (float) Math.ceil(hardness * (harvest ? 30f : 100f) / speed);
        if (ticks > MAX_BREAK_TICKS) ticks = PathWorld.INF;
        return harvest ? ticks : -ticks;
    }
}
