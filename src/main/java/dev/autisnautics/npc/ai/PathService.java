package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Contraptions;
import dev.autisnautics.npc.compat.HarnessClimb;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.path.AStar;
import dev.autisnautics.npc.path.Costs;
import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Path;
import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Job;
import dev.autisnautics.npc.think.Metrics;
import dev.autisnautics.npc.think.Section;
import dev.autisnautics.npc.think.Terrain;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Finds paths for all bots. A search is a {@link Job.Route} for a worker, built from snapshots; its answer is checked
 * against the world as it is by then before the bot gets it. Only what snapshots cannot show goes to
 * {@link ServerThreadSearch}.
 * <p>
 * Bots headed for the same place share what was found: a search stops where it meets a path to the same goal. A search
 * that has just come to nothing from the same spot is not repeated; the bot gets the same answer for a while, longer each time.
 */
public final class PathService {
    private static final int SHARE_TICKS = 1200, MAX_SHARED = 4, MAX_REMEMBERED = 4096;
    private static final int BACK_OFF_TICKS = 40, MAX_BACK_OFF = 1200;
    private static final int RIGHTS_TICKS = 100;
    /** How far around a moving thing a search must not trust snapshots. */
    private static final double MARGIN = 24;
    private static final int MAX_STALE = 3;

    public static final class Request {
        final BotPlayer bot;
        final Goal goal;
        @Nullable final SubLevelAccess frame;
        final Vec3 goalInWorld;
        final int sx, sy, sz;
        final boolean allowBreak, allowPlace;
        final long submitted = System.nanoTime();
        long spent;
        @Nullable private Path result;
        private boolean done;
        boolean cancelled, moving, strategic;
        @Nullable Dispatcher.Ask ask;
        @Nullable Job.Route job;
        int stale;

        Request(BotPlayer bot, Goal goal, @Nullable SubLevelAccess frame, Vec3 goalInWorld, int sx, int sy, int sz, boolean allowBreak, boolean allowPlace) {
            this.bot = bot; this.goal = goal; this.frame = frame; this.goalInWorld = goalInWorld; this.sx = sx; this.sy = sy; this.sz = sz;
            this.allowBreak = allowBreak; this.allowPlace = allowPlace;
        }

        void finish(@Nullable Path p) {
            result = p;
            done = true;
        }

        public boolean done() { return done; }
        @Nullable public Path result() { return result; }
        /** The path leads over or near a moving ship and is only good for a moment. */
        public boolean moving() { return moving; }
        /** The path includes sections from previously known (currently unloaded) terrain and needs live validation on entry. */
        public boolean strategic() { return strategic; }
    }

    /** What makes one bot's way another's: where to, and what they can do on the way. */
    private record Errand(int terrain, Goal goal, boolean canBreak, boolean canPlace, boolean canParkour, int maxFall, int tools, @Nullable UUID rights) {}

    private record From(Errand errand, long start, int avoid) {}

    private record Shared(Path path, long[] keys, long[] stamps, int until) {}

    private static final class Failure {
        @Nullable Path best;
        int times, until;
    }

    private static <K, V> Map<K, V> bounded(int max) {
        return new LinkedHashMap<>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K, V> e) {
                return size() > max;
            }
        };
    }

    private final Metrics metrics;
    private final Snapshots snapshots;
    private final Dispatcher dispatcher;
    private final ServerThreadSearch exact;
    private final Map<BotPlayer, Request> current = new java.util.IdentityHashMap<>();
    private final Map<Errand, List<Shared>> shared = bounded(MAX_REMEMBERED);
    private final Map<From, Failure> failures = bounded(MAX_REMEMBERED);
    private final Map<Goal, Integer> trouble = bounded(MAX_REMEMBERED);
    private final Map<UUID, Long2LongOpenHashMap> rights = new HashMap<>(); // chunk -> tick of asking * 2 + allowed
    private int tick;

    public PathService(Metrics metrics, Snapshots snapshots, Dispatcher dispatcher) {
        this.metrics = metrics;
        this.snapshots = snapshots;
        this.dispatcher = dispatcher;
        this.exact = new ServerThreadSearch(metrics);
    }

    /**
     * Start a search, replacing the bot's previous one.
     *
     * @param frame the ship whose plot coordinates the goal and start are in, null for the world
     */
    public Request submit(BotPlayer bot, Goal goal, @Nullable SubLevelAccess frame, Vec3 goalInWorld, int sx, int sy, int sz,
                          boolean allowBreak, boolean allowPlace) {
        cancel(bot);
        Request r = new Request(bot, goal, frame, goalInWorld, sx, sy, sz, allowBreak, allowPlace);
        current.put(bot, r);
        metrics.submitted();
        if (NpcConfig.WORKER_THREADS.get() < 0 || frame != null || !MachineFields.nearby(bot).isEmpty() || movingThings(bot, goalInWorld)) exact.submit(r);
        else search(r);
        return r;
    }

    // Long trips can span millions of blocks after dimension changes. Sable rejects
    // unbounded entity searches. Refresh the local corridor on every replan.
    public static AABB movingBounds(Vec3 start, Vec3 goal) {
        Vec3 offset = goal.subtract(start);
        if (offset.lengthSqr() > 512 * 512) goal = start.add(offset.normalize().scale(512));
        return new AABB(start,goal).inflate(MARGIN);
    }

    private static boolean movingThings(BotPlayer bot, Vec3 goal) {
        AABB box = movingBounds(bot.position(),goal);
        List<SubLevelAccess> ships = new ArrayList<>(0);
        Ships.collect(bot.level(), box, ships);
        if (!ships.isEmpty()) return true;
        List<Entity> contraptions = new ArrayList<>(0);
        Contraptions.collect(bot.level(), box, contraptions);
        return !contraptions.isEmpty();
    }

    public void cancel(BotPlayer bot) {
        Request r = current.remove(bot);
        if (r == null || r.done) return;
        r.cancelled = true;
        metrics.cancelled();
        if (r.ask != null) dispatcher.cancel(r.ask);
        else exact.cancel(bot);
    }

    public int queued() {
        return dispatcher.queued() + exact.queued();
    }

    public void tick() {
        tick++;
        exact.tick();
        if (tick % 600 == 0) {
            shared.values().removeIf(l -> l.stream().allMatch(s -> s.until < tick));
            failures.values().removeIf(f -> f.until + MAX_BACK_OFF < tick);
            trouble.replaceAll((g, n) -> n / 2);
            trouble.values().removeIf(n -> n == 0);
            rights.clear();
        }
    }

    // ------------------------------------------------------------------ on workers

    private void search(Request r) {
        Job.Route job = route(r);
        r.job = job;
        Failure f = failures.get(from(r.bot, job));
        if (f != null && tick < f.until) {
            metrics.backedOff();
            r.finish(f.best);
            return;
        }
        r.ask = dispatcher.ask((sections, chunks, last) -> {
            Job.Route j = r.job;
            if (sections.length > 0 || chunks.length > 0) {
                j = allow(r.bot, j, chunks);
                long[] all = Arrays.copyOf(job.sections(), job.sections().length + sections.length);
                System.arraycopy(sections, 0, all, job.sections().length, sections.length);
                j = j.with(all, last);
                r.job = j;
            } else if (last && !j.last()) {
                j = j.with(j.sections(), true);
                r.job = j;
            }
            return j;
        }, a -> answered(r, a), trouble.getOrDefault(r.goal, 0) >= 3);
    }

    /** Everything the worker needs to know, as of now. */
    private Job.Route route(Request r) {
        BotPlayer bot = r.bot;
        ServerLevel level = bot.serverLevel();
        Long2IntMap bad = bot.brain.nav.badSteps();
        long[] avoid = new long[bad.size()];
        int[] moves = new int[bad.size()];
        int n = 0;
        for (Long2IntMap.Entry e : bad.long2IntEntrySet()) {
            avoid[n] = e.getLongKey();
            moves[n++] = e.getIntValue();
        }
        Terrain t = snapshots.of(level);
        Job.Route j = new Job.Route(t.id, corridor(r.sx, r.sy, r.sz, r.goalInWorld, t), false, r.goal, r.sx, r.sy, r.sz, NpcConfig.PATH_MAX_NODES.get(),
            snapshots.toolsOf(bot,dev.autisnautics.npc.compat.HarnessDrill.tools(bot)).id, r.allowBreak, r.allowPlace && InventoryHelper.scaffoldSlot(bot) >= 0, bot.getFoodData().getFoodLevel() > 6, maxFall(bot, r.goalInWorld),
            avoid, moves, Protection.active() ? new long[0] : null, Protection.active() ? new boolean[0] : null, null);
        if (Protection.active()) {
            LongOpenHashSet chunks = new LongOpenHashSet();
            for (long k : j.sections()) chunks.add((long) Section.x(k) << 32 | Section.z(k) & 0xFFFFFFFFL);
            j = allow(bot, j, chunks.toLongArray());
        }
        Path known = known(errand(bot, j), r, avoid);
        return known == null ? j : new Job.Route(j.terrain(), j.sections(), false, j.goal(), j.x(), j.y(), j.z(), j.maxNodes(), j.tools(), j.canBreak(), j.canPlace(),
            j.canParkour(), j.maxFall(), avoid, moves, j.chunks(), j.free(), known);
    }

    /**
     * The deepest drop to plan. Far for a usable harness on the way down, else what {@link #unaidedFall} allows:
     * on a level crossing a cheap drop into the gap would win over swinging or bridging it.
     */
    static int maxFall(BotPlayer bot, Vec3 goal) {
        return goal.y < bot.getY() - 2 && NpcConfig.USE_GRAPPLES.get() && Ships.under(bot) == null && HarnessClimb.canCatch(bot)
            ? Costs.CAUGHT_FALL : unaidedFall(bot);
    }

    /** A healthy bot may take up to two hearts of fall damage if there is no better way down. */
    static int unaidedFall(BotPlayer bot) {
        return Costs.MAX_FALL + Mth.clamp((int) ((bot.getHealth() - 10) / 2.5), 0, 4);
    }

    /** The sections around the straight line to the goal. What else the search runs into, it asks for. */
    private static long[] corridor(int x, int y, int z, Vec3 goal, Terrain t) {
        LongLinkedOpenHashSet out = new LongLinkedOpenHashSet();
        double dx = goal.x - x, dy = goal.y - y, dz = goal.z - z;
        int steps = Math.min(64, (int) (Math.sqrt(dx * dx + dy * dy + dz * dz) / 8) + 1);
        int low = t.minY >> 4, high = t.maxY - 1 >> 4;
        for (int i = 0; i <= steps; i++) {
            double f = (double) i / steps;
            int cx = Mth.floor(x + dx * f), cy = Mth.floor(y + dy * f), cz = Mth.floor(z + dz * f);
            for (int sx = cx - 12 >> 4; sx <= cx + 12 >> 4; sx++) {
                for (int sz = cz - 12 >> 4; sz <= cz + 12 >> 4; sz++) {
                    for (int sy = Math.max(low, cy - 10 >> 4); sy <= Math.min(high, cy + 12 >> 4); sy++) out.add(Section.key(sx, sy, sz));
                }
            }
        }
        return out.toLongArray();
    }

    private Job.Route allow(BotPlayer bot, Job.Route j, long[] more) {
        if (j.chunks() == null || more.length == 0) return j;
        Long2LongOpenHashMap known = rights.computeIfAbsent(bot.record.owner, k -> new Long2LongOpenHashMap());
        LongArrayList chunks = new LongArrayList(j.chunks());
        for (long c : more) chunks.add(c);
        long[] sorted = chunks.longStream().sorted().distinct().toArray();
        boolean[] free = new boolean[sorted.length];
        for (int i = 0; i < sorted.length; i++) {
            long v = known.getOrDefault(sorted[i], -1);
            if (v < 0 || tick - (v >> 1) > RIGHTS_TICKS) {
                v = (long) tick << 1 | (Protection.fullAccess(bot, (int) (sorted[i] >> 32), (int) sorted[i]) ? 1 : 0);
                known.put(sorted[i], v);
            }
            free[i] = (v & 1) != 0;
        }
        return new Job.Route(j.terrain(), j.sections(), j.last(), j.goal(), j.x(), j.y(), j.z(), j.maxNodes(), j.tools(), j.canBreak(), j.canPlace(),
            j.canParkour(), j.maxFall(), j.avoid(), j.avoidMoves(), sorted, free, j.known());
    }

    private static Errand errand(BotPlayer bot, Job.Route j) {
        return new Errand(j.terrain(), j.goal(), j.canBreak(), j.canPlace(), j.canParkour(), j.maxFall(), j.tools(), j.chunks() == null ? null : bot.record.owner);
    }

    private static From from(BotPlayer bot, Job.Route j) {
        return new From(errand(bot, j), AStar.pack(j.x(), j.y(), j.z()), Arrays.hashCode(j.avoid()) * 31 + Arrays.hashCode(j.avoidMoves()));
    }

    /** The path to the same goal that comes closest to where this bot is, if it still holds. */
    @Nullable
    private Path known(Errand e, Request r, long[] avoid) {
        List<Shared> list = shared.get(e);
        if (list == null) return null;
        list.removeIf(s -> s.until < tick || !holds(e.terrain, s.keys, s.stamps));
        Path best = null;
        double near = r.goal.heuristic(r.sx, r.sy, r.sz);
        for (Shared s : list) {
            double d = Double.MAX_VALUE;
            for (int i = 0; i < s.path.length() - 1; i++) {
                d = Math.min(d, Costs.estimate(s.path.x[i] - r.sx, s.path.y[i] - r.sy, s.path.z[i] - r.sz));
                for (long a : avoid) if (a == AStar.pack(s.path.x[i], s.path.y[i], s.path.z[i])) d = Double.NaN;
            }
            if (d < near) {
                near = d;
                best = s.path;
            }
        }
        if (best != null) metrics.shared();
        return best;
    }

    /** Nothing has changed in these sections since. */
    private boolean holds(int terrain, long[] keys, long[] stamps) {
        Terrain t = snapshots.terrain(terrain);
        for (int i = 0; i < keys.length; i++) {
            Section s = t.get(keys[i]);
            if (s == null || s.stamp != stamps[i]) return false;
        }
        return true;
    }

    private boolean usesRemembered(int terrain, long[] keys) {
        Terrain t = snapshots.terrain(terrain);
        if (t == null) return false;
        for (long key : keys) {
            Section s = t.get(key);
            if (s != null && s != Section.UNLOADED && !s.live) return true;
        }
        return false;
    }

    private void answered(Request r, Answer a) {
        long t = System.nanoTime();
        answer(r, a);
        metrics.part(Metrics.Part.CHECKS, t);
    }

    private void answer(Request r, Answer a) {
        if (r.cancelled) return;
        Dispatcher.Ask finishedAsk = r.ask;
        r.ask = null;
        if (r.bot.isRemoved()) {
            r.finish(null);
            return;
        }
        if (!(a instanceof Answer.Routed found)) { // the worker could not do it
            r.bot.record.planSource = "server";
            exact.submit(r);
            return;
        }
        Path p = found.path();
        if (found.claims() && (p == null || !p.complete)) { // exact land rights may open a way
            r.bot.record.planSource = "server";
            exact.submit(r);
            return;
        }
        if (p != null && crossesBarred(r.bot, p)) { // the workers do not know which claims keep NPCs out
            r.bot.record.planSource = "server";
            exact.submit(r);
            return;
        }
        Job.Route job = r.job;
        if (p != null && !holds(job.terrain(), found.keys(), found.stamps())) { // something has changed along the way: does it matter?
            metrics.stale();
            if (++r.stale > MAX_STALE) r.finish(null);
            else r.ask = dispatcher.ask(new Recheck(job.with(job.sections(), true), p), again -> {
                if (again instanceof Answer.Broken) search(r);
                else answered(r, again);
            }, false);
            return;
        }
        r.strategic = p != null && usesRemembered(job.terrain(), found.keys());
        if (finishedAsk != null) r.bot.record.planSource = finishedAsk.source() + (r.strategic ? "+mem" : "");
        if (p != null && p.complete) {
            if (!r.strategic) share(errand(r.bot, job), p, found);
            trouble.remove(r.goal);
        } else {
            Failure f = failures.computeIfAbsent(from(r.bot, job), k -> new Failure());
            f.best = p;
            f.until = tick + Math.min(MAX_BACK_OFF, BACK_OFF_TICKS << Math.min(f.times++, 5));
            if (a instanceof Answer.Routed first && first.nodes() > job.maxNodes() / 2) trouble.merge(r.goal, 1, Integer::sum);
        }
        r.finish(p);
    }

    private static boolean crossesBarred(BotPlayer bot, Path p) {
        if (!dev.autisnautics.npc.compat.LandClaims.active()
                || dev.autisnautics.npc.compat.LandClaims.barred(bot, bot.blockPosition())) return false;
        for (int i = 0; i < p.length(); i++)
            if (dev.autisnautics.npc.compat.LandClaims.barred(bot, p.x[i] >> 4, p.z[i] >> 4)) return true;
        return false;
    }

    private record Recheck(Job.Route route, Path path) implements Dispatcher.Question {
        @Override public Job job(long[] sections, long[] chunks, boolean last) {
            return Job.Check.of(route, path);
        }

        @Override public boolean remote() {
            return false;
        }
    }

    private void share(Errand e, Path p, Answer.Routed from) {
        if (p.length() < 8) return;
        List<Shared> list = shared.computeIfAbsent(e, k -> new ArrayList<>());
        long start = AStar.pack(p.x[0], p.y[0], p.z[0]);
        list.removeIf(s -> s.until < tick);
        for (Shared s : list) {
            for (int i = 0; i < s.path.length(); i++) if (AStar.pack(s.path.x[i], s.path.y[i], s.path.z[i]) == start) return; // part of one we have
        }
        if (list.size() >= MAX_SHARED) list.remove(0);
        list.add(new Shared(p, from.keys(), from.stamps(), tick + SHARE_TICKS));
    }
}
