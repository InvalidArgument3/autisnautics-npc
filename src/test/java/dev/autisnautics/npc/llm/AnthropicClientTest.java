package dev.autisnautics.npc.llm;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Messages API client against a local stub server. No real service, no real key. */
public class AnthropicClientTest {
    private static final String KEY = "test-secret-key-12345";
    private static final String GOOD = """
        {"content":[{"type":"tool_use","name":"give_order","input":{"action":"goto","x":1,"y":2,"z":3}}],
         "usage":{"input_tokens":10,"output_tokens":5}}""";

    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private final List<String[]> stub = new ArrayList<>(); // status, retryAfter, body
    private final List<String> seenApiKey = new ArrayList<>();
    private final List<String> seenVersion = new ArrayList<>();
    private final List<String> seenBodies = new ArrayList<>();
    private volatile long delayMillis;

    @BeforeEach
    void start() throws Exception {
        LlmService.stop();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", ex -> {
            int hit = hits.incrementAndGet();
            seenApiKey.add(ex.getRequestHeaders().getFirst("x-api-key"));
            seenVersion.add(ex.getRequestHeaders().getFirst("anthropic-version"));
            String reqBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            synchronized (seenBodies) { seenBodies.add(reqBody); }
            if (delayMillis > 0) {
                try { Thread.sleep(delayMillis); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
            String[] s = stub.get(Math.min(hit - 1, stub.size() - 1));
            byte[] bytes = s[2].getBytes(StandardCharsets.UTF_8);
            if (s[1] != null) ex.getResponseHeaders().set("Retry-After", s[1]);
            ex.sendResponseHeaders(Integer.parseInt(s[0]), bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        stub.clear();
        hits.set(0);
        delayMillis = 0;
    }

    @AfterEach
    void stop() {
        server.stop(0);
        LlmService.stop();
    }

    private AnthropicClient client(LlmBudget budget) {
        return new AnthropicClient("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/messages",
            "test-model", KEY, budget, Duration.ofSeconds(2));
    }

    private AnthropicClient client() {
        return client(new LlmBudget(200000, 20, 4));
    }

    private static Request request() {
        return new Request(UUID.randomUUID(), UUID.randomUUID(), "Testy", "following you",
            1, 2, 3, 20f, Map.of("minecraft:oak_planks", 3), List.of("minecraft:stone"), List.of("hello"), List.of(), null);
    }

    private static void assertNoKey(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            String msg = String.valueOf(c.getMessage());
            assertFalse(msg.contains(KEY), "key leaked into error: " + msg);
        }
    }

    @Test
    void emberUsesChatFormatWithRoomForReasoning() {
        var body = request().toChatJson(LlmService.EMBER);
        assertEquals("low", body.getAsJsonObject("reasoning").get("effort").getAsString());
        assertEquals(4096, body.get("max_tokens").getAsInt());
        assertFalse(body.has("tools"));
        assertFalse(request().toChatJson("local").has("reasoning"));
    }

    @Test
    void qwenIsAskedNotToThinkAndNoOneElseGetsTheField() {
        var qwen = request().toChatJson("Qwen4-35B-fast");
        assertFalse(qwen.getAsJsonObject("chat_template_kwargs").get("enable_thinking").getAsBoolean());
        assertFalse(request().toChatJson("gpt-6").has("chat_template_kwargs"));
    }

    @Test
    void goodAnswer() throws Exception {
        stub.add(new String[] {"200", null, GOOD});
        var answer = client().ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("goto", answer.get("action").getAsString());
        assertEquals(KEY, seenApiKey.get(0));
        assertEquals("2023-06-01", seenVersion.get(0));
        String body = seenBodies.get(0);
        assertTrue(body.contains("\"give_order\""), body);
        assertTrue(body.contains("\"max_tokens\":1200"), body);
        Request r = request();
        assertFalse(body.contains(r.botId().toString()), "bot id sent");
        assertFalse(body.contains(r.askerId().toString()), "asker id sent");
    }

    @Test
    void unauthorizedSwitchesOff() {
        stub.add(new String[] {"401", null, "{\"error\":\"nope\"}"});
        AnthropicClient c = client();
        ExecutionException e = assertThrows(ExecutionException.class,
            () -> c.ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertNoKey(e);
        assertTrue(c.isOff());
        assertThrows(ExecutionException.class, () -> c.ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(1, hits.get(), "second request was made after switch-off");
    }

    @Test
    void rateLimitedThenGood() throws Exception {
        stub.add(new String[] {"429", "1", "{}"});
        stub.add(new String[] {"200", null, GOOD});
        var answer = client().ask(request()).get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("goto", answer.get("action").getAsString());
        assertEquals(2, hits.get());
    }

    @Test
    void garbageFails() {
        stub.add(new String[] {"200", null, "this is not json"});
        ExecutionException e = assertThrows(ExecutionException.class,
            () -> client().ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertNoKey(e);
    }

    @Test
    void hugeAnswerIsCutOff() {
        stub.add(new String[] {"200", null, "a".repeat(10 * 1024 * 1024)});
        ExecutionException e = assertThrows(ExecutionException.class,
            () -> client().ask(request()).get(15, java.util.concurrent.TimeUnit.SECONDS));
        assertNoKey(e);
        assertTrue(String.valueOf(e.getCause().getMessage()).contains("too large"), String.valueOf(e.getCause().getMessage()));
    }

    @Test
    void noAnswerTimesOut() {
        stub.add(new String[] {"200", null, GOOD});
        delayMillis = 5000;
        AnthropicClient c = new AnthropicClient("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/messages",
            "test-model", KEY, new LlmBudget(200000, 20, 4), Duration.ofSeconds(1));
        ExecutionException e = assertThrows(ExecutionException.class,
            () -> c.ask(request()).get(10, java.util.concurrent.TimeUnit.SECONDS));
        assertNoKey(e);
    }

    @Test
    void budgetUsedUpStopsRequests() throws Exception {
        stub.add(new String[] {"200", null, GOOD});
        AnthropicClient c = client(new LlmBudget(200000, 1, 4));
        c.ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS);
        ExecutionException e = assertThrows(ExecutionException.class,
            () -> c.ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertNoKey(e);
        assertEquals(1, hits.get());
    }

    @Test
    void oneOpenRequestPerBot() throws Exception {
        stub.add(new String[] {"200", null, GOOD});
        delayMillis = 800;
        AnthropicClient c = client();
        Request r = request();
        var first = c.ask(r);
        assertThrows(Exception.class, () -> c.ask(r).get(5, java.util.concurrent.TimeUnit.SECONDS));
        first.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, hits.get());
    }

    @Test
    void disabledServiceMakesNoRequest() {
        stub.add(new String[] {"200", null, GOOD});
        assertFalse(LlmService.active());
        assertThrows(Exception.class, () -> LlmService.ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(0, hits.get());
        assertTrue(LlmService.drain().size() == 1, "failure still lands on the queue");
    }

    @Test
    void budgetWindowsAndTokens() {
        Clock fixed = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);
        LlmBudget b = new LlmBudget(100, 20, 2, fixed);
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID();
        assertTrue(b.tryAcquire(p1));
        assertTrue(b.tryAcquire(p1));
        assertFalse(b.tryAcquire(p1), "per-player limit");
        assertTrue(b.tryAcquire(p2), "other player unaffected");
        b.addTokens(100);
        assertFalse(b.tryAcquire(p2), "token budget used up");

        LlmBudget unlimited = new LlmBudget(0, 20, 2, fixed);
        unlimited.addTokens(1_000_000);
        assertTrue(unlimited.tryAcquire(p1), "0 maxTokensPerDay means unlimited");
    }

    @Test
    void requestJsonHasNoIds() {
        Request r = request();
        String json = r.toApiJson("test-model").toString();
        assertFalse(json.contains(r.botId().toString()));
        assertFalse(json.contains(r.askerId().toString()));
        assertTrue(json.contains("give_order"));
        assertTrue(json.contains("Testy"));
    }

    @Test
    void thinkingModelsUseAutoToolChoiceAndNormalModelsForceGiveOrder() {
        var thinking = request().toApiJson("deepseek/deepseek-v4.1-flash:thinking").getAsJsonObject("tool_choice");
        assertEquals("auto", thinking.get("type").getAsString());
        assertFalse(thinking.has("name"));

        var dashThinking = request().toApiJson("custom-model-thinking").getAsJsonObject("tool_choice");
        assertEquals("auto", dashThinking.get("type").getAsString());

        var normal = request().toApiJson("deepseek/deepseek-v4.1-flash-1214").getAsJsonObject("tool_choice");
        assertEquals("tool", normal.get("type").getAsString());
        assertEquals("give_order", normal.get("name").getAsString());
    }

    @Test
    void toolChoiceUnsupportedDetectionIsNarrow() {
        String nanoGptError = """
            {"type":"error","error":{"type":"invalid_request_error","message":"Thinking mode for this model does not support `tool_choice: required` or a named tool choice.","code":"tool_choice_unsupported","param":"tool_choice"}}""";
        assertTrue(AnthropicClient.isToolChoiceUnsupported(400, nanoGptError));
        assertTrue(AnthropicClient.isToolChoiceUnsupported(400, "{\"error\":{\"message\":\"This model does not support tool_choice\"}}"));
        assertFalse(AnthropicClient.isToolChoiceUnsupported(401, nanoGptError));
        assertFalse(AnthropicClient.isToolChoiceUnsupported(429, nanoGptError));
        assertFalse(AnthropicClient.isToolChoiceUnsupported(400, "{\"error\":{\"message\":\"invalid json\"}}"));
    }

    @Test
    void retriesOnceWithAutoWhenServerRejectsForcedToolChoice() throws Exception {
        String err = """
            {"type":"error","error":{"type":"invalid_request_error","message":"Thinking mode for this model does not support `tool_choice: required` or a named tool choice.","code":"tool_choice_unsupported","param":"tool_choice"}}""";
        stub.add(new String[] {"400", null, err});
        stub.add(new String[] {"200", null, GOOD});
        var answer = client().ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("goto", answer.get("action").getAsString());
        assertEquals(2, hits.get());
        assertTrue(seenBodies.get(0).contains("\"type\":\"tool\""), seenBodies.get(0));
        var retryChoice = com.google.gson.JsonParser.parseString(seenBodies.get(1))
            .getAsJsonObject().getAsJsonObject("tool_choice");
        assertEquals("auto", retryChoice.get("type").getAsString());
        assertFalse(retryChoice.has("name"));
    }

    @Test
    void toolChoiceUnsupportedDoesNotRetryMoreThanOnce() {
        String err = """
            {"type":"error","error":{"type":"invalid_request_error","code":"tool_choice_unsupported"}}""";
        stub.add(new String[] {"400", null, err});
        stub.add(new String[] {"400", null, err});
        ExecutionException e = assertThrows(ExecutionException.class,
            () -> client().ask(request()).get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(String.valueOf(e.getCause().getMessage()).contains("400"));
        assertEquals(2, hits.get());
    }

    @Test void routesOnlyEstablishedWork(){
        var client=new AnthropicClient("http://127.0.0.1:19128/v1/chat/completions","planner","",
            new LlmBudget(999,10,10),java.time.Duration.ofSeconds(5),"routine");
        var q=request();
        assertEquals("planner",client.select(q));
        var step=new Request(q.botId(),q.askerId(),q.botName(),"WORK LOOP | routine | craft",1,2,3,20,
            Map.of(),List.of(),List.of("make sticks"),List.of(),null);
        assertEquals("routine",client.select(step));
        assertEquals("planner",client.select(Request.conversation(q.askerId(),List.of("WORK LOOP | routine | "))));
    }
}
