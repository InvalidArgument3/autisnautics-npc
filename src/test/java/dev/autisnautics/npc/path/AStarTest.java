package dev.autisnautics.npc.path;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AStarTest {
    /** Sparse test world: AIR everywhere unless set; y < 0 is solid bedrock-like floor. */
    static final class GridWorld implements PathWorld {
        final Map<Long, Byte> blocks = new HashMap<>();
        final Map<Long, Float> breakable = new HashMap<>();
        boolean place;
        int floorY = 0; // everything below floorY is SOLID and unbreakable

        GridWorld set(int x, int y, int z, byte t) { blocks.put(AStar.pack(x, y, z), t); return this; }
        GridWorld box(int x0, int y0, int z0, int x1, int y1, int z1, byte t) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) set(x, y, z, t);
            return this;
        }
        GridWorld soft(int x, int y, int z, float ticks) { set(x, y, z, SOLID); breakable.put(AStar.pack(x, y, z), ticks); return this; }

        @Override public byte type(int x, int y, int z) {
            Byte b = blocks.get(AStar.pack(x, y, z));
            if (b != null) return b;
            return y < floorY ? SOLID : AIR;
        }
        @Override public float breakTicks(int x, int y, int z) {
            Float f = breakable.get(AStar.pack(x, y, z));
            return f == null ? INF : f;
        }
        @Override public boolean canPlace() { return place; }
    }

    static Path search(PathWorld w, Goal goal, int sx, int sy, int sz) {
        AStar a = new AStar();
        a.start(w, goal, sx, sy, sz, 20000);
        AStar.Status s;
        do { s = a.step(500); } while (s == AStar.Status.RUNNING);
        return s == AStar.Status.FOUND || s == AStar.Status.PARTIAL ? a.result() : null;
    }

    static boolean uses(Path p, Move m) {
        for (int i = 0; i < p.length(); i++) if (p.move(i) == m) return true;
        return false;
    }

    @Test
    void walksAcrossFlatGround() {
        GridWorld w = new GridWorld();
        Path p = search(w, Goal.block(10, 0, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete);
        assertEquals(10, p.x[p.length() - 1]);
        assertEquals(11, p.length(), "straight line along x: " + p);
    }

    @Test
    void walksDiagonally() {
        GridWorld w = new GridWorld();
        Path p = search(w, Goal.block(5, 0, 5), 0, 0, 0);
        assertNotNull(p);
        assertTrue(uses(p, Move.DIAGONAL), p.toString());
        assertEquals(6, p.length(), p.toString());
    }

    @Test
    void jumpsUpOneBlockStep() {
        GridWorld w = new GridWorld().box(3, 0, -5, 3, 0, 5, PathWorld.SOLID).box(4, 0, -5, 10, 0, 5, PathWorld.SOLID);
        Path p = search(w, Goal.block(6, 1, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete);
        assertTrue(uses(p, Move.ASCEND), p.toString());
    }

    @Test
    void doesNotWalkThroughUnbreakableWall() {
        // closed pit, walls too high to jump, nothing breakable, no blocks to place
        GridWorld w = new GridWorld().box(-3, 0, -3, 3, 5, 3, PathWorld.SOLID).box(-2, 0, -2, 2, 5, 2, PathWorld.AIR);
        Path p = search(w, Goal.block(6, 0, 0), 0, 0, 0);
        assertTrue(p == null || !p.complete, "should not get through: " + p);
    }

    @Test
    void breaksThroughBreakableWall() {
        GridWorld w = new GridWorld();
        for (int z = -30; z <= 30; z++) for (int y = 0; y <= 5; y++) w.soft(3, y, z, 10f);
        Path p = search(w, Goal.block(6, 0, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete, p.toString());
        assertTrue(p.cost > 20, "should include break cost: " + p.cost);
    }

    @Test
    void detoursAroundWallWhenCheaper() {
        GridWorld w = new GridWorld();
        for (int y = 0; y <= 3; y++) for (int z = -2; z <= 2; z++) w.soft(3, y, z, 200f);
        Path p = search(w, Goal.block(6, 0, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete);
        for (int i = 0; i < p.length(); i++) assertFalse(p.x[i] == 3 && Math.abs(p.z[i]) <= 2, "walked through wall: " + p);
    }

    @Test
    void bridgesGapWhenItCanPlace() {
        GridWorld w = new GridWorld();
        w.floorY = -100;
        w.box(-5, -1, -5, 2, -1, 5, PathWorld.SOLID).box(8, -1, -5, 15, -1, 5, PathWorld.SOLID);
        Path none = search(w, Goal.block(10, 0, 0), 0, 0, 0);
        assertTrue(none == null || !none.complete, "no bridge without blocks: " + none);
        w.place = true;
        Path p = search(w, Goal.block(10, 0, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete, p.toString());
        assertTrue(uses(p, Move.BRIDGE), p.toString());
    }

    @Test
    void pillarsUpWhenItCanPlace() {
        GridWorld w = new GridWorld();
        w.place = true;
        Path p = search(w, Goal.block(0, 4, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete, p.toString());
        int pillars = 0;
        for (int i = 0; i < p.length(); i++) if (p.move(i) == Move.PILLAR) pillars++;
        assertEquals(4, pillars, p.toString());
    }

    @Test
    void fallsDownSafeDrops() {
        GridWorld w = new GridWorld();
        w.floorY = -100;
        w.box(-2, 2, -2, 1, 2, 2, PathWorld.SOLID).box(2, -1, -2, 8, -1, 2, PathWorld.SOLID);
        Path p = search(w, Goal.block(5, 0, 0), 0, 3, 0);
        assertNotNull(p);
        assertTrue(p.complete, p.toString());
        assertTrue(uses(p, Move.FALL), p.toString());
    }

    @Test
    void refusesDeadlyFalls() {
        GridWorld w = new GridWorld();
        w.floorY = -100;
        w.box(-2, 19, -2, 1, 19, 2, PathWorld.SOLID).box(2, -1, -2, 8, -1, 2, PathWorld.SOLID);
        Path p = search(w, Goal.block(5, 0, 0), 0, 20, 0);
        assertTrue(p == null || !p.complete, "jumped to its death: " + p);
    }

    @Test
    void climbsLadder() {
        GridWorld w = new GridWorld().box(1, 0, -10, 1, 5, 10, PathWorld.SOLID).box(0, 0, 0, 0, 5, 0, PathWorld.CLIMB);
        // a platform on top of the wall
        w.box(1, 0, -10, 5, 5, 10, PathWorld.SOLID);
        Path p = search(w, Goal.block(2, 6, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete, p.toString());
        assertTrue(uses(p, Move.CLIMB_UP), p.toString());
    }

    @Test
    void swimsAcrossWater() {
        GridWorld w = new GridWorld();
        w.floorY = -100;
        w.box(-5, -1, -5, 0, -1, 5, PathWorld.SOLID).box(10, -1, -5, 15, -1, 5, PathWorld.SOLID);
        w.box(1, -4, -5, 9, -1, 5, PathWorld.WATER).box(1, -5, -5, 9, -5, 5, PathWorld.SOLID);
        Path p = search(w, Goal.block(12, 0, 0), 0, 0, 0);
        assertNotNull(p);
        assertTrue(p.complete, p.toString());
    }

    @Test
    void avoidsDanger() {
        GridWorld w = new GridWorld();
        w.box(1, -1, -1, 8, -1, 1, PathWorld.DANGER); // lava strip in the floor, walls on both sides
        w.box(1, 0, -2, 8, 3, -2, PathWorld.SOLID).box(1, 0, 2, 8, 3, 2, PathWorld.SOLID);
        Path p = search(w, Goal.block(10, 0, 0), 0, 0, 0);
        if (p != null) {
            for (int i = 0; i < p.length(); i++) {
                assertFalse(p.x[i] >= 1 && p.x[i] <= 8 && Math.abs(p.z[i]) <= 1 && p.y[i] == 0, "stood on lava: " + p);
            }
        }
    }

    @Test
    void returnsPartialPathWhenBudgetRunsOut() {
        GridWorld w = new GridWorld();
        AStar a = new AStar();
        a.start(w, Goal.block(5000, 0, 0), 0, 0, 0, 2000);
        AStar.Status s;
        do { s = a.step(300); } while (s == AStar.Status.RUNNING);
        assertEquals(AStar.Status.PARTIAL, s);
        Path p = a.result();
        assertFalse(p.complete);
        assertTrue(p.x[p.length() - 1] > 10, p.toString());
    }

    @Test
    void nearGoalStopsInReach() {
        GridWorld w = new GridWorld();
        Path p = search(w, Goal.near(10.5, 0.5, 0.5, 3.0), 0, 0, 0);
        assertNotNull(p);
        int last = p.length() - 1;
        assertTrue(p.x[last] >= 7 && p.x[last] <= 9, p.toString());
    }

    @Test
    void reusesSearchObject() {
        GridWorld w = new GridWorld();
        AStar a = new AStar();
        for (int i = 0; i < 3; i++) {
            a.start(w, Goal.block(20, 0, i), 0, 0, 0, 20000);
            while (a.step(1000) == AStar.Status.RUNNING) { }
            assertEquals(AStar.Status.FOUND, a.status());
            Path p = a.result();
            assertEquals(i, p.z[p.length() - 1]);
        }
    }
}
