package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.autisnautics.npc.llm.Tactics.Style.*;

class TacticsTest {
    @Test void ownerChoiceSurvivesReloadAndNeedsEvidence() {
        var t=new Tactics();
        assertFalse(t.request(BALANCED));
        assertTrue(t.request(CAUTIOUS));
        t=Tactics.load(t.save());
        assertEquals(BALANCED,t.active());
        t.record(true,40);
        assertFalse(t.record(true,40));
        assertEquals(CAUTIOUS,t.active());
        assertFalse(t.request(QUICK));
        t.record(false,5);
        assertEquals(BALANCED,t.active());
    }

    @Test void twoRealWinsRequiredAndRegressionFallsBack() {
        var t=new Tactics();
        assertFalse(t.record(true,40));
        assertTrue(t.record(true,60));
        assertEquals(QUICK,t.active());
        t.record(true,10);
        assertTrue(t.testing());
        t.record(true,20);
        assertFalse(t.testing());
        assertEquals(QUICK,t.active());
        t.record(true,20);
        t.record(true,20);
        t.record(false,1);
        assertFalse(t.testing());
        assertEquals(QUICK,t.active());
        t.record(true,10);
        t.record(true,10);
        t.record(true,20);
        t.record(true,21);
        assertEquals(QUICK,t.active());
    }

    @Test void pendingTrialSurvivesReloadAndRejectsStaleOrExtraFields() {
        var book=new SkillBook();
        var t=new Tactics();
        book.tactics.put("NAVIGATION",t);
        t.record(true,100);
        t.record(true,100);
        var answer=new JsonObject();
        answer.addProperty("action","plan");
        answer.addProperty("style","CAUTIOUS");
        answer.addProperty("steps","attack");
        t.suggest(2,answer);
        assertEquals(QUICK,t.active());
        answer.remove("steps");
        t.suggest(2,answer);
        t.record(true,30);
        var copy=new SkillBook();
        book.save().forEach(copy::load);
        t=copy.tactics.get("NAVIGATION");
        answer.addProperty("style","QUICK");
        t.suggest(2,answer);
        assertEquals(CAUTIOUS,t.active());
        t.record(true,20);
        assertFalse(t.testing());
        assertEquals(CAUTIOUS,t.active());
    }
}
