package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RequestCapabilitiesTest {
    @Test void systemAndToolDescriptionDeclareCapabilitiesAndFollow() {
        var req = new Request(
            UUID.randomUUID(), UUID.randomUUID(), "Vesna", "idle",
            0, 64, 0, 20f, Map.of(), List.of(), List.of("Follow me."), List.of(), null
        );
        var api = req.toApiJson("test");
        var system = api.get("system").getAsString();
        assertTrue(system.contains("CAPABILITIES:"));
        assertTrue(system.contains("Never say you lack an action, cannot follow"));
        assertTrue(system.contains("\"follow me\" = action follow, no coordinates needed"));
        assertTrue(system.contains("hostile mobs only; never players"));

        var tool = api.getAsJsonArray("tools").get(0).getAsJsonObject();
        var desc = tool.get("description").getAsString();
        assertTrue(desc.contains("follow"));
        assertTrue(desc.contains("come"));
        assertTrue(desc.contains("stay"));
        assertTrue(desc.contains("goto"));

        var chatSystem = req.toChatJson("test").getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
        assertTrue(chatSystem.contains("CAPABILITIES:"));
        assertTrue(chatSystem.contains("Output only one JSON object"));
    }

    @Test void conversationPromptMentionsFollowWithoutEnablingOrders() {
        var req = Request.conversation(UUID.randomUUID(), List.of("Player: can you follow me?"));
        var api = req.toApiJson("test");
        var system = api.get("system").getAsString();
        assertTrue(system.contains("follow"));
        assertTrue(system.contains("Do not claim a bot lacks a follow action or cannot follow"));
        var schema = api.getAsJsonArray("tools").get(0).getAsJsonObject().getAsJsonObject("input_schema");
        assertTrue(schema.toString().contains("\"say\""));
        assertFalse(schema.toString().contains("\"follow\""));
    }
}
