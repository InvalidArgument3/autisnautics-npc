package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.status.NpcStatusSync;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The switchboard: started at server start only when the config enables it and a key exists, so with
 * {@code llm.enabled = false} no client is made and no thread is started. Answers land in a queue that
 * {@code BotManager.tick} empties, where they are checked against the world as it is then (L3 applies them).
 * The key comes from {@code config/autisnautics_npc-llm.key} or the {@code NPC_LLM_KEY} environment
 * variable — never the TOML, which server configs send to clients.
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

    /** Starts the client when enabled and a key is available. True when a client is running. */
    public static boolean start() {
        if (!NpcConfig.LLM_ENABLED.get()) return false;
        String url=NpcConfig.LLM_URL.get();
        try { Providers.validate(url); }
        catch(IllegalArgumentException e) { LOG.warn("Invalid NPC provider endpoint, inference disabled"); return false; }
        boolean local=url.matches("http://127[.]0[.]0[.]1:[0-9]+/v1/chat/completions");
        boolean astra=ASTRA_URL.equals(url);
        if (astra != ASTRA.equals(NpcConfig.LLM_MODEL.get())) {
            LOG.warn("Use the private Astra endpoint and model together.");
            return false;
        }
        String key = astra ? bridgeKey() : local?"":OPENROUTER.equals(url)?openRouterKey():apiKey();
        if (astra && key.isEmpty()) {
            LOG.warn("Missing private Astra bridge secret. NPC inference disabled.");
            return false;
        }
        if (key.startsWith("sk-or-") && !OPENROUTER.equals(url)) {
            LOG.warn("OpenRouter key requires the OpenRouter endpoint");
            return false;
        }
        if (!local && key.isBlank()) {
            LOG.warn("[autisnautics_npc] llm is enabled but no key was found (config/" + NpcMod.MODID + "-llm.key or NPC_LLM_KEY); llm stays off");
            return false;
        }
        LlmBudget budget = new LlmBudget(NpcConfig.LLM_MAX_TOKENS_PER_DAY.get(),
            NpcConfig.LLM_MAX_REQUESTS_PER_MINUTE.get(), NpcConfig.LLM_PER_PLAYER_PER_MINUTE.get());
        String model = NpcConfig.LLM_MODEL.get();
        client = url.contains("/chat/completions")
            ? new OpenAiChatClient(url, model, key, budget)
            : new AnthropicClient(url, model, key, budget, java.time.Duration.ofSeconds(15), NpcConfig.LLM_ROUTINE_MODEL.get());
        LOG.info("[autisnautics_npc] llm on (model {})", model);
        return true;
    }

    public static void stop() {
        client = null;
        RESULTS.clear();
    }

    public static boolean active() {
        return client != null;
    }

    @Nullable
    static LlmClient forBot(dev.autisnautics.npc.bot.BotPlayer bot) {
        if(bot.record.personal) return dev.autisnautics.npc.bot.BotManager.get().personal;
        return NpcConfig.SERVER_FOR_HIRES.get() ? client : null;
    }
    public static LlmClient directorClient() { return client; }
    static LlmClient client() {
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
