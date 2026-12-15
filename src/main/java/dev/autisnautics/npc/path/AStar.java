package dev.autisnautics.npc.path;

import java.util.Arrays;

/**
 * Budgeted A* over block positions. One instance is reused for many searches (arrays grow once and are
 * kept), and a search can be advanced a few thousand nodes per tick with {@link #step(int)}.
 * Not thread-safe: run it on the server thread, where the world may be read.
 */
public final class AStar {
    public enum Status { IDLE, RUNNING, FOUND, PARTIAL, FAILED }

    private static final int[] DX4 = {1, -1, 0, 0};
    private static final int[] DZ4 = {0, 0, 1, -1};
    /** A partial path is only worth following if it gets meaningfully closer. */
    private static final double MIN_PARTIAL_IMPROVEMENT = Costs.WALK * 3;
    /** How high a jump gets a player, a little less than the real 1.25. */
    private static final double MAX_RISE = 1.2;

    // node storage, indexed by node id
    private int[] nx, ny, nz, parent, heapPos;
    private double[] g, f;
    private byte[] move;
    private boolean[] closed;
    private int count;

    // binary min-heap of node ids ordered by f
    private int[] heap;
    private int heapSize;

    private final LongIntMap index = new LongIntMap(8192);

    private PathWorld world;
    private Goal goal;
    private int maxNodes;
    private Status status = Status.IDLE;
    private int bestNode = -1;
    private double bestScore;
    private double startScore;
    private int found = -1;
    private int expanded;

    public AStar() {
        allocate(4096);
    }

    private void allocate(int cap) {
        nx = new int[cap]; ny = new int[cap]; nz = new int[cap]; parent = new int[cap]; heapPos = new int[cap];
        g = new double[cap]; f = new double[cap]; move = new byte[cap]; closed = new boolean[cap];
        heap = new int[cap];
    }

    private void grow() {
        int cap = nx.length * 2;
        nx = Arrays.copyOf(nx, cap); ny = Arrays.copyOf(ny, cap); nz = Arrays.copyOf(nz, cap);
        parent = Arrays.copyOf(parent, cap); heapPos = Arrays.copyOf(heapPos, cap);
        g = Arrays.copyOf(g, cap); f = Arrays.copyOf(f, cap); move = Arrays.copyOf(move, cap);
        closed = Arrays.copyOf(closed, cap); heap = Arrays.copyOf(heap, cap);
    }

    public void start(PathWorld world, Goal goal, int sx, int sy, int sz, int maxNodes) {
        this.world = world;
        this.goal = goal;
        this.maxNodes = maxNodes;
        this.count = 0;
        this.heapSize = 0;
        this.index.clear();
        this.found = -1;
        this.expanded = 0;
        int s = addNode(sx, sy, sz, -1, Move.START, 0);
        startScore = goal.remaining(sx, sy, sz);
        bestNode = s;
        bestScore = startScore;
        status = Status.RUNNING;
    }

    public Status status() { return status; }

    public int expanded() { return expanded; }

    /** Expand up to {@code budget} nodes. Returns the status afterwards. */
    public Status step(int budget) {
        if (status != Status.RUNNING) return status;
        for (int n = 0; n < budget; n++) {
            if (heapSize == 0) {
                finishPartial();
                return status;
            }
            int cur = pop();
            if (goal.isGoal(nx[cur], ny[cur], nz[cur])) {
                found = cur;
                status = Status.FOUND;
                return status;
            }
            closed[cur] = true;
            expanded++;
            if (move[cur] != Move.BRIDGE.ordinal()) { // the middle of a bridge to nowhere is no place to stop
                double score = goal.remaining(nx[cur], ny[cur], nz[cur]) + g[cur] * 0.1;
                if (score < bestScore) { bestScore = score; bestNode = cur; }
            }
            expand(cur);
            if (expanded >= maxNodes) {
                finishPartial();
                return status;
            }
        }
        return status;
    }

    private void finishPartial() {
        if (bestNode > 0 && startScore - bestScore >= MIN_PARTIAL_IMPROVEMENT) {
            found = bestNode;
            status = Status.PARTIAL;
        } else {
            status = Status.FAILED;
        }
    }

    public void cancel() {
        status = Status.IDLE;
        world = null;
        goal = null;
    }

    /** The path for a FOUND or PARTIAL search. */
    public Path result() {
        if (found < 0) return null;
        int len = 0;
        for (int i = found; i >= 0; i = parent[i]) len++;
        int[] px = new int[len], py = new int[len], pz = new int[len];
        byte[] pm = new byte[len];
        int k = len - 1;
        for (int i = found; i >= 0; i = parent[i], k--) {
            px[k] = nx[i]; py[k] = ny[i]; pz[k] = nz[i]; pm[k] = move[i];
        }
        Path p = new Path(px, py, pz, pm, status == Status.FOUND, g[found]);
        world = null;
        goal = null;
        return p;
    }

    // ---------------------------------------------------------------- moves

    private void expand(int cur) {
        final int x = nx[cur], y = ny[cur], z = nz[cur];
        final PathWorld w = world;
        final byte feet = w.type(x, y, z);
        final byte prevMove = move[cur];
        // a block placed by the move that led here is not in the world yet
        final boolean placedBelow = prevMove == Move.PILLAR.ordinal() || prevMove == Move.BRIDGE.ordinal();
        final byte below = placedBelow ? PathWorld.SOLID : w.type(x, y - 1, z);
        final boolean inWater = feet == PathWorld.WATER;
        final boolean onClimb = feet == PathWorld.CLIMB;
        final boolean solidBelow = PathWorld.solid(below);
        final double floor = floorOffset(feet, below);
        final double base = g[cur];
        // over water a body falls in: nothing to jump from, unlike at its surface
        final boolean foothold = solidBelow || inWater || onClimb || supports(below) || PathWorld.selfSupporting(feet);
        final boolean afloat = inWater && w.type(x, y + 1, z) == PathWorld.AIR;
        final double dig = inWater ? Costs.DIG_AFLOAT : 1;

        for (int d = 0; d < 4; d++) {
            int tx = x + DX4[d], tz = z + DZ4[d];

            // walk / bridge / fall into the neighbouring column at the same height
            double clear = (clearCost(tx, y, tz) + clearCost(tx, y + 1, tz)) * dig;
            if (clear < PathWorld.INF) {
                byte tFeet = w.type(tx, y, tz);
                byte tBelow = w.type(tx, y - 1, tz);
                double stepCost = (inWater || tFeet == PathWorld.WATER) ? Costs.SWIM : Costs.WALK;
                if (tFeet == PathWorld.DOOR) stepCost += Costs.DOOR;
                if (supports(tBelow) || PathWorld.selfSupporting(tFeet)) {
                    if (floorOffset(tFeet, tBelow) - floor <= MAX_RISE) {
                        open(tx, y, tz, cur, inWater || tFeet == PathWorld.WATER ? Move.SWIM : Move.WALK, base + stepCost + clear);
                    }
                } else if (tBelow == PathWorld.AIR || tBelow == PathWorld.WATER) {
                    if (solidBelow && w.canPlace() && clear == 0 && tBelow == PathWorld.AIR && w.canPlace(tx, y - 1, tz)) {
                        open(tx, y, tz, cur, Move.BRIDGE, base + stepCost + Costs.PLACE);
                    }
                    fall(cur, tx, y, tz, base + stepCost + clear);
                }
            }

            // jump up one block, or climb out of the water onto a ledge that is level with it
            byte step = w.type(tx, y, tz);
            if (foothold && PathWorld.solid(step) && 1 + floorOffset(w.type(tx, y + 1, tz), step) - floor <= MAX_RISE) {
                double up = (clearCost(x, y + 2, z) + clearCost(tx, y + 1, tz) + clearCost(tx, y + 2, tz)) * dig;
                if (up < PathWorld.INF) open(tx, y + 1, tz, cur, Move.ASCEND, base + Costs.JUMP_UP + up);
            }

            // out of the water where the banks are too high: put a block into it to get onto
            if (afloat && step == PathWorld.WATER && w.canPlace() && open2(tx, y + 1, tz) && w.type(tx, y + 1, tz) == PathWorld.AIR
                && w.canPlace(tx, y, tz) && besideSolid(tx, y, tz)) {
                open(tx, y + 1, tz, cur, Move.BRIDGE, base + 2 * Costs.SWIM + 2 * Costs.PLACE);
            }

            if (solidBelow && !inWater && !onClimb && feet != PathWorld.DOOR) parkour(cur, x, y, z, DX4[d], DZ4[d], floor, base);
        }

        // diagonals: only when both corner columns are open, never breaking
        if (!inWater) {
            for (int dx = -1; dx <= 1; dx += 2) {
                for (int dz = -1; dz <= 1; dz += 2) {
                    int tx = x + dx, tz = z + dz;
                    if (open2(x + dx, y, z) && open2(x, y, z + dz) && open2(tx, y, tz)
                        && (supports(w.type(tx, y - 1, tz)) || w.type(tx, y, tz) == PathWorld.LOW)) {
                        open(tx, y, tz, cur, Move.DIAGONAL, base + Costs.DIAGONAL);
                    }
                }
            }
        }

        // up: ladder, swim, or pillar by placing a block under the feet
        if (onClimb || inWater) {
            byte up = w.type(x, y + 1, z);
            // nobody swims up into the air
            if (PathWorld.passable(up) && (onClimb || up != PathWorld.AIR) && clearCost(x, y + 2, z) < PathWorld.INF) {
                double c = clearCost(x, y + 2, z);
                if (onClimb) open(x, y + 1, z, cur, Move.CLIMB_UP, base + Costs.LADDER + c);
                else open(x, y + 1, z, cur, Move.SWIM, base + Costs.SWIM + c);
            }
        } else if (below == PathWorld.SOLID && w.canPlace() && feet == PathWorld.AIR && w.canPlace(x, y, z)) {
            double c = clearCost(x, y + 2, z);
            if (c < PathWorld.INF) open(x, y + 1, z, cur, Move.PILLAR, base + Costs.JUMP_UP + Costs.PLACE + c);
        }

        // down: ladder, water, or dig the block under the feet
        if (onClimb || inWater || below == PathWorld.CLIMB || below == PathWorld.WATER) {
            if (PathWorld.passable(below) && below != PathWorld.DOOR) {
                open(x, y - 1, z, cur, below == PathWorld.WATER || inWater ? Move.SWIM : Move.CLIMB_DOWN, base + Costs.LADDER);
            }
        } else if (solidBelow) {
            float bt = w.breakTicks(x, y - 1, z);
            if (bt < PathWorld.INF) digDown(cur, x, y, z, base + bt + Costs.BREAK_OVERHEAD);
        }
    }

    private boolean besideSolid(int x, int y, int z) {
        for (int d = 0; d < 4; d++) if (world.type(x + DX4[d], y, z + DZ4[d]) == PathWorld.SOLID) return true;
        return world.type(x, y - 1, z) == PathWorld.SOLID;
    }

    /** Break the block under the feet and drop, at most the safe distance, onto what is below it. */
    private void digDown(int cur, int x, int y, int z, double cost) {
        final PathWorld w = world;
        for (int d = 1; d <= Costs.MAX_FALL; d++) {
            byte under = w.type(x, y - d - 1, z);
            if (supports(under) || d > 1 && PathWorld.selfSupporting(w.type(x, y - d, z))) {
                open(x, y - d, z, cur, Move.DIG_DOWN, cost + Costs.fall(d));
                return;
            }
            if (under != PathWorld.AIR) return;
        }
    }

    /** Walk off an edge into column (tx,tz) at height y and drop to the first support. */
    private void fall(int cur, int tx, int y, int tz, double cost) {
        final PathWorld w = world;
        final int max = w.maxFall();
        for (int d = 1; d <= Costs.MAX_FALL_INTO_WATER; d++) {
            int ty = y - d;
            byte t = w.type(tx, ty, tz);
            if (t == PathWorld.WATER) {
                open(tx, ty, tz, cur, Move.FALL, cost + 2.0 + d * 1.5);
                return;
            }
            if (!PathWorld.passable(t) || t == PathWorld.DOOR) return; // hit something with no landing on it
            byte under = w.type(tx, ty - 1, tz);
            if (supports(under) || PathWorld.selfSupporting(t)) {
                if (d <= max || t == PathWorld.CLIMB) open(tx, ty, tz, cur, Move.FALL, cost + Costs.fall(t == PathWorld.CLIMB ? Math.min(d, Costs.MAX_FALL) : d));
                return;
            }
            if (under != PathWorld.AIR && under != PathWorld.WATER && !PathWorld.selfSupporting(under)) return;
        }
    }

    /**
     * Sprint-jump over a gap of one to three blocks in a straight line, landing level, one up, or up to two
     * down. Every cell the body passes through must be empty, including the one above the head.
     */
    private void parkour(int cur, int x, int y, int z, int dx, int dz, double floor, double base) {
        final PathWorld w = world;
        if (!air(x + dx, y - 1, z + dz) || !clear3(x + dx, y, z + dz)) return; // no gap here, or it is blocked
        if (!w.canParkour() || !air(x, y + 2, z)) return;
        double risk = risk(x + dx, y - 1, z + dz);
        for (int k = 2; k <= Costs.MAX_JUMP; k++) {
            int tx = x + dx * k, tz = z + dz * k;
            if (risk == PathWorld.INF) return;
            double cost = base + Costs.JUMP_UP + (k - 1) * Costs.WALK + Costs.PARKOUR + risk * (k - 1);
            byte feet = w.type(tx, y, tz);
            if (PathWorld.solid(feet)) {
                if (k < Costs.MAX_JUMP && 1 + floorOffset(w.type(tx, y + 1, tz), feet) - floor <= 1.05 && clear3(tx, y + 1, tz)) {
                    open(tx, y + 1, tz, cur, Move.PARKOUR, cost + 2);
                }
                return;
            }
            if (!clear3(tx, y, tz)) return;
            byte below = w.type(tx, y - 1, tz);
            if (supports(below) || feet == PathWorld.LOW) {
                if (floorOffset(feet, below) - floor <= 0.6) open(tx, y, tz, cur, Move.PARKOUR, cost);
                return;
            }
            if (below != PathWorld.AIR) return;
            for (int d = 1; d <= 2; d++) {
                byte under = w.type(tx, y - d - 1, tz);
                if (PathWorld.solid(under)) {
                    open(tx, y - d, tz, cur, Move.PARKOUR, cost + d);
                    break;
                }
                if (under != PathWorld.AIR) break;
            }
            risk = Math.max(risk, risk(tx, y - 1, tz));
        }
    }

    /** What missing a jump would mean: nothing much, a nasty fall, or (INF) lava and the like. */
    private double risk(int x, int y, int z) {
        for (int d = 0; d < 6; d++) {
            byte t = world.type(x, y - d, z);
            if (t == PathWorld.DANGER) return PathWorld.INF;
            if (t != PathWorld.AIR) return d < 4 || t == PathWorld.WATER ? 0 : 3;
        }
        return 6;
    }

    private boolean air(int x, int y, int z) {
        return world.type(x, y, z) == PathWorld.AIR;
    }

    private boolean clear3(int x, int y, int z) {
        byte t = world.type(x, y, z);
        return (t == PathWorld.AIR || t == PathWorld.LOW) && air(x, y + 1, z) && air(x, y + 2, z);
    }

    private static boolean supports(byte t) {
        return PathWorld.solid(t) || t == PathWorld.CLIMB || t == PathWorld.WATER;
    }

    /** Where the floor really is, relative to the bottom of the feet cell. */
    private static double floorOffset(byte feet, byte below) {
        return switch (feet) {
            case PathWorld.LOW -> 0.15;
            case PathWorld.RAISED -> 0.5;
            case PathWorld.WATER, PathWorld.CLIMB -> 0;
            default -> below == PathWorld.SLAB ? -0.5 : 0;
        };
    }

    private boolean open2(int x, int y, int z) {
        byte a = world.type(x, y, z), b = world.type(x, y + 1, z);
        return (a == PathWorld.AIR || a == PathWorld.CLIMB || a == PathWorld.LOW) && (b == PathWorld.AIR || b == PathWorld.CLIMB);
    }

    /** 0 if the body can pass, break ticks if it can be mined, INF otherwise. */
    private double clearCost(int x, int y, int z) {
        byte t = world.type(x, y, z);
        if (PathWorld.passable(t)) return 0;
        if (PathWorld.solid(t) || t == PathWorld.TALL) {
            float b = world.breakTicks(x, y, z);
            return b < PathWorld.INF ? b + Costs.BREAK_OVERHEAD : PathWorld.INF;
        }
        return PathWorld.INF;
    }

    private void open(int x, int y, int z, int from, Move m, double cost) {
        if (cost == PathWorld.INF || world.stepFailed(x, y, z, m)) return;
        byte feet = world.type(x, y, z);
        if (feet == PathWorld.DANGER || feet == PathWorld.UNLOADED) return;
        byte below = world.type(x, y - 1, z);
        if (below == PathWorld.DANGER && feet != PathWorld.WATER) return;
        if (feet == PathWorld.RAISED && !PathWorld.passable(world.type(x, y + 2, z))) return; // head would not fit
        long key = pack(x, y, z);
        int id = index.get(key);
        if (id < 0) {
            addNode(x, y, z, from, m, cost);
        } else if (!closed[id] && cost < g[id]) {
            double h = f[id] - g[id];
            g[id] = cost;
            f[id] = cost + h;
            parent[id] = from;
            move[id] = (byte) m.ordinal();
            siftUp(heapPos[id]);
        }
    }

    private int addNode(int x, int y, int z, int from, Move m, double cost) {
        if (count == nx.length) grow();
        int id = count++;
        nx[id] = x; ny[id] = y; nz[id] = z;
        parent[id] = from;
        move[id] = (byte) m.ordinal();
        g[id] = cost;
        f[id] = cost + goal.heuristic(x, y, z);
        closed[id] = false;
        index.put(pack(x, y, z), id);
        heap[heapSize] = id;
        heapPos[id] = heapSize;
        heapSize++;
        siftUp(heapSize - 1);
        return id;
    }

    // ---------------------------------------------------------------- heap

    private int pop() {
        int top = heap[0];
        heapSize--;
        if (heapSize > 0) {
            heap[0] = heap[heapSize];
            heapPos[heap[0]] = 0;
            siftDown(0);
        }
        return top;
    }

    private void siftUp(int i) {
        int id = heap[i];
        double fv = f[id];
        while (i > 0) {
            int p = (i - 1) >>> 1;
            int pid = heap[p];
            if (f[pid] <= fv) break;
            heap[i] = pid;
            heapPos[pid] = i;
            i = p;
        }
        heap[i] = id;
        heapPos[id] = i;
    }

    private void siftDown(int i) {
        int id = heap[i];
        double fv = f[id];
        int half = heapSize >>> 1;
        while (i < half) {
            int c = 2 * i + 1;
            int r = c + 1;
            if (r < heapSize && f[heap[r]] < f[heap[c]]) c = r;
            if (f[heap[c]] >= fv) break;
            heap[i] = heap[c];
            heapPos[heap[i]] = i;
            i = c;
        }
        heap[i] = id;
        heapPos[id] = i;
    }

    /** Same packing as Minecraft's BlockPos.asLong. */
    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}
