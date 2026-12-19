package dev.autisnautics.npc.remote;

import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Job;
import dev.autisnautics.npc.think.Kinds;
import dev.autisnautics.npc.think.Runner;
import dev.autisnautics.npc.think.Section;
import dev.autisnautics.npc.think.Terrain;
import dev.autisnautics.npc.think.Tools;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * A brain process on the other end of a {@link Line}. The server thread only puts jobs into a queue; a writing thread
 * sends them, with whatever the brain has not seen yet of the world, and a reading thread takes the answers.
 */
public final class RemoteRunner implements Runner {
    /** Jobs at hand per thread of the brain: what it can do while a message goes there and back and a tick goes by. */
    private static final int AHEAD = 8, MAX_THREADS = 256;
    private static final int BATCH = 64, SWEEP_MILLIS = 1000;

    private record Task(long id, Job job) {}

    private final Line line;
    private final String name;
    private final Kinds kinds;
    private final IntFunction<Terrain> terrains;
    private final IntFunction<Tools> tools;
    private final Consumer<Dispatcher.Done> inbox;
    private final Consumer<String> log;
    private final ConcurrentLinkedQueue<Task> tasks = new ConcurrentLinkedQueue<>();
    private final Semaphore ready = new Semaphore(0);
    private record OpenJob(Job job, long sentNanos) {}
    private static final long STALE_OPEN_NANOS = TimeUnit.SECONDS.toNanos(60);

    private final Map<Long, OpenJob> open = new ConcurrentHashMap<>();
    private volatile boolean gone;
    private volatile int threads;
    public volatile long cpuMillis, answered;

    // what the brain knows; the writing thread's business
    private int sentKinds = 2;
    private final Map<Integer, Integer> sentTools = new HashMap<>();
    private final Map<Integer, Map<Long, Long>> sentSections = new HashMap<>();

    RemoteRunner(Line line, String name, Kinds kinds, IntFunction<Terrain> terrains, IntFunction<Tools> tools, Consumer<Dispatcher.Done> inbox, Consumer<String> log) {
        this.line = line;
        this.name = name;
        this.kinds = kinds;
        this.terrains = terrains;
        this.tools = tools;
        this.inbox = inbox;
        this.log = log;
    }

    /** Reads until the connection ends. Starts the writing thread. */
    void run() {
        Thread writer = new Thread(this::write, "NPC brain " + name + " out");
        writer.setDaemon(true);
        writer.start();
        String why = "hung up";
        try {
            while (!gone) read(new Wire.In(line.receive()));
        } catch (Wire.Malformed e) {
            why = "sent nonsense: " + e.getMessage();
        } catch (IOException e) {
            why = e.getMessage() == null ? "hung up" : e.getMessage();
        } catch (RuntimeException | OutOfMemoryError e) {
            why = e.toString();
        } finally {
            boolean first = !gone;
            stop();
            if (first) log.accept("brain " + name + " is gone (" + why + "); the server's own threads take over");
        }
    }

    private void read(Wire.In in) {
        switch ((byte) in.u8()) {
            case Wire.ANSWER -> {
                long id = in.i64(), nanos = in.i64();
                OpenJob entry = open.remove(id);
                Job asked = entry == null ? null : entry.job;
                Answer a = Wire.answer(in, asked, kinds.size());
                in.end();
                if (asked == null) throw new Wire.Malformed("answer to a question that was not asked");
                nanos = Math.max(0, Math.min(nanos, TimeUnit.MINUTES.toNanos(1)));
                answered++;
                inbox.accept(new Dispatcher.Done(id, this, a, System.nanoTime() - nanos, nanos));
            }
            case Wire.STATUS -> {
                int n = in.var();
                long cpu = in.i64();
                in.end();
                if (n < 1 || n > MAX_THREADS) throw new Wire.Malformed("impossible number of threads");
                cpuMillis = cpu;
                threads = n;
            }
            default -> throw new Wire.Malformed("unknown message");
        }
    }

    // ------------------------------------------------------------------ the writing thread

    private void write() {
        try {
            long swept = System.nanoTime();
            while (!gone) {
                boolean some = ready.tryAcquire(SWEEP_MILLIS, TimeUnit.MILLISECONDS);
                Task t = some ? tasks.poll() : null;
                if (t != null) send(t);
                if (System.nanoTime() - swept > SWEEP_MILLIS * 1_000_000L) {
                    swept = System.nanoTime();
                    sweep();
                    line.send(new Wire.Out().u8(Wire.PING));
                }
            }
        } catch (InterruptedException | IOException e) {
            line.close(); // the reading thread says what there is to say
        } catch (RuntimeException | OutOfMemoryError e) {
            log.accept("brain " + name + ": cannot send: " + e);
            line.close();
        }
    }

    private void send(Task t) throws IOException {
        Terrain terrain = terrains.apply(t.job.terrain());
        if (terrain == null) return;
        long[] keys = t.job instanceof Job.Scan s ? nearby(s, terrain) : t.job.sections();
        sections(terrain, keys);
        tools(t.job instanceof Job.Route r ? r.tools() : ((Job.Scan) t.job).tools());
        Wire.Out o = new Wire.Out().u8(Wire.JOB).i64(t.id);
        Wire.job(o, t.job);
        line.send(o);
    }

    /** All of the area that there are snapshots of: a scan does not know beforehand how far it has to look. */
    private static long[] nearby(Job.Scan s, Terrain t) {
        int r = s.radius() + 1;
        int x0 = s.x() - r >> 4, x1 = s.x() + r >> 4, z0 = s.z() - r >> 4, z1 = s.z() + r >> 4;
        int y0 = (s.column() ? t.minY : Math.max(t.minY, s.y() - r)) >> 4, y1 = Math.min(t.maxY - 1, s.y() + r) >> 4;
        long[] keys = Arrays.copyOf(s.sections(), s.sections().length + (x1 - x0 + 1) * (z1 - z0 + 1) * Math.max(0, y1 - y0 + 1));
        int n = s.sections().length;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) keys[n++] = Section.key(x, y, z);
        return keys;
    }

    private void sections(Terrain t, long[] keys) throws IOException {
        Map<Long, Long> sent = sentSections.get(t.id);
        if (sent == null) {
            sentSections.put(t.id, sent = new HashMap<>());
            line.send(new Wire.Out().u8(Wire.TERRAIN).var(t.id).i32(t.minY).i32(t.maxY));
        }
        Wire.Out batch = null;
        int n = 0;
        for (long key : keys) {
            Section s = t.get(key);
            if (s == null) continue;
            Long had = sent.get(key);
            if (had != null && had == s.stamp) continue;
            if (batch == null) batch = new Wire.Out().u8(Wire.SECTIONS).var(t.id);
            Wire.section(batch, key, s);
            sent.put(key, s.stamp);
            if (++n == BATCH) {
                kinds();
                line.send(batch);
                batch = null;
                n = 0;
            }
        }
        if (batch != null) {
            kinds();
            line.send(batch);
        }
    }

    /** New sorts of blocks, before the first section that has them. */
    private void kinds() throws IOException {
        int size = kinds.size();
        if (size == sentKinds) return;
        Wire.Out o = new Wire.Out().u8(Wire.KINDS).var(sentKinds).var(size - sentKinds);
        for (int k = sentKinds; k < size; k++) o.u8(kinds.type(k)).var(kinds.flags(k));
        line.send(o);
        sentKinds = size;
    }

    private void tools(int id) throws IOException {
        Tools t = tools.apply(id);
        if (t == null) return;
        int from = sentTools.getOrDefault(id, 0), size = t.size();
        if (from == size) return;
        Wire.Out o = new Wire.Out().u8(Wire.TOOLS).var(id).var(from).var(size - from);
        for (int k = from; k < size; k++) o.f32(t.raw(k));
        line.send(o);
        sentTools.put(id, size);
    }

    /** Brings what the brain has up to date, and lets it forget what the server has forgotten. */
    private void sweep() throws IOException {
        long now = System.nanoTime();
        open.entrySet().removeIf(e -> now - e.getValue().sentNanos > STALE_OPEN_NANOS);
        for (Map.Entry<Integer, Map<Long, Long>> e : sentSections.entrySet()) {
            Terrain t = terrains.apply(e.getKey());
            long[] changed = new long[16], lost = new long[16];
            int n = 0, m = 0;
            for (Iterator<Map.Entry<Long, Long>> it = e.getValue().entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Long, Long> had = it.next();
                Section s = t == null ? null : t.get(had.getKey());
                if (s == null && m < Wire.MAX_SECTIONS) {
                    if (m == lost.length) lost = Arrays.copyOf(lost, m * 2);
                    lost[m++] = had.getKey();
                    it.remove();
                } else if (s != null && s.stamp != had.getValue()) {
                    if (n == changed.length) changed = Arrays.copyOf(changed, n * 2);
                    changed[n++] = had.getKey();
                }
            }
            if (m > 0) line.send(new Wire.Out().u8(Wire.FORGET).var(e.getKey()).longs(Arrays.copyOf(lost, m)));
            if (n > 0) sections(t, Arrays.copyOf(changed, n));
        }
    }

    // ------------------------------------------------------------------ for the server thread

    @Override
    public void start(long id, Job job) {
        open.put(id, new OpenJob(job, System.nanoTime()));
        tasks.add(new Task(id, job));
        ready.release();
    }

    @Override
    public int capacity() {
        return threads * AHEAD;
    }

    /** It has told us about itself. */
    boolean known() {
        return threads > 0;
    }

    public int threads() {
        return threads;
    }

    @Override
    public boolean alive() {
        return !gone;
    }

    @Override
    public boolean trusted() {
        return false;
    }

    @Override
    public String name() {
        return name;
    }

    public long bytesIn() {
        return line.bytesIn;
    }

    public long bytesOut() {
        return line.bytesOut;
    }

    void stop() {
        gone = true;
        ready.release();
        line.close();
    }
}
