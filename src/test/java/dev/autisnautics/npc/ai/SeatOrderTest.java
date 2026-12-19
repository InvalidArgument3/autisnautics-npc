package dev.autisnautics.npc.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SeatOrderTest {

    @Test
    void distinguishesBenchesFromWorkstations() {
        assertTrue(Seating.SeatNames.matches("oak_bench"));
        assertTrue(Seating.SeatNames.matches("bench"));
        assertFalse(Seating.SeatNames.matches("engineers_workbench"));
    }

    @Test
    void sitOrderTypeExists() {
        assertNotNull(Order.Type.valueOf("SIT"));
    }
}
