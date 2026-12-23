package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.status.NpcStatusSync;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;

/**
 * The switchboard: holds the client built from the server's live settings ({@link LlmSettings}), so while
 * those are off or incomplete no client is made and no thread is started. Answers land in a queue that
 * {@code BotManager.tick} empties, where they are checked against the world as it is then (L3 applies them).
 * The key comes from {@code config/autisnautics_npc-llm.key} or the {@code NPC_LLM_KEY} environment
 * variable, never from a config file that could be shared or sent to clients.
 */
public final class LlmService {
    public static final String OPENROUTER = "https://openrouter.ai/api/v1/chat/completions";
    public static final String ASTRA_URL = "http://127.0.0.1:19128/v1/chat/completions";
    public static final String ASTRA = "gpt-6.3-astra";
    public static final String EMBER = "meta/muse-ember-1.1";

    private LlmService() {
    }

    private static final Logger LOG = LoggerFactory.getLogger(LlmService.class);

    /** One finished question: what was asked, what came back (or why not). */
    public record Result(Request request, @Nullable JsonObject answer, @Nullable Throwable error) {
    }

    private static final ConcurrentLinkedQueue<Result> RESULTS = new ConcurrentLinkedQueue<>();
    @Nullable private static volatile LlmClient client;

    private static final String HOSTS = NpcMod.MODID + "-llm.key.hosts";
    @Nullable private static volatile LlmRuntime runtime;

    /**
     * Opens the settings file: {@code <world>/serverconfig/} if it has one, else {@code config/}, the same
     * precedence NeoForge gives server configs. The first time, values from the old server config move over.
     */
    public static void start(MinecraftServer server) {
        Path override = server.getWorldPath(new LevelResource("serverconfig")).resolve(LlmSettings.FILE);
        Path file = Files.exists(override) ? override : FMLPaths.CONFIGDIR.get().resolve(LlmSettings.FILE);
        boolean legacy = NpcConfig.LLM_ENABLED.get() || !NpcConfig.LLM_URL.get().isEmpty() || !NpcConfig.LLM_MODEL.get().isEmpty();
        LlmRuntime next = new LlmRuntime(file, FMLPaths.CONFIGDIR.get().resolve(HOSTS), LlmService::keyForProfile);
        try {
            if (Files.exists(file)) {
                if (legacy) LOG.warn("[autisnautics_npc] [llm] enabled, url, model and routineModel in {}-server.toml are ignored, "
                    + "and clients can read them; clear them. {} is what counts.", NpcMod.MODID, file);
            } else if (legacy) {
                migrate(file, next);
            } else {
                Path template = FMLPaths.GAMEDIR.get().resolve("defaultconfigs").resolve(LlmSettings.FILE);
                Files.createDirectories(file.getParent());
                if (Files.isRegularFile(template)) Files.copy(template, file);
                else Files.writeString(file, LlmSettings.DEFAULTS.toToml());
            }
        } catch (IOException e) {
            LOG.warn("[autisnautics_npc] could not create {}", file);
        }
        open(next);
    }

    /** Carries the old settings over, then blanks the old address: server configs are sent to every client. */
    private static void migrate(Path file, LlmRuntime next) throws IOException {
        LlmSettings old = new LlmSettings(NpcConfig.LLM_ENABLED.get(), NpcConfig.LLM_URL.get(), NpcConfig.LLM_MODEL.get(),
            NpcConfig.LLM_ROUTINE_MODEL.get(), NpcConfig.LLM_MAX_TOKENS_PER_DAY.get(),
            NpcConfig.LLM_MAX_REQUESTS_PER_MINUTE.get(), NpcConfig.LLM_PER_PLAYER_PER_MINUTE.get());
        Files.createDirectories(file.getParent());
        Files.writeString(file, old.withoutOldDefaults().toToml());
        // Whatever key is in place was meant for the old address, so it stays tied to that host.
        if (!old.url().isEmpty()) next.bind(old.url());
        NpcConfig.LLM_ENABLED.set(false);
        NpcConfig.LLM_URL.set("");
        NpcConfig.LLM_MODEL.set("");
        NpcConfig.LLM_ROUTINE_MODEL.set("");
        NpcConfig.LLM_URL.save();
        LOG.info("[autisnautics_npc] llm settings moved from {}-server.toml to {}", NpcMod.MODID, file);
    }

    /** Test seam: run on a settings file and keys of the test's own. */
    public static void open(Path file, Path hosts, Function<String, String> keys) {
        open(new LlmRuntime(file, hosts, keys));
    }

    private static void open(LlmRuntime next) {
        runtime = next;
        next.refresh(false);
        client = next.client();
    }

    /** Looks for an edited file or key. Cheap enough to call every second from the server thread. */
    public static void poll() {
        LlmRuntime r = runtime;
        if (r != null && r.refresh(false)) client = r.client();
    }

    /** Reads everything again and starts a fresh client, forgetting a rejected key. */
    public static void reload() {
        LlmRuntime r = runtime;
        if (r != null && r.refresh(true)) client = r.client();
    }

    public static void set(String setting, String value) throws LlmSettings.Invalid, IOException {
        LlmRuntime r = running();
        if (r.set(setting, value)) client = r.client();
    }

    public static void useProfile(String name) throws LlmSettings.Invalid, IOException {
        LlmRuntime r = running();
        if (r.useProfile(name)) client = r.client();
    }

    @Nullable
    public static LlmClient clientForProfile(@Nullable String name) {
        LlmRuntime r = runtime;
        return r == null ? client : r.clientFor(name);
    }

    public static KeyState keyStateForProfile(String name) {
        LlmRuntime r = running();
        return r.keyState(name);
    }

    /** Replaces every setting in one write. False when the file changed since {@code revision}; see {@link #status}. */
    public static boolean save(int revision, LlmSettings next) throws LlmSettings.Invalid, IOException {
        LlmRuntime r = running();
        boolean saved = r.save(revision, next);
        client = r.client();
        return saved;
    }

    /** Lets the current key go to the current endpoint. Returns the host, or null if there is no key or url. */
    @Nullable
    public static String trust() throws IOException {
        LlmRuntime r = running();
        String host = r.trust();
        poll();
        return host;
    }

    /** What is running, and why not if nothing is. Holds no key. */
    public record Status(LlmSettings settings, Path file, @Nullable String offBecause, @Nullable String fileProblem,
                         boolean keyRejected, int tokensToday, int revision, KeyState key) {
    }

    public static Status status() {
        LlmRuntime r = running();
        LlmClient current = r.client();
        return new Status(r.settings(), r.file(), r.offBecause(), r.fileProblem(),
            current != null && current.isOff(), r.tokensToday(), r.revision(), r.keyState());
    }

    private static LlmRuntime running() {
        LlmRuntime r = runtime;
        if (r == null) throw new IllegalStateException("llm settings are not loaded");
        return r;
    }

    private static String keyForProfile(String profileName, String url) {
        if (profileName != null && !profileName.isBlank() && !profileName.equalsIgnoreCase(LlmSettings.DEFAULT_PROFILE)) {
            String perProfile = profileApiKey(profileName);
            if (!perProfile.isBlank()) return perProfile;
            if (url.matches("http://127[.]0[.]0[.]1:[0-9]+/v1/chat/completions")) return "";
            return "";
        }
        return keyFor(url);
    }

    private static String keyFor(String url) {
        if (ASTRA_URL.equals(url)) return bridgeKey();
        if (url.matches("http://127[.]0[.]0[.]1:[0-9]+/v1/chat/completions")) return "";
        return OPENROUTER.equals(url) ? openRouterKey() : apiKey();
    }

    public static void stop() {
        runtime = null;
        client = null;
        RESULTS.clear();
    }

    public static boolean active() {
        return client != null;
    }

    /** Friendly, concise reason the LLM is currently unavailable, with no secrets. */
    public static String downReason() {
        if (!NpcConfig.SERVER_FOR_HIRES.get()) {
            return "LLM is disabled for hired bots on this server.";
        }
        try {
            Status s = status();
            if (s.keyRejected()) return "LLM API key was rejected.";
            if (s.offBecause() != null && !s.offBecause().isBlank()) {
                return "LLM unavailable: " + sanitizeReason(s.offBecause());
            }
            if (!s.settings().enabled()) return "LLM is disabled in config.";
            if (s.fileProblem() != null && !s.fileProblem().isBlank()) {
                return "LLM config problem: " + sanitizeReason(s.fileProblem());
            }
        } catch (IllegalStateException ignored) {
            return "LLM settings are not loaded yet.";
        }
        return "LLM is unavailable right now.";
    }

    /** Turns a failed LLM request exception into a short, friendly, secret-free message for the player. */
    public static String describeFailure(@Nullable Throwable error) {
        Throwable cause = error instanceof java.util.concurrent.CompletionException && error.getCause() != null
            ? error.getCause() : error;
        if (cause == null) return "I got an empty reply from the LLM.";
        if (cause instanceof java.util.concurrent.TimeoutException
            || cause instanceof java.net.http.HttpTimeoutException) {
            return "LLM request timed out.";
        }
        String raw = cause.getMessage();
        String lower = raw == null ? "" : raw.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("timed out") || lower.contains("timeout")) {
            return "LLM request timed out.";
        }
        if (lower.contains("429") || lower.contains("rate limit") || lower.contains("rate_limit")
            || lower.contains("too many requests")) {
            return "Rate limited by the LLM, try again in a moment.";
        }
        if (lower.contains("daily token") || lower.contains("token limit") || lower.contains("budget")
            || lower.contains("quota")) {
            return "Daily token limit reached.";
        }
        if (lower.contains("llm is off") || lower.contains("disabled")) {
            return "LLM is disabled.";
        }
        if (lower.contains("still waiting") || lower.contains("in flight") || lower.contains("pending")) {
            return "Still waiting on a previous request.";
        }
        if (lower.contains("401") || lower.contains("403") || lower.contains("unauthorized")
            || lower.contains("invalid api key") || lower.contains("key rejected")) {
            return "LLM API key was rejected.";
        }
        if (lower.contains("500") || lower.contains("502") || lower.contains("503") || lower.contains("504")
            || lower.contains("gateway")) {
            return "LLM gateway error, try again shortly.";
        }
        String detail = sanitizeReason(raw);
        return detail.isEmpty() ? "LLM request failed." : "LLM error: " + detail;
    }

    private static String sanitizeReason(@Nullable String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        s = s.replaceAll("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+", "$1[redacted]");
        s = s.replaceAll("(?i)(sk-[A-Za-z0-9._\\-]+)", "[redacted]");
        s = s.replaceAll("(?i)((?:api[_-]?key|key|token)\\s*[=:]\\s*)[^\\s,;]+", "$1[redacted]");
        if (s.length() > 80) s = s.substring(0, 77).trim() + "...";
        return s;
    }

    @Nullable
    static LlmClient forBot(dev.autisnautics.npc.bot.BotPlayer bot) {
        if(bot.record.personal) return dev.autisnautics.npc.bot.BotManager.get().personal;
        if (!NpcConfig.SERVER_FOR_HIRES.get()) return null;
        return clientForProfile(bot.record.llmProfile);
    }
    public static LlmClient directorClient() { return client; }
    public static LlmClient client() {
        return client;
    }

    /** Test seam: drive questions with a fake client instead of the network. */
    public static void installClient(@Nullable LlmClient fake) {
        client = fake;
    }

    /** Asks for a specific bot, marking it THINKING until completion, failure, or timeout. */
    public static CompletableFuture<JsonObject> askForBot(java.util.UUID botId, int entityId, Request request) {
        if (botId != null) {
            NpcStatusSync.beginThinking(botId, entityId);
        }
        try {
            CompletableFuture<JsonObject> f = ask(request);
            if (botId != null) {
                f.whenComplete((answer, err) -> NpcStatusSync.endThinking(botId));
            }
            return f;
        } catch (RuntimeException e) {
            if (botId != null) {
                NpcStatusSync.endThinking(botId);
            }
            throw e;
        }
    }

    /** Asks, and puts the outcome on the results queue whatever happens. Nothing runs on the calling thread. */
    public static CompletableFuture<JsonObject> ask(Request request) {
        return ask(request,client);
    }
    public static CompletableFuture<JsonObject> ask(Request request,LlmClient c) {
        if (c == null) {
            CompletableFuture<JsonObject> f = CompletableFuture.failedFuture(new IllegalStateException("llm is off"));
            f.whenComplete((answer, err) -> RESULTS.add(new Result(request, answer, err)));
            return f;
        }
        CompletableFuture<JsonObject> f = c.ask(request);
        f.whenComplete((answer, err) -> RESULTS.add(new Result(request, answer, err)));
        return f;
    }

    /** Empties the results queue. Called from BotManager.tick on the server thread. */
    public static List<Result> drain() {
        List<Result> out = new ArrayList<>();
        Result r;
        while ((r = RESULTS.poll()) != null) out.add(r);
        return out;
    }

    /** Local bridge secret only. Never read the CLI login or another provider's key here. */
    public static String bridgeKey() {
        try {
            String config = System.getenv("XDG_CONFIG_HOME");
            Path base = config == null || config.isBlank()
                ? Path.of(System.getProperty("user.home"), ".config") : Path.of(config);
            String key = Files.readString(base.resolve(NpcMod.MODID).resolve("astra-bridge.key")).strip();
            if (key.matches("[a-f0-9]{64}")) return key;
        } catch (Exception ignored) {}
        return "";
    }

    /** A provider-specific key outside the instance and its exports. */
    public static String openRouterKey() {
        String env = System.getenv("NPC_LLM_KEY");
        if (env != null && !env.isBlank()) return env.strip();
        try {
            String config = System.getenv("XDG_CONFIG_HOME");
            Path base = config == null || config.isBlank()
                ? Path.of(System.getProperty("user.home"), ".config") : Path.of(config);
            Path file = base.resolve(NpcMod.MODID).resolve("openrouter.key");
            if (Files.isRegularFile(file)) return Files.readString(file).strip();
        } catch (Exception ignored) {}
        return apiKey();
    }

    /** Per-profile API key from {@code config/autisnautics_npc-llm.<profile>.key}, or empty. Never logged. */
    static String profileApiKey(String profileName) {
        if (!LlmSettings.validProfileName(profileName)) return "";
        try {
            Path file = FMLPaths.CONFIGDIR.get().resolve(NpcMod.MODID + "-llm." + profileName + ".key");
            if (Files.isRegularFile(file)) return Files.readString(file).strip();
        } catch (Exception ignored) {
            // no readable key file: treated as no key
        }
        return "";
    }

    /** The configured key, or empty. Never logged. */
    static String apiKey() {
        String env = System.getenv("NPC_LLM_KEY");
        if (env != null && !env.isBlank()) return env.trim();
        try {
            Path file = FMLPaths.CONFIGDIR.get().resolve(NpcMod.MODID + "-llm.key");
            if (Files.isRegularFile(file)) return Files.readString(file).strip();
        } catch (Exception ignored) {
            // no readable key file: treated as no key
        }
        return "";
    }
}
