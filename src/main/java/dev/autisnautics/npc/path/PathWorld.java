package dev.autisnautics.npc.path;

/**
 * The pathfinder's view of the world. Implementations classify blocks; the search itself never touches
 * Minecraft types, which keeps it unit-testable and lets the adapter cache aggressively.
 */
public interface PathWorld {
    byte AIR = 0;      // nothing to collide with
    byte SOLID = 1;    // full or low collision: blocks the body, can be stood on
    byte WATER = 2;    // swimmable fluid without collision
    byte CLIMB = 3;    // ladder, vine, scaffolding
    byte DANGER = 4;   // lava, fire, cactus, berry bush, powder snow, magma: never enter
    byte UNLOADED = 5; // not loaded: impassable, never searched through
    byte TALL = 6;     // fence, wall: blocks the body, cannot be stepped onto
    byte DOOR = 7;     // door or gate the bot can open by hand
    byte LOW = 8;      // carpet, closed trapdoor, thin snow: walked over as if empty, but can be stood on
    byte SLAB = 9;     // like SOLID, but the top is about half a block lower
    byte RAISED = 10;  // empty enough to stand in, with the floor up to half a block above the cell's bottom

    float INF = Float.POSITIVE_INFINITY;

    byte type(int x, int y, int z);

    /** Ticks to break the block at this position, or {@link #INF} if it must not or cannot be broken. */
    float breakTicks(int x, int y, int z);

    /** Whether the bot may place scaffold blocks (allowed by config and has some in its inventory). */
    boolean canPlace();

    /** Whether a scaffold block may be placed at this position (land protection). */
    default boolean canPlace(int x, int y, int z) {
        return canPlace();
    }

    /** Whether the bot can sprint-jump over gaps right now (too hungry to sprint: no). */
    default boolean canParkour() {
        return true;
    }

    /** Whether this way of getting here has just gone wrong. */
    default boolean stepFailed(int x, int y, int z, Move move) {
        return false;
    }

    /** The deepest drop onto solid ground the bot accepts. Past {@link Costs#MAX_FALL} it hurts. */
    default int maxFall() {
        return Costs.MAX_FALL;
    }

    static boolean passable(byte t) {
        return t == AIR || t == WATER || t == CLIMB || t == DOOR || t == LOW || t == RAISED;
    }

    /** Can be stood on at (about) the top of the cell. */
    static boolean solid(byte t) {
        return t == SOLID || t == SLAB;
    }

    /** Standing in this cell needs no support from the cell below. */
    static boolean selfSupporting(byte t) {
        return t == WATER || t == CLIMB || t == LOW || t == RAISED;
    }
}
