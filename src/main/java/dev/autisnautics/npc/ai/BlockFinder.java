package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.compat.HarnessDrill;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Job;
import dev.autisnautics.npc.think.Metrics;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.function.Predicate;

/**
 * Finds the nearest block a bot could mine. A worker looks through the snapshots and names the best few; whether the bot
 * may have one, and whether it is still there, is asked here.
 */
final class BlockFinder {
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

    private static final int MAX_TRIES = 4;

    private final BotPlayer bot;
    final LongOpenHashSet blacklist;
    /** Refused when asked about exactly: not to be offered again in this search. */
    private final LongOpenHashSet refused = new LongOpenHashSet();
    @Nullable private Dispatcher.Ask ask;
    @Nullable private Answer answer;
    private boolean running;
    private int tries;
    private BlockPos anchor = BlockPos.ZERO;
    private int radius, fullRadius;
    private Mode mode = Mode.ORDER;
    @Nullable private Predicate<BlockState> predicate;
    boolean contested;
    @Nullable private BlockPos best;
    @Nullable private BlockState tooHard;
    @Nullable private BlockState hidden;
    private int level;

    boolean allowDrill;

    boolean harvestable(BlockState state) {
        return InventoryHelper.canHarvest(bot,state) || allowDrill && HarnessDrill.supports(bot,state);
    }

    BlockFinder(BotPlayer bot) {
        this(bot, new LongOpenHashSet());
    }

    BlockFinder(BotPlayer bot, LongOpenHashSet blacklist) {
        this.bot = bot;
        this.blacklist = blacklist;
    }

    void reset() {
        stop();
        blacklist.clear();
    }

    void stop() {
        if (ask != null) BotManager.get().thinking.dispatcher.cancel(ask);
        ask = null;
        answer = null;
        running = false;
    }

    boolean running() {
        return running;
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

    /** There is this, but nowhere that the bot may know of. */
    @Nullable
    BlockState hidden() {
        return hidden;
    }

    /** The height at which most of that is. */
    int level() {
        return level;
    }

    void start(Predicate<BlockState> predicate, BlockPos anchor, int radius, Mode mode) {
        stop();
        this.predicate = predicate;
        this.anchor = anchor;
        fullRadius = radius;
        // Most repeated gathering requests still have a match close to the anchor.
        this.radius = radius>64 && Ships.nativeBlock(bot).closerThan(anchor,32) ? 48 : radius;
        this.mode = mode;
        tooHard = null;
        best = null;
        contested = false;
        refused.clear();
        tries = 0;
        running = true;
        ask();
    }

    private void ask() {
        Thinking thinking = BotManager.get().thinking;
        ServerLevel level = bot.serverLevel();
        // distances are measured where the blocks are: in the ship's plot when gathering on a ship
        Vec3 from = Ships.toLocal(Ships.at(level, anchor), bot.getEyePosition());
        LongOpenHashSet skip = new LongOpenHashSet(blacklist);
        skip.addAll(refused);
        long[] skipped = skip.toLongArray();
        Arrays.sort(skipped);
        answer = null;
        // The normal five rounds of missing sections cannot cover a 512-block search.
        // Preload only the loaded columns and keep this larger job on the local worker.
        // Boundaries contain player build coordinates. Keep these requests on the server.
        java.util.List<Job.Boundary> zones=mode.toUse ? java.util.List.of() : BotManager.get().registry.zones.snapshot(bot);
        if (!mode.toUse && bot.brain.expedition != null) {
            zones = new java.util.ArrayList<>(zones);
            zones.add(bot.brain.expedition.deckBoundary());
            if ("#autisnautics_npc:gravity_fill".equals(bot.record.order.blocks))
                zones.add(bot.brain.expedition.overhead());
        }
        final var boundaries = zones;
        long[] loaded=radius>64 ? Snapshots.loadedSections(level,anchor,radius,mode.column) : null;
        ask = thinking.dispatcher.ask(new Dispatcher.Question() {
            @Override public boolean remote() { return loaded==null && boundaries.isEmpty(); }
            @Override public Job job(long[] sections,long[] chunks,boolean last) {
                return new Job.Scan(thinking.snapshots.of(level).id, loaded==null?sections:loaded, last || loaded!=null,
                    thinking.snapshots.kinds(predicate),anchor.getX(),anchor.getY(),anchor.getZ(),radius,
                    from.x,from.y,from.z,thinking.snapshots.toolsOf(bot,allowDrill ? HarnessDrill.tools(bot) : java.util.List.of()).id,
                    mode.column,mode.buried,mode.natural,!NpcConfig.MINE_UNSEEN_ORE.get(),mode.toUse,skipped,boundaries);
            }
        }, a -> answer = a, false);
    }

    /** True when finished. */
    boolean step() {
        if (!running) return true;
        if (answer == null) return false;
        long t = System.nanoTime();
        boolean done = judge();
        BotManager.get().metrics.part(Metrics.Part.BLOCK_SCAN, t);
        return done;
    }

    private boolean contested(ServerLevel level, BlockPos p, BlockState state) {
        var claims = BotManager.get().claims;
        if (claims.isClaimedByOther(bot.getUUID(), level.dimension(), p.asLong())) return true;
        if (state.is(BlockTags.LOGS)) {
            for (int dy = -6; dy <= 6; dy++)
                if (dy != 0 && claims.isClaimedByOther(bot.getUUID(), level.dimension(), p.above(dy).asLong())) return true;
        }
        return false;
    }

    /** Takes the first block on the list that is still there and that the bot may touch. */
    private boolean judge() {
        ask = null;
        Answer.Found found = answer instanceof Answer.Found f ? f : new Answer.Found(new long[0], -1, -1, 0);
        this.level = found.level();
        ServerLevel level = bot.serverLevel();
        hidden = found.hidden() < 0 ? null : BotManager.get().thinking.snapshots.state(found.hidden());
        tooHard = found.tooHard() < 0 ? null : BotManager.get().thinking.snapshots.state(found.tooHard());
        for (long at : found.found()) {
            BlockPos p = BlockPos.of(at);
            BlockState st = level.isLoaded(p) ? level.getBlockState(p) : null;
            if (!mode.toUse && bot.brain.expedition != null && bot.brain.expedition.floor(p)) {
                refused.add(at);
                continue;
            }
            if (st != null && inArea(p) && predicate.test(st) && mayKnow(p, st) && (mode.toUse ? Protection.canUse(bot, p) : harvestable(st) && Protection.canBreak(bot, p))) {
                if (!mode.toUse && contested(level, p, st)) {
                    contested = true;
                    refused.add(at);
                    continue;
                }
                if (!mode.toUse && bot.brain.expedition != null)
                    System.out.println("EXP target " + bot.record.name + " " + p + " " + st);
                best = p;
                running = false;
                return true;
            }
            refused.add(at);
        }
        if (found.found().length > 0 && ++tries < MAX_TRIES) {
            ask();
            return false;
        }
        if(radius<fullRadius) {
            radius=fullRadius;
            tries=0;
            ask();
            return false;
        }
        running = false;
        return true;
    }

    // Newly loaded sections can still be missing from the async snapshot when the scout arrives.
    @Nullable BlockPos nearbySurface() {
        ServerLevel level = bot.serverLevel();
        BlockPos here = bot.blockPosition();
        for (BlockPos p : BlockPos.withinManhattan(here, 12, 2, 12)) {
            if (!inArea(p) || blacklist.contains(p.asLong()) || !level.isLoaded(p)) continue;
            BlockState state = level.getBlockState(p);
            // Leave tree classification and buried deposits to the snapshot worker.
            if (state.is(BlockTags.LOGS) || !predicate.test(state) || !level.isEmptyBlock(p.above())) continue;
            if (harvestable(state) && Protection.canBreak(bot, p)
                    && !BotManager.get().claims.isClaimedByOther(bot.getUUID(), level.dimension(), p.asLong())) return p.immutable();
        }
        return null;
    }

    /** The answer may come from another computer, and is taken for a hint only. */
    boolean eligibleNeighbor(BlockPos p, BlockState st) {
        return mode == Mode.ORDER && !blacklist.contains(p.asLong()) && inArea(p) && mayKnow(p,st);
    }

    private boolean inArea(BlockPos p) {
        double dx = p.getX() - anchor.getX(), dy = mode.column ? 0 : p.getY() - anchor.getY(), dz = p.getZ() - anchor.getZ();
        return dx * dx + dy * dy + dz * dz <= (double) radius * radius;
    }

    private boolean mayKnow(BlockPos p, BlockState st) {
        if (mode.toUse || NpcConfig.MINE_UNSEEN_ORE.get() || !st.is(Tags.Blocks.ORES)) return true;
        ServerLevel level = bot.serverLevel();
        for (Direction d : Direction.values()) {
            BlockPos q = p.relative(d);
            if (level.isLoaded(q) && level.getBlockState(q).getCollisionShape(level, q).isEmpty()) return true;
        }
        return false;
    }

    /** Out of reach from the ground below it, so that the bot would have to build its way up. */
    static boolean high(ServerLevel level, BlockPos pos) {
        BlockPos.MutableBlockPos p = pos.mutable();
        for (int i = 0; i < 6; i++) {
            p.move(0, -1, 0);
            if (!level.isLoaded(p)) return false;
            BlockState st = level.getBlockState(p);
            if (!st.is(BlockTags.LOGS) && !(st.getBlock() instanceof LeavesBlock) && !st.getCollisionShape(level, p).isEmpty()) return false;
        }
        return true;
    }

    /** The bot could not get to this block: nor will it get to those around it that are no lower. */
    void giveUpAround(BlockPos pos) {
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-2, 0, -2), pos.offset(2, 3, 2))) blacklist.add(p.asLong());
    }
}
