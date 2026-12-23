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
    @Test void rejectsInvalidDependenciesAndCounts(){
        for(var invalid:new String[]{PLAN.replace("[\"planks\"]","[\"table\"]"),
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
    @Test void dropsUnknownMilestoneItemsAndKeepsValidStepsAndTargets(){
        var payload=JsonParser.parseString("""
            {"action":"objective",
             "targets":[{"item":"create:crushing_wheel","count":1,"additional":true}],
             "planText":"Gather materials for Create Crushing Wheel.",
             "milestones":[
               {"id":"iron_ingots","action":"craft","item":"minecraft:iron_ingot","count":8},
               {"id":"iron_rods","after":["iron_ingots"],"action":"craft","item":"create:iron_rod","count":4},
               {"id":"wood_planks","after":["iron_rods"],"action":"gather","block":"#minecraft:logs","count":16,"radius":32},
               {"id":"crafting_table","after":["wood_planks"],"action":"craft","item":"minecraft:crafting_table","count":1}
             ]}
            """).getAsJsonObject();
        assertEquals(1,ObjectiveTargets.parse(payload,id->0).get("create:crushing_wheel"));
        var graph=Milestones.parse(payload.getAsJsonArray("milestones"));
        var dropped=graph.dropInvalidItems(id->id.startsWith("minecraft:"));
        assertEquals(java.util.List.of("iron_rods"),dropped);
        assertTrue(graph.validItems(id->id.startsWith("minecraft:")));
        assertEquals("iron_ingots",graph.next(id->0).get("id").getAsString());
        assertTrue(graph.confirm(id->8));
        assertEquals("wood_planks",graph.next(id->0).get("id").getAsString());
        assertTrue(graph.confirm(id->0));
        assertEquals("crafting_table",graph.next(id->0).get("id").getAsString());
        assertTrue(graph.confirm(id->1));
        assertNull(graph.next(id->0));
    }
    @Test void dropsNonSupplyMilestoneActionsAndPrunesDependencies(){
        var payload=JsonParser.parseString("""
            {"action":"objective",
             "targets":[{"item":"minecraft:iron_axe","count":1,"additional":true}],
             "planText":"Smelt 39 raw iron",
             "milestones":[
               {"id":"furnace","action":"goto","x":-151,"y":447,"z":-6111},
               {"id":"smelt","after":["furnace"],"action":"craft","item":"minecraft:iron_ingot","count":39},
               {"id":"store","after":["smelt"],"action":"deposit","item":"minecraft:iron_ingot","count":39}
             ]}
            """).getAsJsonObject();
        assertEquals(1,ObjectiveTargets.parse(payload,id->0).get("minecraft:iron_axe"));
        var graph=Milestones.parse(payload.getAsJsonArray("milestones"));
        assertFalse(graph.isEmpty());
        assertEquals("smelt",graph.next(id->0).get("id").getAsString());
        assertTrue(graph.confirm(id->39));
        assertNull(graph.next(id->0));
    }
    @Test void allNonSupplyActionsYieldEmptyPlan(){
        var graph=parse("""
            [{"id":"move","action":"goto","x":0,"y":64,"z":0},
             {"id":"hit","after":["move"],"action":"attack"}]
            """);
        assertTrue(graph.isEmpty());
        assertNull(graph.next(id->0));
    }
}
