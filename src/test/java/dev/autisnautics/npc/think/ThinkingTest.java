package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.AStar;
import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Move;
import dev.autisnautics.npc.path.Path;
import dev.autisnautics.npc.path.PathWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

public class ThinkingTest {
    /** A flat world of stone below y 0, with snapshots taken only when somebody asks for them. */
    public static class World implements Dispatcher.Supplies {
        public final Kinds kinds = new Kinds();
        public final int stone = kinds.add(PathWorld.SOLID, 0), bedrock = kinds.add(PathWorld.SOLID, Kinds.NO_BREAK), log = kinds.add(PathWorld.SOLID, Kinds.LOG);
        final int door = kinds.add(PathWorld.DOOR, Kinds.NO_BREAK | Kinds.SHUT);
        public final Terrain terrain = new Terrain(0, -16, 32);
        public final Tools tools = new Tools(0);
        final java.util.Map<Long, char[]> blocks = new java.util.HashMap<>();
        long stamp = 10;
        int taken;

        public World() {
            for (float t : new float[]{-PathWorld.INF, -PathWorld.INF, 20, PathWorld.INF, 10, PathWorld.INF}) tools.add(t);
        }

        char[] cells(long key) {
            return blocks.computeIfAbsent(key, k -> {
                char[] c = new char[4096];
                if (Section.y(k) < 0) java.util.Arrays.fill(c, (char) bedrock);
                return c;
            });
        }

        public World set(int x, int y, int z, int kind) {
            long key = Section.key(x >> 4, y >> 4, z >> 4);
            cells(key)[(y & 15) << 8 | (z & 15) << 4 | x & 15] = (char) kind;
            return this;
        }

        /** A change in the world that the snapshots have caught up with. */
        void change(int x, int y, int z, int kind) {
            set(x, y, z, kind);
            take(Section.key(x >> 4, y >> 4, z >> 4));
        }

        void take(long key) {
            terrain.put(key, new Section(stamp++, Section.Cells.of(cells(key).clone())));
            taken++;
        }

        @Override public int fetch(int id, long[] keys, int from) {
            for (int i = from; i < keys.length; i++) if (terrain.get(keys[i]) == null) take(keys[i]);
            return keys.length;
        }

        Thinker thinker() {
            return new Thinker(kinds, i -> i == 0 ? terrain : null, i -> tools);
        }

        public Job.Route route(Goal g, long... sections) {
            return new Job.Route(0, sections, false, g, 0, 0, 0, 20000, 0, true, false, true, 3, new long[0], new int[0], null, null, null);
        }
    }

    static Answer full(World w, Job j) {
        Thinker t = w.thinker();
        for (int i = 0; i < 10; i++) {
            Answer a = t.answer(j);
            if (!(a instanceof Answer.Need n)) return a;
            w.fetch(0, n.sections(), 0);
        }
        throw new AssertionError("never satisfied");
    }

    static Path path(Answer a) {
        return assertInstanceOf(Answer.Routed.class, a).path();
    }

    @Test
    void sectionKeysMatchTheirParts() {
        for (int[] p : new int[][]{{0, 0, 0}, {-1, -4, -1}, {1875000, 19, -1875000}, {-7, 5, 3}}) {
            long k = Section.key(p[0], p[1], p[2]);
            assertArrayEquals(p, new int[]{Section.x(k), Section.y(k), Section.z(k)});
        }
    }

    @Test
    void cellsSurvivePacking() {
        for (int kinds : new int[]{1, 2, 200, 300}) {
            char[] c = new char[4096];
            for (int i = 0; i < 4096; i++) c[i] = (char) (i * 7 % kinds);
            Section.Cells packed = Section.Cells.of(c);
            for (int i = 0; i < 4096; i++) assertEquals(c[i], packed.kind(i));
        }
    }

    @Test
    void asksForWhatItHasNotSeenAndThenFindsTheWay() {
        World w = new World();
        assertInstanceOf(Answer.Need.class, w.thinker().answer(w.route(Goal.block(40, 0, 3))));
        Path p = path(full(w, w.route(Goal.block(40, 0, 3))));
        assertTrue(p.complete);
        assertEquals(40, p.x[p.length() - 1]);
    }

    @Test
    void unloadedPlacesAreAWall() {
        World w = new World();
        Job.Route j = w.route(Goal.block(20, 0, 0));
        w.fetch(0, new long[]{Section.key(0, 0, 0), Section.key(0, -1, 0)}, 0);
        Path p = path(w.thinker().answer(j.with(j.sections(), true)));
        assertFalse(p.complete);
        assertEquals(15, p.x[p.length() - 1]);
    }

    @Test
    void digsOnlyWhereItMay() {
        World w = new World();
        for (int y = 0; y < 16; y++) for (int z = -16; z < 16; z++) w.set(5, y, z, w.stone);
        for (int z = -16; z < 16; z++) for (int y = 16; y < 32; y++) w.set(5, y, z, w.bedrock);
        Job.Route free = w.route(Goal.block(9, 0, 0));
        assertTrue(path(full(w, free)).complete);
        Job.Route asking = new Job.Route(0, new long[0], false, free.goal(), 0, 0, 0, 3000, 0, true, false, true, 3, new long[0], new int[0], new long[0], new boolean[0], null);
        Answer.Need need = assertInstanceOf(Answer.Need.class, w.thinker().answer(asking));
        assertTrue(need.chunks().length > 0, "wants to know the rights");
        long[] chunks = {-1L << 32 | 0xFFFFFFFFL, -1L << 32, 0xFFFFFFFFL, 0};
        java.util.Arrays.sort(chunks);
        Job.Route claimed = new Job.Route(0, new long[0], true, free.goal(), 0, 0, 0, 3000, 0, true, false, true, 3, new long[0], new int[0], chunks, new boolean[4], null);
        Answer.Routed r = assertInstanceOf(Answer.Routed.class, w.thinker().answer(claimed));
        assertTrue(r.claims());
        assertTrue(r.path() == null || !r.path().complete);
    }

    @Test
    void joinsAPathThatAnotherBotFound() {
        World w = new World();
        Goal g = Goal.block(60, 0, 0);
        Path first = path(full(w, w.route(g)));
        Job.Route alone = new Job.Route(0, new long[0], false, g, 0, 0, 6, 20000, 0, true, false, true, 3, new long[0], new int[0], null, null, null);
        Job.Route with = new Job.Route(0, new long[0], false, g, 0, 0, 6, 20000, 0, true, false, true, 3, new long[0], new int[0], null, null, first);
        Answer.Routed a = (Answer.Routed) full(w, alone), b = (Answer.Routed) full(w, with);
        assertTrue(b.path().complete);
        assertEquals(0, b.path().z[b.path().length() - 1]);
        assertTrue(b.nodes() < a.nodes(), b.nodes() + " against " + a.nodes());
        assertTrue(b.path().cost <= a.path().cost * 1.1 + 1, b.path().cost + " against " + a.path().cost);
        assertEquals(-1, checkFrom(w, with, b.path()));
    }

    static int checkFrom(World w, Job.Route r, Path p) {
        Answer a = w.thinker().answer(new Job.Check(r, p));
        return a instanceof Answer.Routed ok && ok.path().length() == p.length() ? -1 : 0;
    }

    @Test
    void cutsAStalePathWhereTheWorldChanged() {
        World w = new World();
        Job.Route r = w.route(Goal.block(12, 0, 0));
        Answer.Routed a = (Answer.Routed) full(w, r);
        assertEquals(12, a.path().x[a.path().length() - 1]);
        long before = w.terrain.get(a.keys()[0]).stamp;
        assertEquals(before, a.stamps()[0]);
        for (int z = -16; z < 16; z++) for (int y = 0; y < 3; y++) w.set(7, y, z, w.bedrock);
        w.change(7, 0, 0, w.bedrock);
        boolean changed = false;
        for (int i = 0; i < a.keys().length; i++) changed |= w.terrain.get(a.keys()[i]).stamp != a.stamps()[i];
        assertTrue(changed, "the stamps tell");
        Path left = path(w.thinker().answer(new Job.Check(r, a.path())));
        assertFalse(left.complete);
        assertEquals(6, left.x[left.length() - 1]);
    }

    @Test
    void believesNoInventedPath() {
        World w = new World();
        Job.Route r = w.route(Goal.block(12, 0, 0));
        full(w, r);
        byte walk = (byte) Move.WALK.ordinal(), start = (byte) Move.START.ordinal();
        Path jump = new Path(new int[]{0, 12}, new int[]{0, 0}, new int[]{0, 0}, new byte[]{start, walk}, new float[]{0, 1}, true);
        Path elsewhere = new Path(new int[]{3, 4}, new int[]{0, 0}, new int[]{0, 0}, new byte[]{start, walk}, new float[]{0, 1}, true);
        Path notThere = new Path(new int[]{0, 1}, new int[]{0, 0}, new int[]{0, 0}, new byte[]{start, walk}, new float[]{0, 1}, true);
        Path through = new Path(new int[]{0, 0}, new int[]{0, -1}, new int[]{0, 0}, new byte[]{start, (byte) Move.DIG_DOWN.ordinal()}, new float[]{0, 1}, false);
        for (Path p : new Path[]{jump, elsewhere, notThere, through}) assertInstanceOf(Answer.Broken.class, w.thinker().answer(new Job.Check(r, p)), p.toString());
    }

    @Test
    void findsTheNearestOpenBlock() {
        World w = new World();
        w.set(3, -2, 3, w.log);          // nearer, but shut in
        w.set(9, 0, 0, w.log).set(12, 0, 0, w.log);
        Job.Scan s = new Job.Scan(0, new long[0], false, new int[]{w.log}, 0, 0, 0, 24, 0.5, 1.6, 0.5, 0, false, false, false, false, false, new long[0]);
        Answer.Found f = assertInstanceOf(Answer.Found.class, full(w, s));
        assertEquals(AStar.pack(9, 0, 0), f.found()[0]);
        assertEquals(w.log, f.hidden());
        Job.Scan skip = new Job.Scan(0, new long[0], false, new int[]{w.log}, 0, 0, 0, 24, 0.5, 1.6, 0.5, 0, false, false, false, false, false, new long[]{AStar.pack(9, 0, 0)});
        assertEquals(AStar.pack(12, 0, 0), ((Answer.Found) full(w, skip)).found()[0]);
        Job.Scan dig = new Job.Scan(0, new long[0], false, new int[]{w.log}, 0, 0, 0, 24, 0.5, 1.6, 0.5, 0, false, true, false, false, false, new long[]{AStar.pack(9, 0, 0), AStar.pack(12, 0, 0)});
        assertEquals(AStar.pack(3, -2, 3), ((Answer.Found) full(w, dig)).found()[0]);
    }

    static Answer.Found ore(World w, int ore, boolean buried, boolean seen) {
        return (Answer.Found) full(w, new Job.Scan(0, new long[0], false, new int[]{ore}, 0, 0, 0, 24, 0.5, 1.6, 0.5, 0, false, buried, false, seen, false, new long[0]));
    }

    @Test
    void goesOnlyForOreItCouldSee() {
        World w = new World();
        int ore = w.kinds.add(PathWorld.SOLID, Kinds.ORE);
        w.tools.add(10);
        w.set(4, -3, 0, ore);                                        // shut in
        w.set(6, -10, 0, ore).set(7, -10, 0, Kinds.AIR);             // at a cave nobody can get to
        Answer.Found f = ore(w, ore, true, true);
        assertEquals(0, f.found().length);
        assertEquals(ore, f.hidden());
        assertTrue(Math.abs(f.level() - -6) <= 8, "at " + f.level());
        assertEquals(2, ore(w, ore, true, false).found().length, "unless told to");
        for (int y = -10; y < 0; y++) w.set(8, y, 0, Kinds.AIR);     // a shaft down to that cave
        w.terrain.all().clear();
        f = ore(w, ore, true, true);
        assertArrayEquals(new long[]{AStar.pack(6, -10, 0)}, f.found());
    }

    @Test
    void stoneIsNoSecret() {
        World w = new World();
        w.set(4, -3, 0, w.stone);
        assertEquals(AStar.pack(4, -3, 0), ore(w, w.stone, true, true).found()[0]);
    }

    // ------------------------------------------------------------------ handing over

    public static class Fake implements Runner {
        final List<Job> jobs = new ArrayList<>();
        final List<Long> ids = new ArrayList<>();
        public boolean alive = true, trusted;
        int capacity = 4;

        @Override public void start(long id, Job job) { ids.add(id); jobs.add(job); }
        @Override public int capacity() { return capacity; }
        @Override public boolean alive() { return alive; }
        @Override public boolean trusted() { return trusted; }
        @Override public String name() { return "fake"; }

        void answer(Dispatcher d, int i, Answer a) {
            d.inbox().accept(new Dispatcher.Done(ids.get(i), this, a, 0, 0));
        }
    }

    public static Dispatcher.Question ask(Job.Route r) {
        return (sections, chunks, last) -> r.with(sections, last);
    }

    @Test
    void realThreadsAnswerAndTheServerThreadCollects() throws Exception {
        World w = new World();
        Dispatcher d = new Dispatcher(new Metrics(), w);
        LocalPool pool = new LocalPool(3, w::thinker, d.inbox());
        d.local(pool);
        List<Path> got = new ArrayList<>();
        for (int i = 0; i < 200; i++) d.ask(ask(w.route(Goal.block(5 + i % 40, 0, 3))), a -> got.add(path(a)), i % 7 == 0);
        assertTrue(got.isEmpty(), "nothing is answered behind the server thread's back");
        for (int i = 0; i < 2000 && got.size() < 200; i++) {
            d.tick();
            Thread.sleep(1);
        }
        pool.stop();
        assertEquals(200, got.size());
        assertTrue(got.stream().allMatch(p -> p.complete));
        assertEquals(0, d.running() + d.queued());
    }

    @Test
    void remoteGoesFirstAndLocalTakesOverWhenItIsGone() {
        World w = new World();
        Metrics m = new Metrics();
        Dispatcher d = new Dispatcher(m, w);
        Fake local = new Fake(), remote = new Fake();
        local.trusted = true;
        remote.capacity = 2;
        d.local(local);
        d.addRemote(remote);
        AtomicReference<Answer> first = new AtomicReference<>();
        Job.Route r = w.route(Goal.block(3, 0, 0));
        d.ask(ask(r), first::set, false);
        d.ask(ask(r), a -> { }, false);
        d.ask(ask(r), a -> { }, false);
        assertEquals(2, remote.jobs.size());
        assertEquals(1, local.jobs.size(), "what the remote has no room for");
        remote.alive = false;
        d.tick();
        assertEquals(3, local.jobs.size());
        assertEquals(2, m.total.fallbacks);
        remote.answer(d, 0, new Answer.Routed(null, 0, false, new long[0], new long[0]));
        d.tick();
        assertNull(first.get(), "too late");
        local.answer(d, 1, full(w, r));
        local.answer(d, 2, full(w, r));
        d.tick();
        assertNotNull(first.get());
    }

    @Test
    void slowRemoteLosesItsJobs() throws Exception {
        World w = new World();
        Dispatcher d = new Dispatcher(new Metrics(), w);
        Fake local = new Fake(), remote = new Fake();
        local.trusted = true;
        d.local(local);
        d.addRemote(remote);
        d.timeoutMillis(20);
        Job.Route r = w.route(Goal.block(3, 0, 0));
        d.ask(ask(r), a -> { }, false);
        Thread.sleep(30);
        for (int i = 0; i < 5; i++) d.tick();
        assertEquals(1, local.jobs.size());
        d.ask(ask(r), a -> { }, false);
        assertEquals(1, remote.jobs.size(), "is left alone for a while");
        assertEquals(2, local.jobs.size());
    }

    @Test
    void remotePathIsCheckedBeforeAnyoneWalksIt() {
        World w = new World();
        Metrics m = new Metrics();
        Dispatcher d = new Dispatcher(m, w);
        Fake local = new Fake(), remote = new Fake();
        local.trusted = true;
        d.local(local);
        d.addRemote(remote);
        Job.Route r = w.route(Goal.block(12, 0, 0));
        AtomicReference<Answer> got = new AtomicReference<>();
        d.ask(ask(r), got::set, false);
        Path lie = new Path(new int[]{0, 12}, new int[]{0, 0}, new int[]{0, 0}, new byte[]{0, 1}, new float[]{0, 1}, true);
        remote.answer(d, 0, new Answer.Routed(lie, 5, false, new long[0], new long[0]));
        d.tick();
        assertNull(got.get());
        Job.Check c = assertInstanceOf(Job.Check.class, local.jobs.get(0));
        local.answer(d, 0, w.thinker().answer(c));
        d.tick();
        assertEquals(1, m.total.rejected);
        assertNull(got.get());
        assertInstanceOf(Job.Route.class, local.jobs.get(1), "searched again at home");
        local.answer(d, 1, full(w, r));
        d.tick();
        assertTrue(path(got.get()).complete);
    }

    @Test
    void cancelledQuestionsStaySilent() {
        World w = new World();
        Dispatcher d = new Dispatcher(new Metrics(), w);
        Fake local = new Fake();
        local.trusted = true;
        local.capacity = 1;
        d.local(local);
        Job.Route r = w.route(Goal.block(3, 0, 0));
        List<String> said = new ArrayList<>();
        Dispatcher.Ask a = d.ask(ask(r), x -> said.add("a"), false), b = d.ask(ask(r), x -> said.add("b"), false);
        d.ask(ask(r), x -> said.add("c"), false);
        d.cancel(a);
        d.cancel(b);
        local.answer(d, 0, full(w, r));
        d.tick();
        assertEquals(2, local.jobs.size());
        local.answer(d, 1, full(w, r));
        d.tick();
        assertEquals(List.of("c"), said);
    }

    @Test
    void findsBlocksOfAKindFirstMetInTheSnapshotsItAskedFor() {
        World w = new World();
        w.set(9, 0, 0, w.log);
        Dispatcher d = new Dispatcher(new Metrics(), w);
        Fake local = new Fake();
        local.trusted = true;
        d.local(local);
        AtomicReference<Answer> got = new AtomicReference<>();
        d.ask((sections, chunks, last) -> new Job.Scan(0, sections, last, w.taken == 0 ? new int[0] : new int[]{w.log},
            0, 0, 0, 12, 0.5, 1.6, 0.5, 0, false, false, false, false, false, new long[0]), got::set, false);
        for (int i = 0; i < 5 && got.get() == null; i++) {
            local.answer(d, i, w.thinker().answer(local.jobs.get(i)));
            d.tick();
        }
        assertEquals(AStar.pack(9, 0, 0), assertInstanceOf(Answer.Found.class, got.get()).found()[0]);
    }

    @Test
    void routesStrategicallyOverRememberedTerrainWhileScanIgnoresUnloaded() {
        World w = new World();
        w.set(20, 0, 5, w.log);
        // Snapshot the corridor then mark chunk x=1 (blocks 16..31) as remembered (unloaded-known).
        Job.Route route = w.route(Goal.block(35, 0, 0));
        assertTrue(path(full(w, route)).complete);
        long midFloor = Section.key(1, -1, 0), midAir = Section.key(1, 0, 0);
        w.terrain.put(midFloor, w.terrain.get(midFloor).remembered());
        w.terrain.put(midAir, w.terrain.get(midAir).remembered());

        // Strategic route still plans cleanly through the remembered (non-live) chunk.
        Answer.Routed strategic = assertInstanceOf(Answer.Routed.class, full(w, route));
        assertTrue(strategic.path().complete);
        assertEquals(35, strategic.path().x[strategic.path().length() - 1]);

        // BlockScan skips remembered (non-live) sections so it won't suggest unloaded blocks.
        Job.Scan scan = new Job.Scan(0, new long[0], true, new int[]{w.log}, 20, 0, 5, 8, 20.5, 1.6, 5.5, 0, false, false, false, false, false, new long[0]);
        Answer.Found found = assertInstanceOf(Answer.Found.class, full(w, scan));
        assertEquals(0, found.found().length, "remembered chunk should not be scanned as live");

        // When the chunk reloads live with a new wall, Check detects and cuts the stale strategic path.
        for (int z = -16; z < 16; z++) for (int y = 0; y < 3; y++) w.set(20, y, z, w.bedrock);
        w.change(20, 0, 0, w.bedrock);
        w.change(20, 0, -1, w.bedrock);
        assertTrue(w.terrain.get(midAir).live);
        Path checked = path(w.thinker().answer(new Job.Check(route, strategic.path())));
        assertFalse(checked.complete);
        assertEquals(19, checked.x[checked.length() - 1]);
    }
}
