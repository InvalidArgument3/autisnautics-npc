package dev.autisnautics.npc.client;

/** GUI pixels relative to the centre. Sectors start at twelve o'clock and run clockwise. */
final class WheelSelection {
    private static final int DEAD_ZONE = 26;

    /** Labels alternate between two rings; with an odd count the last goes outside so it cannot sit on the first. */
    static int radius(int index, int count) {
        return (index & 1) == 0 && index < count - 1 ? 68 : 105;
    }

    static int pick(double dx, double dy, int count) {
        if (dx * dx + dy * dy < DEAD_ZONE * DEAD_ZONE) return -1;
        double angle = Math.atan2(dx, -dy);
        if (angle < 0) angle += Math.PI * 2;
        return (int) (angle / (Math.PI * 2) * count) % count;
    }
}
