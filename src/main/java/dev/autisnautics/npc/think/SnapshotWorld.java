package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.AStar;
import dev.autisnautics.npc.path.LongIntMap;
import dev.autisnautics.npc.path.Move;
import dev.autisnautics.npc.path.PathWorld;

import java.util.Arrays;

/** The pathfinder's view of a {@link Terrain} for one {@link Job.Route}. Uses one snapshot of each section throughout. */
final class SnapshotWorld implements PathWorld {
    /** More than that is asked for next time. */
    static final int MAX_MISSING = 512;

    private final Kinds kinds;
    private Terrain terrain;
    private Tools tools;
    private Job.Route job;
    private final LongIntMap index = new LongIntMap(512), avoid = new LongIntMap(16);
    private Section[] seen = new Section[256];
    private int seenCount;
    private final long[] missing = new long[MAX_MISSING];
    private int missingCount;
    private final LongIntMap asked = new LongIntMap(64);
    private final long[] chunks = new long[MAX_MISSING];
    private int chunkCount;
    private boolean claims;
    private int lastX, lastY, lastZ;
    private Section last;

    SnapshotWorld(Kinds kinds) {
        this.kinds = kinds;
    }

    void reset(Terrain terrain, Tools tools, Job.Route job) {
        this.terrain = terrain;
        this.tools = tools;
        this.job = job;
        index.clear();
        avoid.clear();
        for (int i = 0; i < job.avoid().length; i++) avoid.put(job.avoid()[i], job.avoidMoves()[i]);
        Arrays.fill(seen, 0, seenCount, null);
        seenCount = 0;
        missingCount = 0;
        asked.clear();
        chunkCount = 0;
        claims = false;
        last = null;
    }

    /** What was not there when it was looked for; null if nothing. */
    Answer.Need need() {
        return missingCount == 0 && chunkCount == 0 ? null : new Answer.Need(Arrays.copyOf(missing, missingCount), Arrays.copyOf(chunks, chunkCount));
    }

    /** Whether land rights made a difference anywhere. */
    boolean claims() {
        return claims;
    }

    /** The snapshot this world used for a section, or null if it did not look. */
    Section used(long key) {
        int i = index.get(key);
        return i < 0 ? null : seen[i];
    }

    private Section section(int sx, int sy, int sz) {
        if (last != null && sx == lastX && sy == lastY && sz == lastZ) return last;
        long key = Section.key(sx, sy, sz);
        int i = index.get(key);
        Section s;
        if (i >= 0) {
            s = seen[i];
        } else {
            s = terrain.get(key);
            if (s == null) {
                if (missingCount < MAX_MISSING) missing[missingCount++] = key;
                s = Section.UNLOADED;
            } else if (s != Section.UNLOADED) {
                s.used = terrain.now;
            }
            if (seenCount == seen.length) seen = Arrays.copyOf(seen, seenCount * 2);
            seen[seenCount] = s;
            index.put(key, seenCount++);
        }
        lastX = sx;
        lastY = sy;
        lastZ = sz;
        last = s;
        return s;
    }

    private int kind(int x, int y, int z) {
        if (y >= terrain.maxY) return Kinds.AIR;
        return section(x >> 4, y >> 4, z >> 4).kind(x & 15, y & 15, z & 15);
    }

    @Override
    public byte type(int x, int y, int z) {
        if (y < terrain.minY) return DANGER; // the void
        int k = kind(x, y, z);
        if (kinds.is(k, Kinds.SHUT) && !allowed(x, z)) return SOLID;
        return kinds.type(k);
    }

    private boolean allowed(int x, int z) {
        if (job.chunks() == null) return true;
        long chunk = (long) (x >> 4) << 32 | (z >> 4) & 0xFFFFFFFFL;
        int i = Arrays.binarySearch(job.chunks(), chunk);
        if (i >= 0 && job.free()[i]) return true;
        if (i >= 0) {
            claims = true;
        } else if (chunkCount < MAX_MISSING && asked.get(chunk) < 0) {
            asked.put(chunk, 1);
            chunks[chunkCount++] = chunk;
        }
        return false;
    }

    @Override
    public float breakTicks(int x, int y, int z) {
        if (!job.canBreak() || y < terrain.minY) return INF;
        int k = kind(x, y, z);
        if (kinds.is(k, Kinds.NO_BREAK) || !tools.harvests(k)) return INF;
        float t = tools.breakTicks(k);
        if (t == INF) return INF;
        // breaking next to a fluid floods the path
        int above = kind(x, y + 1, z);
        if (fluid(above) || fluid(kind(x + 1, y, z)) || fluid(kind(x - 1, y, z)) || fluid(kind(x, y, z + 1)) || fluid(kind(x, y, z - 1))) return INF;
        if (!allowed(x, z)) return INF;
        return kinds.is(above, Kinds.FALLING) ? t * 3 : t; // sand or gravel will drop in
    }

    private boolean fluid(int kind) {
        return kinds.is(kind, Kinds.FLUID);
    }

    @Override
    public boolean canPlace() {
        return job.canPlace();
    }

    @Override
    public boolean canPlace(int x, int y, int z) {
        return job.canPlace() && allowed(x, z);
    }

    @Override
    public boolean canParkour() {
        return job.canParkour();
    }

    @Override
    public int maxFall() {
        return job.maxFall();
    }

    @Override
    public boolean stepFailed(int x, int y, int z, Move move) {
        if (job.avoid().length == 0) return false;
        int moves = avoid.get(AStar.pack(x, y, z));
        return moves >= 0 && (moves >> move.ordinal() & 1) != 0;
    }
}
