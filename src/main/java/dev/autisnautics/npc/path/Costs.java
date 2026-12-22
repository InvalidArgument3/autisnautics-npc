package dev.autisnautics.npc.path;

/** Movement costs in ticks, roughly what a player needs for each action. */
public final class Costs {
    public static final double WALK = 4.633;          // 20 / 4.317 m/s
    public static final double DIAGONAL = WALK * Math.sqrt(2);
    public static final double JUMP_UP = WALK + 2.5;
    public static final double LADDER = 8.5;
    public static final double SWIM = WALK * 2.2;
    public static final double PLACE = 8.0;
    public static final double BREAK_OVERHEAD = 4.0;
    /** Digging takes this much longer while swimming. */
    public static final double DIG_AFLOAT = 5.0;
    public static final double DOOR = 6.0;
    /** On top of the walking cost: a jump over a gap can go wrong. */
    public static final double PARKOUR = 5.5;
    /** Per half heart of fall damage: hurting is a last resort. */
    public static final double FALL_DAMAGE = 40.0;
    /** Longest jump, in blocks from take-off to landing (4 = a gap of 3). */
    public static final int MAX_JUMP = 4;
    public static final int MAX_FALL = 3;
    public static final int MAX_FALL_INTO_WATER = 16;
    /** Drop a body that catches itself (harness climbing) may plan. Such a drop costs its length, not its damage. */
    public static final int CAUGHT_FALL = 16;

    private Costs() {}

    public static double fall(int blocks) {
        return 2.0 + blocks * 1.5 + Math.max(0, blocks - MAX_FALL) * FALL_DAMAGE;
    }

    /** Heuristic: octile horizontal distance plus a vertical term. Slightly optimistic. */
    public static double estimate(double dx, double dy, double dz) {
        double ax = Math.abs(dx), az = Math.abs(dz);
        double min = Math.min(ax, az), max = Math.max(ax, az);
        double h = (max - min) * WALK + min * DIAGONAL;
        h += dy > 0 ? dy * (JUMP_UP - WALK + 1.0) : -dy * 1.5;
        return h;
    }

    /**
     * How good a place is to stop at when the goal cannot be reached. Height counts for more than in
     * {@link #estimate}: hovering over the goal on a bridge is not close to it.
     */
    public static double remaining(double dx, double dy, double dz) {
        return estimate(dx, dy, dz) + Math.abs(dy) * WALK;
    }
}
