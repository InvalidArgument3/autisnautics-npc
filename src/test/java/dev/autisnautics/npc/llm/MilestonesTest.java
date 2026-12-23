package dev.autisnautics.npc.llm;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MilestonesTest {
    private static final String PLAN="""
        [{"id":"planks","item":"minecraft:oak_planks","action":"craft","count":4},
         {"id":"table","after":["planks"],"action":"craft","item":"minecraft:crafting_table","count":1}]
        """;
    private Milestones parse(String data){return Milestones.parse(JsonParser.parseString(data).getAsJsonArray());}
    @Test void checkpointSubtractsStockAndDoesNotRepeatConsumedIngredients(){
        var graph=parse(PLAN);
        assertEquals(2,graph.next(s->2).get("count").getAsInt());
        assertTrue(graph.confirm(s->4));
        graph=Milestones.load(graph.save());
        assertEquals("table",graph.next(s->0).get("id").getAsString());
        assertFalse(graph.confirm(s->0));
        assertNull(Milestones.load(graph.save()).next(s->0));
    }
    @Test void rejectsInvalidDependenciesAndActions(){
        for(var invalid:new String[]{PLAN.replace("[\"planks\"]","[\"table\"]"),PLAN.replace("craft\"","attack\""),
            PLAN.replace("\"table\"","\"planks\""),PLAN.replace(":4}",":0}")})
            assertThrows(IllegalArgumentException.class,()->parse(invalid));
    }
    @Test void acceptsGatherMilestonesWithoutItemFieldIncludingBlockTags(){
        var payload=JsonParser.parseString("""
            {"action":"objective",
             "targets":[{"item":"create:crushing_wheel","count":1,"additional":true}],
             "planText":"Gather wood and stone first",
             "milestones":[
               {"id":"wood","action":"gather","block":"#minecraft:logs","count":16,"radius":32},
               {"id":"stone","action":"gather","block":"minecraft:cobblestone","count":16,"radius":32}
             ]}
            """).getAsJsonObject();
        assertEquals(1,ObjectiveTargets.parse(payload,id->0).get("create:crushing_wheel"));
        var graph=Milestones.parse(payload.getAsJsonArray("milestones"));
        assertTrue(graph.validItems(id->id.equals("minecraft:cobblestone")));
        assertEquals("wood",graph.next(id->0).get("id").getAsString());
        assertTrue(graph.confirm(id->0));
        assertEquals("stone",graph.next(id->0).get("id").getAsString());
        assertTrue(graph.confirm(id->16));
        assertNull(graph.next(id->0));
    }
}
