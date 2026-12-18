package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.LongIntMap;

import java.util.Arrays;
import java.util.function.Supplier;

/**
 * 16x16x16 blocks as they were at one moment, as numbers of {@link Kinds}. Never changes: a change in the world makes a
 * new one with another {@link #stamp}. Unpacking is put off until some worker needs it, so that taking a snapshot costs
 * the server thread only the copy of the packed data.
 */
public final class Section {
    /** Stands for a section of a chunk that is not loaded. */
    public static final Section UNLOADED = new Section(0, new Cells(new char[]{(char) Kinds.UNLOADED}, null, null), false);

    /** @param small indexes into the palette; {@code wide} instead if there are more than 256 kinds, neither if there is one */
    public record Cells(char[] palette, byte[] small, char[] wide) {
        public int kind(int i) {
            if (palette.length == 1) return palette[0];
            return palette[small != null ? small[i] & 255 : wide[i]];
        }

        /** From one kind per cell. */
        public static Cells of(char[] kinds) {
            char[] palette = new char[16];
            int n = 0;
            LongIntMap index = new LongIntMap(32);
            char[] wide = new char[4096];
            int lastKind = -1, last = 0;
            for (int i = 0; i < 4096; i++) {
                int k = kinds[i];
                if (k != lastKind) {
                    lastKind = k;
                    last = index.get(k);
                    if (last < 0) {
                        if (n == palette.length) palette = Arrays.copyOf(palette, n * 2);
                        palette[n] = (char) k;
                        index.put(k, n);
                        last = n++;
                    }
                }
                wide[i] = (char) last;
            }
            palette = Arrays.copyOf(palette, n);
            if (n == 1) return new Cells(palette, null, null);
            if (n > 256) return new Cells(palette, null, wide);
            byte[] small = new byte[4096];
            for (int i = 0; i < 4096; i++) small[i] = (byte) wide[i];
            return new Cells(palette, small, null);
        }
    }

    /** Different for every snapshot taken, also of the same place. */
    public final long stamp;
    /** True when backed by a currently loaded chunk; false for remembered (previously known) or unloaded sections. */
    public final boolean live;
    private volatile Cells cells;
    private Supplier<Cells> packed;
    /** When it was last asked for, in ticks of the owner; only a hint for what to forget first. */
    public int used;
    /** When it was taken. */
    public int taken;

    public Section(long stamp, int kind) {
        this(stamp, new Cells(new char[]{(char) kind}, null, null), true);
    }

    public Section(long stamp, Cells cells) {
        this(stamp, cells, true);
    }

    public Section(long stamp, Cells cells, boolean live) {
        this.stamp = stamp;
        this.cells = cells;
        this.live = live;
    }

    public Section(long stamp, Supplier<Cells> packed) {
        this(stamp, packed, true);
    }

    private Section(long stamp, Supplier<Cells> packed, boolean live) {
        this.stamp = stamp;
        this.packed = packed;
        this.live = live;
    }

    /** Retain this section's immutable block data after its chunk unloads for strategic routing. */
    public Section remembered() {
        if (!live) return this;
        Cells c = cells;
        Section copy = c != null ? new Section(stamp, c, false) : new Section(stamp, packed, false);
        copy.taken = taken;
        copy.used = used;
        return copy;
    }

    /** Workers only: may wait for another worker that is unpacking the same section. */
    public Cells cells() {
        Cells c = cells;
        if (c != null) return c;
        synchronized (this) {
            if (cells == null) {
                cells = packed.get();
                packed = null;
            }
            return cells;
        }
    }

    /** @param x within the section, 0 to 15, as are y and z */
    public int kind(int x, int y, int z) {
        return cells().kind(y << 8 | z << 4 | x);
    }

    // keys: the same packing as Minecraft's SectionPos.asLong

    public static long key(int sx, int sy, int sz) {
        return ((long) sx & 0x3FFFFF) << 42 | (long) sy & 0xFFFFF | ((long) sz & 0x3FFFFF) << 20;
    }

    public static int x(long key) {
        return (int) (key >> 42);
    }

    public static int y(long key) {
        return (int) (key << 44 >> 44);
    }

    public static int z(long key) {
        return (int) (key << 22 >> 42);
    }
}
