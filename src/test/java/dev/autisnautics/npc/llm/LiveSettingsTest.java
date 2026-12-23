package dev.autisnautics.npc.llm;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The server's settings while it runs: the file, the key, and the client made from them. */
class LiveSettingsTest {
    private static final String KEY = "test-key-not-a-real-one";

    @TempDir Path dir;
    private final List<Stub> stubs = new ArrayList<>();
    private String key = KEY;

    private static final class Stub {
        final HttpServer server;
        final List<String> bodies = new CopyOnWriteArrayList<>(), auth = new CopyOnWriteArrayList<>();
        final CountDownLatch arrived = new CountDownLatch(1), release = new CountDownLatch(1);
        volatile boolean hold;
        volatile int status = 200;

        Stub() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                bodies.add(body);
                auth.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
                arrived.countDown();
                if (hold && bodies.size() == 1) {
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                byte[] out = ("{\"choices\":[{\"message\":{\"content\":\"{\\\"action\\\":\\\"follow\\\"}\"}}],"
                    + "\"usage\":{\"total_tokens\":100}}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, out.length);
                exchange.getResponseBody().write(out);
                exchange.close();
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
        }

        String remoteUrl() {
            return "http://localhost:" + server.getAddress().getPort() + "/v1/chat/completions";
        }
    }

    private Stub stub() throws IOException {
        Stub s = new Stub();
        stubs.add(s);
        return s;
    }

    @AfterEach
    void stop() {
        stubs.forEach(s -> {
            s.release.countDown();
            s.server.stop(0);
        });
    }

    private Path file() {
        return dir.resolve(LlmSettings.FILE);
    }

    private Path hosts() {
        return dir.resolve("key.hosts");
    }

    private LlmRuntime runtime() {
        return new LlmRuntime(file(), hosts(), url -> key);
    }

    private void write(boolean enabled, String url, String model, String routine, int tokens, int rate, int perPlayer) throws IOException {
        Files.writeString(file(), new LlmSettings(enabled, url, model, routine, tokens, rate, perPlayer).toToml());
    }

    @Test
    void anUntouchedOldDefaultCarriesOverAsNotConfigured() {
        String url = "https://api.anthropic.com/v1/messages", model = "claude-haiku-5-5";
        var untouched = new LlmSettings(false, url, model, "", 1000, 2, 1).withoutOldDefaults();
        assertEquals(new LlmSettings(false, "", "", "", 1000, 2, 1), untouched);
        var used = new LlmSettings(true, url, model, "", 1000, 2, 1);
        assertEquals(used, used.withoutOldDefaults());
        var chosen = new LlmSettings(false, url, "another-model", "", 1000, 2, 1);
        assertEquals(chosen, chosen.withoutOldDefaults());
    }

    private static Request request() {
        return new Request(UUID.randomUUID(), new UUID(1, 1), "Tester", "Stay here", 0, 0, 0, 20,
            Map.of(), List.of(), List.of("follow me"), List.of(), null);
    }

    private static String ask(LlmClient client) throws Exception {
        return client.ask(request()).get(10, TimeUnit.SECONDS).get("action").getAsString();
    }

    private static String model(String body) {
        return JsonParser.parseString(body).getAsJsonObject().get("model").getAsString();
    }

    @Test
    void aWholeFormAppliesOnceAndNeverOverANewerFile() throws Exception {
        write(false, "", "", "", 200000, 20, 4);
        var runtime = runtime();
        runtime.refresh(false);
        int opened = runtime.revision();
        var form = LlmSettings.checked(true, "http://127.0.0.1:9/v1/chat/completions", "a", "b", 10, 2, 1);
        assertTrue(runtime.save(opened, form));
        assertEquals(form, runtime.settings());
        assertNotNull(runtime.client());
        assertEquals(KeyState.THIS_HOST, runtime.keyState());

        int reopened = runtime.revision();
        assertTrue(reopened > opened);
        Files.writeString(file(), form.toToml().replace("\"a\"", "\"by-hand\""));
        assertFalse(runtime.save(reopened, LlmSettings.DEFAULTS));
        assertEquals("by-hand", runtime.settings().model());
        Files.delete(file());
        assertFalse(runtime.save(runtime.revision(), LlmSettings.DEFAULTS));
    }

    @Test
    void outOfRangeNumbersAndLongAddressesAreRefused() {
        assertThrows(LlmSettings.Invalid.class, () -> LlmSettings.checked(true, "", "", "", -1, 1, 1));
        assertThrows(LlmSettings.Invalid.class, () -> LlmSettings.checked(true, "", "", "", 1, LlmSettings.MAX_RATE + 1, 1));
        assertThrows(LlmSettings.Invalid.class, () -> LlmSettings.checked(true,
            "https://example.test/" + "a".repeat(LlmSettings.MAX_URL) + "/messages", "", "", 1, 1, 1));
    }

    @Test
    void emptyDefaultsAreOffAndNotConfigured() throws Exception {
        assertEquals(LlmSettings.DEFAULTS, LlmSettings.parse(LlmSettings.DEFAULTS.toToml()));
        assertEquals("", LlmSettings.DEFAULTS.url());
        assertEquals("", LlmSettings.DEFAULTS.model());
        assertEquals(0, LlmSettings.DEFAULTS.maxTokensPerDay());
        assertFalse(LlmSettings.DEFAULTS.enabled());

        Files.writeString(file(), LlmSettings.DEFAULTS.toToml());
        LlmRuntime runtime = new LlmRuntime(file(), hosts(), url -> fail("no key is looked for while unconfigured"));
        assertFalse(runtime.refresh(false));
        assertNull(runtime.client());
        assertTrue(runtime.offBecause().startsWith("disabled"));

        write(true, "", "", "", 1000, 10, 10);
        runtime.refresh(false);
        assertNull(runtime.client());
        assertEquals("not configured: set url and model", runtime.offBecause());
        assertNull(runtime.fileProblem());
    }

    @Test
    void everySettingAppliesWithoutRestart() throws Exception {
        Stub server = stub();
        Files.writeString(file(), LlmSettings.DEFAULTS.toToml());
        LlmRuntime runtime = runtime();
        runtime.refresh(false);

        assertFalse(runtime.set("url", server.url()));
        assertFalse(runtime.set("model", "first"));
        assertTrue(runtime.set("enabled", "true"));
        assertEquals("follow", ask(runtime.client()));
        assertEquals("first", model(server.bodies.get(0)));

        assertTrue(runtime.set("model", "second"));
        ask(runtime.client());
        assertEquals("second", model(server.bodies.get(1)));

        assertTrue(runtime.set("routineModel", "small"));
        Request routine = new Request(UUID.randomUUID(), new UUID(1, 1), "Tester", "WORK LOOP | routine | chop", 0, 0, 0, 20,
            Map.of(), List.of(), List.of("Active plan: chop"), List.of(), null);
        runtime.client().ask(routine).get(10, TimeUnit.SECONDS);
        assertEquals("small", model(server.bodies.get(2)));

        // limits change in place, against what has already been spent
        LlmClient before = runtime.client();
        assertEquals(300, runtime.tokensToday());
        assertFalse(runtime.set("maxTokensPerDay", "300"));
        assertSame(before, runtime.client());
        assertThrows(Exception.class, () -> ask(before));
        assertFalse(runtime.set("maxTokensPerDay", "100000"));
        assertFalse(runtime.set("maxRequestsPerMinute", "0"));
        assertThrows(Exception.class, () -> ask(before));
        assertFalse(runtime.set("maxRequestsPerMinute", "100"));
        assertFalse(runtime.set("perPlayerPerMinute", "0"));
        assertThrows(Exception.class, () -> ask(before));
        assertFalse(runtime.set("perPlayerPerMinute", "100"));
        ask(before);

        assertTrue(runtime.set("enabled", "false"));
        assertNull(runtime.client());
        assertTrue(runtime.set("enabled", "true"));
        assertEquals(400, runtime.tokensToday(), "switching off and on does not reset the day's count");
        assertTrue(runtime.refresh(true));
        assertEquals(400, runtime.tokensToday(), "nor does a reload");
        assertTrue(runtime.set("url", "\"\""));
        assertEquals("not configured: set url", runtime.offBecause());
    }

    @Test
    void editingTheFileByHandApplies() throws Exception {
        Stub server = stub();
        write(true, server.url(), "first", "", 100000, 100, 100);
        LlmRuntime runtime = runtime();
        runtime.refresh(false);
        ask(runtime.client());

        Files.writeString(file(), "enabled = true\nurl = \"" + server.url() + "\"\nmodel = \"second\" # by hand\n");
        assertTrue(runtime.refresh(false));
        ask(runtime.client());
        assertEquals("second", model(server.bodies.get(1)));
        assertFalse(runtime.refresh(false), "an unchanged file keeps the client");
    }

    @Test
    void badEditKeepsTheLastGoodSettings() throws Exception {
        Stub server = stub();
        write(true, server.url(), "good", "", 100000, 100, 100);
        LlmRuntime runtime = runtime();
        runtime.refresh(false);
        LlmClient good = runtime.client();
        LlmSettings settings = runtime.settings();

        Map<String, String> bad = Map.of(
            "enabled = tru", "not valid TOML",
            "", "empty",
            "modle = \"x\"", "unknown setting",
            "maxTokensPerDay = -1", "maxTokensPerDay",
            "enabled = \"yes\"", "enabled",
            "url = \"http://example.com/v1/chat/completions\"", "url");
        for (var edit : bad.entrySet()) {
            Files.writeString(file(), edit.getKey());
            assertFalse(runtime.refresh(false), edit.getKey());
            assertSame(good, runtime.client(), edit.getKey());
            assertEquals(settings, runtime.settings(), edit.getKey());
            assertNotNull(runtime.fileProblem(), edit.getKey());
            assertTrue(runtime.fileProblem().contains(edit.getValue()), edit.getKey() + " -> " + runtime.fileProblem());
            assertThrows(LlmSettings.Invalid.class, () -> runtime.set("model", "other"), "a broken file is not overwritten");
            assertEquals(edit.getKey(), Files.readString(file()));
        }
        Files.delete(file());
        assertFalse(runtime.refresh(false));
        assertSame(good, runtime.client());

        write(true, server.url(), "fixed", "", 100000, 100, 100);
        assertTrue(runtime.refresh(false));
        assertNull(runtime.fileProblem());
    }

    @Test
    void requestInFlightFinishesOnTheOldSettings() throws Exception {
        Stub server = stub();
        server.hold = true;
        write(true, server.url(), "old", "", 100000, 100, 100);
        LlmRuntime runtime = runtime();
        runtime.refresh(false);
        CompletableFuture<?> first = runtime.client().ask(request());
        assertTrue(server.arrived.await(10, TimeUnit.SECONDS));

        assertTrue(runtime.set("model", "new"));
        ask(runtime.client());
        assertFalse(first.isDone());
        server.release.countDown();
        first.get(10, TimeUnit.SECONDS);
        assertEquals(List.of("old", "new"), server.bodies.stream().map(LiveSettingsTest::model).toList());
    }

    @Test
    void keyIsNotSentToANewHostUntilTrusted() throws Exception {
        // 127.0.0.1 gets no key at all, so the two hosts here are both reached as localhost
        Stub home = stub(), other = stub();
        write(true, home.remoteUrl(), "m", "", 100000, 100, 100);
        LlmRuntime runtime = runtime();
        runtime.refresh(false);
        ask(runtime.client());
        assertEquals("Bearer " + KEY, home.auth.get(0));

        write(true, other.remoteUrl(), "m", "", 100000, 100, 100);
        assertTrue(runtime.refresh(false));
        assertNull(runtime.client());
        assertTrue(runtime.offBecause().contains("was not sent to"), runtime.offBecause());
        assertFalse(runtime.offBecause().contains(KEY));

        LlmRuntime restarted = runtime();
        restarted.refresh(false);
        assertNull(restarted.client(), "a restart does not forget whose key it is");
        assertTrue(other.bodies.isEmpty());
        assertFalse(Files.readString(hosts()).contains(KEY));
        assertFalse(Files.readString(file()).contains(KEY));

        assertEquals(LlmRuntime.host(other.remoteUrl()), runtime.trust());
        assertTrue(runtime.refresh(false));
        ask(runtime.client());
        assertEquals("Bearer " + KEY, other.auth.get(0));
    }

    @Test
    void aNewKeyBelongsToTheHostItIsFirstUsedWith() throws Exception {
        Stub home = stub(), other = stub();
        write(true, home.remoteUrl(), "m", "", 100000, 100, 100);
        LlmRuntime runtime = runtime();
        runtime.refresh(false);
        ask(runtime.client());

        key = "another-test-key";
        write(true, other.remoteUrl(), "m", "", 100000, 100, 100);
        assertTrue(runtime.refresh(false));
        ask(runtime.client());
        assertEquals("Bearer another-test-key", other.auth.get(0));
        assertEquals(1, home.auth.size());
    }

    @Test
    void aRejectedKeyIsForgottenWhenItChanges() throws Exception {
        Stub server = stub();
        server.status = 401;
        write(true, server.remoteUrl(), "m", "", 100000, 100, 100);
        LlmRuntime runtime = runtime();
        runtime.refresh(false);
        assertThrows(Exception.class, () -> ask(runtime.client()));
        assertTrue(runtime.client().isOff());
        assertFalse(runtime.refresh(false));
        assertTrue(runtime.client().isOff(), "nothing changed, so it stays off");

        key = "replacement-test-key";
        server.status = 200;
        assertTrue(runtime.refresh(false));
        assertFalse(runtime.client().isOff());
        assertEquals("follow", ask(runtime.client()));
    }
}
