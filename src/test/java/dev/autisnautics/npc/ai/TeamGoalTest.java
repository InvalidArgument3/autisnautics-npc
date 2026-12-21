package dev.autisnautics.npc.ai;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TeamGoalTest {
    @Test void twoWorkersRecoverWithoutRepeatedInference() {
        int[] calls = {0};
        var goal = new TeamGoal("minecraft:stick", 16, 2, item -> {
            calls[0]++;
            return 999;
        });
        assertEquals(8, goal.claim(0, 0));
        assertEquals(8, goal.claim(1, 0));
        assertEquals(0, goal.claim(1, 1));
        goal.result(0, false, 1);
        goal.result(1, true, 1);
        assertEquals(0, goal.claim(0, 2));
        assertEquals(4, goal.claim(1, 2));
        goal.result(1, true, 3);
        for (int tick = 4; tick < 100; tick++) {
            if (goal.claim(1, tick) > 0) goal.result(1, true, tick);
        }
        assertTrue(goal.finished());
        assertEquals(0, goal.remaining());
        assertEquals(1, calls[0]);
    }

    @Test void independentCooldownsAndBoundedRetriesWithoutStrategy() {
        var goal = new TeamGoal("minecraft:stick", 200, 2, null);
        for (int round = 0; round < 3; round++) {
            int now = round * 200;
            for (int slot = 0; slot < 2; slot++) {
                assertEquals(8 >> round, goal.claim(slot, now));
                goal.result(slot, false, now);
            }
            assertEquals(0, goal.claim(0, now + 199));
        }
        assertTrue(goal.finished());
        assertEquals(200, goal.remaining());
        assertEquals(0, goal.claim(1, 999));
    }
}
