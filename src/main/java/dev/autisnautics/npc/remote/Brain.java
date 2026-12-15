package dev.autisnautics.npc.remote;

import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Job;
import dev.autisnautics.npc.think.Kinds;
import dev.autisnautics.npc.think.Section;
import dev.autisnautics.npc.think.Terrain;
import dev.autisnautics.npc.think.Thinker;
import dev.autisnautics.npc.think.Tools;

import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

/** One connection of a brain process to a server: keeps a copy of what the server sends of the world, and answers its questions. */
final class Brain {
    private static final int SILENCE_MILLIS = 10000, STATUS_MILLIS = 1000, MAX_WAITING = 1 << 14;

    private record Task(long id, Job job) {}

    private final Line line;
    private final int threads;
    private final Kinds kinds = new Kinds();
    private final ConcurrentHashMap<Integer, Terrain> terrains = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Tools> tools = new ConcurrentHashMap<>();
    private final LinkedBlockingQueue<Task> tasks = new LinkedBlockingQueue<>(MAX_WAITING);
    private final LinkedBlockingQueue<Wire.Out> out = new LinkedBlockingQueue<>();
    private volatile boolean over;
    volatile long answered;

    /** Connects and says hello; {@link Line.Refused} if there is no point in trying again. */
    Brain(Socket socket, byte[] secret, String version, String name, int threads) throws IOException {
        socket.setSoTimeout(SILENCE_MILLIS);
        this.line = Line.connect(socket, secret, version, name);
        this.threads = threads;
    }

    /** Works until the connection ends, which it always does with an exception. */
    void run() throws IOException {
        for (int i = 0; i < threads; i++) start("worker " + (i + 1), this::work);
        start("status", this::status);
        start("out", this::write);
        try {
            while (true) read(new Wire.In(line.receive()));
        } catch (Wire.Malformed e) {
            throw new IOException("the server sent nonsense: " + e.getMessage());
        } finally {
            close();
        }
    }

    void close() {
        over = true;
        line.close();
    }

    private interface Work {
        void run() throws InterruptedException, IOException;
    }

    private void start(String name, Work work) {
        Thread t = new Thread(() -> {
            try {
                work.run();
            } catch (InterruptedException | IOException e) {
                close();
            }
        }, name);
        t.setDaemon(true);
        t.start();
    }

    private void read(Wire.In in) {
        switch ((byte) in.u8()) {
            case Wire.KINDS -> {
                if (in.var() != kinds.size()) throw new Wire.Malformed("kinds out of order");
                int n = in.count(Kinds.MAX - kinds.size(), 2);
                for (int i = 0; i < n; i++) kinds.add((byte) in.u8(), in.var());
            }
            case Wire.TOOLS -> {
                int id = in.index(1 << 16);
                Tools t = tools.computeIfAbsent(id, Tools::new);
                if (in.var() != t.size()) throw new Wire.Malformed("tools out of order");
                int n = in.count(Kinds.MAX - t.size(), 4);
                for (int i = 0; i < n; i++) t.add(in.f32());
            }
            case Wire.TERRAIN -> {
                int id = in.index(1 << 16);
                int low = in.i32(), high = in.i32();
                if (low >= high || (long) high - low > 1 << 13) throw new Wire.Malformed("impossible world");
                terrains.put(id, new Terrain(id, low, high));
            }
            case Wire.SECTIONS -> {
                Terrain t = terrain(in);
                while (in.left() > 0) t.put(in.i64(), Wire.section(in, kinds.size()));
            }
            case Wire.FORGET -> {
                Terrain t = terrain(in);
                for (long key : in.longs(Wire.MAX_SECTIONS)) t.remove(key);
            }
            case Wire.JOB -> {
                long id = in.i64();
                Job j = Wire.job(in);
                if (!tasks.offer(new Task(id, j))) throw new Wire.Malformed("too many jobs");
            }
            case Wire.PING -> { }
            default -> throw new Wire.Malformed("unknown message");
        }
        in.end();
    }

    private Terrain terrain(Wire.In in) {
        Terrain t = terrains.get(in.var());
        if (t == null) throw new Wire.Malformed("unknown world");
        return t;
    }

    private void work() throws InterruptedException {
        Thinker thinker = new Thinker(kinds, terrains::get, tools::get);
        while (!over) {
            Task t = tasks.poll(1, java.util.concurrent.TimeUnit.SECONDS);
            if (t == null) continue;
            long began = System.nanoTime();
            Answer a;
            try {
                a = thinker.answer(t.job);
            } catch (Throwable e) {
                a = new Answer.Broken(e.toString());
            }
            Wire.Out o = new Wire.Out().u8(Wire.ANSWER).i64(t.id).i64(System.nanoTime() - began);
            Wire.answer(o, a);
            answered++;
            out.add(o);
        }
    }

    private void status() throws InterruptedException {
        while (!over) {
            long cpu = ProcessHandle.current().info().totalCpuDuration().map(java.time.Duration::toMillis).orElse(0L);
            out.add(new Wire.Out().u8(Wire.STATUS).var(threads).i64(cpu));
            Thread.sleep(STATUS_MILLIS);
        }
    }

    private void write() throws InterruptedException, IOException {
        while (!over) {
            Wire.Out o = out.poll(1, java.util.concurrent.TimeUnit.SECONDS);
            if (o != null) line.send(o);
        }
    }

    int sections() {
        int n = 0;
        for (Terrain t : terrains.values()) n += t.size();
        return n;
    }
}
