package dev.autisnautics.npc.path;

public interface Goal {
    boolean isGoal(int x, int y, int z);

    /** Estimated cost in ticks from the node to the goal. */
    double heuristic(int x, int y, int z);

    /** Ranks places to stop at if the goal turns out to be out of reach (see {@link Costs#remaining}). */
    double remaining(int x, int y, int z);

    /** Reach a block position exactly (feet in that block). */
    static Goal block(int gx, int gy, int gz) {
        return new Goal() {
            @Override public boolean isGoal(int x, int y, int z) { return x == gx && y == gy && z == gz; }
            @Override public double heuristic(int x, int y, int z) { return Costs.estimate(gx - x, gy - y, gz - z); }
            @Override public double remaining(int x, int y, int z) { return Costs.remaining(gx - x, gy - y, gz - z); }
            @Override public String toString() { return "block " + gx + "," + gy + "," + gz; }
        };
    }

    /**
     * Get the feet node within {@code range} blocks of a point (measured from the node's eye height,
     * 1 block above the feet block), e.g. within reach of a block to mine or an entity to hit.
     */
    static Goal near(double px, double py, double pz, double range) {
        double r2 = range * range;
        return new Goal() {
            @Override public boolean isGoal(int x, int y, int z) {
                double dx = x + 0.5 - px, dy = y + 1.5 - py, dz = z + 0.5 - pz;
                return dx * dx + dy * dy + dz * dz <= r2;
            }
            @Override public double heuristic(int x, int y, int z) {
                double dx = px - (x + 0.5), dy = py - (y + 1.5), dz = pz - (z + 0.5);
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d <= range) return 0;
                double s = (d - range) / d;
                return Costs.estimate(dx * s, dy * s, dz * s);
            }
            @Override public double remaining(int x, int y, int z) { return Costs.remaining(px - (x + 0.5), py - (y + 1.5), pz - (z + 0.5)); }
            @Override public String toString() { return "near " + px + "," + py + "," + pz + " r" + range; }
        };
    }

    /** Stand with the feet within {@code range} of a point (for go-to, stay, follow). */
    static Goal feet(double px, double py, double pz, double range) {
        double r2 = range * range;
        return new Goal() {
            @Override public boolean isGoal(int x, int y, int z) {
                double dx = x + 0.5 - px, dy = y - py, dz = z + 0.5 - pz;
                return dx * dx + dy * dy + dz * dz <= r2;
            }
            @Override public double heuristic(int x, int y, int z) {
                double dx = px - (x + 0.5), dy = py - y, dz = pz - (z + 0.5);
                double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d <= range) return 0;
                double s = (d - range) / d;
                return Costs.estimate(dx * s, dy * s, dz * s);
            }
            @Override public double remaining(int x, int y, int z) { return Costs.remaining(px - (x + 0.5), py - y, pz - (z + 0.5)); }
            @Override public String toString() { return "feet " + px + "," + py + "," + pz + " r" + range; }
        };
    }
}
