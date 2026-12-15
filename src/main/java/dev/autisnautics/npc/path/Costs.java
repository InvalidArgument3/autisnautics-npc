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
    public static final double DOOR = 6.0;
    public static final int MAX_FALL = 3;
    public static final int MAX_FALL_INTO_WATER = 16;

    private Costs() {}

    public static double fall(int blocks) {
        return 2.0 + blocks * 1.5;
    }

    /** Heuristic: octile horizontal distance plus a vertical term. Slightly optimistic. */
    public static double estimate(double dx, double dy, double dz) {
        double ax = Math.abs(dx), az = Math.abs(dz);
        double min = Math.min(ax, az), max = Math.max(ax, az);
        double h = (max - min) * WALK + min * DIAGONAL;
        h += dy > 0 ? dy * (JUMP_UP - WALK + 1.0) : -dy * 1.0;
        return h;
    }
}
