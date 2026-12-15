package dev.autisnautics.npc.path;

import dev.autisnautics.npc.path.AStarTest.GridWorld;
import org.junit.jupiter.api.Test;

import static dev.autisnautics.npc.path.AStarTest.search;
import static dev.autisnautics.npc.path.AStarTest.uses;
import static org.junit.jupiter.api.Assertions.*;

/** Descents, slabs and carpets, parkour, and positions the bot may not touch. */
class AStarMovesTest {
    static int count(Path p, Move m) {
        int n = 0;
        for (int i = 0; i < p.length(); i++) if (p.move(i) == m) n++;
        return n;
    }

    static void assertNoWay(Path p, String why) {
        assertTrue(p == null || !p.complete, why + ": " + p);
    }

    static Path assertWay(Path p) {
        assertNotNull(p);
        assertTrue(p.complete, p.toString());
        return p;
    }

    @Test
    void comesDownItsOwnPillarInsteadOfBridging() {
        // on a 5-high dirt pillar with blocks in hand, the owner on the ground up to 8 blocks away
        for (int dist = 0; dist <= 8; dist++) {
            GridWorld w = new GridWorld();
            w.place = true;
            for (int y = 0; y < 5; y++) w.soft(0, y, 0, 15f);
            Path p = assertWay(search(w, Goal.feet(dist + 0.5, 0, 0.5, 2.5), 0, 5, 0));
            assertFalse(uses(p, Move.BRIDGE), "dist " + dist + ": " + p);
        }
    }

    @Test
    void unreachableGoalBelowNeverEndsOnABridge() {
        GridWorld w = new GridWorld();
        w.place = true;
        w.floorY = -100;
        w.box(-1, -1, -1, 1, -1, 1, PathWorld.SOLID); // a sky platform, the goal far below and to the side
        Path p = search(w, Goal.feet(10.5, -40, 0.5, 2.5), 0, 0, 0);
        assertTrue(p == null || p.move(p.length() - 1) != Move.BRIDGE, "ends in mid-air: " + p);
    }

    @Test
    void takesAPainfulDropOnlyWithoutABetterWay() {
        GridWorld hurt = new GridWorld() {
            @Override public int maxFall() { return 7; }
        };
        hurt.box(-1, 4, -1, 1, 4, 1, PathWorld.SOLID);
        assertWay(search(hurt, Goal.block(5, 0, 0), 0, 5, 0));
        // with steps round the corner it takes those
        hurt.set(0, 3, 2, PathWorld.SOLID).set(0, 2, 3, PathWorld.SOLID).set(0, 1, 4, PathWorld.SOLID);
        Path p = assertWay(search(hurt, Goal.block(5, 0, 0), 0, 5, 0));
        for (int i = 1; i < p.length(); i++) assertTrue(p.y[i - 1] - p.y[i] <= 3, p.toString());
        // a bot that may only fall 3 has no way down
        GridWorld safe = new GridWorld().box(-1, 4, -1, 1, 4, 1, PathWorld.SOLID);
        assertNoWay(search(safe, Goal.block(5, 0, 0), 0, 5, 0), "dropped 5");
    }

    @Test
    void digsThroughAFloorIntoTheRoomBelow() {
        GridWorld w = new GridWorld();
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) w.soft(x, 2, z, 10f);
        w.box(-4, 0, -4, -4, 8, 4, PathWorld.SOLID).box(4, 0, -4, 4, 8, 4, PathWorld.SOLID)
            .box(-4, 0, -4, 4, 8, -4, PathWorld.SOLID).box(-4, 0, 4, 4, 8, 4, PathWorld.SOLID);
        Path p = assertWay(search(w, Goal.block(1, 0, 1), 0, 3, 0));
        assertEquals(1, count(p, Move.DIG_DOWN), p.toString());
    }

    /** A one-wide walkway in the sky with a gap starting at x=1. */
    static GridWorld gap(int width) {
        GridWorld w = new GridWorld();
        w.floorY = -100;
        return w.box(-5, -1, 0, 0, -1, 0, PathWorld.SOLID).box(width + 1, -1, 0, width + 6, -1, 0, PathWorld.SOLID);
    }

    @Test
    void jumpsGapsUpToThree() {
        for (int width = 1; width <= 3; width++) {
            Path p = assertWay(search(gap(width), Goal.block(width + 3, 0, 0), -3, 0, 0));
            assertEquals(1, count(p, Move.PARKOUR), p.toString());
        }
        assertNoWay(search(gap(4), Goal.block(7, 0, 0), -3, 0, 0), "jumped 4");
    }

    @Test
    void doesNotJumpUnderALowCeilingOrOverLava() {
        assertNoWay(search(gap(2).box(-5, 2, 0, 10, 2, 0, PathWorld.SOLID), Goal.block(5, 0, 0), -3, 0, 0), "bumped its head");
        assertNoWay(search(gap(2).box(1, -3, 0, 2, -3, 0, PathWorld.DANGER), Goal.block(5, 0, 0), -3, 0, 0), "jumped over lava");
    }

    @Test
    void doesNotJumpWhenTooHungryToSprint() {
        GridWorld w = new GridWorld() {
            @Override public boolean canParkour() { return false; }
        };
        w.floorY = -100;
        w.box(-5, -1, 0, 0, -1, 0, PathWorld.SOLID).box(3, -1, 0, 8, -1, 0, PathWorld.SOLID);
        assertNoWay(search(w, Goal.block(5, 0, 0), 0, 0, 0), "sprinted");
    }

    @Test
    void slabsAndCarpets() {
        // from a slab (top at half height) a full block is 1.5 up: too high. By way of a second slab it works.
        GridWorld w = new GridWorld();
        w.floorY = -100;
        w.set(0, -1, 0, PathWorld.SLAB).box(1, -1, 0, 6, 0, 0, PathWorld.SOLID);
        assertNoWay(search(w, Goal.block(4, 1, 0), 0, 0, 0), "jumped 1.5");
        w.set(1, 0, 0, PathWorld.SLAB).set(2, 0, 0, PathWorld.SLAB).set(3, 0, 0, PathWorld.SLAB).set(4, 0, 0, PathWorld.SLAB);
        assertWay(search(w, Goal.block(4, 1, 0), 0, 0, 0));
        // carpet over a hole carries, and is walked over at floor level
        Path p = assertWay(search(gap(2).box(1, 0, 0, 2, 0, 0, PathWorld.LOW), Goal.block(5, 0, 0), 0, 0, 0));
        assertFalse(uses(p, Move.PARKOUR) || uses(p, Move.ASCEND), p.toString());
    }

    @Test
    void doesNotPlaceWhereItMayNot() {
        GridWorld claimed = new GridWorld() {
            @Override public boolean canPlace(int x, int y, int z) { return x < 3; }
        };
        claimed.floorY = -100;
        claimed.place = true;
        claimed.box(-5, -1, 0, 0, -1, 0, PathWorld.SOLID).box(8, -1, 0, 12, -1, 0, PathWorld.SOLID);
        assertNoWay(search(claimed, Goal.block(10, 0, 0), 0, 0, 0), "bridged into a claim");
    }

    @Test
    void doesNotFallThroughAClosedGate() {
        GridWorld w = new GridWorld();
        w.box(-2, 1, 0, 0, 1, 0, PathWorld.SOLID).box(1, 0, -1, 1, 0, 1, PathWorld.DOOR);
        Path p = assertWay(search(w, Goal.block(1, 0, 0), 0, 2, 0));
        for (int i = 1; i < p.length(); i++) assertFalse(p.move(i) == Move.FALL && p.x[i] == 1, p.toString());
    }
}
