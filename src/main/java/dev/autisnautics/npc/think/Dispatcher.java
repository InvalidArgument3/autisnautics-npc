package dev.autisnautics.npc.think;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Gives the bots' questions to runners and their answers back. Everything here happens on the server thread; runners
 * only put answers into the inbox, which needs no lock.
 * <p>
 * Remote runners come first, least loaded first, and the local threads take what is left. A question whose runner is
 * lost, too slow or wrong goes to the local threads.
 */
public final class Dispatcher {
    /** What an answer is asked with. Called again when a runner found that it needs to know more. */
    public interface Question {
        /**
         * @param sections what earlier rounds were missing, besides what the question itself asks for
         * @param chunks   the chunks whose land rights they were missing
         * @param last     no more rounds
         */
        Job job(long[] sections, long[] chunks, boolean last);

        /** Whether another computer may answer it. */
        default boolean remote() {
            return true;
        }
    }

    /** Sees to it that snapshots are there. */
    public interface Supplies {
        /** Takes snapshots of {@code keys} from index {@code from} on while there is time this tick. Returns the first one not done. */
        int fetch(int terrain, long[] keys, int from);
    }

    public record Done(long id, Runner by, Answer answer, long began, long nanos) {}

    private static final int MAX_ROUNDS = 5, MAX_REMOTE_ROUNDS = 3;
    private static final long MAX_PASSED_OVER = 2_000_000_000L;

    /** A question on its way. */
    public static final class Ask {
        final Question question;
        final Consumer<Answer> then;
        final boolean low;
        final long asked = System.nanoTime();
        @Nullable Job job;
        int fetched, rounds;
        long[] sections = new long[0], chunks = new long[0];
        boolean localOnly, over, started;
        @Nullable Job.Route unchecked; // the route a remote's path is being checked for
        int checkedNodes;
        @Nullable Runner runner;
        String source = "local";
        long id, sent;

        public String source() {
            return source;
        }

        Ask(Question question, Consumer<Answer> then, boolean low) {
            this.question = question;
            this.then = then;
            this.low = low;
        }
    }

    private final Metrics metrics;
    private final Supplies supplies;
    private final ConcurrentLinkedQueue<Done> inbox = new ConcurrentLinkedQueue<>();
    private final ArrayDeque<Ask> waiting = new ArrayDeque<>(), low = new ArrayDeque<>();
    private final Map<Long, Ask> running = new LinkedHashMap<>();
    private final Map<Runner, Integer> load = new java.util.IdentityHashMap<>();
    private final List<Runner> remotes = new ArrayList<>();
    private final Map<Runner, Long> resting = new java.util.IdentityHashMap<>();
    @Nullable private Runner local;
    private long nextId = 1;
    private long timeoutNanos = 1_000_000_000L;
    private int turn;

    public Dispatcher(Metrics metrics, Supplies supplies) {
        this.metrics = metrics;
        this.supplies = supplies;
    }

    /** Where runners put their answers. Any thread. */
    public Consumer<Done> inbox() {
        return inbox::add;
    }

    /** No answer is waiting to be collected. */
    public boolean inboxEmpty() {
        return inbox.isEmpty();
    }

    public void local(Runner r) {
        local = r;
    }

    public void timeoutMillis(int ms) {
        timeoutNanos = ms * 1_000_000L;
    }

    public void addRemote(Runner r) {
        remotes.add(r);
    }

    public List<Runner> remotes() {
        return remotes;
    }

    /** @param low let others go first when there is a queue */
    public Ask ask(Question q, Consumer<Answer> then, boolean low) {
        Ask a = new Ask(q, then, low);
        boolean first = waiting.isEmpty() && this.low.isEmpty();
        (low ? this.low : waiting).add(a);
        if (first) dispatch();
        return a;
    }

    /** The answer is not wanted any more. */
    public void cancel(@Nullable Ask a) {
        if (a == null || a.over) return;
        a.over = true;
        if (a.runner != null) {
            if (running.get(a.id) == a) forget(a);
        } else (a.low ? low : waiting).remove(a);
    }

    private void forget(Ask a) {
        running.remove(a.id);
        load.merge(a.runner, -1, Integer::sum);
        a.runner = null;
    }

    public int queued() {
        return waiting.size() + low.size();
    }

    public int running() {
        return running.size();
    }

    public int running(Runner r) {
        return load.getOrDefault(r, 0);
    }

    /** Once per server tick, after the snapshots have been brought up to date. */
    public void tick() {
        for (Done d; (d = inbox.poll()) != null; ) receive(d);
        for (Iterator<Runner> it = remotes.iterator(); it.hasNext(); ) {
            Runner r = it.next();
            if (r.alive()) continue;
            it.remove();
            resting.remove(r);
            takeBack(r, 0);
            load.remove(r);
        }
        if (!remotes.isEmpty() && ++turn % 5 == 0) {
            long now = System.nanoTime();
            for (Runner r : remotes) {
                if (takeBack(r, now - timeoutNanos)) resting.put(r, now + 5 * timeoutNanos); // give it time to catch up
            }
        }
        dispatch();
    }

    /** Local threads take over what this runner was given before that time (0: at any time) and has not answered. */
    private boolean takeBack(Runner r, long before) {
        List<Ask> late = new ArrayList<>();
        for (Ask a : running.values()) if (a.runner == r && (before == 0 || a.sent - before < 0)) late.add(a);
        for (int i = late.size() - 1; i >= 0; i--) {
            Ask a = late.get(i);
            metrics.fallback();
            forget(a);
            a.localOnly = true;
            (a.low ? low : waiting).addFirst(a);
        }
        return !late.isEmpty();
    }

    private void receive(Done d) {
        Ask a = running.get(d.id);
        if (a == null || a.runner != d.by) return; // cancelled, or given to somebody else since
        forget(a);
        if (d.by.trusted()) metrics.busy(d.nanos);
        if (a.unchecked == null) a.source = d.by.name();
        if (!a.started) {
            a.started = true;
            metrics.waited(d.began - a.asked);
        }
        switch (d.answer) {
            case Answer.Need n -> {
                a.sections = add(a.sections, n.sections());
                a.chunks = add(a.chunks, n.chunks());
                a.rounds++;
                a.job = null;
                if (!d.by.trusted() && a.rounds >= MAX_REMOTE_ROUNDS) a.localOnly = true; // every round costs a trip
                (a.low ? low : waiting).addFirst(a);
            }
            case Answer.Broken b when !d.by.trusted() || a.unchecked != null -> { // a remote was wrong, or its path was
                metrics.rejected();
                a.unchecked = null;
                a.localOnly = true;
                a.job = null;
                (a.low ? low : waiting).addFirst(a);
            }
            case Answer.Routed r when !d.by.trusted() && r.path() != null -> {
                a.unchecked = (Job.Route) a.job;
                a.checkedNodes = r.nodes();
                a.job = Job.Check.of(a.unchecked, r.path());
                a.fetched = 0;
                a.localOnly = true;
                metrics.searched(r.path().complete ? Metrics.End.FOUND : Metrics.End.PARTIAL, d.nanos, r.nodes());
                waiting.addFirst(a);
            }
            case Answer.Routed r when a.unchecked != null && r.path() != null && r.path().length() < ((Job.Check) a.job).path().length() -> {
                metrics.stale(); // true once, but the world has moved on since the remote last heard of it
                a.unchecked = null;
                a.job = null;
                (a.low ? low : waiting).addFirst(a);
            }
            default -> {
                a.over = true;
                if (d.answer instanceof Answer.Routed r && a.unchecked == null) {
                    metrics.searched(r.path() == null ? Metrics.End.FAILED : r.path().complete ? Metrics.End.FOUND : Metrics.End.PARTIAL, d.nanos, r.nodes());
                } else if (d.answer instanceof Answer.Found) {
                    metrics.scanned();
                }
                a.then.accept(d.answer);
            }
        }
    }

    private static long[] add(long[] a, long[] b) {
        long[] c = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }

    private void dispatch() {
        Ask first = low.peek(); // others go first, but not forever
        if (first != null && System.nanoTime() - first.asked > MAX_PASSED_OVER) give(low);
        while (give(waiting)) { }
        if (waiting.isEmpty()) while (give(low)) { }
    }

    /** Hands out the first of a queue. False if there is none, nobody to take it, or no time left for snapshots. */
    private boolean give(ArrayDeque<Ask> queue) {
        Ask a = queue.peek();
        if (a == null) return false;
        Runner r = pick(!a.localOnly && a.question.remote());
        if (r == null) return false;
        if (a.job == null) {
            a.job = a.question.job(a.sections, a.chunks, a.rounds >= MAX_ROUNDS);
            a.fetched = 0;
        }
        a.fetched = supplies.fetch(a.job.terrain(), a.job.sections(), a.fetched);
        if (a.fetched < a.job.sections().length) return false;
        if (a.job instanceof Job.Scan && a.fetched > 0) { // the wanted blocks may be of kinds first met in these sections
            a.job = a.question.job(a.sections, a.chunks, a.rounds >= MAX_ROUNDS);
        }
        queue.poll();
        a.id = nextId++;
        a.runner = r;
        a.sent = System.nanoTime();
        running.put(a.id, a);
        load.merge(r, 1, Integer::sum);
        r.start(a.id, a.job);
        return true;
    }

    @Nullable
    private Runner pick(boolean anywhere) {
        Runner best = null;
        double least = 1;
        if (anywhere) {
            long now = System.nanoTime();
            for (Runner r : remotes) {
                if (!r.alive() || resting.containsKey(r) && now - resting.get(r) < 0) continue;
                double l = (double) running(r) / Math.max(1, r.capacity());
                if (l < least) {
                    least = l;
                    best = r;
                }
            }
        }
        return best != null ? best : local != null && running(local) < local.capacity() ? local : null;
    }
}
