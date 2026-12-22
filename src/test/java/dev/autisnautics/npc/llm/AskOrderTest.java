package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.status.NpcStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AskOrderTest {

    private final NpcStatus.Tracker tracker = new NpcStatus.Tracker();

    @AfterEach
    void tearDown() {
        LlmService.stop();
        tracker.clear();
    }

    @Test
    void argumentsParseNamedUnnamedAndQuotedText() {
        AskOrder.Arguments unnamed = AskOrder.arguments("  get 16 oak logs  ", n -> false);
        assertNull(unnamed.name());
        assertEquals("get 16 oak logs", unnamed.text());

        AskOrder.Arguments named = AskOrder.arguments("Aria get 8 planks", n -> n.equals("Aria"));
        assertEquals("Aria", named.name());
        assertEquals("get 8 planks", named.text());

        AskOrder.Arguments quoted = AskOrder.arguments("Aria \"craft 4 torches\"", n -> n.equals("Aria"));
        assertEquals("Aria", quoted.name());
        assertEquals("craft 4 torches", quoted.text());

        AskOrder.Arguments onlyName = AskOrder.arguments("Aria", n -> n.equals("Aria"));
        assertEquals("Aria", onlyName.name());
        assertEquals("", onlyName.text());
    }

    @Test
    void disabledClientReturnsOffWithoutThinking() {
        LlmService.stop();
        UUID bot = UUID.randomUUID();
        List<NpcStatus.Entry> synced = new ArrayList<>();
        AtomicReference<OrderParser.ParseResult> finished = new AtomicReference<>();

        String feedback = AskOrder.start(bot, 1, UUID.randomUUID(), "get oak", Runnable::run, tracker, synced::add, finished::set);
        assertEquals(AskOrder.OFF, feedback);
        assertTrue(synced.isEmpty());
        assertNull(finished.get());
        assertNull(tracker.get(bot));
    }

    @Test
    void validOrderSetsThinkingDispatchesAndRestoresPreviousMode() {
        UUID bot = UUID.randomUUID();
        tracker.set(bot, 42, NpcStatus.Mode.DIVE, false, "kelp");
        CompletableFuture<String> pending = new CompletableFuture<>();
        LlmService.installClient(fakeOrderClient(pending));

        List<NpcStatus.Entry> synced = new ArrayList<>();
        AtomicReference<OrderParser.ParseResult> finished = new AtomicReference<>();

        String feedback = AskOrder.start(bot, 42, UUID.randomUUID(), "get 12 oak planks", Runnable::run, tracker, synced::add, finished::set);
        assertEquals("Thinking...", feedback);
        assertTrue(tracker.get(bot).thinking());
        assertEquals(1, synced.size());
        assertTrue(synced.get(0).thinking());

        String dup = AskOrder.start(bot, 42, UUID.randomUUID(), "another order", Runnable::run, tracker, synced::add, finished::set);
        assertEquals("Already thinking about an order.", dup);

        pending.complete("{\"item\":\"minecraft:oak_planks\",\"count\":12,\"zone\":\"surface\",\"hint\":\"auto\",\"airReserve\":0}");
        waitFor(finished);
        // The status is synced just after finish returns, on the thread that completed the request.
        long deadline = System.currentTimeMillis() + 5000;
        while (synced.size() < 2 && System.currentTimeMillis() < deadline) Thread.onSpinWait();

        assertTrue(finished.get().ok());
        assertEquals("minecraft:oak_planks", finished.get().order().item());
        assertEquals(12, finished.get().order().count());

        NpcStatus.Entry restored = tracker.get(bot);
        assertNotNull(restored);
        assertFalse(restored.thinking());
        assertEquals(NpcStatus.Mode.DIVE, restored.mode());
        assertEquals("kelp", restored.label());
        assertEquals(2, synced.size());
    }

    @Test
    void malformedJsonBudgetExceededAndGatewayErrorsRestoreStatus() {
        // 1) Malformed JSON
        UUID bot1 = UUID.randomUUID();
        LlmService.installClient(fakeOrderClient(CompletableFuture.completedFuture("not json")));
        AtomicReference<OrderParser.ParseResult> r1 = new AtomicReference<>();
        AskOrder.start(bot1, 1, UUID.randomUUID(), "x", Runnable::run, tracker, e -> {}, r1::set);
        waitFor(r1);
        assertFalse(r1.get().ok());
        assertEquals("Invalid order returned by LLM.", r1.get().error());
        assertNull(tracker.get(bot1));

        // 2) Budget exceeded
        UUID bot2 = UUID.randomUUID();
        LlmService.installClient(fakeOrderClient(CompletableFuture.failedFuture(new IllegalStateException("llm budget used up"))));
        AtomicReference<OrderParser.ParseResult> r2 = new AtomicReference<>();
        AskOrder.start(bot2, 2, UUID.randomUUID(), "x", Runnable::run, tracker, e -> {}, r2::set);
        waitFor(r2);
        assertFalse(r2.get().ok());
        assertEquals("LLM budget exceeded.", r2.get().error());
        assertNull(tracker.get(bot2));

        // 3) Unreachable gateway
        UUID bot3 = UUID.randomUUID();
        LlmService.installClient(fakeOrderClient(CompletableFuture.failedFuture(new RuntimeException("connection refused"))));
        AtomicReference<OrderParser.ParseResult> r3 = new AtomicReference<>();
        AskOrder.start(bot3, 3, UUID.randomUUID(), "x", Runnable::run, tracker, e -> {}, r3::set);
        waitFor(r3);
        assertFalse(r3.get().ok());
        assertEquals("LLM gateway unavailable or timed out.", r3.get().error());
        assertNull(tracker.get(bot3));
    }

    private static LlmClient fakeOrderClient(CompletableFuture<String> response) {
        return new LlmClient() {
            @Override
            public CompletableFuture<JsonObject> ask(Request request) {
                return CompletableFuture.failedFuture(new UnsupportedOperationException());
            }

            @Override
            public CompletableFuture<String> order(UUID bot, UUID owner, String text) {
                return response;
            }
        };
    }

    private static void waitFor(AtomicReference<?> ref) {
        long deadline = System.currentTimeMillis() + 5000;
        while (ref.get() == null && System.currentTimeMillis() < deadline) {
            Thread.onSpinWait();
        }
        assertNotNull(ref.get());
    }
}
