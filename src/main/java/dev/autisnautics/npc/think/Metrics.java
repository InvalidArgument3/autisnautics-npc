package dev.autisnautics.npc.think;

import java.util.Arrays;
import java.util.Locale;

/**
 * Where the bots' time goes. Written on the server thread only (workers hand their figures over with their results), so
 * plain fields do. Totals count up from the start; {@link Window}s of ten seconds give percentiles and rates.
 */
public final class Metrics {
    /** Parts of the server thread's work for bots. Those with a parent are part of it, not on top. */
    public enum Part {
        PLAYER("player tick"), BRAIN("brain"), BODY("body (physics, pickup, food)"), TRACKING("tracking"), MANAGER("bookkeeping"),
        PATHS("paths (server thread)"), BLOCK_SCAN("block scans"), TARGETS("target choice"), SNAPSHOTS("snapshots"), CHECKS("result checks");

        public final String label;

        Part(String label) {
            this.label = label;
        }

        /** Already counted in the brain's time. */
        public boolean inBrain() {
            return this == BLOCK_SCAN || this == TARGETS;
        }

        /** Already counted in another part's time. */
        public boolean nested() {
            return inBrain() || this == SNAPSHOTS || this == CHECKS;
        }
    }

    /** How a search ended. CANCELLED: the bot wanted something else before it was done. */
    public enum End { FOUND, PARTIAL, FAILED, CANCELLED }

    /** Durations in powers of two of a microsecond. */
    public static final class Histogram {
        private final int[] buckets = new int[32];
        private int n;
        private long sum, max;

        public void add(long nanos) {
            long us = Math.max(0, nanos / 1000);
            buckets[Math.min(31, 64 - Long.numberOfLeadingZeros(us))]++;
            n++;
            sum += us;
            max = Math.max(max, us);
        }

        public int count() {
            return n;
        }

        public double meanMillis() {
            return n == 0 ? 0 : sum / 1000.0 / n;
        }

        public double maxMillis() {
            return max / 1000.0;
        }

        /** Upper edge of the bucket the quantile falls in, so at most twice too high. */
        public double millis(double quantile) {
            if (n == 0) return 0;
            long want = (long) Math.ceil(quantile * n), seen = 0;
            for (int i = 0; i < 32; i++) {
                seen += buckets[i];
                if (seen >= want) return Math.min(max, 1L << i) / 1000.0;
            }
            return max / 1000.0;
        }
    }

    /** One stretch of time. */
    public static final class Window {
        public final long[] partNanos = new long[Part.values().length];
        public final long[] ends = new long[End.values().length];
        public final Histogram wait = new Histogram(), search = new Histogram();
        public long began = System.nanoTime(), ended;
        public long ticks, botTicks, reducedTicks, submitted, nodes, queueSum, queueMax, busyNanos;
        public long shared, backedOff, stale, rejected, fallbacks, snapshots, scans;

        public double seconds() {
            return Math.max(1e-3, ((ended == 0 ? System.nanoTime() : ended) - began) / 1e9);
        }

        public double perTickMillis(Part p) {
            return ticks == 0 ? 0 : partNanos[p.ordinal()] / 1e6 / ticks;
        }

        public double botMillisPerTick() {
            double sum = 0;
            for (Part p : Part.values()) if (!p.nested()) sum += perTickMillis(p);
            return sum;
        }

        public long finished() {
            return Arrays.stream(ends).sum() - ends[End.CANCELLED.ordinal()];
        }
    }

    private static final int WINDOW_TICKS = 200;

    public final Window total = new Window();
    private Window now = new Window(), last = now;

    /** Adds the time since {@code start}. Returns the present time, for the next part to start from. */
    public long part(Part p, long start) {
        long t = System.nanoTime();
        total.partNanos[p.ordinal()] += t - start;
        now.partNanos[p.ordinal()] += t - start;
        return t;
    }

    public void submitted() { total.submitted++; now.submitted++; }
    /** @param reduced some of what a player does each tick is left out, or all of it */
    public void botTick(boolean reduced) {
        total.botTicks++;
        now.botTicks++;
        if (!reduced) return;
        total.reducedTicks++;
        now.reducedTicks++;
    }
    public void shared() { total.shared++; now.shared++; }
    public void backedOff() { total.backedOff++; now.backedOff++; }
    public void stale() { total.stale++; now.stale++; }
    public void rejected() { total.rejected++; now.rejected++; }
    public void fallback() { total.fallbacks++; now.fallbacks++; }
    public void snapshot() { total.snapshots++; now.snapshots++; }
    public void scanned() { total.scans++; now.scans++; }
    public void cancelled() { total.ends[End.CANCELLED.ordinal()]++; now.ends[End.CANCELLED.ordinal()]++; }

    public void busy(long nanos) {
        total.busyNanos += nanos;
        now.busyNanos += nanos;
    }

    public void waited(long nanos) {
        total.wait.add(nanos);
        now.wait.add(nanos);
    }

    public void searched(End end, long nanos, long nodes) {
        for (Window w : new Window[]{total, now}) {
            w.ends[end.ordinal()]++;
            w.search.add(nanos);
            w.nodes += nodes;
        }
    }

    /** Once per server tick. */
    public void tick(int queued) {
        for (Window w : new Window[]{total, now}) {
            w.ticks++;
            w.queueSum += queued;
            w.queueMax = Math.max(w.queueMax, queued);
        }
        if (now.ticks >= WINDOW_TICKS) {
            now.ended = System.nanoTime();
            last = now;
            now = new Window();
        }
    }

    /** The last complete ten seconds. */
    public Window recent() {
        return last;
    }

    /** One line of JSON: totals for whoever wants rates over their own intervals, percentiles of the last window. */
    public String json(int queued, String extra) {
        StringBuilder sb = new StringBuilder("{");
        Window t = total, r = last;
        sb.append(String.format(Locale.ROOT, "\"ticks\":%d,\"botTicks\":%d,\"reducedTicks\":%d,\"queued\":%d,\"queueAvg\":%.1f,\"queueMax\":%d",
            t.ticks, t.botTicks, t.reducedTicks, queued, r.ticks == 0 ? 0 : (double) r.queueSum / r.ticks, r.queueMax));
        sb.append(String.format(Locale.ROOT, ",\"submitted\":%d,\"nodes\":%d,\"busyMs\":%.1f", t.submitted, t.nodes, t.busyNanos / 1e6));
        for (End e : End.values()) sb.append(",\"").append(e.name().toLowerCase(Locale.ROOT)).append("\":").append(t.ends[e.ordinal()]);
        sb.append(String.format(Locale.ROOT, ",\"waitMs\":[%.2f,%.2f,%.2f,%.2f],\"searchMs\":[%.3f,%.3f,%.3f,%.3f]",
            r.wait.meanMillis(), r.wait.millis(0.5), r.wait.millis(0.95), r.wait.maxMillis(),
            r.search.meanMillis(), r.search.millis(0.5), r.search.millis(0.95), r.search.maxMillis()));
        sb.append(String.format(Locale.ROOT, ",\"shared\":%d,\"backedOff\":%d,\"stale\":%d,\"rejected\":%d,\"fallbacks\":%d,\"snapshots\":%d,\"scans\":%d",
            t.shared, t.backedOff, t.stale, t.rejected, t.fallbacks, t.snapshots, t.scans));
        sb.append(",\"partMs\":{");
        for (Part p : Part.values()) {
            if (p.ordinal() > 0) sb.append(',');
            sb.append(String.format(Locale.ROOT, "\"%s\":%.1f", p.name().toLowerCase(Locale.ROOT), t.partNanos[p.ordinal()] / 1e6));
        }
        return sb.append('}').append(extra).append('}').toString();
    }
}
