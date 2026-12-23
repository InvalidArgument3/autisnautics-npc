package dev.autisnautics.npc.llm;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorkGoalTargetsTest {

    @Test
    void parsesFullIronArmorObjective() {
        var json = JsonParser.parseString("""
            {"action":"objective","targets":[
              {"item":"minecraft:iron_helmet"},
              {"item":"minecraft:iron_chestplate","count":1},
              {"item":"minecraft:iron_leggings","count":1},
              {"item":"minecraft:iron_boots"}
            ]}
            """).getAsJsonObject();

        Map<String, Integer> parsed = ObjectiveTargets.parse(json, id -> 0);
        assertEquals(4, parsed.size());
        assertEquals(1, parsed.get("minecraft:iron_helmet"));
        assertEquals(1, parsed.get("minecraft:iron_chestplate"));
        assertEquals(1, parsed.get("minecraft:iron_leggings"));
        assertEquals(1, parsed.get("minecraft:iron_boots"));
    }

    @Test
    void parsesSingleTopLevelItemAndDuplicateTargets() {
        var single = JsonParser.parseString("{\"action\":\"objective\",\"item\":\"minecraft:iron_chestplate\"}")
            .getAsJsonObject();
        assertEquals(Map.of("minecraft:iron_chestplate", 1), ObjectiveTargets.parse(single, id -> 0));

        var dup = JsonParser.parseString("""
            {"action":"objective","targets":[
              {"item":"minecraft:iron_boots","count":1},
              {"item":"minecraft:iron_boots","count":2}
            ]}
            """).getAsJsonObject();
        assertEquals(Map.of("minecraft:iron_boots", 2), ObjectiveTargets.parse(dup, id -> 0));
    }

    @Test
    void rejectsOutOfRangeOrNonNumericCount() {
        var badCount = JsonParser.parseString("{\"action\":\"objective\",\"targets\":[{\"item\":\"minecraft:iron_helmet\",\"count\":\"one\"}]}")
            .getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> ObjectiveTargets.parse(badCount, id -> 0));

        var zeroCount = JsonParser.parseString("{\"action\":\"objective\",\"targets\":[{\"item\":\"minecraft:iron_helmet\",\"count\":0}]}")
            .getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> ObjectiveTargets.parse(zeroCount, id -> 0));
    }

    @Test
    void parsesModdedItemIdsAndNormalizesCase() {
        var json = JsonParser.parseString("{\"action\":\"objective\",\"targets\":[{\"item\":\"Create:Crushing_Wheel\"}]}")
            .getAsJsonObject();
        assertEquals(Map.of("create:crushing_wheel", 1), ObjectiveTargets.parse(json, id -> 0));
    }

    @Test
    void formatsRejectionWhisperWithoutExceptionPrefixes() {
        assertEquals(
            "Target count out of range (1..2304): 10000",
            ObjectiveTargets.rejectionWhisper(new IllegalArgumentException("Target count out of range (1..2304): 10000"))
        );
        assertEquals(
            "Target count out of range (1..2304): 10000",
            ObjectiveTargets.formatRejectionReason("java.lang.IllegalArgumentException: Target count out of range (1..2304): 10000")
        );
        assertEquals(
            "Unknown item",
            ObjectiveTargets.formatRejectionReason("IllegalStateException: IllegalArgumentException: Unknown item")
        );
        assertEquals(
            "I need a valid item, quantity or reachable destination for that task.",
            ObjectiveTargets.rejectionWhisper(new IllegalArgumentException((String) null))
        );
        assertEquals(
            "I need a valid item, quantity or reachable destination for that task.",
            ObjectiveTargets.rejectionWhisper(new java.util.NoSuchElementException("No value present"))
        );
        assertEquals(
            "I need a valid item, quantity or reachable destination for that task.",
            ObjectiveTargets.formatRejectionReason("NoSuchElementException: No value present")
        );
        assertEquals(
            "Unknown item: create:corundum_wheel",
            ObjectiveTargets.rejectionWhisper(new IllegalArgumentException("Unknown item: create:corundum_wheel"))
        );
        String longMsg = "x".repeat(ObjectiveTargets.MAX_REJECTION_LEN + 40);
        String truncated = ObjectiveTargets.formatRejectionReason(longMsg);
        assertEquals(ObjectiveTargets.MAX_REJECTION_LEN, truncated.length());
        assertEquals("...", truncated.substring(truncated.length() - 3));
    }
}
