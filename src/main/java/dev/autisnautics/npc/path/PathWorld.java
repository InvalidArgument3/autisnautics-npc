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

    float INF = Float.POSITIVE_INFINITY;

    byte type(int x, int y, int z);

    /** Ticks to break the block at this position, or {@link #INF} if it must not or cannot be broken. */
    float breakTicks(int x, int y, int z);

    /** Whether the bot may place scaffold blocks (allowed by config and has some in its inventory). */
    boolean canPlace();

    static boolean passable(byte t) {
        return t == AIR || t == WATER || t == CLIMB || t == DOOR;
    }
}
