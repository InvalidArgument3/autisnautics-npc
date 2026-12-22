package dev.autisnautics.npc.ai;

import org.junit.jupiter.api.Test;
import static dev.autisnautics.npc.ai.DivePlan.Step.*;
import static org.junit.jupiter.api.Assertions.*;

class DivePlanTest {
    private final DivePlan plan = new DivePlan();

    @Test void abortsAtReserveEvenWithLoot() {
        assertEquals(MINE, plan.update(101,300,true,false,false,false,true));
        assertEquals(RECHARGE, plan.update(100,300,true,false,false,false,true));
        assertEquals(RECHARGE, plan.update(99,300,true,true,true,false,true));
    }

    @Test void choosesNearestIntactColumnPreferringLiftOnTie() {
        assertTrue(DivePlan.useDown(1,4));
        assertFalse(DivePlan.useDown(4,1));
        assertFalse(DivePlan.useDown(1,1));
        assertTrue(DivePlan.useDown(1,Double.POSITIVE_INFINITY));
        assertFalse(DivePlan.useDown(Double.POSITIVE_INFINITY,1));
    }

    @Test void retriesMiningOnlyAfterFullRecharge() {
        assertEquals(RECHARGE, plan.update(85,300,true,false,false,false,true));
        assertEquals(RECHARGE, plan.update(299,300,true,false,false,false,true));
        assertEquals(MINE, plan.update(300,300,true,false,false,false,true));
    }

    @Test void waitsForActualPickupAndReturns() {
        assertEquals(DESCEND, plan.update(300,300,false,false,false,true,true));
        assertEquals(PICKUP, plan.update(125,300,true,true,false,false,true));
        assertEquals(ASCEND, plan.update(124,300,true,true,true,false,true));
        assertEquals(EXIT, plan.update(300,300,false,true,true,true,true));
    }

    @Test void missingColumnsTriggerSurfaceAbort() {
        assertEquals(SURFACE, plan.update(100,300,true,false,false,false,false));
        assertEquals(SURFACE, plan.update(110,300,false,false,false,false,true));
        assertEquals(EXIT, plan.update(145,300,false,false,false,true,true));
    }
}
