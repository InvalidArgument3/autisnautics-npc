package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.AStar;

import javax.annotation.Nullable;
import java.util.Arrays;

/** Finds the blocks nearest to a bot that it could mine or use, in a {@link Terrain}. */
final class BlockScan {
    /** The server thread picks the first of these that it may touch. */
    static final int BEST = 8;
    private static final double REACH_UP = 3;
    private static final int[] DX = {1, -1, 0, 0, 0, 0}, DY = {0, 0, 1, -1, 0, 0}, DZ = {0, 0, 0, 0, 1, -1};

    private final Kinds kinds;
    private Terrain terrain;
    private final long[] missing = new long[SnapshotWorld.MAX_MISSING];
    private int missingCount;
    private boolean requestMissing;
    private long lastKey;
    private Section last;
    private final long[] best = new long[BEST];
    private final double[] score = new double[BEST];
    private int count;

    BlockScan(Kinds kinds) {
        this.kinds = kinds;
    }

    Answer run(Terrain terrain, Tools tools, Job.Scan j) {
        this.terrain = terrain;
        missingCount = 0;
        requestMissing = !j.last();
        count = 0;
        last = null;
        int tooHard = -1;
        int hidden = -1;
        int[] depths = null;
        view = null;
        int minX = j.x() - j.radius() >> 4, maxX = j.x() + j.radius() >> 4, minZ = j.z() - j.radius() >> 4, maxZ = j.z() + j.radius() >> 4;
        int minY = (j.column() ? terrain.minY : Math.max(terrain.minY, j.y() - j.radius())) >> 4, maxY = Math.min(terrain.maxY - 1, j.y() + j.radius()) >> 4;
        // Wide local scans come with a complete list of loaded sections. Do not
        // allocate or sort the rest of a 65 x 65 chunk square on each request.
        long[] keys;
        if (j.radius()>64 && j.last() && j.sections().length>0) {
            keys=j.sections();
        } else {
            keys=new long[Math.max(0,(maxX-minX+1)*(maxY-minY+1)*(maxZ-minZ+1))];
            int index=0;
            for(int sx=minX;sx<=maxX;sx++) for(int sy=minY;sy<=maxY;sy++) for(int sz=minZ;sz<=maxZ;sz++)
                keys[index++]=Section.key(sx,sy,sz);
        }
        int n=keys.length;
        long[] order=new long[n];
        for(int i=0;i<n;i++) {
            long key=keys[i];
            double cx=(Section.x(key)<<4)+8-j.fromX(),cy=(Section.y(key)<<4)+8-j.fromY(),cz=(Section.z(key)<<4)+8-j.fromZ();
            order[i]=Math.min((long)(cx*cx+cy*cy+cz*cz),(1L<<40)-1)<<20 | i;
        }
        Arrays.sort(order);
        long r2 = (long) j.radius() * j.radius();
        for (int o = 0; o < n && missingCount < missing.length; o++) {
            // nearest first: once a section's closest corner is farther than the best hits, we are done
            double nearest = Math.max(0, Math.sqrt(order[o] >> 20) - 13.9);
            if (nearest * nearest > limit()) break;
            long key = keys[(int) (order[o] & 0xFFFFF)];
            Section s = section(key);
            if (s == Section.UNLOADED || !s.live) continue;
            Section.Cells cells = s.cells();
            boolean[] wanted = null;
            for (int p = 0; p < cells.palette().length; p++) {
                if (Arrays.binarySearch(j.kinds(), cells.palette()[p]) < 0) continue;
                if (wanted == null) wanted = new boolean[cells.palette().length];
                wanted[p] = true;
            }
            if (wanted == null) continue;
            int ox = Section.x(key) << 4, oy = Section.y(key) << 4, oz = Section.z(key) << 4;
            for (int i = 0; i < 4096; i++) {
                int p = cells.palette().length == 1 ? 0 : cells.small() != null ? cells.small()[i] & 255 : cells.wide()[i];
                if (!wanted[p]) continue;
                int x = ox + (i & 15), y = oy + (i >> 8), z = oz + (i >> 4 & 15);
                long ax = x - j.x(), ay = j.column() ? 0 : y - j.y(), az = z - j.z();
                if (ax * ax + ay * ay + az * az > r2) continue;
                double dx = x + 0.5 - j.fromX(), dy = y + 0.5 - j.fromY(), dz = z + 0.5 - j.fromZ();
                double d = dx * dx + dy * dy * 2 + dz * dz; // prefer blocks at eye level over digging down
                if (d >= limit() || j.protectedAt(x,y,z)) continue;
                int kind = cells.palette()[p];
                if (!j.toUse() && !tools.harvests(kind)) {
                    tooHard = kind;
                    continue;
                }
                long pos = AStar.pack(x, y, z);
                if (Arrays.binarySearch(j.skip(), pos) >= 0) continue;
                if (!j.toUse()) {
                    int open = open(x, y, z);
                    boolean mustSee = j.seen() && kinds.is(kind, Kinds.ORE);
                    if (open == 0 && (!j.buried() || mustSee) || mustSee && !visible(j, x, y, z)) {
                        hidden = kind;
                        if (depths == null) depths = new int[(terrain.maxY - terrain.minY >> 2) + 1];
                        depths[y - terrain.minY >> 2]++;
                        continue;
                    }
                    if (open < 2) {
                        double b = Math.sqrt(d) * 2 + 6; // digging is slower than walking, and so is anything under water
                        d = b * b;
                    } else if (y > j.fromY() + REACH_UP && high(x, y, z)) {
                        double b = Math.sqrt(d) * 2 + 24; // a branch in the air: any block within reach of the ground is better
                        d = b * b;
                    }
                    if (d >= limit() || j.natural() && kinds.is(kind, Kinds.LOG) && !onTree(x, y, z)) continue;
                }
                insert(pos, d);
            }
        }
        if (missingCount > 0 && !j.last()) return new Answer.Need(Arrays.copyOf(missing, missingCount), new long[0]);
        return new Answer.Found(Arrays.copyOf(best, count), tooHard, hidden, level(depths));
    }

    /** Where most of it is, going by bands of twelve blocks. */
    private int level(int[] depths) {
        int most = 0, at = 0;
        for (int i = 0; depths != null && i < depths.length; i++) {
            int n = 2 * depths[i] + (i > 0 ? depths[i - 1] : 0) + (i + 1 < depths.length ? depths[i + 1] : 0);
            if (n > most) {
                most = n;
                at = i;
            }
        }
        return terrain.minY + (at << 2) + 1;
    }

    // ------------------------------------------------------------------ what can be seen

    /** Steps from the bot through open space: round a few corners, but not to the far end of every cave. */
    private static final int VIEW = 96, VIEW_UP = 16, VIEW_MARGIN = 4;

    /** The open space around the bot that it can look and walk into, found once per scan and only if there is ore to judge. */
    @Nullable private java.util.BitSet view;
    private int vx, vy, vz, vw, vh, vd;

    private boolean visible(Job.Scan j, int x, int y, int z) {
        if (view == null) look(j);
        for (int i = 0; i < 6; i++) {
            int c = cell(x + DX[i], y + DY[i], z + DZ[i]);
            if (c >= 0 && view.get(c)) return true;
        }
        return false;
    }

    private int cell(int x, int y, int z) {
        x -= vx;
        y -= vy;
        z -= vz;
        return x < 0 || y < 0 || z < 0 || x >= vw || y >= vh || z >= vd ? -1 : (y * vd + z) * vw + x;
    }

    private void look(Job.Scan j) {
        int r = j.radius() + VIEW_MARGIN;
        int ex = (int) Math.floor(j.fromX()), ey = (int) Math.floor(j.fromY()), ez = (int) Math.floor(j.fromZ());
        if (Math.abs(ex - j.x()) > r || Math.abs(ez - j.z()) > r || ey < j.y() - r && !j.column()) { // not there yet: what will it see when it is?
            ex = j.x();
            ey = j.y();
            ez = j.z();
        }
        for (int up = 0; up < 24 && !kinds.is(kind(ex, ey, ez), Kinds.OPEN); up++) ey++;
        // The visibility flood cannot travel farther than VIEW from its seed.
        vx = Math.max(j.x()-r,ex-VIEW);
        vz = Math.max(j.z()-r,ez-VIEW);
        vw = Math.min(j.x()+r,ex+VIEW)-vx+1;
        vd = Math.min(j.z()+r,ez+VIEW)-vz+1;
        vy = j.column() ? terrain.minY : Math.max(terrain.minY, j.y() - r);
        vh = Math.max(1, Math.min(terrain.maxY, Math.max(ey, Math.min(j.y() + r, ey + VIEW_UP)) + VIEW_UP) - vy);
        view = new java.util.BitSet(vw * vd * vh);
        int start = cell(ex, ey, ez);
        if (start < 0 || !kinds.is(kind(ex, ey, ez), Kinds.OPEN)) return;
        int[] now = new int[1024], next = new int[1024];
        int n = 1;
        now[0] = start;
        view.set(start);
        for (int step = 0; step < VIEW && n > 0; step++) {
            int m = 0;
            for (int k = 0; k < n; k++) {
                int c = now[k], x = vx + c % vw, z = vz + c / vw % vd, y = vy + c / (vw * vd);
                for (int i = 0; i < 6; i++) {
                    int d = cell(x + DX[i], y + DY[i], z + DZ[i]);
                    if (d < 0 || view.get(d) || !kinds.is(kind(x + DX[i], y + DY[i], z + DZ[i]), Kinds.OPEN)) continue;
                    view.set(d);
                    if (m == next.length) next = Arrays.copyOf(next, m * 2);
                    next[m++] = d;
                }
            }
            int[] t = now;
            now = next;
            next = t;
            n = m;
        }
    }

    /** Nothing that scores worse than this is of use: the list is full of better ones, or it has one that is far better. */
    private double limit() {
        if (count == 0) return Double.MAX_VALUE;
        double far = 4 * score[0] + 64;
        return count == BEST ? Math.min(far, score[BEST - 1]) : far;
    }

    private void insert(long pos, double d) {
        int i = Math.min(count, BEST - 1);
        while (i > 0 && score[i - 1] > d) {
            score[i] = score[i - 1];
            best[i] = best[i - 1];
            i--;
        }
        score[i] = d;
        best[i] = pos;
        if (count < BEST) count++;
    }

    private Section section(long key) {
        if (last != null && key == lastKey) return last;
        Section s = terrain.get(key);
        if (s == null) {
            s = Section.UNLOADED;
            boolean asked = !requestMissing || missingCount == missing.length;
            for (int i = missingCount - 1; i >= 0 && !asked; i--) asked = missing[i] == key;
            if (!asked) missing[missingCount++] = key;
        } else {
            s.used = terrain.now;
        }
        lastKey = key;
        last = s;
        return s;
    }

    private int kind(int x, int y, int z) {
        if (y < terrain.minY || y >= terrain.maxY) return Kinds.AIR;
        return section(Section.key(x >> 4, y >> 4, z >> 4)).kind(x & 15, y & 15, z & 15);
    }

    /** 2: has a free side, 1: only towards water, 0: shut in. */
    private int open(int x, int y, int z) {
        int best = 0;
        for (int i = 0; i < 6; i++) {
            int k = kind(x + DX[i], y + DY[i], z + DZ[i]);
            if (!kinds.is(k, Kinds.OPEN) || kinds.is(k, Kinds.LAVA)) continue;
            if (!kinds.is(k, Kinds.FLUID)) return 2;
            best = 1;
        }
        return best;
    }

    /** Out of reach from the ground below it, so that the bot would have to build its way up. */
    private boolean high(int x, int y, int z) {
        for (int i = 1; i <= 6; i++) if (!kinds.is(kind(x, y - i, z), Kinds.LOG | Kinds.LEAVES | Kinds.OPEN)) return false;
        return true;
    }

    /** A log is part of a tree when going up it there are leaves that grew there. */
    private boolean onTree(int x, int y, int z) {
        for (int up = 0; up < 24; up++, y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (kinds.is(kind(x + dx, y + (dx == 0 && dz == 0 ? 1 : 0), z + dz), Kinds.GROWN)) return true;
                }
            }
            if (!kinds.is(kind(x, y + 1, z), Kinds.LOG)) return false;
        }
        return false;
    }
}
