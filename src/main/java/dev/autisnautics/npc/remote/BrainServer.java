package dev.autisnautics.npc.remote;

import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Kinds;
import dev.autisnautics.npc.think.Terrain;
import dev.autisnautics.npc.think.Tools;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/** Waits for brain processes to connect, and turns each that knows the secret into a {@link RemoteRunner}. */
public final class BrainServer {
    private static final int HELLO_MILLIS = 5000, SILENCE_MILLIS = 10000, MAX_STRANGERS = 8;

    private final ServerSocket listener;
    private final byte[] secret;
    private final String version;
    private final int max;
    private final Kinds kinds;
    private final IntFunction<Terrain> terrains;
    private final IntFunction<Tools> tools;
    private final Consumer<Dispatcher.Done> inbox;
    private final Consumer<String> log;
    private final ConcurrentLinkedQueue<RemoteRunner> joined = new ConcurrentLinkedQueue<>();
    private final List<RemoteRunner> all = new CopyOnWriteArrayList<>();
    private final AtomicInteger strangers = new AtomicInteger();
    private final AtomicInteger count = new AtomicInteger();
    private long lastComplaint;
    private volatile boolean stopped;

    public BrainServer(String address, int port, byte[] secret, String version, int max, Kinds kinds, IntFunction<Terrain> terrains, IntFunction<Tools> tools,
                       Consumer<Dispatcher.Done> inbox, Consumer<String> log) throws IOException {
        if (secret.length < Line.MIN_SECRET) throw new IOException("the secret is too short");
        this.secret = secret.clone();
        this.version = version;
        this.max = max;
        this.kinds = kinds;
        this.terrains = terrains;
        this.tools = tools;
        this.inbox = inbox;
        this.log = log;
        InetAddress bind = InetAddress.getByName(address);
        if (!bind.isLoopbackAddress()) throw new IOException("brain listener requires loopback address; use SSH forwarding");
        listener = new ServerSocket();
        listener.setReuseAddress(true);
        try {
            listener.bind(new InetSocketAddress(bind, port), MAX_STRANGERS);
        } catch (IOException e) {
            listener.close();
            throw e;
        }
        Thread t = new Thread(this::listen, "NPC brain listener");
        t.setDaemon(true);
        t.start();
    }

    public int port() {
        return listener.getLocalPort();
    }

    private void listen() {
        while (!stopped) {
            try {
                Socket s = listener.accept();
                if (strangers.incrementAndGet() > MAX_STRANGERS) {
                    strangers.decrementAndGet();
                    s.close();
                    continue;
                }
                Thread t = new Thread(() -> meet(s), "NPC brain in");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (stopped) return;
                complain("cannot accept a connection: " + e.getMessage());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException i) {
                    return;
                }
            }
        }
    }

    private void meet(Socket s) {
        RemoteRunner r = null;
        boolean counted = false;
        try {
            s.setSoTimeout(HELLO_MILLIS);
            // a deadline for the whole of it: one byte at a time must not keep a place for long
            Thread me = Thread.currentThread();
            Thread guard = new Thread(() -> {
                try {
                    Thread.sleep(2 * HELLO_MILLIS);
                    s.close();
                } catch (InterruptedException | IOException ignored) {
                }
            }, "NPC brain hello timeout");
            guard.setDaemon(true);
            guard.start();
            Line line;
            try {
                counted = count.incrementAndGet() <= max;
                if (!counted) count.decrementAndGet();
                line = Line.accept(s, secret, version, counted);
            } finally {
                guard.interrupt();
                strangers.decrementAndGet();
            }
            s.setSoTimeout(SILENCE_MILLIS);
            r = new RemoteRunner(line, line.peer + "-" + s.getPort(), kinds, terrains, tools, inbox, log);
            all.add(r);
            if (stopped) return;
            me.setName("NPC brain " + r.name() + " in");
            log.accept("brain " + r.name() + " connected from " + s.getInetAddress().getHostAddress());
            joined.add(r);
            r.run();
        } catch (IOException | RuntimeException e) {
            complain("turned away a connection from " + s.getInetAddress().getHostAddress() + ": " + e.getMessage());
        } finally {
            if (counted) count.decrementAndGet();
            if (r != null) {
                r.stop();
                all.remove(r);
            }
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** Whoever knocks all the time must not fill the log. */
    private synchronized void complain(String what) {
        long now = System.nanoTime();
        if (lastComplaint != 0 && now - lastComplaint < 5_000_000_000L) return;
        lastComplaint = now;
        log.accept(what);
    }

    /** Server thread: hands those that are new to the dispatcher. */
    public void tick(Dispatcher to) {
        for (RemoteRunner r; (r = joined.poll()) != null; ) to.addRemote(r);
    }

    public List<RemoteRunner> brains() {
        return all;
    }

    public void stop() {
        stopped = true;
        try {
            listener.close();
        } catch (IOException ignored) {
        }
        for (RemoteRunner r : all) r.stop();
    }
}
