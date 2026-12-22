package dev.autisnautics.npc.llm;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ProgramTest {
    private Program compile(String json) {
        return new Program(JsonParser.parseString(json).getAsJsonObject(),Map.of("wins",2),step->{
            if(!step.get("action").getAsString().equals("craft")) throw new IllegalArgumentException();
        });
    }
    @Test void functionsStateAndBranches() {
        var p=compile("""
            {"functions":{"plus":[{"action":"add","var":"wins","value":1}]},
             "steps":[{"action":"load","var":"wins"},{"action":"repeat","times":3,"steps":[{"action":"call","name":"plus"}]},
             {"action":"if","var":"wins","op":"eq","value":5,"then":[{"action":"store","var":"wins"}]}]}
            """);
        assertNull(p.next(0,s->0));
        assertEquals(5,p.writes().get("wins"));
    }
    @Test void parallelWaitsJoinAndOneShotRecovery() {
        var p=compile("""
            {"steps":[{"action":"parallel","lanes":[[{"action":"wait","ticks":12}],[{"action":"wait","ticks":8}]]},
            {"action":"check","var":"test","op":"gt","value":0}],"on_failure":[{"action":"craft"}]}
            """);
        assertNull(p.next(0,s->0));
        assertNull(p.next(8,s->0));
        assertThrows(IllegalStateException.class,()->p.next(12,s->0));
        assertTrue(p.event("on_failure"));
        assertFalse(p.event("on_failure"));
        assertEquals("craft",p.next(12,s->0).get("action").getAsString());
    }
    @Test void rejectRecursionExpansionAndHiddenActions() {
        assertThrows(IllegalArgumentException.class,()->compile("""
            {"functions":{"a":[{"action":"call","name":"a"}]},"steps":[{"action":"craft"}]}
            """));
        assertThrows(IllegalArgumentException.class,()->compile("""
            {"steps":[{"action":"repeat","times":8,"steps":[{"action":"repeat","times":8,"steps":[{"action":"craft"},{"action":"craft"}]}]}]}
            """));
        assertThrows(IllegalArgumentException.class,()->compile("""
            {"steps":[{"action":"if","var":"a","op":"eq","value":1,"then":[{"action":"shell"}]}]}
            """));
    }
    @Test void skippedBranchAndUndispatchedActionDoNotCount() {
        var p=compile("""
            {"steps":[{"action":"if","var":"flag","op":"gt","value":0,"then":[{"action":"wait","ticks":2}]},
            {"action":"craft"}]}
            """);
        var step=p.next(0,s->0);
        assertEquals(java.util.Set.of("if"),p.actions());
        p.dispatched(step);
        assertEquals(java.util.Set.of("if","craft"),p.actions());
    }
}
