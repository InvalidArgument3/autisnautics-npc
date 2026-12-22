package dev.autisnautics.npc.skin;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The look-ups against a stand-in for Mojang and MineSkin on this computer. */
class SkinLookupTest {
    private static final String SKIN = base64("{\"textures\":{\"SKIN\":{\"url\":\"x\"}}}");
    private static final String CAPE = base64("{\"textures\":{\"CAPE\":{\"url\":\"x\"}}}");
    private static final String ID = "069a79f444e94726a5befca90e38aaf5";
    private static final String LINK = "https://example.org/skin.png";

    private HttpServer server;
    private String base;
    private String key;
    private final List<String> seen = new ArrayList<>();

    private interface Answer {
        void reply(HttpExchange exchange) throws IOException, InterruptedException;
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(task -> {
            var thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void on(String path, Answer answer) {
        server.createContext(path, exchange -> {
            synchronized (seen) {
                seen.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " | "
                    + exchange.getRequestHeaders().getFirst("User-Agent") + " | "
                    + exchange.getRequestHeaders().getFirst("Authorization") + " | "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            }
            try {
                answer.reply(exchange);
            } catch (InterruptedException ignored) {
            } finally {
                exchange.close();
            }
        });
    }

    private void json(String path, int status, String body) {
        on(path, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        });
    }

    private SkinLookup lookup() {
        return new SkinLookup(base, base, base, () -> key,
            Duration.ofSeconds(2), Duration.ofSeconds(3), Duration.ofMillis(20));
    }

    private static SkinSource.Reason reason(org.junit.jupiter.api.function.Executable call) {
        return assertThrows(SkinSource.Failed.class, call).reason;
    }

    private static String profile(String textures) {
        return "{\"id\":\"" + ID + "\",\"properties\":[{\"name\":\"textures\",\"value\":\"" + textures
            + "\",\"signature\":\"sig\"}]}";
    }

    private static String skin(String value) {
        return "{\"texture\":{\"data\":{\"value\":\"" + value + "\",\"signature\":\"sig\"}}}";
    }

    @Test
    void copiesAPlayersSignedSkin() throws Exception {
        json("/users/profiles/minecraft/Notch", 200, "{\"id\":\"" + ID + "\",\"name\":\"Notch\"}");
        json("/session/minecraft/profile/" + ID, 200, profile(SKIN));
        assertEquals(new SkinSource.Signed(SKIN, "sig"), lookup().player("Notch"));
        assertTrue(seen.get(1).contains("unsigned=false"), seen.get(1));
    }

    @Test
    void tellsFailuresApart() {
        json("/users/profiles/minecraft/nobody", 404, "{}");
        json("/users/profiles/minecraft/limited", 429, "{}");
        json("/users/profiles/minecraft/broken", 500, "oops");
        json("/users/profiles/minecraft/plain", 200, "{\"id\":\"" + ID + "\"}");
        json("/session/minecraft/profile/" + ID, 200, profile(CAPE));
        var lookup = lookup();
        assertEquals(SkinSource.Reason.UNKNOWN_PLAYER, reason(() -> lookup.player("nobody")));
        assertEquals(SkinSource.Reason.BUSY, reason(() -> lookup.player("limited")));
        assertEquals(SkinSource.Reason.SERVICE, reason(() -> lookup.player("broken")));
        assertEquals(SkinSource.Reason.NO_SKIN, reason(() -> lookup.player("plain")));
        server.stop(0);
        assertEquals(SkinSource.Reason.NETWORK, reason(() -> lookup.player("plain")));
    }

    @Test
    void neverPutsAStrangeNameInAnAddress() {
        assertEquals(SkinSource.Reason.UNKNOWN_PLAYER, reason(() -> lookup().player("../admin?x=1")));
        assertTrue(seen.isEmpty());
    }

    @Test
    void boundsReplySizeTimeAndRedirects() {
        json("/users/profiles/minecraft/huge", 200, "x".repeat(200_000));
        on("/users/profiles/minecraft/slow", exchange -> Thread.sleep(5_000));
        on("/users/profiles/minecraft/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", base + "/elsewhere");
            exchange.sendResponseHeaders(302, -1);
        });
        json("/elsewhere", 200, "{}");
        var lookup = lookup();
        assertEquals(SkinSource.Reason.NETWORK, reason(() -> lookup.player("huge")));
        long start = System.nanoTime();
        assertEquals(SkinSource.Reason.SLOW, reason(() -> lookup.player("slow")));
        assertTrue(System.nanoTime() - start < Duration.ofSeconds(4).toNanos());
        assertEquals(SkinSource.Reason.SERVICE, reason(() -> lookup.player("moved")));
        assertFalse(seen.stream().anyMatch(s -> s.startsWith("GET /elsewhere")), seen.toString());
    }

    @Test
    void signsALinkThroughTheQueue() throws Exception {
        json("/v2/queue", 202, "{\"success\":true,\"job\":{\"id\":\"job1\",\"status\":\"waiting\"}}");
        json("/v2/queue/job1", 200, "{\"job\":{\"id\":\"job1\",\"status\":\"completed\",\"result\":\"abc123\"}}");
        json("/v2/skins/abc123", 200, "{\"skin\":" + skin(SKIN) + "}");
        assertEquals(new SkinSource.Signed(SKIN, "sig"), lookup().link(LINK, true));
        String submit = seen.getFirst();
        assertTrue(submit.startsWith("POST /v2/queue |"), submit);
        assertTrue(submit.contains("\"url\":\"" + LINK + "\"") && submit.contains("\"variant\":\"slim\"")
            && submit.contains("\"visibility\":\"unlisted\""), submit);
        assertTrue(submit.contains("| minecraft-npc-skins/1.0 | null |"), "generic agent, no key: " + submit);
    }

    @Test
    void sendsTheOptionalKeyAndTakesAnImmediateSkin() throws Exception {
        key = "msk_test-1";
        json("/v2/queue", 200, "{\"job\":{\"id\":\"job1\",\"status\":\"completed\"},\"skin\":" + skin(SKIN) + "}");
        assertEquals(SKIN, lookup().link(LINK, null).value());
        assertTrue(seen.getFirst().contains("| Bearer msk_test-1 |"));
        assertFalse(seen.getFirst().contains("variant"), "the service decides the arms");
    }

    @Test
    void reportsWhatMineSkinRefused() {
        json("/v2/queue", 400,
            "{\"errors\":[{\"code\":\"invalid_image\",\"message\":\"Invalid image dimensions §c\\n64x16\"}]}");
        var failed = assertThrows(SkinSource.Failed.class, () -> lookup().link(LINK, null));
        assertEquals(SkinSource.Reason.BAD_IMAGE, failed.reason);
        assertEquals("Invalid image dimensions c64x16", failed.getMessage());
    }

    @Test
    void reportsASlowOrLimitedSigningService() {
        json("/v2/queue", 202, "{\"job\":{\"id\":\"job1\",\"status\":\"waiting\"}}");
        json("/v2/queue/job1", 200, "{\"job\":{\"id\":\"job1\",\"status\":\"processing\"}}");
        var lookup = new SkinLookup(base, base, base, () -> null,
            Duration.ofSeconds(2), Duration.ofMillis(300), Duration.ofMillis(20));
        assertEquals(SkinSource.Reason.SLOW, reason(() -> lookup.link(LINK, null)));
        server.removeContext("/v2/queue");
        json("/v2/queue", 429, "{}");
        assertEquals(SkinSource.Reason.BUSY, reason(() -> lookup.link(LINK, null)));
    }

    @Test
    void acceptsOnlyShortHttpsLinks() {
        for (String bad : new String[]{"http://example.org/a.png", "file:///etc/passwd", "https:///a.png",
                "https://user:pw@example.org/a.png", "https://example.org/a b.png", "example.org/a.png",
                "https://example.org/" + "a".repeat(SkinLookup.MAX_LINK)}) {
            assertEquals(SkinSource.Reason.BAD_LINK, reason(() -> lookup().link(bad, null)), bad);
        }
        assertTrue(seen.isEmpty());
        assertTrue(SkinLookup.link("https://textures.minecraft.net/texture/abc?x=1"));
    }

    @Test
    void limitsEachPlayerAndEveryoneTogether() {
        var limits = new SkinLimits(5_000, 3);
        var one = java.util.UUID.randomUUID();
        var two = java.util.UUID.randomUUID();
        assertEquals(0, limits.start(one, 1_000));
        assertEquals(-1, limits.start(one, 1_001), "one at a time");
        limits.done(one);
        assertEquals(4, limits.start(one, 2_500), "pause between two");
        assertEquals(0, limits.start(two, 2_500), "another player is not held up");
        limits.done(two);
        assertEquals(0, limits.start(one, 6_000));
        limits.done(one);
        assertTrue(limits.start(two, 9_000) > 0, "three a minute for everyone");
        assertEquals(0, limits.start(two, 61_001));
    }

    @Test
    void namesBaseSkins() {
        assertEquals(9, BaseSkins.NAMES.size());
        assertEquals("slim/alex", BaseSkins.id("Alex", null));
        assertEquals("wide/steve", BaseSkins.id("steve", null));
        assertEquals("wide/alex", BaseSkins.id("alex", "classic"));
        assertEquals("slim/zuri", BaseSkins.id("zuri", "slim"));
        assertThrows(IllegalArgumentException.class, () -> BaseSkins.id("herobrine", null));
        assertTrue(BaseSkins.valid("slim/noor"));
        assertFalse(BaseSkins.valid("slim/../noor") || BaseSkins.valid("tall/noor") || BaseSkins.valid("noor"));
    }
}
