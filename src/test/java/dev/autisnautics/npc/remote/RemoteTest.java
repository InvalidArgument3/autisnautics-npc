package dev.autisnautics.npc.remote;

import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Path;
import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Job;
import dev.autisnautics.npc.think.LocalPool;
import dev.autisnautics.npc.think.Metrics;
import dev.autisnautics.npc.think.Section;
import dev.autisnautics.npc.think.Thinker;
import dev.autisnautics.npc.think.ThinkingTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class RemoteTest {
    private static final byte[] SECRET = "a secret for this test only".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER = "some other secret, not that".getBytes(StandardCharsets.UTF_8);

    // ------------------------------------------------------------------ messages

    private static Wire.In in(Wire.Out o) {
        return new Wire.In(o.bytes());
    }

    private static Path path() {
        return new Path(new int[]{5, 6, -7}, new int[]{64, 65, 64}, new int[]{-3, -3, 400}, new byte[]{0, 1, 2}, new float[]{0, 1.5f, 9}, true);
    }

    @Test
    void jobsArriveAsTheyWereSent() {
        Job.Route r = new Job.Route(2, new long[0], true, Goal.near(1.5, -60, 1e7, 3.5), -30000000, -64, 7, 20000, 5, true, false, true, 5, new long[]{1, -2}, new int[]{3, 4},
            new long[]{-9, 9}, new boolean[]{true, false}, path());
        Wire.Out o = new Wire.Out();
        Wire.job(o, r);
        Wire.In in = in(o);
        Job.Route got = (Job.Route) Wire.job(in);
        in.end();
        assertEquals(r.goal(), got.goal());
        assertEquals(r.x(), got.x());
        assertEquals(r.maxFall(), got.maxFall());
        assertTrue(got.last() && got.canBreak() && !got.canPlace() && got.canParkour());
        assertArrayEquals(r.avoid(), got.avoid());
        assertArrayEquals(r.avoidMoves(), got.avoidMoves());
        assertArrayEquals(r.chunks(), got.chunks());
        assertArrayEquals(r.free(), got.free());
        assertArrayEquals(r.known().z, got.known().z);
        assertArrayEquals(r.known().at, got.known().at);

        Job.Scan s = new Job.Scan(0, new long[0], false, new int[]{3, 900}, 1, 2, 3, 48, .5, 1.62, -.5, 1, true, false, true, false, true, new long[]{77});
        o = new Wire.Out();
        Wire.job(o, s);
        Job.Scan t = (Job.Scan) Wire.job(in(o));
        assertArrayEquals(s.kinds(), t.kinds());
        assertArrayEquals(s.skip(), t.skip());
        assertEquals(s.fromY(), t.fromY());
        assertTrue(t.column() && !t.buried() && t.natural() && !t.seen() && t.toUse());
    }

    @Test
    void sectionsArriveAsTheyWereSent() {
        for (int kinds : new int[]{1, 2, 256, 257, 1000}) {
            char[] c = new char[4096];
            for (int i = 0; i < 4096; i++) c[i] = (char) (i * 31 % kinds);
            Wire.Out o = new Wire.Out();
            Wire.section(o, 42, new Section(99, Section.Cells.of(c)));
            Wire.In in = in(o);
            assertEquals(42, in.i64());
            Section s = Wire.section(in, 1000);
            in.end();
            assertEquals(99, s.stamp);
            for (int i = 0; i < 4096; i++) assertEquals(c[i], s.cells().kind(i));
        }
        Wire.Out o = new Wire.Out();
        Wire.section(o, 1, Section.UNLOADED);
        Wire.In in = in(o);
        in.i64();
        assertSame(Section.UNLOADED, Wire.section(in, 2));

        // Live vs remembered flag round-trips cleanly.
        char[] c = new char[4096];
        Section rem = new Section(77, Section.Cells.of(c), false);
        o = new Wire.Out();
        Wire.section(o, 9, rem);
        in = in(o);
        assertEquals(9, in.i64());
        Section decoded = Wire.section(in, 4);
        in.end();
        assertEquals(77, decoded.stamp);
        assertFalse(decoded.live);
    }

    private static void malformed(Wire.Out o, Job asked) {
        assertThrows(Wire.Malformed.class, () -> {
            Wire.In in = in(o);
            Wire.answer(in, asked, 10);
            in.end();
        });
    }

    @Test
    void nonsenseIsTurnedDown() {
        Job route = new ThinkingTest.World().route(Goal.block(1, 0, 0));
        malformed(new Wire.Out().u8(9), route);
        malformed(new Wire.Out().u8(0).var(1 << 30), route);                       // a list longer than the message
        malformed(new Wire.Out().u8(0).var(-1), route);
        malformed(new Wire.Out().u8(1).var(5).bool(false).bool(true).bool(true).var(4000), route); // a path without its steps
        malformed(new Wire.Out().u8(1).var(5).bool(false).bool(true).bool(true).var(0), route);
        malformed(new Wire.Out().u8(1).var(5).bool(false).bool(true).bool(true).var(1).u8(200).var(0).var(0).var(0).f32(0), route); // no such move
        malformed(new Wire.Out().u8(1).var(5).bool(false).bool(true).bool(true).var(1).u8(0).var(0).var(0).var(0).f32(Float.NaN), route);
        malformed(new Wire.Out().u8(1).var(5).bool(false).bool(false).u8(0), route); // something behind it
        malformed(new Wire.Out().u8(2).longs(new long[0]).var(10).var(-1).var(0), null); // no such kind
        malformed(new Wire.Out().u8(2).longs(new long[0]).var(-1).var(-1).var(0), route); // blocks, when asked for a path
        Wire.Out o = new Wire.Out();
        Wire.answer(o, new Answer.Routed(path(), 7, true, new long[0], new long[0]));
        byte[] good = o.bytes();
        Random rnd = new Random(5);
        for (int i = 0; i < 20000; i++) { // and whatever else comes, it is either read or turned down
            byte[] b = java.util.Arrays.copyOf(good, rnd.nextInt(good.length + 4));
            for (int k = rnd.nextInt(4); k >= 0 && b.length > 0; k--) b[rnd.nextInt(b.length)] = (byte) rnd.nextInt();
            try {
                Wire.answer(new Wire.In(b), route, 10);
            } catch (Wire.Malformed expected) {
            }
        }
    }

    // ------------------------------------------------------------------ getting in

    private record Pair(CompletableFuture<Line> server, CompletableFuture<Line> brain) {}

    private static Pair meet(byte[] serverSecret, String serverVersion, byte[] brainSecret, String brainVersion, boolean room) throws IOException {
        ServerSocket l = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        CompletableFuture<Line> server = CompletableFuture.supplyAsync(() -> {
            try (l) {
                Socket s = l.accept();
                s.setSoTimeout(5000);
                try {
                    return Line.accept(s, serverSecret, serverVersion, room);
                } catch (IOException e) {
                    s.close();
                    throw e;
                }
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        CompletableFuture<Line> brain = CompletableFuture.supplyAsync(() -> {
            try {
                Socket s = new Socket(InetAddress.getLoopbackAddress(), l.getLocalPort());
                s.setSoTimeout(5000);
                return Line.connect(s, brainSecret, brainVersion, "test brain");
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        return new Pair(server, brain);
    }

    private static String why(CompletableFuture<?> f) {
        return assertThrows(java.util.concurrent.CompletionException.class, f::join).getCause().getCause().getMessage();
    }

    @Test
    void talksToThoseWhoKnowTheSecret() throws IOException {
        Pair p = meet(SECRET, "1.0", SECRET, "1.0", true);
        try (Line s = p.server.join(); Line b = p.brain.join()) {
            assertEquals("test_brain", s.peer);
            byte[] big = new byte[300000];
            s.send(big, big.length);
            assertArrayEquals(big, b.receive());
            assertTrue(s.bytesOut < 5000, "packed to " + s.bytesOut);
            new Random(1).nextBytes(big);
            b.send(big, big.length);
            b.send(new byte[]{1, 2}, 2);
            assertArrayEquals(big, s.receive());
            assertArrayEquals(new byte[]{1, 2}, s.receive());
            assertThrows(IOException.class, () -> s.send(new byte[Line.MAX_PLAIN + 1], Line.MAX_PLAIN + 1));
        }
    }

    @Test
    void wrongSecretAndWrongVersionStayOutside() throws IOException {
        Pair p = meet(SECRET, "1.0", OTHER, "1.0", true);
        assertTrue(why(p.server).contains("secret"));
        assertTrue(why(p.brain).contains("secret"));
        p = meet(SECRET, "1.1", SECRET, "1.0", true);
        assertTrue(why(p.server).contains("version"));
        assertTrue(why(p.brain).contains("version"));
        p = meet(SECRET, "1.0", SECRET, "1.0", false);
        assertTrue(why(p.server).contains("enough"));
        assertTrue(why(p.brain).contains("enough"));
        assertThrows(IOException.class, () -> BrainMain.secret(" short "));
    }

    /** Passes bytes on between the two, with one changed in the first message after the greeting. */
    @Test
    void noticesTampering() throws Exception {
        try (ServerSocket l = new ServerSocket(0, 1, InetAddress.getLoopbackAddress()); ServerSocket m = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Line> server = CompletableFuture.supplyAsync(() -> {
                try {
                    return Line.accept(l.accept(), SECRET, "1", true);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            Thread middle = new Thread(() -> {
                try {
                    Socket a = m.accept(), b = new Socket(InetAddress.getLoopbackAddress(), l.getLocalPort());
                    Thread back = new Thread(() -> {
                        try {
                            b.getInputStream().transferTo(a.getOutputStream());
                        } catch (IOException ignored) {
                        }
                    });
                    back.setDaemon(true);
                    back.start();
                    DataInputStream in = new DataInputStream(a.getInputStream());
                    OutputStream out = b.getOutputStream();
                    for (int i = 0; ; i++) {
                        byte[] f = in.readNBytes(in.readInt());
                        if (i == 2) f[0] ^= 1;
                        out.write(ByteBuffer.allocate(4).putInt(f.length).array());
                        out.write(f);
                    }
                } catch (IOException ignored) {
                }
            });
            middle.setDaemon(true);
            middle.start();
            Line brain = Line.connect(new Socket(InetAddress.getLoopbackAddress(), m.getLocalPort()), SECRET, "1", "x");
            brain.send(new byte[]{5}, 1);
            assertTrue(assertThrows(IOException.class, server.join()::receive).getMessage().contains("tampered"));
        }
    }

    // ------------------------------------------------------------------ the whole thing

    private final ThinkingTest.World world = new ThinkingTest.World();
    private final Metrics metrics = new Metrics();
    private final Dispatcher dispatcher = new Dispatcher(metrics, world);
    private final List<String> log = new CopyOnWriteArrayList<>();
    private final List<Brain> brains = new ArrayList<>();
    private BrainServer server;
    private LocalPool pool;

    private void open() throws IOException {
        pool = new LocalPool(1, () -> new Thinker(world.kinds, i -> i == 0 ? world.terrain : null, i -> world.tools), dispatcher.inbox());
        dispatcher.local(pool);
        server = new BrainServer("127.0.0.1", 0, SECRET, "dev", 2, world.kinds, i -> i == 0 ? world.terrain : null, i -> world.tools, dispatcher.inbox(), log::add);
    }

    private Brain connect() throws IOException {
        Brain b = new Brain(new Socket(InetAddress.getLoopbackAddress(), server.port()), SECRET, "dev", "b" + brains.size(), 2);
        brains.add(b);
        Thread t = new Thread(() -> {
            try {
                b.run();
            } catch (IOException ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
        return b;
    }

    @AfterEach
    void close() {
        brains.forEach(Brain::close);
        if (server != null) server.stop();
        if (pool != null) pool.stop();
    }

    private void until(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 10000 && !done.getAsBoolean(); i++) {
            server.tick(dispatcher);
            dispatcher.tick();
            Thread.sleep(1);
        }
        assertTrue(done.getAsBoolean(), "never happened; log: " + log);
    }

    private void ready(int n) throws InterruptedException {
        until(() -> dispatcher.remotes().size() == n && dispatcher.remotes().stream().allMatch(r -> r.capacity() > 0));
    }

    @Test
    void brainsShareTheWork() throws Exception {
        open();
        Brain a = connect(), b = connect();
        ready(2);
        List<Path> got = new ArrayList<>();
        for (int i = 0; i < 100; i++) dispatcher.ask(ThinkingTest.ask(world.route(Goal.block(5 + i % 40, 0, 3))), x -> got.add(((Answer.Routed) x).path()), false);
        until(() -> got.size() == 100);
        assertTrue(got.stream().allMatch(p -> p.complete));
        assertTrue(a.answered > 10 && b.answered > 10, a.answered + " and " + b.answered);
        assertEquals(0, metrics.total.rejected + metrics.total.fallbacks);
        assertTrue(a.sections() > 0);
    }

    @Test
    void whatTheBrainKnowsFollowsTheWorld() throws Exception {
        open();
        connect();
        ready(1);
        List<Path> got = new ArrayList<>();
        Job.Route r = world.route(Goal.block(12, 0, 0));
        dispatcher.ask(ThinkingTest.ask(r), x -> got.add(((Answer.Routed) x).path()), false);
        until(() -> got.size() == 1);
        for (int z = -16; z < 16; z++) for (int y = 0; y < 32; y++) world.set(7, y, z, world.stone);
        world.terrain.all().clear(); // all taken again, with other stamps
        dispatcher.ask(ThinkingTest.ask(r), x -> got.add(((Answer.Routed) x).path()), false);
        until(() -> got.size() == 2);
        assertTrue(got.get(1).complete && got.get(1).cost > got.get(0).cost + 5, "there is a wall now: " + got.get(1));
        assertEquals(0, metrics.total.rejected);
    }

    @Test
    void botsGoOnThinkingWhenTheBrainDies() throws Exception {
        open();
        Brain b = connect();
        ready(1);
        int[] got = {0};
        for (int i = 0; i < 300; i++) {
            dispatcher.ask(ThinkingTest.ask(world.route(Goal.block(5 + i % 40, 0, 3))), x -> {
                if (((Answer.Routed) x).path().complete) got[0]++;
            }, false);
        }
        until(() -> got[0] > 20);
        b.close();
        until(() -> got[0] == 300);
        assertTrue(dispatcher.remotes().isEmpty());
        until(() -> log.stream().anyMatch(s -> s.contains("is gone")));
        connect();
        ready(1);
        dispatcher.ask(ThinkingTest.ask(world.route(Goal.block(9, 0, 3))), x -> got[0]++, false);
        until(() -> got[0] == 301);
    }

    @Test
    void aStrangerOnTheLineIsDropped() throws Exception {
        open();
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
            s.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            s.setSoTimeout(5000);
            int c;
            try {
                c = s.getInputStream().read();
            } catch (java.net.SocketException reset) {
                c = -1;
            }
            assertEquals(-1, c, "gets no answer");
        }
        // one that knows the secret but then does not keep to the rules
        Line l = Line.connect(new Socket(InetAddress.getLoopbackAddress(), server.port()), SECRET, "dev", "liar");
        l.send(new Wire.Out().u8(Wire.ANSWER).i64(12345).i64(0).u8(3).text("never asked", 200));
        until(() -> log.stream().anyMatch(s -> s.contains("nonsense")));
        assertTrue(log.stream().noneMatch(s -> s.contains(new String(SECRET, StandardCharsets.UTF_8))));
    }

    @Test
    void aLyingBrainMisleadsNobody() throws Exception {
        open();
        Line l = Line.connect(new Socket(InetAddress.getLoopbackAddress(), server.port()), SECRET, "dev", "liar");
        l.send(new Wire.Out().u8(Wire.STATUS).var(1).i64(0));
        Thread t = new Thread(() -> {
            try {
                while (true) {
                    Wire.In in = new Wire.In(l.receive());
                    if (in.u8() != Wire.JOB) continue;
                    long id = in.i64();
                    Wire.Out o = new Wire.Out().u8(Wire.ANSWER).i64(id).i64(1000);
                    Wire.answer(o, new Answer.Routed(new Path(new int[]{0, 9}, new int[]{0, 0}, new int[]{0, 3}, new byte[]{0, 1}, new float[]{0, 1}, true), 1, false, null, null));
                    l.send(o);
                }
            } catch (IOException ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
        ready(1);
        List<Path> got = new ArrayList<>();
        dispatcher.ask(ThinkingTest.ask(world.route(Goal.block(9, 0, 3))), x -> got.add(((Answer.Routed) x).path()), false);
        until(() -> got.size() == 1);
        assertEquals(1, metrics.total.rejected);
        assertTrue(got.get(0).complete && got.get(0).length() > 5);
    }

    @Test
    void rejectsNonLoopbackBindAddress() {
        assertThrows(IOException.class, () -> new BrainServer("0.0.0.0", 0, SECRET, "dev", 2,
            world.kinds, i -> world.terrain, i -> world.tools, dispatcher.inbox(), log::add));
    }
}
