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
        String key = apiKey();
        if (key.isBlank()) {
            LOG.warn("[autisnautics_npc] llm is enabled but no key was found (config/" + NpcMod.MODID + "-llm.key or NPC_LLM_KEY); llm stays off");
            return false;
        }
        LlmBudget budget = new LlmBudget(NpcConfig.LLM_MAX_TOKENS_PER_DAY.get(),
            NpcConfig.LLM_MAX_REQUESTS_PER_MINUTE.get(), NpcConfig.LLM_PER_PLAYER_PER_MINUTE.get());
        String url = NpcConfig.LLM_URL.get();
        String model = NpcConfig.LLM_MODEL.get();
        client = url.contains("/chat/completions")
            ? new OpenAiChatClient(url, model, key, budget)
            : new AnthropicClient(url, model, key, budget);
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
        LlmClient c = client;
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
