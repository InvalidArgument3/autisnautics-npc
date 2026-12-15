package dev.autisnautics.npc.path;

/** Where a search is headed. Plain values: the same goal asked for by two bots is equal, and can be sent elsewhere. */
public sealed interface Goal {
    boolean isGoal(int x, int y, int z);

    /** Estimated cost in ticks from the node to the goal. */
    double heuristic(int x, int y, int z);

    /** Ranks places to stop at if the goal turns out to be out of reach (see {@link Costs#remaining}). */
    double remaining(int x, int y, int z);

    /** Reach a block position exactly (feet in that block). */
    static Goal block(int gx, int gy, int gz) {
        return new Block(gx, gy, gz);
    }

    /**
     * Get the feet node within {@code range} blocks of a point (measured from the node's eye height,
     * 1 block above the feet block), e.g. within reach of a block to mine or an entity to hit.
     */
    static Goal near(double px, double py, double pz, double range) {
        return new Within(px, py, pz, range, 1.5);
    }

    /** Stand with the feet within {@code range} of a point (for go-to, stay, follow). */
    static Goal feet(double px, double py, double pz, double range) {
        return new Within(px, py, pz, range, 0);
    }

    record Block(int x, int y, int z) implements Goal {
        @Override public boolean isGoal(int nx, int ny, int nz) { return nx == x && ny == y && nz == z; }
        @Override public double heuristic(int nx, int ny, int nz) { return Costs.estimate(x - nx, y - ny, z - nz); }
        @Override public double remaining(int nx, int ny, int nz) { return Costs.remaining(x - nx, y - ny, z - nz); }
        @Override public String toString() { return "block " + x + "," + y + "," + z; }
    }

    /** @param eye how far above the bottom of the feet cell the distance is measured from */
    record Within(double x, double y, double z, double range, double eye) implements Goal {
        @Override public boolean isGoal(int nx, int ny, int nz) {
            double dx = nx + 0.5 - x, dy = ny + eye - y, dz = nz + 0.5 - z;
            return dx * dx + dy * dy + dz * dz <= range * range;
        }
        @Override public double heuristic(int nx, int ny, int nz) {
            double dx = x - (nx + 0.5), dy = y - (ny + eye), dz = z - (nz + 0.5);
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d <= range) return 0;
            double s = (d - range) / d;
            return Costs.estimate(dx * s, dy * s, dz * s);
        }
        @Override public double remaining(int nx, int ny, int nz) { return Costs.remaining(x - (nx + 0.5), y - (ny + eye), z - (nz + 0.5)); }
        @Override public String toString() { return (eye > 0 ? "near " : "feet ") + x + "," + y + "," + z + " r" + range; }
    }
}
