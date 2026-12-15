package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.PathWorld;

import java.util.Arrays;

/**
 * What the thinking needs to know about each sort of block, under small numbers of its own. Only grows. One thread adds;
 * others may read any number they got through a {@link Section} published after it was added.
 */
public final class Kinds {
    /** Must not or cannot be broken: holds data, protected by tag, unbreakable, or nothing there. */
    public static final int NO_BREAK = 1;
    public static final int FLUID = 2;
    public static final int LAVA = 4;
    /** Falls when what is below it goes. */
    public static final int FALLING = 8;
    /** A shut door or gate: needs the right to use it. */
    public static final int SHUT = 16;
    /** Nothing to collide with. */
    public static final int OPEN = 32;
    public static final int LOG = 64;
    public static final int LEAVES = 128;
    /** Leaves that grew there, or what giant fungi have instead. */
    public static final int GROWN = 256;
    /** Ore, which a bot may have to see before it goes for it. */
    public static final int ORE = 512;

    public static final int AIR = 0, UNLOADED = 1;
    public static final int MAX = 1 << 16;

    private volatile byte[] types = new byte[256];
    private volatile short[] flags = new short[256];
    private volatile int size;

    public Kinds() {
        add(PathWorld.AIR, OPEN | NO_BREAK);
        add(PathWorld.UNLOADED, NO_BREAK);
    }

    public int add(byte type, int flag) {
        int id = size;
        if (id >= MAX) throw new IllegalStateException("too many sorts of blocks");
        if (id == types.length) {
            types = Arrays.copyOf(types, id * 2);
            flags = Arrays.copyOf(flags, id * 2);
        }
        types[id] = type;
        flags[id] = (short) flag;
        size = id + 1;
        return id;
    }

    public int size() {
        return size;
    }

    public byte type(int kind) {
        return types[kind];
    }

    public int flags(int kind) {
        return flags[kind];
    }

    /** Whether it has any of these flags. */
    public boolean is(int kind, int flag) {
        return (flags[kind] & flag) != 0;
    }
}
