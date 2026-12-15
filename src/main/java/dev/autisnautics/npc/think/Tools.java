package dev.autisnautics.npc.think;

import java.util.Arrays;

/**
 * What a bot's tools do to each kind of block. Bots with the same tools share one. Filled in by one thread, for every
 * kind before a snapshot with that kind is published.
 */
public final class Tools {
    public final int id;
    private volatile float[] ticks = new float[256];
    private volatile int size;

    public Tools(int id) {
        this.id = id;
    }

    /** @param breakTicks ticks to break one, infinite if it would take too long; negative if it yields nothing */
    public void add(float breakTicks) {
        int n = size;
        if (n == ticks.length) ticks = Arrays.copyOf(ticks, n * 2);
        ticks[n] = breakTicks;
        size = n + 1;
    }

    public int size() {
        return size;
    }

    public float breakTicks(int kind) {
        return Math.abs(ticks[kind]);
    }

    /** Whether breaking it gives its drops. */
    public boolean harvests(int kind) {
        return ticks[kind] > 0;
    }

    /** As given to {@link #add}. */
    public float raw(int kind) {
        return ticks[kind];
    }
}
