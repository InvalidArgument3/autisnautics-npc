package dev.autisnautics.npc.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WheelSelectionTest {
    @Test
    void returningToCentreCancelsInsteadOfSendingTheCurrentMode() {
        assertEquals(1, WheelSelection.pick(40, -40, 12));
        assertEquals(-1, WheelSelection.pick(15, 20, 12));
        assertEquals(-1, WheelSelection.pick(0, 0, 12));
        assertEquals(0, WheelSelection.pick(0, -26, 12));
    }

    @Test
    void eachLabelSelectsItsOwnMode() {
        for (int i = 0; i < 12; i++) {
            double mid = Math.toRadians(-90 + i * 30 + 15);
            assertEquals(i, WheelSelection.pick((int) (78 * Math.cos(mid)), (int) (78 * Math.sin(mid)), 12));
        }
    }
}
