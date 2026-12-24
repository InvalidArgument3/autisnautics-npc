package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.compat.HarnessDrill;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.TreeChop;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.craft.CraftPlanning;
import dev.autisnautics.npc.craft.RecipeBook;
import dev.autisnautics.npc.sort.SortFilter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Mine every matching block near an anchor and pick up the drops. Used for the gather order, and by
 * {@link Crafter} to fetch material and to take its own crafting table and furnace back.
 */
public final class Gatherer {
    private enum Phase { FIND, GOTO, MINE, COLLECT }

    enum Result { RUNNING, DONE, NONE, FULL, NO_TOOL }

    private static final int COLLECT_TICKS = 80, COLLECT_ORE_TICKS = 240, TIMBER_TICKS = 2400;
    private static final int MAX_IN_THE_WAY = 8;

    private final BotPlayer bot;
    private final Navigator nav;
    private final Miner miner;
    private final BotBrain brain;
    private final BlockFinder finder;
    private final Mine mine;
    private Phase phase = Phase.FIND;
    @Nullable private String spec;
    @Nullable private Predicate<BlockState> predicate;
    @Nullable private BlockPos current;
    @Nullable private BlockPos lastMined;
    private int patience, collectTicks, inTheWay;
    private boolean generator;
    private int mined;
    // Where a felled tree's logs were, and the drops there that could not be reached.
    private Set<BlockPos> timber = Set.of();
    private final Set<Integer> outOfReach = new java.util.HashSet<>();
    private int chasing, chaseTicks;
    private int detourTicks;
    private int blacklistAge;
    private boolean mineExhausted;

    boolean mineExhausted() { return mineExhausted; }

    Gatherer(BotPlayer bot, Navigator nav, Miner miner, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.miner = miner;
        this.brain = brain;
        this.finder = new BlockFinder(bot);
        finder.allowDrill = true;
        this.mine = new Mine(bot, nav, finder);
    }

    private final HarnessDrill drill = new HarnessDrill();
    private BlockState drilling;
    private int drillStart, batchLimit = 1, batchMined;

    private BlockPos cliffBase;
    private boolean triedCliff;

    void abortCliff() {
        stopDrill();
        findAgain();
        if (current!=null) finder.blacklist.add(current.asLong());
    }

    private boolean inReach(BlockPos at, double margin) {
        if (bot.canInteractWithBlock(at,margin)) return true;
        if (!bot.level().isLoaded(at) || Ships.at(bot.level(),at)!=null) return false;
        int reach = HarnessDrill.range(bot);
        return reach>0 && bot.getEyePosition().closerThan(Vec3.atCenterOf(at),reach)
                && HarnessDrill.supports(bot,bot.level().getBlockState(at)) && inTheWay(bot.serverLevel(),at)==null;
    }

    // Expand by whole faces. A cuboid containing even one ineligible cell is never submitted.
    private boolean startDrill(BlockPos target, BlockState state) {
        if (!miner.tree(bot, target).isEmpty()) return false; // chopped by hand, or TreeChop miscounts
        if (batchLimit <= 1 || state.hasBlockEntity() || Ships.at(bot.level(),target)!=null
                || !HarnessDrill.supports(bot,state) || generatorOutput(bot.serverLevel(),target,state))
            return drill.start(bot,target,state);
        int side = HarnessDrill.span(bot), reach = HarnessDrill.range(bot);
        BlockPos lo = target, hi = target;
        int count = 1;
        var level = bot.serverLevel();
        if (!mayClear(level,target) || target.equals(bot.blockPosition().below()))
            return drill.start(bot,target,state);
        var directions = java.util.EnumSet.allOf(Direction.class);
        while (!directions.isEmpty() && count < batchLimit) {
            for (var it = directions.iterator(); it.hasNext();) {
                Direction d = it.next();
                boolean positive = d.getAxisDirection()==Direction.AxisDirection.POSITIVE;
                BlockPos a = positive ? lo : lo.relative(d), b = positive ? hi.relative(d) : hi;
                int dx=b.getX()-a.getX()+1, dy=b.getY()-a.getY()+1, dz=b.getZ()-a.getZ()+1;
                int volume=dx*dy*dz;
                if (dx>side || dy>side || dz>side || volume>batchLimit) { it.remove(); continue; }
                boolean ok = true;
                for (BlockPos p : BlockPos.betweenClosed(a,b)) {
                    if (p.getX()>=lo.getX() && p.getX()<=hi.getX() && p.getY()>=lo.getY()
                            && p.getY()<=hi.getY() && p.getZ()>=lo.getZ() && p.getZ()<=hi.getZ()) continue;
                    if (brain.cliff.working(this) && p.getY()<target.getY()) { ok=false; break; }
                    if (!level.isLoaded(p) || !bot.getEyePosition().closerThan(Vec3.atCenterOf(p),reach)
                            || p.equals(bot.blockPosition().below()) || level.getBlockState(p)!=state
                            || !finder.eligibleNeighbor(p,state) || !mayClear(level,p)) { ok=false; break; }
                }
                if (!ok) { it.remove(); continue; }
                lo=a;
                hi=b;
                count=volume;
            }
        }
        return count>1 ? drill.start(bot,lo,hi) : drill.start(bot,target,state);
    }

    private void stopDrill() {
        brain.cliff.recall(this);
        drill.stop(bot);
        drilling = null;
    }

    public void reset() {
        stopDrill();
        mineExhausted = false;
        deferredScaffolds = 0;
        climbNeed = 0;
        cliffBase = null;
        triedCliff = false;
        if (climb != null) climb.reset();
        findAgain();
        current = null;
        spec = null;
        mined = 0;
        clearing = null;
        finder.reset();
        mine.reset();
    }

    /** The workers have been replaced. */
    void rethink() {
        finder.reset();
        mine.reset();
        if (climb != null) climb.rethink();
    }

    /** Fetches blocks to pillar up with, for what is too high to reach. */
    @Nullable private Gatherer climb;
    private int climbNeed, deferredScaffolds;
    private static final int MAX_DIVES = 2;
    private int divesBefore;
    private boolean forClimbing; // this one is the fetcher: takes only what it can reach

    @Nullable BlockState neededToolFor() { return finder.tooHard(); }

    /** Has mined something it has not finished picking up. */
    boolean collecting() {
        return phase == Phase.COLLECT || mined > 0;
    }

    /** Only material searches and player gather orders expand ores. Placement and reclamation stay exact. */
    public static String oreFamily(String spec) {
        if(spec.startsWith("#") || spec.contains("[")) return spec;
        var id=ResourceLocation.tryParse(spec);
        if(id==null) return spec;
        var block=BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        if(block==null) {
            // Resource names such as diamond and raw_iron can also identify a common ore tag.
            if(!BuiltInRegistries.ITEM.containsKey(id)) return spec;
            String path=id.getPath().replaceFirst("^raw_","").replaceFirst("_ingot$","");
            var key=TagKey.create(Registries.BLOCK,ResourceLocation.fromNamespaceAndPath("c","ores/"+path));
            return BuiltInRegistries.BLOCK.getTag(key).filter(set->set.size()>0).isPresent()?"#"+key.location():spec;
        }
        return block.defaultBlockState().getTags().map(TagKey::location)
            .filter(t->t.getNamespace().equals("c") && t.getPath().startsWith("ores/"))
            .sorted().map(t->"#"+t).findFirst().orElse(spec);
    }

    static String materialSources(String specs,net.minecraft.world.item.Item wanted) {
        return java.util.Arrays.stream(specs.split(";")).map(spec->{
            var id=ResourceLocation.tryParse(spec);
            if(id==null || BuiltInRegistries.BLOCK.getOptional(id).map(b->b.asItem()==wanted).orElse(true)) return spec;
            return oreFamily(spec);
        }).distinct().collect(java.util.stream.Collectors.joining(";"));
    }

    private Component miningName(BlockState sample) {
        if(spec!=null && spec.startsWith("#c:ores/") && !spec.contains(";") && !spec.contains("*"))
            return Component.literal(spec.substring("#c:ores/".length()).replace('_',' ')+" ore");
        return sample.getBlock().getName();
    }

    /** The most kinds of block one pattern may name: enough for a large mod, not for the whole game. */
    public static final int MAX_PATTERN_BLOCKS = 1024;

    /**
     * The blocks a pattern such as "*_log", "create:*" or "#c:ores/*" names, written as in a sorting rule.
     * A pattern without a namespace is matched against the path alone. Null if it is not such a pattern.
     */
    @Nullable
    public static Set<Block> matching(String spec) {
        var rule = SortFilter.parsePattern(spec);
        if (rule == null || rule.negated() || !rule.wildcard() || !rule.pattern().matches(".*[a-z0-9].*")) return null;
        String pattern = rule.pattern();
        Predicate<ResourceLocation> named = id -> SortFilter.patternNames(pattern, id.toString());
        var matches = new java.util.HashSet<Block>();
        if (rule.explicitTag()) {
            BuiltInRegistries.BLOCK.getTags().filter(tag -> named.test(tag.getFirst().location()))
                .forEach(tag -> tag.getSecond().forEach(block -> matches.add(block.value())));
        } else {
            for (var block : BuiltInRegistries.BLOCK) if (named.test(BuiltInRegistries.BLOCK.getKey(block))) matches.add(block);
        }
        matches.removeIf(block -> block.defaultBlockState().isAir());
        return matches;
    }

    /** Parses "minecraft:oak_log", "oak_log", "#minecraft:logs", "minecraft:wheat[age=7]", or several with ';' between. */
    @Nullable
    public static Predicate<BlockState> parse(String spec) {
        if (spec.indexOf(';') >= 0) {
            Predicate<BlockState> any = null;
            for (String s : spec.split(";")) {
                Predicate<BlockState> one = parse(s);
                if (one != null) any = any == null ? one : any.or(one);
            }
            return any;
        }
        if (spec.contains("*")) {
            var matches = matching(spec);
            if (matches == null || matches.isEmpty() || matches.size() > MAX_PATTERN_BLOCKS) return null;
            // A broad pattern must not reach machines, storage or what people build with.
            return s -> matches.contains(s.getBlock()) && !s.is(dev.autisnautics.npc.NpcTags.NEVER_BREAK) && !s.hasBlockEntity();
        }
        boolean tag = spec.startsWith("#");
        ResourceLocation id = ResourceLocation.tryParse(tag ? spec.substring(1) : RecipeBook.blockId(spec));
        if (id == null) return null;
        if (tag) {
            TagKey<Block> key = TagKey.create(Registries.BLOCK, id);
            return s -> s.is(key);
        }
        Block b = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        if (b == null || b.defaultBlockState().isAir()) return null;
        return spec.indexOf('[') < 0 ? s -> s.is(b) : s -> s.is(b) && CraftPlanning.matches(s, spec);
    }

    String debugAction(Order o) {
        return phase + " " + o.blocks + " " + o.progress + "/" + o.count + " tools requested " + o.toolAttempts;
    }

    /** The gather order. */
    public void tick(Order o) {
        batchLimit = o.count>0 ? Math.min(256,o.count-o.progress) : 256;
        int before = mined;
        Result r = work(o.blocks, o.pos, o.radius, BlockFinder.Mode.ORDER, () -> o.count > 0 && o.progress >= o.count);
        o.progress += mined - before;
        // Only reopen fuel supply after collecting a completed batch on safe ground.
        if (phase==Phase.FIND && o.progress>o.harnessCheckedAt && (o.count<=0 || o.progress<o.count)
                && bot.onGround() && !bot.isPassenger() && !brain.cliff.working(this) && drilling==null) {
            o.harnessCheckedAt=o.progress;
            o.checkedHarnessSupply=false;
        }
        switch (r) {
            case DONE -> brain.finish(Component.translatable("autisnautics_npc.msg.gather_done", o.progress, o.blocks));
            case FULL -> {
                Order delivery = bot.record.routes.poll(bot, o);
                if (delivery != null) brain.accept(delivery);
                else brain.finish(Component.translatable("autisnautics_npc.msg.inventory_full", o.progress, o.blocks), true);
            }
            case NONE -> brain.finish(Component.translatable(predicate == null ? "autisnautics_npc.msg.unknown_block"
                    : finder.hidden() != null ? "autisnautics_npc.msg.gather_unseen" : "autisnautics_npc.msg.gather_none",
                o.blocks, o.radius, o.progress), true);
            case NO_TOOL -> {
                miner.note(bot, "no suitable harvest tool");
                BlockState hard = finder.tooHard();
                // A dry drill cannot advertise its tools to the search. Before crafting
                // a pickaxe, let a flying worker visit a fuel store at the dig site.
                if(hard!=null && bot.onGround() && !bot.isPassenger() && o.pos!=null
                        && !o.pos.closerThan(bot.blockPosition(),6) && HarnessDrill.supportsAfterRefuel(bot,hard)
                        && dev.autisnautics.npc.compat.AirMount.available(bot)) {
                    Order refill=bot.record.supplies.harnessSupply(bot,o,true);
                    if(refill!=null) {
                        brain.accept(refill);
                        return;
                    }
                }
                Block b = hard == null ? net.minecraft.world.level.block.Blocks.AIR : hard.getBlock();
                if (o.toolAttempts >= 3 || hard == null) {
                    brain.finish(Component.translatable("autisnautics_npc.msg.no_tool", b.getName()), true);
                } else { // get one first, like a player would
                    o.toolAttempts++;
                    brain.say(Component.translatable("autisnautics_npc.msg.need_tool", b.getName()));
                    brain.accept(Order.craft("@" + BuiltInRegistries.BLOCK.getKey(b), 1, o.pos, NpcConfig.CRAFT_SEARCH_RADIUS.get(), o));
                }
            }
            default -> { }
        }
    }

    /** Take back one block the bot placed. DONE when it is gone and its drops are picked up, or if it is not there. */
    Result takeBack(BlockPos pos, Block block) {
        String key = "at " + pos.asLong();
        if (!key.equals(spec)) {
            reset();
            spec = key;
            predicate = s -> s.is(block);
        }
        if (phase == Phase.FIND) {
            if (mined > 0 || !predicate.test(bot.level().getBlockState(pos))) return Result.DONE;
            if (finder.blacklist.contains(pos.asLong())) return Result.NONE;
            current = pos;
            phase = Phase.GOTO;
            detourTicks = 0;
            divesBefore = brain.dives();
        }
        return act();
    }

    /** One tick of finding, mining and picking up, until {@code enough} says so. */
    Result work(String blocks, BlockPos anchor, int radius, BlockFinder.Mode mode, BooleanSupplier enough) {
        if (!blocks.equals(spec)) {
            reset();
            spec = blocks;
            predicate = parse(mode==BlockFinder.Mode.ORDER ? oreFamily(blocks) : blocks);
            if (predicate != null && !forClimbing && mode != BlockFinder.Mode.SURFACE)
                dev.autisnautics.npc.compat.Wearables.prepareMagnet(bot);
            if (predicate != null && mode == BlockFinder.Mode.MATERIAL) {
                predicate = predicate.and(s -> !s.is(dev.autisnautics.npc.NpcTags.NEVER_BREAK)
                    && !s.is(dev.autisnautics.npc.NpcTags.NOT_GATHERED) && !s.hasBlockEntity());
            }
        }
        if (predicate == null) return Result.NONE;
        if (climbNeed > 0) {
            if (climb == null) {
                climb = new Gatherer(bot, nav, miner, brain);
                climb.forClimbing = true;
            }
            Result r = climb.work("#minecraft:dirt", bot.blockPosition(), 16, BlockFinder.Mode.SURFACE, () -> InventoryHelper.scaffolds(bot) >= climbNeed);
            if (r == Result.RUNNING) return r;
            climb.reset();
            climbNeed = 0;
            if (r != Result.DONE) giveUpOn(current);
            return Result.RUNNING;
        }
        if (phase == Phase.FIND) { // only after the last drop is collected
            if (enough.getAsBoolean()) return Result.DONE;
            if (InventoryHelper.isFull(bot) && !Packs.stowExtra(bot)) return Result.FULL;
            if (++blacklistAge > 1200) {
                blacklistAge = 0;
                finder.blacklist.clear();
            }
            if (mine.open()) { // dig on, until something comes to light
                Mine.State s = mine.tick(predicate);
                if (s == Mine.State.DIGGING) return Result.RUNNING;
                if (s == Mine.State.NO_TOOL) return Result.NO_TOOL;
                if (s == Mine.State.EXHAUSTED) {
                    mineExhausted = true;
                    brain.say(Component.translatable("autisnautics_npc.msg.mine_empty", mine.length(), miningName(mine.ore())));
                    return Result.NONE;
                }
                current = mine.found();
            } else {
                if (!finder.running()) finder.start(predicate, anchor, radius, mode);
                if (!finder.step()) return Result.RUNNING;
                current = finder.result();
                if (current == null && finder.contested) return Result.RUNNING;
                if (current == null && Packs.retrieveTool(bot, finder.tooHard())) return Result.RUNNING;
                if (current == null && mode == BlockFinder.Mode.MATERIAL && bot.record.order.scouting())
                    current = finder.nearbySurface();
                if (current == null) {
                    if (mode == BlockFinder.Mode.MATERIAL && finder.hidden() != null && NpcConfig.ALLOW_BREAKING.get()) {
                        BlockState ore = finder.hidden();
                        String biomeId = bot.level().getBiome(anchor).unwrapKey()
                            .map(k -> k.location().toString())
                            .orElse(null);
                        int targetY = OreDistribution.lookupBestY(ore.getBlock(), bot.getBlockY(), biomeId)
                            .orElse(finder.level());
                        mine.start(anchor, radius, targetY, ore);
                        brain.say(Component.translatable("autisnautics_npc.msg.mine", miningName(ore), mine.level()));
                        return Result.RUNNING;
                    }
                    return finder.tooHard() != null ? Result.NO_TOOL : Result.NONE;
                }
            }
            phase = Phase.GOTO;
            cliffBase = null;
            triedCliff = false;
            detourTicks = 0;
            divesBefore = brain.dives();
            deferredScaffolds = 0;
            if (!forClimbing && NpcConfig.ALLOW_PLACING.get() && !nav.hasMobilityGear() && BlockFinder.high(bot.serverLevel(), current)) { // needs something to climb on
                int need = Math.min(32, current.getY() - bot.getBlockY());
                if (InventoryHelper.scaffolds(bot) < need) {
                    // Reach equipment takes effect on the next player tick.
                    deferredScaffolds = need;
                }
            }
        }
        return act();
    }

    private void release() {
        if (current != null) BotManager.get().claims.release(bot.getUUID(), bot.level().dimension(), current.asLong());
    }

    private void findAgain() {
        release();
        phase = Phase.FIND;
    }

    private void giveUpOn(BlockPos pos) {
        stopDrill();
        finder.blacklist.add(pos.asLong());
        nav.stop();
        findAgain();
    }

    private Result act() {
        ServerLevel level = bot.serverLevel();
        if (phase == Phase.GOTO || phase == Phase.MINE) {
            if (!BotManager.get().claims.claim(bot.getUUID(), level.dimension(), current.asLong(), 100)) {
                miner.reset(bot);
                stopDrill();
                nav.stop();
                findAgain();
                return Result.RUNNING;
            }
        }
        if ((phase == Phase.GOTO || phase == Phase.MINE) && brain.dives() - divesBefore >= MAX_DIVES) { // too deep for one breath
            finder.giveUpAround(current);
            giveUpOn(current);
            return Result.RUNNING;
        }
        switch (phase) {
            case GOTO -> {
                if (!level.isLoaded(current) || !predicate.test(TreeChop.original(level, current))) {
                    findAgain();
                    break;
                }
                // A waystone or machine can hide a reachable block after travel.
                // Walk around it without digging through the installation.
                if (detourTicks > 0 || bot.canInteractWithBlock(current, -0.5) && bot.onGround()) {
                    BlockPos obstruction = inTheWay(level, current);
                    if (obstruction != null && level.getBlockState(obstruction).hasBlockEntity()
                            && !TreeChop.chopped(level, obstruction)) {
                        var state = nav.scoutTo(Target.near(Vec3.atCenterOf(current), 2.0), ~current.asLong());
                        if (++detourTicks > 100 || state == Navigator.State.FAILED || state == Navigator.State.ARRIVED)
                            giveUpOn(current);
                        return Result.RUNNING;
                    }
                    if (detourTicks > 0) nav.stop();
                    detourTicks = 0;
                }
                if (bot.onGround() && inReach(current,-0.5)) {
                    nav.stop();
                    startMining();
                    break;
                }
                if (bot.onGround() && !nav.hasHarness() && Ships.at(level,current)==null
                        && bot.getEyePosition().closerThan(Vec3.atCenterOf(current),8)
                        && inTheWay(level,current)==null && brain.reachGrip.equip(bot)) {
                    nav.stop();
                    break;
                }
                if (deferredScaffolds>0 && !nav.hasHarness()) {
                    climbNeed=deferredScaffolds;
                    deferredScaffolds=0;
                    break;
                }
                if (!triedCliff && current.getY()-bot.getBlockY()>=4 && nav.hasHarness()
                        && HarnessDrill.supports(bot,level.getBlockState(current)) && miner.tree(bot,current).isEmpty()) {
                    if (cliffBase==null) cliffBase=CliffWork.approach(bot,current);
                    if (cliffBase!=null) {
                        Vec3 base=Vec3.atBottomCenterOf(cliffBase);
                        if (bot.onGround() && bot.position().distanceTo(base)<0.8) {
                            nav.stop();
                            triedCliff=true;
                            if (brain.cliff.start(bot,this,cliffBase,current)) {
                                startMining();
                                break;
                            }
                        } else {
                            var state=nav.scoutTo(Target.feet(base,0.5),current.asLong() ^ 0x43524946L);
                            if (state!=Navigator.State.FAILED && state!=Navigator.State.ARRIVED) {
                                nav.tick();
                                break;
                            }
                            nav.stop();
                        }
                    }
                    triedCliff=true;
                }
                if (nav.shortcut(current)) return Result.RUNNING;
                Navigator.State s = nav.moveTo(Target.near(Vec3.atCenterOf(current), 3.5), current.asLong());
                if (s == Navigator.State.FAILED || s == Navigator.State.ARRIVED && !bot.canInteractWithBlock(current, 0.5)) {
                    if (deferredScaffolds > 0) {
                        nav.stop();
                        climbNeed = deferredScaffolds;
                        deferredScaffolds = 0;
                        break;
                    }
                    if (current.getY() > bot.getEyeY() + 2) finder.giveUpAround(current);
                    giveUpOn(current);
                    break;
                }
                if (s == Navigator.State.ARRIVED) {
                    startMining();
                    break;
                }
                nav.tick();
            }
            case MINE -> {
                // The harness breaks blocks on its own player tick, between brain updates.
                if (drilling != null) {
                    BlockState original = drilling;
                    int completed = drill.completed(bot);
                    if (completed>0) {
                        mined += completed;
                        batchMined += completed;
                        drillStart = bot.tickCount;
                    }
                    if (drill.size()>0 && level.isLoaded(current) && bot.tickCount-drillStart < 640
                            && drill.running(bot) && !InventoryHelper.isFull(bot) && drill.refuel(bot)) break;
                    stopDrill();
                    if (batchMined>0) collect(level,original);
                    else if (!bot.canInteractWithBlock(current,0.5)) phase = Phase.GOTO;
                    else giveUpOn(current);
                    break;
                }
                if (brain.cliff.working(this) && (!level.isLoaded(current) || !predicate.test(level.getBlockState(current))
                        || !HarnessDrill.supports(bot,level.getBlockState(current)) || !inReach(current,0.5))) {
                    abortCliff();
                    break;
                }
                if (!level.isLoaded(current) || !Protection.canBreak(bot, current)) {
                    miner.reset(bot);
                    giveUpOn(current);
                    break;
                }
                BlockState st = TreeChop.original(level, current);
                if (!predicate.test(st)) {
                    findAgain();
                    break;
                }
                // Combat can move a worker away between mining ticks. A distant
                // block is still a valid target and must not be blacklisted.
                if (!inReach(current,0.5)) {
                    miner.reset(bot);
                    clearing = null;
                    phase = Phase.GOTO;
                    break;
                }
                if (!finder.harvestable(st)) { // the tool broke
                    miner.reset(bot);
                    miner.note(bot, "lost harvest tool");
                    findAgain();
                    break;
                }
                BlockPos first = miner.busy() ? null : inTheWay(level, current);
                if (first != null) {
                    if (BotManager.get().claims.isClaimedByOther(bot.getUUID(), level.dimension(), first.asLong())) {
                        giveUpOn(current);
                        break;
                    }
                    if (++inTheWay > MAX_IN_THE_WAY * 600 || !mayClear(level, first)) {
                        giveUpOn(current);
                        break;
                    }
                    clearing = first;
                }
                BlockPos target = clearing != null ? clearing : current;
                if (clearing == null && !miner.busy() && startDrill(target,st)) {
                    batchMined = 0;
                    drilling = st;
                    drillStart = bot.tickCount;
                    break;
                }
                if (brain.cliff.working(this)) {
                    abortCliff();
                    break;
                }
                if (miner.tick(bot, target)) {
                    var fell = miner.fell();
                    if (target == clearing) {
                        clearing = null;
                        if (fell.isEmpty()) break;
                    }
                    mined += fell.isEmpty() ? 1 : (int) fell.values().stream().filter(predicate).count();
                    collect(level, st);
                    timber = Set.copyOf(fell.keySet());
                } else if (miner.failed()) {
                    miner.reset(bot);
                    clearing = null;
                    giveUpOn(current);
                }
            }
            case COLLECT -> {
                if (!timber.isEmpty()) {
                    collectTimber(level);
                    break;
                }
                if (++collectTicks > patience) {
                    nav.stop();
                    findAgain();
                    break;
                }
                if (collectTicks < 8) break; // let the drop settle
                if (generator) {
                    // Stay at the mining position. Chasing a drop into the channel exposes
                    // the bot to lava and can lead to breaking the generator's casing.
                    nav.stop();
                    if (level.isLoaded(lastMined) && (predicate.test(level.getBlockState(lastMined))
                            || !level.getBlockState(lastMined).getCollisionShape(level,lastMined).isEmpty()))
                        findAgain();
                    break;
                }
                ItemEntity item = nearestDrop(level, lastMined);
                if (item == null) {
                    nav.stop();
                    findAgain();
                    break;
                }
                walkTo(item);
            }
            default -> { }
        }
        return Result.RUNNING;
    }

    private void walkTo(ItemEntity item) {
        nav.moveTo(Target.feet(Ships.nativePos(item), 0.9), item.getId());
        nav.tick();
        if (nav.state() == Navigator.State.ARRIVED || nav.state() == Navigator.State.FAILED) {
            // walk straight onto it
            Look.face(bot, item.getX(), item.getZ());
            bot.zza = 0.5f;
            nav.invalidate();
        }
    }

    // A whole tree drops at once, some of it high up: fetch one thing after another while that works.
    private void collectTimber(ServerLevel level) {
        if (++collectTicks < 40) return; // let the crown's drops fall
        ItemEntity item = collectTicks > TIMBER_TICKS ? null : nearestDrop(level, lastMined);
        if (item == null) {
            nav.stop();
            findAgain();
            return;
        }
        if (item.getId() != chasing) {
            chasing = item.getId();
            chaseTicks = 0;
        } else if (++chaseTicks > COLLECT_ORE_TICKS) outOfReach.add(chasing);
        walkTo(item);
    }

    private void collect(ServerLevel level, BlockState st) {
        release();
        generator = generatorOutput(level,current,st);
        patience = st.is(Tags.Blocks.ORES) ? COLLECT_ORE_TICKS : COLLECT_TICKS;
        lastMined = current;
        collectTicks = 0;
        timber = Set.of();
        outOfReach.clear();
        phase = Phase.COLLECT;
    }

    @Nullable private BlockPos clearing; // a block between the eyes and the one to mine

    private void startMining() {
        phase = Phase.MINE;
        inTheWay = 0;
        clearing = null;
    }

    /** The solid block that hides the target from the eyes, if any: a player has to dig that first. */
    @Nullable
    private BlockPos inTheWay(ServerLevel level, BlockPos target) {
        if (Ships.at(level, target) != null) return null; // clip would mix the ship's frame with the world's
        Vec3 eye = bot.getEyePosition(), c = Vec3.atCenterOf(target);
        BlockHitResult hit = level.clip(new ClipContext(eye, c, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot));
        if (hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().equals(target)) return null;
        // the middle is hidden; a side that faces the bot may not be
        for (Direction d : Direction.values()) {
            Vec3 f = c.add(d.getStepX() * 0.45, d.getStepY() * 0.45, d.getStepZ() * 0.45);
            if (level.clip(new ClipContext(eye, f, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot)).getBlockPos().equals(target)) return null;
        }
        return hit.getBlockPos();
    }

    private static boolean generatorOutput(ServerLevel level, BlockPos pos, BlockState state) {
        boolean basalt = state.is(net.minecraft.world.level.block.Blocks.BASALT)
            && level.getBlockState(pos.below()).is(net.minecraft.world.level.block.Blocks.SOUL_SOIL);
        if (!(basalt || state.is(net.minecraft.world.level.block.Blocks.COBBLESTONE)
                || state.is(net.minecraft.world.level.block.Blocks.ANDESITE)
                || state.is(net.minecraft.world.level.block.Blocks.DIORITE)
                || state.is(net.minecraft.world.level.block.Blocks.GRANITE)
                || state.is(net.minecraft.world.level.block.Blocks.STONE)
                || state.is(net.minecraft.world.level.block.Blocks.DEEPSLATE))) return false;
        boolean lava = false, catalyst = false;
        for (Direction d : Direction.values()) {
            var side = pos.relative(d);
            if (!level.isLoaded(side)) continue;
            var fluid = level.getFluidState(side);
            lava |= fluid.is(FluidTags.LAVA);
            catalyst |= basalt ? level.getBlockState(side).is(net.minecraft.world.level.block.Blocks.BLUE_ICE)
                : fluid.is(FluidTags.WATER);
        }
        return lava && catalyst;
    }

    private boolean mayClear(ServerLevel level, BlockPos pos) {
        if (brain.expedition != null && brain.expedition.floor(pos)) return false;
        BlockState s = TreeChop.original(level, pos);
        if (!NpcConfig.ALLOW_BREAKING.get() || s.hasBlockEntity() || s.is(dev.autisnautics.npc.NpcTags.NEVER_BREAK)
            || s.getDestroySpeed(level, pos) < 0 || !Protection.canBreak(bot, pos)) return false;
        for (Direction d : Direction.values()) if (level.getFluidState(pos.relative(d)).is(FluidTags.LAVA)) return false;
        return true;
    }

    @Nullable
    private ItemEntity nearestDrop(ServerLevel level, BlockPos around) {
        var center=Ships.toWorld(level,Vec3.atCenterOf(around));
        var area=AABB.ofSize(center,13,13,13);
        // Drops mined overhead can fall below the original search box.
        if (center.y>bot.getY() && center.closerThan(bot.position(),16))
            area=area.minmax(AABB.ofSize(new Vec3(center.x,bot.getY(),center.z),13,2,13));
        for (BlockPos log : timber) area=area.minmax(AABB.ofSize(Ships.toWorld(level,Vec3.atCenterOf(log)),9,9,9));
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, area, e -> e.isAlive() && !e.getItem().isEmpty() && !outOfReach.contains(e.getId()));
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
}
