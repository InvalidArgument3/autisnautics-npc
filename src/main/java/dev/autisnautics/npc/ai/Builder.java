package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.build.BuildPlan;
import dev.autisnautics.npc.build.TemplateStore;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Builds a template from what the bot carries, as a player would: walk to each cell in plan order, dig what is
 * in the way (where allowed), place against a solid neighbour, and take scaffold back at the end. See docs B4.
 * The one direct world change: after this bot itself placed a block this tick, if the block is right but the
 * state differs, the state is corrected with {@code level.setBlock} in the same tick.
 */
final class Builder {
    private static final int PLACE_EVERY = 4;
    private static final Direction[] FACES = {Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    private final BotPlayer bot;
    private final Navigator nav;
    private final Miner miner;
    private final Gatherer gatherer;
    private final BotBrain brain;

    @Nullable private CompletableFuture<TemplateStore.Loaded> loading;
    @Nullable private BuildPlan plan;
    private BuildPlan.Cell current;
    @Nullable private BlockPos watchPos;
    private int watchSince;
    private int cursor, wait, fails, stage;
    private boolean cleanup;
    private boolean schematic;
    private int initialRight;
    private Set<Item> carried=Set.of();
    private final Set<Integer> deferred = new LinkedHashSet<>();
    private final Set<BlockPos> placedByUs = new HashSet<>();
    private final Set<BlockPos> scaffold = new LinkedHashSet<>();
    private final Set<BlockPos> planPositions = new HashSet<>();

    Builder(BotPlayer bot, Navigator nav, Miner miner, Gatherer gatherer, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.miner = miner;
        this.gatherer = gatherer;
        this.brain = brain;
        nav.setScaffoldListener(p -> {
            if (plan != null) scaffold.add(p.immutable());
        });
    }

    void reset() {
        miner.reset(bot);
        nav.mayBreak = true;
        loading = null;
        plan = null;
        current = null;
        watchPos = null;
        initialRight = cursor = wait = fails = stage = 0;
        cleanup = schematic = false;
        deferred.clear();
        placedByUs.clear();
        scaffold.clear();
        planPositions.clear();
    }

    void tick(Order o) {
        if (plan == null) {
            if (!start(o)) return;
        }
        if (cleanup) {
            cleanupScaffold(o);
            return;
        }
        work(o);
    }

    /** Loads the template (off thread) and runs the before-starting checks. True once building may begin. */
    private boolean start(Order o) {
        schematic=o.schematic!=null;
        if(schematic && !bot.serverLevel().dimension().location().toString().equals(o.schematic.dimension())) {
            brain.finish(Component.literal("The schematic is in another dimension."));
            return false;
        }
        // A physical supply run may have left the build site outside loaded chunks.
        if (o.scoutAway || schematic && !bot.blockPosition().closerThan(o.pos,24)) {
            var result = nav.moveTo(Target.near(Vec3.atCenterOf(o.pos),6),o.pos.asLong());
            if (result == Navigator.State.FAILED) {
                brain.finish(Component.translatable("autisnautics_npc.msg.cant_reach",o.pos.toShortString()));
                return false;
            }
            if (result != Navigator.State.ARRIVED) { nav.tick(); return false; }
            nav.stop();
            o.scoutAway = false;
        }
        if(schematic) {
            plan=o.schematic.plan();
            return prepare(o);
        }
        if (loading == null) loading = TemplateStore.load(o.blocks);
        if (!loading.isDone()) return false;
        TemplateStore.Loaded loaded = loading.getNow(null);
        if (loaded == null || loaded.error() != null || loaded.template() == null) {
            brain.finish(Component.translatable("autisnautics_npc.msg.build_no_template", o.blocks));
            return false;
        }
        ServerLevel level = bot.serverLevel();
        if (Ships.at(level, o.pos) != null) {
            brain.finish(Component.translatable("autisnautics_npc.msg.build_ship"));
            return false;
        }
        Direction facing = Direction.from2DDataValue(Math.floorMod(o.count, 4));
        plan = BuildPlan.of(loaded.template(), loaded.byRule(), o.pos, facing);
        return prepare(o);
    }

    private boolean prepare(Order o) {
        var level=bot.serverLevel();
        planPositions.clear();
        if(schematic) planPositions.addAll(o.schematic.targets());
        else for (BuildPlan.Cell cell : plan) planPositions.add(cell.pos());

        for (var p : planPositions) {
            if (!level.hasChunkAt(p)) {
                brain.finish(Component.translatable("autisnautics_npc.msg.build_chunk",p.toShortString()));
                return false;
            }
        }
        for (BuildPlan.Cell cell : plan) {
            if(schematic) {
                if(level.getBlockState(cell.pos()).equals(cell.state())) initialRight++;
                continue;
            }
            if (!Protection.canPlace(bot, cell.pos())) {
                brain.finish(Component.translatable("autisnautics_npc.msg.build_claimed", cell.pos().toShortString()));
                return false;
            }
        }
        if (!schematic && hasBlockEntityInside()) {
            brain.finish(Component.translatable("autisnautics_npc.msg.build_block_entity"));
            return false;
        }
        if (!fetchMaterials(o)) return false;
        nav.mayBreak = false; // never dig through fresh work to reach the next cell
        return true;
    }

    private boolean hasBlockEntityInside() {
        if (plan.isEmpty()) return false;
        BlockPos min = plan.get(0).pos(), max = plan.get(0).pos();
        for (BuildPlan.Cell cell : plan) {
            min = new BlockPos(Math.min(min.getX(), cell.pos().getX()), Math.min(min.getY(), cell.pos().getY()), Math.min(min.getZ(), cell.pos().getZ()));
            max = new BlockPos(Math.max(max.getX(), cell.pos().getX()), Math.max(max.getY(), cell.pos().getY()), Math.max(max.getZ(), cell.pos().getZ()));
        }
        ServerLevel level = bot.serverLevel();
        for (BlockPos p : BlockPos.betweenClosed(min, max))
            if (level.getBlockState(p).hasBlockEntity()) return true;
        return false;
    }

    private int cost(BuildPlan.Cell cell) {
        if(!cell.doubleSlab()) return 1;
        return bot.level().getBlockState(cell.pos()).isAir()?2:1;
    }

    private boolean available(BuildPlan.Cell cell) {
        var p=cell.pos();
        var level=bot.serverLevel();
        return level.isLoaded(p) && level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
            && Ships.at(level,p)==null && (level.getBlockState(p).isAir()
                || cell.doubleSlab() && level.getBlockState(p).is(cell.state().getBlock())
                    && level.getBlockState(p).getValue(BlockStateProperties.SLAB_TYPE)!=SlabType.DOUBLE)
            && level.mayInteract(bot,p) && Protection.canPlace(bot,p);
    }

    /**
     * Settles any fetch trip that just came back, then either sends the next one (a craft order for the largest
     * shortage, at most 64, resuming this build order), or lets building start: nothing is short, or everything
     * short has been given up on and at least 80% is carried. Schematic batches use any available stock.
     */
    private boolean fetchMaterials(Order o) {
        var stock = CarriedSupplies.counts(bot);
        if (o.fetchingItem != null) {
            Item fetched = BuiltInRegistries.ITEM.getOptional(ResourceLocation.tryParse(o.fetchingItem)).orElse(null);
            if (fetched == null || stock.getOrDefault(fetched,0) <= o.fetchingHave) o.gaveUp.add(o.fetchingItem);
            o.fetchingItem = null;
        }
        Map<Item, Integer> needed;
        if(schematic) {
            needed=new java.util.LinkedHashMap<>();
            for(var cell:plan) if(available(cell))
                needed.merge(cell.state().getBlock().asItem(),cost(cell),Integer::sum);
            // Use carried stock before fetching more. This frees slots on long builds.
            if(needed.keySet().stream().anyMatch(i->stock.getOrDefault(i,0)>0)) return true;
        } else needed=plan.materials();
        int total = 0, have = 0;
        Item largest = null;
        int largestShort = 0;
        StringBuilder missing = new StringBuilder();
        for (Map.Entry<Item, Integer> e : needed.entrySet()) {
            int carried = stock.getOrDefault(e.getKey(),0);
            int shortBy = e.getValue() - carried;
            total += e.getValue();
            have += Math.min(carried, e.getValue());
            if (shortBy > 0) {
                if (missing.length() > 0) missing.append(", ");
                missing.append(shortBy).append("x ").append(e.getKey().getDescription().getString());
                String id = BuiltInRegistries.ITEM.getKey(e.getKey()).toString();
                if (shortBy > largestShort && !o.gaveUp.contains(id)) {
                    largest = e.getKey();
                    largestShort = shortBy;
                }
            }
        }
        if (largestShort == 0) {
            if (schematic || total == 0 || have >= total * 0.8 || missing.isEmpty()) return true;
            brain.finish(Component.translatable("autisnautics_npc.msg.build_missing", missing.toString()));
            return false;
        }
        // A build can use finished goods. The crafting planner intentionally excludes
        // its own requested output, so try a designated supplier before asking it.
        String id = BuiltInRegistries.ITEM.getKey(largest).toString();
        return request(o,largest,id,largestShort,stock);
    }

    private boolean request(Order o,Item largest,String id,int largestShort,Map<Item,Integer> stock) {
        Order supply = bot.record.supplies.supply(bot,o,largest.getDefaultInstance(),id,largestShort);
        if (supply != null) {
            brain.accept(supply);
            return false;
        }
        o.fetchingItem = id;
        o.fetchingHave = stock.getOrDefault(largest,0);
        brain.accept(Order.craft(o.fetchingItem, Math.min(largestShort, 64), o.pos,
            dev.autisnautics.npc.config.NpcConfig.CRAFT_SEARCH_RADIUS.get(), o));
        return false;
    }

    private void work(Order o) {
        ServerLevel level = bot.serverLevel();
        if(schematic) carried=CarriedSupplies.counts(bot).keySet();
        if (bot.tickCount % 20 == 0) {
            int right = 0;
            for (BuildPlan.Cell cell : plan) if (level.getBlockState(cell.pos()).equals(cell.state())) right++;
            o.progress = right;
        }
        for (int guard = 0; guard < plan.size() + 2; guard++) {
            int idx = nextIndex();
            if (idx < 0) {
                if (!advanceStage()) {
                    cleanup = true;
                    return;
                }
                continue;
            }
            BuildPlan.Cell cell = plan.get(idx);
            BlockState wanted = cell.state();
            BlockState here = level.getBlockState(cell.pos());
            if (here.equals(wanted)) {
                cursor = idx + 1;
                current = null;
                continue;
            }
            if(schematic && !available(cell)) {
                cursor=idx+1;
                current=null;
                continue;
            }
            if (!schematic && here.getBlock() == wanted.getBlock()) {
                if (placedByUs.contains(cell.pos()) && Protection.canPlace(bot,cell.pos())) level.setBlock(cell.pos(), wanted, 3); // our own block, wrong way round
                cursor = idx + 1;
                current = null;
                continue;
            }
            current = cell;
            if (!cell.pos().equals(watchPos)) {
                watchPos = cell.pos().immutable();
                watchSince = bot.tickCount;
            } else if (bot.tickCount - watchSince > 200) {
                deferCurrent(); // wedged on this cell (reach, digging, placing): later stages get another try
                continue;
            }
            if(schematic && cell.doubleSlab() && here.is(wanted.getBlock())) {
                if(!carried.contains(wanted.getBlock().asItem())) { cursor=idx+1; continue; }
                if(!reach(cell)) return;
                if(--wait>0) return;
                wait=bot.brain.practice.work().choose(PLACE_EVERY,3,6);
                int slot=CarriedSupplies.slot(bot,s->s.is(wanted.getBlock().asItem()),()->1);
                if(slot>=0) {
                    InventoryHelper.select(bot,slot);
                    Clicks.use(bot,cell.pos(),here.getValue(BlockStateProperties.SLAB_TYPE)==SlabType.BOTTOM?Direction.UP:Direction.DOWN);
                }
                cursor=idx+1;
                return;
            }
            if (!here.isAir() && !here.canBeReplaced()) {
                if (!diggable(here, cell)) {
                    cursor = idx + 1;
                    current = null;
                    continue;
                }
                if (!reach(cell)) return;
                if (miner.tick(bot, cell.pos())) {
                    // gone: placement next tick
                } else if (miner.failed()) {
                    cursor = idx + 1;
                    current = null;
                }
                return;
            }
            if (place(cell, idx)) return; // still working on this cell
        }
    }

    /** Next cell index at or after the cursor that is neither deferred nor already right, or -1. */
    private int nextIndex() {
        ServerLevel level = bot.serverLevel();
        for (int i = cursor; i < plan.size(); i++) {
            if (deferred.contains(i)) continue;
            if (level.getBlockState(plan.get(i).pos()).equals(plan.get(i).state())) continue;
            return i;
        }
        return -1;
    }

    /** Stage 0: normal. Stage 1: retry deferred cells, scaffold allowed. Stage 2: retry once allowing breaking. Then done. */
    private boolean advanceStage() {
        if (deferred.isEmpty()) return false;
        if (stage == 0) {
            stage = 1;
        } else if (stage == 1) {
            stage = 2;
            nav.mayBreak = !schematic;
        } else {
            return false;
        }
        deferred.clear();
        // The last deferred cell may also be the first retry. Give it a fresh timeout.
        watchPos = null;
        cursor = 0;
        return true;
    }

    private boolean diggable(BlockState here, BuildPlan.Cell cell) {
        return Protection.canBreak(bot, cell.pos()) && !here.is(NpcTags.NEVER_BREAK) && !here.hasBlockEntity();
    }

    /** Walks to within interact range of the cell. True when there. Steps out of the cell first if the bot stands in it. */
    private boolean reach(BuildPlan.Cell cell) {
        if (bot.getBoundingBox().intersects(new AABB(cell.pos()))) {
            BlockPos stand = standSpot(cell);
            if (stand == null) {
                deferCurrent();
                return false;
            }
            // Feet can already be in the neighbouring cell while the player's
            // shoulder still overlaps the placement. Center on the support.
            if (stand.equals(bot.blockPosition())) {
                nav.stop();
                var delta = Vec3.atBottomCenterOf(stand).subtract(bot.position());
                bot.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
                bot.zza = 0.65f;
                return false;
            }
            // A partial stair surface can never satisfy an exact feet-height path goal.
            // Step onto the adjacent roof until the bot clears the placement box.
            if (bot.serverLevel().getBlockState(stand.below()).getBlock() instanceof StairBlock
                    && stand.getY() - bot.getY() <= 1.1
                    && bot.serverLevel().noCollision(bot, bot.getBoundingBox().move(
                        Vec3.atBottomCenterOf(stand).subtract(bot.position())))) {
                nav.stop();
                Vec3 delta = Vec3.atBottomCenterOf(stand).subtract(bot.position());
                bot.setYRot((float)Math.toDegrees(Math.atan2(-delta.x, delta.z)));
                bot.zza = 0.65f;
                bot.setJumping(bot.onGround() && delta.y > 0.6);
                return false;
            }
            Navigator.State s = nav.moveTo(Target.feet(Vec3.atBottomCenterOf(stand), 0.6), cell.pos().asLong() ^ 0x5eedL);
            if (s == Navigator.State.FAILED) {
                deferCurrent();
                return false;
            }
            if (s != Navigator.State.ARRIVED) nav.tick();
            return false;
        }
        if (bot.canInteractWithBlock(cell.pos(), 0.5)) return true; // already there: a search would come back FAILED with no path
        Navigator.State s = nav.moveTo(Target.near(Vec3.atCenterOf(cell.pos()), 4.0), cell.pos().asLong());
        if (s == Navigator.State.FAILED) {
            if (bot.canInteractWithBlock(cell.pos(), 0.5)) return true;
            deferCurrent();
            return false;
        }
        if (s != Navigator.State.ARRIVED) {
            nav.tick();
            return false;
        }
        // The near goal can be satisfied from beyond arm's reach, where the server refuses placements; step closer.
        if (bot.canInteractWithBlock(cell.pos(), 0.5)) return true;
        BlockPos stand = standSpot(cell);
        if (stand == null) {
            deferCurrent();
            return false;
        }
        Navigator.State s2 = nav.moveTo(Target.feet(Vec3.atBottomCenterOf(stand), 0.6), cell.pos().asLong() ^ 0x57a1dL);
        if (s2 == Navigator.State.FAILED) {
            deferCurrent();
            return false;
        }
        if (s2 != Navigator.State.ARRIVED) nav.tick();
        return s2 == Navigator.State.ARRIVED && bot.canInteractWithBlock(cell.pos(), 0.5);
    }

    /** A neighbour cell the bot can stand in to work on this cell: solid floor below, free where the bot stands. */
    @Nullable
    private BlockPos standSpot(BuildPlan.Cell cell) {
        ServerLevel level = bot.serverLevel();
        BlockState here = level.getBlockState(cell.pos());
        BlockPos stairSpot = null;
        int lift = !here.isAir() && !here.canBeReplaced() ? 1 : 0; // digging: stand level with the block
        for (Direction d : new Direction[] {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            // beside the cell, or on top of the neighbouring cell (how a roof is reached)
            for (BlockPos stand : new BlockPos[] {cell.pos().relative(d).above(lift), cell.pos().relative(d).above(lift + 1)}) {
                BlockState at = level.getBlockState(stand);
                BlockState below = level.getBlockState(stand.below());
                if (!at.isAir() && !at.canBeReplaced()) continue;
                if (below.isFaceSturdy(level, stand.below(), Direction.UP)) return stand;
                // A stair roof has no full upper faces, but the bot can step onto it.
                if (stairSpot == null && below.getBlock() instanceof StairBlock) stairSpot = stand;
            }
        }
        return stairSpot;
    }

    private void deferCurrent() {
        if (current != null) {
            int idx = plan.indexOf(current);
            if (idx >= 0) deferred.add(idx);
            cursor = idx + 1;
        }
        current = null;
        fails = 0;
    }

    /** One placement attempt. True while still working on the cell (walking, waiting, retrying). */
    private boolean place(BuildPlan.Cell cell, int idx) {
        if(schematic && !carried.contains(cell.state().getBlock().asItem())) {
            cursor=idx+1;
            current=null;
            return false;
        }
        if (!reach(cell)) return true;
        if (current != cell) {
            current = cell;
            fails = 0;
        }
        ServerLevel level = bot.serverLevel();
        if (!Protection.canPlace(bot, cell.pos())) {
            cursor = idx + 1;
            return false;
        }
        if (--wait > 0) return true;
        wait=bot.brain.practice.work().choose(PLACE_EVERY,3,6);
        Item item = cell.state().getBlock().asItem();
        int slot = CarriedSupplies.slot(bot,s -> s.is(item),() -> remaining(item));
        if (slot < 0) {
            if(schematic) { cursor=idx+1; current=null; return false; }
            brain.finish(Component.translatable("autisnautics_npc.msg.build_missing", describe(item, remaining(item))));
            return true;
        }
        InventoryHelper.select(bot, slot);
        BlockPos support = null;
        Direction face = null;
        // If the first face rejected placement, try another available neighbour.
        int skip = fails;
        for (Direction d : FACES) {
            BlockPos n = cell.pos().relative(d);
            BlockState ns = level.getBlockState(n);
            // any block with collision can be clicked to place against it; sturdy-face is stricter (stairs fail it)
            if (!ns.isAir() && !ns.canBeReplaced() && !ns.getCollisionShape(level, n).isEmpty()) {
                if (support == null || skip == 0) {
                    support = n;
                    face = d.getOpposite();
                }
                if (skip-- == 0) break;
            }
        }
        if (support == null) {
            if (stage >= 1 && scaffoldBeneath(cell)) return true; // try again against the scaffold
            deferCurrent();
            return false;
        }
        boolean wasSneaking = bot.isShiftKeyDown();
        bot.setShiftKeyDown(true);
        boolean used = Clicks.use(bot, support, face);
        bot.setShiftKeyDown(wasSneaking);
        if (NpcDebug.ON) NpcDebug.log("{} build place {} against {} {} slot {} used={} botPos={} hand={}",
            bot.getGameProfile().getName(), cell.pos(), support, face, slot, used, bot.blockPosition(), bot.getMainHandItem());
        BlockState now = level.getBlockState(cell.pos());
        if (now.getBlock() == cell.state().getBlock()) {
            placedByUs.add(cell.pos());
            if(schematic) {
                // Only correct orientation. Never copy inventories, fluids, growth or stored resources.
                var oriented=now;
                for(var property:now.getProperties())
                    if(Set.of("axis","facing","rotation","horizontal_facing").contains(property.getName()))
                        oriented=copyOrientation(oriented,cell.state(),property);
                if(now.getBlock() instanceof StairBlock)
                    oriented=copyOrientation(oriented,cell.state(),BlockStateProperties.HALF);
                if(now.getBlock() instanceof net.minecraft.world.level.block.SlabBlock && !cell.doubleSlab())
                    oriented=copyOrientation(oriented,cell.state(),BlockStateProperties.SLAB_TYPE);
                if(!oriented.equals(now) && oriented.canSurvive(level,cell.pos())) level.setBlock(cell.pos(),oriented,3);
                if(cell.doubleSlab()) { current=null; return true; }
            } else if (!now.equals(cell.state())) level.setBlock(cell.pos(), cell.state(), 3); // same tick, same block: the one allowed direct change
            cursor = idx + 1;
            current = null;
            fails = 0;
            return false;
        }
        if (++fails > 4) {
            deferCurrent();
            return false;
        }
        return true;
    }

    /** Puts a scaffold block directly under the cell so the cell gains a support face. True if one went in. */
    private boolean scaffoldBeneath(BuildPlan.Cell cell) {
        ServerLevel level = bot.serverLevel();
        BlockPos below = cell.pos().below();
        if(schematic && planPositions.contains(below)) return false;
        if (!level.getBlockState(below).isAir() && !level.getBlockState(below).canBeReplaced()) return false;
        if (!Protection.canPlace(bot, below)) return false;
        int slot = CarriedSupplies.slot(bot,s -> s.is(NpcTags.SCAFFOLD),() -> 1);
        if (slot < 0) return false;
        InventoryHelper.select(bot, slot);
        for (Direction d : FACES) {
            if (d == Direction.UP) continue;
            BlockPos n = below.relative(d);
            if (!level.getBlockState(n).isFaceSturdy(level, n, d.getOpposite())) continue;
            boolean wasSneaking = bot.isShiftKeyDown();
            bot.setShiftKeyDown(true);
            Clicks.use(bot, n, d.getOpposite());
            bot.setShiftKeyDown(wasSneaking);
            if (!level.getBlockState(below).isAir()) {
                scaffold.add(below.immutable());
                return true;
            }
            return false;
        }
        return false;
    }

    private static <T extends Comparable<T>> BlockState copyOrientation(BlockState actual,BlockState wanted,
            net.minecraft.world.level.block.state.properties.Property<T> property) {
        return actual.setValue(property,wanted.getValue(property));
    }

    private int remaining(Item item) {
        int n = 0;
        for (BuildPlan.Cell cell : plan)
            if (cell.state().getBlock().asItem() == item && (schematic ? available(cell)
                    : !bot.serverLevel().getBlockState(cell.pos()).equals(cell.state()))) n+=schematic?cost(cell):1;
        return n;
    }

    private String describe(Item item, int n) {
        return n + "x " + item.getDescription().getString();
    }

    /** Takes back scaffold that is not part of the plan, top first. */
    private void cleanupScaffold(Order o) {
        List<BlockPos> left = new ArrayList<>(scaffold);
        left.removeIf(p -> planPositions.contains(p) || bot.serverLevel().getBlockState(p).isAir());
        left.sort((a, b) -> Integer.compare(b.getY(), a.getY()));
        for (BlockPos p : left) {
            Gatherer.Result r = gatherer.takeBack(p, bot.serverLevel().getBlockState(p).getBlock());
            if (r == Gatherer.Result.RUNNING) return;
            scaffold.remove(p);
        }
        int right = 0;
        for (BuildPlan.Cell cell : plan)
            if (bot.serverLevel().getBlockState(cell.pos()).equals(cell.state())) right++;
        nav.mayBreak = true;
        gatherer.reset();
        if(schematic) {
            o.progress=right;
            var stock=CarriedSupplies.counts(bot);
            for(var cell:plan) {
                if(!available(cell)) continue;
                var item=cell.state().getBlock().asItem();
                String id=BuiltInRegistries.ITEM.getKey(item).toString();
                if(stock.getOrDefault(item,0)>0) {
                    if(right>initialRight) { brain.accept(o); return; }
                    continue;
                }
                if(!o.gaveUp.contains(id)) {
                    request(o,item,id,remaining(item),stock); return;
                }
            }
            var parts=new java.util.LinkedHashMap<Item,Integer>();
            for(var part:o.schematic.parts()) {
                var p=part.pos();
                var level=bot.serverLevel();
                if(level.isLoaded(p) && level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
                        && level.isEmptyBlock(p) && Ships.at(level,p)==null && level.mayInteract(bot,p) && Protection.canPlace(bot,p))
                    parts.merge(part.item(),part.count(),Integer::sum);
            }
            for(var e:parts.entrySet()) {
                var item=e.getKey();
                int missing=e.getValue()-stock.getOrDefault(item,0);
                String id=BuiltInRegistries.ITEM.getKey(item).toString();
                if(missing>0 && !o.gaveUp.contains(id)) {
                    request(o,item,id,missing,stock);
                    return;
                }
            }
            brain.finish(Component.literal("Schematic: "+right+"/"+plan.size()+" blocks matched, "+o.schematic.skipped()
                +" unsupported targets. Unavailable: "+(o.gaveUp.isEmpty()?"none":String.join(", ",o.gaveUp))));
            return;
        }
        brain.finish(Component.translatable("autisnautics_npc.msg.build_done", right, plan.size(), plan.size() - right));
    }
}
