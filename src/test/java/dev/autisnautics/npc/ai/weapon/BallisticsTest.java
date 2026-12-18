package dev.autisnautics.npc.ai.weapon;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BallisticsTest {
    @Test
    void passesWithinHalfABlock() {
        for (double drag : new double[]{0.99, 1})
            for (int distance : new int[]{5, 15, 30, 45})
                for (int height : new int[]{-10, 0, 10})
                    for (double walk : new double[]{0, 0.2})
                        simulate(distance, height, walk, drag);
    }

    private static void simulate(int distance, int height, double walk, double drag) {
        double[] a = Ballistics.aim(distance, height, 0, 0, 0, walk, 3, 0.05, drag);
        assertNotNull(a);
        assertEquals(1, a[0]*a[0] + a[1]*a[1] + a[2]*a[2], 1e-9);
        double x = -distance, y = -height, z = 0;
        double vx = 3*a[0], vy = 3*a[1], vz = 3*a[2];
        for (int tick = 0; tick < 100; tick++) {
            // Check the whole tick segment relative to the walking mob.
            double dz = vz - walk;
            double f = Math.clamp(-(x*vx + y*vy + z*dz) / (vx*vx + vy*vy + dz*dz), 0, 1);
            double u = x + f*vx, v = y + f*vy, w = z + f*dz;
            if (u*u + v*v + w*w < 0.25) return;
            x += vx;
            y += vy;
            z += dz;
            vx *= drag;
            vy = vy * drag - 0.05;
            vz *= drag;
        }
        fail("Missed distance=" + distance + " height=" + height + " walk=" + walk + " drag=" + drag);
    }

    @Test
    void straightLine() {
        assertArrayEquals(new double[]{0, -0.6, 0.8},
            Ballistics.aim(0, -3, 4, 0, 0, 0, 3, 0, 1), 1e-9);
    }

    @Test
    void unreachableOrUndefined() {
        assertNull(Ballistics.aim(60, 0, 0, 0, 0, 0, 0.5, 0.05, 0.99));
        assertNull(Ballistics.aim(101, 0, 0, 0, 0, 0, 1, 0, 1));
        assertNull(Ballistics.aim(0, 0, 0, 0, 0, 0, 3, 0, 1));
    }
}
