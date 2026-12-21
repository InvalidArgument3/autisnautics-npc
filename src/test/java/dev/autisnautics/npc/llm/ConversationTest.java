package dev.autisnautics.npc.llm;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConversationTest {
    @Test void conversationHasNoNpcOrWorldContext(){
        var user=UUID.randomUUID();
        var request=Request.conversation(user,List.of("Player: first","Assistant: second","Player: third"));
        var body=request.toChatJson("test");
        var messages=body.getAsJsonArray("messages");
        assertTrue(messages.get(0).getAsJsonObject().get("content").getAsString().startsWith("Private Minecraft conversation."));
        assertEquals("Conversation:\nPlayer: first\nAssistant: second\nPlayer: third",messages.get(1).getAsJsonObject().get("content").getAsString());
        assertFalse(body.toString().contains(user.toString()));
        var schema=request.toApiJson("test").getAsJsonArray("tools").get(0).getAsJsonObject().getAsJsonObject("input_schema");
        assertTrue(schema.toString().contains("say"));
        assertFalse(schema.toString().contains("plan"));
    }
    @Test void filterCatalogForProvider(){
        var rows="""
            {"data":[{"id":"anthropic/claude-a"},{"id":"other"},{"id":"other"},{"id":"bad name"}]}
            """;
        assertEquals(List.of("anthropic/claude-a"),ModelCatalog.parse(Providers.CLAUDE_ROUTER,rows));
        assertEquals(List.of("anthropic/claude-a","other"),ModelCatalog.parse(Providers.OPENROUTER,rows));
        var cache="""
            {"models":[{"slug":"gpt-test"},{"slug":"internal"}]}
            """;
        assertEquals(Set.of("gpt-test",LlmService.ASTRA),Set.copyOf(ModelCatalog.parse(Providers.CODEX,cache)));
    }
}
