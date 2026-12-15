package dev.autisnautics.npc.path;

import java.util.Arrays;

/** Open-addressing long to int map with no boxing. Missing keys return -1. Values must be >= 0. */
public final class LongIntMap {
    private long[] keys;
    private int[] vals;
    private int size, mask;

    public LongIntMap(int capacity) {
        int cap = Integer.highestOneBit(Math.max(16, capacity) * 2 - 1);
        keys = new long[cap];
        vals = new int[cap];
        Arrays.fill(vals, -1);
        mask = cap - 1;
    }

    private static int hash(long k) {
        k ^= k >>> 33;
        k *= 0xff51afd7ed558ccdL;
        k ^= k >>> 33;
        return (int) k;
    }

    public int get(long k) {
        for (int i = hash(k) & mask; ; i = (i + 1) & mask) {
            int v = vals[i];
            if (v < 0) return -1;
            if (keys[i] == k) return v;
        }
    }

    public void put(long k, int v) {
        if ((size + 1) * 2 > keys.length) rehash();
        for (int i = hash(k) & mask; ; i = (i + 1) & mask) {
            if (vals[i] < 0) { keys[i] = k; vals[i] = v; size++; return; }
            if (keys[i] == k) { vals[i] = v; return; }
        }
    }

    public void clear() {
        if (size > 0) { Arrays.fill(vals, -1); size = 0; }
    }

    private void rehash() {
        long[] ok = keys;
        int[] ov = vals;
        keys = new long[ok.length * 2];
        vals = new int[ok.length * 2];
        Arrays.fill(vals, -1);
        mask = keys.length - 1;
        size = 0;
        for (int i = 0; i < ok.length; i++) if (ov[i] >= 0) put(ok[i], ov[i]);
    }
}
