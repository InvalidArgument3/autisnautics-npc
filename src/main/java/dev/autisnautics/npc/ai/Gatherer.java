package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.craft.CraftPlanning;
import dev.autisnautics.npc.craft.RecipeBook;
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
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Mine every matching block near an anchor and pick up the drops. Used for the gather order, and by
 * {@link Crafter} to fetch material and to take its own crafting table and furnace back.
 */
public final class Gatherer {
    private enum Phase { FIND, GOTO, MINE, COLLECT }

    enum Result { RUNNING, DONE, NONE, FULL, NO_TOOL }

    private static final int COLLECT_TICKS = 80, COLLECT_ORE_TICKS = 240;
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
    private int mined;
    private int blacklistAge;

    Gatherer(BotPlayer bot, Navigator nav, Miner miner, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.miner = miner;
        this.brain = brain;
        this.finder = new BlockFinder(bot);
        this.mine = new Mine(bot, nav, finder);
    }

    public void reset() {
        climbNeed = 0;
        if (climb != null) climb.reset();
        phase = Phase.FIND;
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
    private int climbNeed;
    private static final int MAX_DIVES = 2;
    private int divesBefore;
    private boolean forClimbing; // this one is the fetcher: takes only what it can reach

    /** Has mined something it has not finished picking up. */
    boolean collecting() {
        return phase == Phase.COLLECT || mined > 0;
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

    /** The gather order. */
    public void tick(Order o) {
        int before = mined;
        Result r = work(o.blocks, o.pos, o.radius, BlockFinder.Mode.ORDER, () -> o.count > 0 && o.progress >= o.count);
        o.progress += mined - before;
        switch (r) {
            case DONE -> brain.finish(Component.translatable("autisnautics_npc.msg.gather_done", o.progress, o.blocks));
            case FULL -> brain.finish(Component.translatable("autisnautics_npc.msg.inventory_full", o.progress, o.blocks));
            case NONE -> brain.finish(Component.translatable(predicate == null ? "autisnautics_npc.msg.unknown_block"
                    : finder.hidden() != null ? "autisnautics_npc.msg.gather_unseen" : "autisnautics_npc.msg.gather_none",
                o.blocks, o.radius, o.progress));
            case NO_TOOL -> {
                BlockState hard = finder.tooHard();
                Block b = hard == null ? net.minecraft.world.level.block.Blocks.AIR : hard.getBlock();
                if (o.triedTool || hard == null) {
                    brain.finish(Component.translatable("autisnautics_npc.msg.no_tool", b.getName()));
                } else { // get one first, like a player would
                    o.triedTool = true;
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
            divesBefore = brain.dives();
        }
        return act();
    }

    /** One tick of finding, mining and picking up, until {@code enough} says so. */
    Result work(String blocks, BlockPos anchor, int radius, BlockFinder.Mode mode, BooleanSupplier enough) {
        if (!blocks.equals(spec)) {
            reset();
            spec = blocks;
            predicate = parse(blocks);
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
                    brain.say(Component.translatable("autisnautics_npc.msg.mine_empty", mine.length(), mine.ore().getBlock().getName()));
                    return Result.NONE;
                }
                current = mine.found();
            } else {
                if (!finder.running()) finder.start(predicate, anchor, radius, mode);
                if (!finder.step()) return Result.RUNNING;
                current = finder.result();
                if (current == null) {
                    if (mode == BlockFinder.Mode.MATERIAL && finder.hidden() != null && NpcConfig.ALLOW_BREAKING.get()) {
                        BlockState ore = finder.hidden();
                        mine.start(anchor, radius, finder.level(), ore);
                        brain.say(Component.translatable("autisnautics_npc.msg.mine", ore.getBlock().getName(), mine.level()));
                        return Result.RUNNING;
                    }
                    return finder.tooHard() != null ? Result.NO_TOOL : Result.NONE;
                }
            }
            phase = Phase.GOTO;
            divesBefore = brain.dives();
            if (!forClimbing && NpcConfig.ALLOW_PLACING.get() && BlockFinder.high(bot.serverLevel(), current)) { // needs something to climb on
                int need = Math.min(32, current.getY() - bot.getBlockY());
                if (InventoryHelper.scaffolds(bot) < need) climbNeed = need;
            }
        }
        return act();
    }

    private void giveUpOn(BlockPos pos) {
        finder.blacklist.add(pos.asLong());
        nav.stop();
        phase = Phase.FIND;
    }

    private Result act() {
        ServerLevel level = bot.serverLevel();
        if ((phase == Phase.GOTO || phase == Phase.MINE) && brain.dives() - divesBefore >= MAX_DIVES) { // too deep for one breath
            finder.giveUpAround(current);
            giveUpOn(current);
            return Result.RUNNING;
        }
        switch (phase) {
            case GOTO -> {
                if (!predicate.test(level.getBlockState(current))) {
                    phase = Phase.FIND;
                    break;
                }
                if (bot.canInteractWithBlock(current, -0.5) && bot.onGround()) {
                    nav.stop();
                    startMining();
                    break;
                }
                Navigator.State s = nav.moveTo(Target.near(Vec3.atCenterOf(current), 3.5), current.asLong());
                if (s == Navigator.State.FAILED || s == Navigator.State.ARRIVED && !bot.canInteractWithBlock(current, 0.5)) {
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
                BlockState st = level.getBlockState(current);
                if (!predicate.test(st)) {
                    phase = Phase.FIND;
                    break;
                }
                if (!InventoryHelper.canHarvest(bot, st)) { // the tool broke
                    phase = Phase.FIND;
                    break;
                }
                BlockPos first = miner.busy() ? null : inTheWay(level, current);
                if (first != null) {
                    if (++inTheWay > MAX_IN_THE_WAY * 600 || !mayClear(level, first)) {
                        giveUpOn(current);
                        break;
                    }
                    clearing = first;
                }
                BlockPos target = clearing != null ? clearing : current;
                if (miner.tick(bot, target)) {
                    if (target == clearing) {
                        clearing = null;
                        break;
                    }
                    mined++;
                    patience = st.is(Tags.Blocks.ORES) ? COLLECT_ORE_TICKS : COLLECT_TICKS; // worth digging after
                    lastMined = current;
                    collectTicks = 0;
                    phase = Phase.COLLECT;
                } else if (miner.failed()) {
                    miner.reset(bot);
                    clearing = null;
                    giveUpOn(current);
                }
            }
            case COLLECT -> {
                if (++collectTicks > patience) {
                    nav.stop();
                    phase = Phase.FIND;
                    break;
                }
                if (collectTicks < 8) break; // let the drop settle
                ItemEntity item = nearestDrop(level, lastMined);
                if (item == null) {
                    nav.stop();
                    phase = Phase.FIND;
                    break;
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
            default -> { }
        }
        return Result.RUNNING;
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

    private boolean mayClear(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (!NpcConfig.ALLOW_BREAKING.get() || s.hasBlockEntity() || s.is(dev.autisnautics.npc.NpcTags.NEVER_BREAK)
            || s.getDestroySpeed(level, pos) < 0 || !Protection.canBreak(bot, pos)) return false;
        for (Direction d : Direction.values()) if (level.getFluidState(pos.relative(d)).is(FluidTags.LAVA)) return false;
        return true;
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
}
