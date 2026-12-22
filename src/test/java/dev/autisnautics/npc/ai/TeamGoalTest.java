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

    @Test void restartKeepsLearningAndReleasesOnlyUnfinishedWork() {
        var team = new TeamGoal("minecraft:stick", 40, 2, null);
        team.claim(0, 0);
        team.result(0, false, 10, 2);
        team.claim(1, 10);
        var restored = TeamGoal.restore(team.checkpoint(new int[]{0, 3}));
        assertEquals(35, restored.remaining());
        assertEquals(38, team.remaining());
        assertEquals(0, restored.claim(0, 209));
        assertEquals(4, restored.claim(0, 210));
        for (int i = 0; i < 5; i++) {
            restored.claim(0, 210 + i * 200);
            restored.result(0, false, 210 + i * 200);
        }
        assertTrue(restored.exhausted());
    }

    @Test void repeatedUnloadAndRestartCannotDoubleCredit() {
        var team = new TeamGoal("minecraft:stick", 10, 2, null);
        assertEquals(5, team.claim(0, 0));
        assertEquals(5, team.claim(1, 0));
        team.release(0, 2);
        team.release(0, 2);
        team.result(1, true, 1);
        assertEquals(3, team.remaining());
        assertEquals(2, team.claim(1, 2));
        var restored = TeamGoal.restore(team.checkpoint(new int[]{2, 2}));
        assertEquals(1, restored.remaining());
        assertEquals(1, restored.claim(0, 3));
        restored.result(0, true, 4);
        assertTrue(restored.finished());
    }

    @Test void creditSurplusEvenDuringUnloadAndRestart() {
        var team = new TeamGoal("minecraft:stick", 16, 2, null);
        team.claim(0, 0);
        team.claim(1, 0);
        team.release(0, 0);
        team.result(1, true, 1, 8);
        assertEquals(4, team.claim(1, 2));
        team.result(1, true, 3, 4);
        assertEquals(2, team.claim(1, 4));
        assertEquals(0, team.checkpoint(new int[]{0,4}).left());
        team.release(1, 4);
        assertTrue(team.finished());
    }

    @Test void reservationsNeverGoNegativeAndShortSuccessIsNotCreditedInFull() {
        var goal = new TeamGoal("minecraft:stick", 12, 2, null);
        assertEquals(8, goal.claim(0,0,4));
        assertEquals(4, goal.claim(1,0,4));
        goal.result(0,true,1,10);
        assertEquals(0, goal.claim(0,2));
        goal.result(1,true,3,1);
        assertEquals(1,goal.remaining());
    }

    @Test void partialDeliverySurvivesCheckpointAndSleep() {
        var target=new TeamGoal.Destination("minecraft:overworld",123L);
        var goal=new TeamGoal("minecraft:stick",16,2,null).deliverTo(target);
        goal.claim(0,0);
        goal.claim(1,0);
        goal.result(0,true,1,8);
        assertTrue(goal.beginDelivery(0));
        var restored=TeamGoal.restore(goal.checkpoint(new int[]{3,8}));
        assertEquals(target,restored.destination());
        assertEquals(0,restored.remaining());
        assertEquals(5,restored.cargo(0));
        assertEquals(8,restored.cargo(1));
        assertFalse(restored.finished());
        assertTrue(restored.beginDelivery(1));
        assertFalse(restored.beginDelivery(0));
        restored.release(1,4);
        assertEquals(4,restored.cargo(1));
        assertTrue(restored.beginDelivery(0));
        restored.delivered(0,5);
        restored.abandon(1);
        assertEquals(4,restored.missed());
        assertTrue(restored.finished());
        assertEquals(8,goal.cargo(0));
    }
}
