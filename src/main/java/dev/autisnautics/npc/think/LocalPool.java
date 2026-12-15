package dev.autisnautics.npc.think;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** The server's own worker threads. Handing over a job takes no lock that a worker could hold. */
public final class LocalPool implements Runner {
    /** Jobs at hand per thread: enough to keep it busy until the server thread looks in again, a tick later. */
    private static final int AHEAD = 8;

    private record Task(long id, Job job) {}

    private final ConcurrentLinkedQueue<Task> tasks = new ConcurrentLinkedQueue<>();
    private final Semaphore ready = new Semaphore(0);
    private final Thread[] threads;
    private volatile boolean stopped;

    public LocalPool(int count, Supplier<Thinker> thinkers, Consumer<Dispatcher.Done> inbox) {
        threads = new Thread[count];
        for (int i = 0; i < count; i++) {
            Thinker thinker = thinkers.get();
            threads[i] = new Thread(() -> work(thinker, inbox), "NPC worker " + (i + 1));
            threads[i].setDaemon(true);
            threads[i].setPriority(Thread.NORM_PRIORITY - 1);
            threads[i].start();
        }
    }

    private void work(Thinker thinker, Consumer<Dispatcher.Done> inbox) {
        while (!stopped) {
            try {
                ready.acquire();
            } catch (InterruptedException e) {
                return;
            }
            Task t = tasks.poll();
            if (t == null) continue;
            long began = System.nanoTime();
            Answer a;
            try {
                a = thinker.answer(t.job);
            } catch (Throwable e) { // out of memory and the like: the bot must not wait forever
                a = new Answer.Broken(e.toString());
            }
            inbox.accept(new Dispatcher.Done(t.id, this, a, began, System.nanoTime() - began));
        }
    }

    @Override
    public void start(long id, Job job) {
        tasks.add(new Task(id, job));
        ready.release();
    }

    @Override
    public int capacity() {
        return threads.length * AHEAD;
    }

    @Override
    public boolean alive() {
        return !stopped;
    }

    @Override
    public boolean trusted() {
        return true;
    }

    @Override
    public String name() {
        return "local";
    }

    public int threads() {
        return threads.length;
    }

    public void stop() {
        stopped = true;
        for (Thread t : threads) t.interrupt();
    }
}
