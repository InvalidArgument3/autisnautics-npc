package dev.autisnautics.npc.path;

/** How a path step is entered from the previous one. The executor needs this to act like a player. */
public enum Move {
    START, WALK, DIAGONAL, ASCEND, FALL, BRIDGE, PILLAR, CLIMB_UP, CLIMB_DOWN, SWIM, DIG_DOWN, PARKOUR;

    private static final Move[] VALUES = values();

    public static Move of(int ordinal) {
        return VALUES[ordinal];
    }
}
