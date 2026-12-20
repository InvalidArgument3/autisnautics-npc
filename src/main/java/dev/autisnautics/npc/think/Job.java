package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.LongIntMap;
import dev.autisnautics.npc.path.Path;

import javax.annotation.Nullable;
import java.util.Arrays;

/** A question about the world that can be answered from snapshots alone. Immutable; carries no Minecraft object. */
public sealed interface Job {
    int terrain();

    /** Sections known to be needed, so that they can be at hand before the work starts. */
    long[] sections();

    /** The same job after more sections have been looked up. With {@code last}, what is still missing counts as not loaded. */
    Job with(long[] sections, boolean last);

    /**
     * Find a way.
     *
     * @param avoid feet positions, packed, with the moves (a bit each, in {@code avoidMoves}) not to enter them by
     * @param chunks with land protection: chunks whose rights were looked up, packed (x << 32 | z & 0xFFFFFFFF) and sorted; null without
     * @param free   for each of them, whether the bot may change and use everything there
     * @param known a path to the same goal found for a bot that can do the same
     */
    record Route(int terrain, long[] sections, boolean last, Goal goal, int x, int y, int z, int maxNodes, int tools, boolean canBreak, boolean canPlace, boolean canParkour,
                 int maxFall, long[] avoid, int[] avoidMoves, @Nullable long[] chunks, @Nullable boolean[] free, @Nullable Path known) implements Job {
        @Override public Route with(long[] sections, boolean last) {
            return new Route(terrain, sections, last, goal, x, y, z, maxNodes, tools, canBreak, canPlace, canParkour, maxFall, avoid, avoidMoves, chunks, free, known);
        }
    }

    record Boundary(int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        boolean contains(int x,int y,int z) {
            return x>=minX && x<=maxX && y>=minY && y<=maxY && z>=minZ && z<=maxZ;
        }
    }

    /**
     * Look for the best few blocks to mine or use.
     *
     * @param kinds   what to look for, sorted
     * @param x       the middle of the area, as are y and z
     * @param fromX   the bot's eyes, as are fromY and fromZ
     * @param column  all heights, not only within the radius
     * @param buried  also take what has to be dug free, if nothing lies open much nearer
     * @param natural logs only from trees
     * @param seen    only ore the bot could see: with a side open to the air that it stands in, caves and all
     * @param toUse   to be used where it stands, not mined
     * @param skip    positions not wanted, packed and sorted
     */
    record Scan(int terrain, long[] sections, boolean last, int[] kinds, int x, int y, int z, int radius, double fromX, double fromY, double fromZ, int tools,
                boolean column, boolean buried, boolean natural, boolean seen, boolean toUse, long[] skip, java.util.List<Boundary> boundaries) implements Job {
        public Scan(int terrain,long[] sections,boolean last,int[] kinds,int x,int y,int z,int radius,double fromX,double fromY,double fromZ,int tools,
                    boolean column,boolean buried,boolean natural,boolean seen,boolean toUse,long[] skip) {
            this(terrain,sections,last,kinds,x,y,z,radius,fromX,fromY,fromZ,tools,column,buried,natural,seen,toUse,skip,java.util.List.of());
        }
        boolean protectedAt(int x,int y,int z) {
            for(var box:boundaries) if(box.contains(x,y,z)) return true;
            return false;
        }
        @Override public Scan with(long[] sections, boolean last) {
            return new Scan(terrain, sections, last, kinds, x, y, z, radius, fromX, fromY, fromZ, tools, column, buried, natural, seen, toUse, skip,boundaries);
        }
    }

    /** Count the blocks of each kind in whole sections. */
    record Count(int terrain, long[] sections, boolean last,int x,int y,int z,int radius) implements Job {
        @Override public Count with(long[] sections, boolean last) {
            return new Count(terrain, sections, last,x,y,z,radius);
        }
    }

    /** Check a path that somebody else found. */
    record Check(Route route, Path path) implements Job {
        /** With all that the path runs through looked up first. */
        public static Check of(Route route, Path p) {
            LongIntMap keys = new LongIntMap(64);
            long[] all = route.sections();
            int n = all.length;
            for (long k : all) keys.put(k, 1);
            for (int i = 0; i < p.length(); i++) {
                for (int dy = -1; dy <= 2; dy += 3) {
                    long k = Section.key(p.x[i] >> 4, p.y[i] + dy >> 4, p.z[i] >> 4);
                    if (keys.get(k) >= 0) continue;
                    keys.put(k, 1);
                    if (n == all.length) all = Arrays.copyOf(all, n * 2 + 8);
                    all[n++] = k;
                }
            }
            return new Check(route.with(Arrays.copyOf(all, n), true), p);
        }

        @Override public int terrain() { return route.terrain(); }
        @Override public long[] sections() { return route.sections(); }
        @Override public Check with(long[] sections, boolean last) { return new Check(route.with(sections, last), path); }
    }
}
