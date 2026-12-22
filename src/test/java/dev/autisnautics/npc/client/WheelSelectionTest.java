package dev.autisnautics.npc.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WheelSelectionTest {
    @Test
    void returningToCentreCancelsInsteadOfSendingTheCurrentMode() {
        assertEquals(1, WheelSelection.pick(40, -40, 12));
        assertEquals(-1, WheelSelection.pick(15, 20, 12));
        assertEquals(-1, WheelSelection.pick(0, 0, 12));
        assertEquals(0, WheelSelection.pick(0, -26, 12));
    }

    @Test
    void neighbouringLabelsDoNotCoverEachOther() {
        for (int count = 12; count <= 19; count++)
            for (int i = 0; i < count; i++) {
                int j = (i + 1) % count;
                double a = Math.toRadians((i + 0.5) * 360 / count), b = Math.toRadians((j + 0.5) * 360 / count);
                double ri = WheelSelection.radius(i, count), rj = WheelSelection.radius(j, count);
                double gap = Math.hypot(ri * Math.sin(a) - rj * Math.sin(b), ri * Math.cos(a) - rj * Math.cos(b));
                assertTrue(gap >= 34, count + " modes: " + i + " and " + j + " are " + gap + " apart");
            }
    }

    @Test
    void eachLabelSelectsItsOwnMode() {
        for (int i = 0; i < 12; i++) {
            double mid = Math.toRadians(-90 + i * 30 + 15);
            assertEquals(i, WheelSelection.pick((int) (78 * Math.cos(mid)), (int) (78 * Math.sin(mid)), 12));
        }
    }
}
