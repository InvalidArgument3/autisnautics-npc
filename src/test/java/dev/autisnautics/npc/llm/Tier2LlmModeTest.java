package dev.autisnautics.npc.llm;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import dev.autisnautics.npc.skill.LifeTrace;
import dev.autisnautics.npc.skill.Skill;
import dev.autisnautics.npc.skill.SkillRegistry;
import dev.autisnautics.npc.skill.Tier2Proposal;
import dev.autisnautics.npc.skill.Tier2Router;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests Tier 2 LLM mode: default-off, OpenAI-compatible client, Path 1 OrderParser,
 * Path 2 Tier2Proposal (new_skill, patch_skill, primitive_gap), rejection, gate promotion,
 * rollback, and zero-token retrieval.
 */
class Tier2LlmModeTest {
    private static final String KEY = "stub-openai-key-999";
    private static final Gson GSON = new Gson();
    @TempDir Path dir;

    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private volatile String responseBody = "";
    private volatile int responseStatus = 200;
    private volatile String lastAuth = "";

    @BeforeEach
    void startServer() throws Exception {
        LlmService.stop();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", ex -> {
            hits.incrementAndGet();
            lastAuth = ex.getRequestHeaders().getFirst("authorization");
            ex.getRequestBody().readAllBytes();
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(responseStatus, bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        hits.set(0);
        responseStatus = 200;
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        LlmService.stop();
    }

    private OpenAiChatClient openAi(LlmBudget budget) {
        return new OpenAiChatClient(
            "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions",
            "qwen4-35b-a3b-iq2-fast", KEY, budget, Duration.ofSeconds(3));
    }

    @Test
    void openAiClientBudgetAndUnauthorized() throws Exception {
        responseBody = """
            {"choices":[{"message":{"content":"{\\"item\\":\\"minecraft:diamond\\",\\"count\\":1,\\"zone\\":\\"below_ocean\\",\\"hint\\":\\"auto\\",\\"airReserve\\":80}"}}],
             "usage":{"prompt_tokens":20,"completion_tokens":15}}""";
        OpenAiChatClient client = openAi(new LlmBudget(100, 1, 1));
        var res = client.complete(UUID.randomUUID(), OrderParser.systemPrompt(),
            "get diamonds", OrderParser.responseFormat(), 128).get(5, TimeUnit.SECONDS);
        assertEquals("Bearer " + KEY, lastAuth);
        assertEquals(35, res.totalTokens());
        assertTrue(OrderParser.parseJson(res.content()).ok());
        // Rate limited on second call
        assertThrows(ExecutionException.class,
            () -> client.complete(UUID.randomUUID(), "sys", "usr", null, 64).get(5, TimeUnit.SECONDS));
        assertEquals(1, hits.get());

        // 401 switches client off without leaking key
        responseStatus = 401;
        responseBody = "{\"error\":\"bad key\"}";
        OpenAiChatClient badClient = openAi(new LlmBudget(1000, 10, 10));
        ExecutionException ex = assertThrows(ExecutionException.class,
            () -> badClient.complete(UUID.randomUUID(), "sys", "usr", null, 64).get(5, TimeUnit.SECONDS));
        assertFalse(String.valueOf(ex.getCause().getMessage()).contains(KEY));
        assertTrue(badClient.isOff());
    }

    @Test
    void orderParserStrictValidation() {
        var ok = OrderParser.parseJson(
            "{\"item\":\"minecraft:diamond\",\"count\":3,\"zone\":\"below_ocean\",\"hint\":\"shaft\",\"airReserve\":80}");
        assertTrue(ok.ok());
        assertEquals("minecraft:diamond", ok.order().item());
        assertEquals(3, ok.order().count());
        assertEquals("shaft", ok.order().hint());

        for (String bad : List.of(
            "",
            "not json",
            "[]",
            "{\"item\":\"diamond\",\"count\":1,\"zone\":\"below_ocean\",\"hint\":\"auto\",\"airReserve\":80}",
            "{\"item\":\"minecraft:diamond\",\"count\":0,\"zone\":\"below_ocean\",\"hint\":\"auto\",\"airReserve\":80}",
            "{\"item\":\"minecraft:diamond\",\"count\":1.5,\"zone\":\"below_ocean\",\"hint\":\"auto\",\"airReserve\":80}",
            "{\"item\":\"minecraft:diamond\",\"count\":1,\"zone\":\"below_ocean\",\"hint\":\"teleport\",\"airReserve\":80}",
            "{\"item\":\"minecraft:diamond\",\"count\":1,\"zone\":\"below_ocean\",\"hint\":\"auto\",\"airReserve\":80,\"extra\":1}",
            "{\"item\":\"minecraft:diamond\",\"count\":1,\"zone\":\"below_ocean\",\"hint\":\"auto\"}"
        )) {
            assertFalse(OrderParser.parseJson(bad).ok(), "expected reject: " + bad);
        }
    }

    @Test
    void tier2ProposalTaggedUnionAndRouterLifecycle() throws Exception {
        String registryFile = dir.resolve("verified.jsonl").toString();
        SkillRegistry registry = new SkillRegistry(registryFile);
        Skill pathV1 = new Skill("path", 1, "candidate", "stuck",
            List.of("backoff", "detour", "advance"), "unsafe", "arrived");
        Skill pathV2 = new Skill("path", 2, "candidate", "stuck",
            List.of("backoff", Map.of("fallback", List.of("detour", "advance"))), "unsafe", "arrived");
        LifeTrace blocked = new LifeTrace("navigate", List.of(), "none", 20, "",
            List.of("blocked"), Map.of(), false);

        // Default off: zero invocations
        var offOutcome = Tier2Router.handle(blocked, Map.of(), registry, s -> true, null);
        assertEquals(Tier2Router.Status.DISABLED, offOutcome.status());

        // Malformed / disallowed proposal rejected
        var badOutcome = Tier2Router.handle(blocked, Map.of(), registry, s -> true,
            t -> "{\"kind\":\"java_code\",\"code\":\"System.exit(0);\"}");
        assertEquals(Tier2Router.Status.REJECTED, badOutcome.status());

        // new_skill promoted via gate
        String newSkillJson = "{\"kind\":\"new_skill\",\"skill\":" + GSON.toJson(pathV1) + "}";
        assertInstanceOf(Tier2Proposal.NewSkill.class, Tier2Proposal.parse(newSkillJson));
        var promoted = Tier2Router.handle(blocked, Map.of(), registry, s -> true, t -> newSkillJson);
        assertEquals(Tier2Router.Status.PROMOTED, promoted.status());
        assertEquals(1, registry.active("path").orElseThrow().version());

        // Zero-token retrieval on high-confidence oscillating_path
        Skill verifiedV1 = registry.active("path").orElseThrow();
        LifeTrace osc = new LifeTrace("navigate",
            List.of(List.of(2, 5, 3), List.of(3, 5, 3), List.of(2, 5, 3), List.of(3, 5, 3)),
            "none", 20, "", List.of("blocked"), Map.of(), false);
        AtomicInteger calls = new AtomicInteger();
        var match = Tier2Router.handle(osc, Map.of(LifeTrace.Label.oscillating_path, verifiedV1),
            registry, s -> true, t -> { calls.incrementAndGet(); return ""; });
        assertEquals(Tier2Router.Status.TIER1_MATCH, match.status());
        assertEquals(0, calls.get());

        // patch_skill bumps version 1 -> 2
        String patchJson = "{\"kind\":\"patch_skill\",\"targetId\":\"path\",\"fromVersion\":1,\"skill\":"
            + GSON.toJson(pathV2) + "}";
        assertInstanceOf(Tier2Proposal.PatchSkill.class, Tier2Proposal.parse(patchJson));
        var patched = Tier2Router.handle(blocked, Map.of(), registry, s -> true, t -> patchJson);
        assertEquals(Tier2Router.Status.PROMOTED, patched.status());
        assertEquals(2, registry.active("path").orElseThrow().version());

        // Rollback restores v1
        assertTrue(registry.rollback("path"));
        assertEquals(1, registry.active("path").orElseThrow().version());

        // primitive_gap returns structured gap without modifying registry
        String gapJson = "{\"kind\":\"primitive_gap\",\"primitive\":\"bubble_dive\",\"reason\":\"no dive hook\"}";
        assertInstanceOf(Tier2Proposal.PrimitiveGap.class, Tier2Proposal.parse(gapJson));
        var gap = Tier2Router.handle(blocked, Map.of(), registry, s -> true, t -> gapJson);
        assertEquals(Tier2Router.Status.PRIMITIVE_GAP, gap.status());
        assertEquals("bubble_dive", gap.gap().primitive());
        assertEquals(1, registry.active("path").orElseThrow().version());
    }
}
