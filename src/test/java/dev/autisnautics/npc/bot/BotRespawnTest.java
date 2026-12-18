package dev.autisnautics.npc.bot;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BotRespawnTest {
    @Test
    void keepInventoryPolicyMatrix() {
        assertFalse(BotRespawn.shouldKeepItemsAndXp(true, false));
        assertTrue(BotRespawn.shouldResetExperience(true, false));

        assertTrue(BotRespawn.shouldKeepItemsAndXp(true, true));
        assertFalse(BotRespawn.shouldResetExperience(true, true));

        assertTrue(BotRespawn.shouldKeepItemsAndXp(false, false));
        assertFalse(BotRespawn.shouldResetExperience(false, false));

        assertTrue(BotRespawn.shouldKeepItemsAndXp(false, true));
        assertFalse(BotRespawn.shouldResetExperience(false, true));
    }

    @Test
    void delayCounterAndRespawnEligibility() {
        assertEquals(1, BotRespawn.nextDeadTicks(0));
        assertEquals(1, BotRespawn.nextDeadTicks(-5));
        assertEquals(25, BotRespawn.nextDeadTicks(24));

        assertFalse(BotRespawn.isDelayElapsed(19, 20));
        assertTrue(BotRespawn.isDelayElapsed(20, 20));
        assertTrue(BotRespawn.isDelayElapsed(25, 20));
        assertFalse(BotRespawn.isDelayElapsed(0, 0));
        assertTrue(BotRespawn.isDelayElapsed(1, 0));

        assertFalse(BotRespawn.shouldAttemptRespawn(true, false, false, 100, 20));
        assertFalse(BotRespawn.shouldAttemptRespawn(false, true, true, 100, 20));
        assertFalse(BotRespawn.shouldAttemptRespawn(true, true, true, 19, 20));
        assertTrue(BotRespawn.shouldAttemptRespawn(true, true, true, 20, 20));
        assertTrue(BotRespawn.shouldAttemptRespawn(true, false, true, 20, 20));
    }

    @Test
    void restoredVitalConstantsMatchFreshPlayer() {
        assertEquals(20, BotRespawn.RESTORED_FOOD);
        assertEquals(5.0f, BotRespawn.RESTORED_SATURATION);
        assertEquals(0.0f, BotRespawn.RESTORED_EXHAUSTION);
    }
}
