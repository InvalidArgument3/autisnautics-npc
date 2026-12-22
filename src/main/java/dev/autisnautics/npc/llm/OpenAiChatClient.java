package dev.autisnautics.npc.llm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * OpenAI-compatible {@code /v1/chat/completions} client using JDK HttpClient and Gson only.
 * Runs off the server thread, never logs or exposes the API key, enforces {@link LlmBudget},
 * caps response size, and switches off on 401.
 */
public final class OpenAiChatClient implements LlmClient {
    private static final Logger LOG = LoggerFactory.getLogger(OpenAiChatClient.class);
    private static final int MAX_ANSWER_BYTES = 1_000_000;

    public record ChatResult(String content, int promptTokens, int completionTokens, long latencyMs) {
        public int totalTokens() {
            return Math.max(0, promptTokens) + Math.max(0, completionTokens);
        }
    }

    private final HttpClient http;
    private final ExecutorService io;
    private final String url, model, key;
    private final LlmBudget budget;
    private final Duration timeout;
    private volatile boolean off;
    private boolean loggedOff;

    public OpenAiChatClient(String url, String model, String key, LlmBudget budget) {
        this(url, model, key, budget, Duration.ofSeconds(30));
    }

    public OpenAiChatClient(String url, String model, String key, LlmBudget budget, Duration timeout) {
        this.url = url;
        this.model = model;
        this.key = key;
        this.budget = budget;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
        this.io = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "npc-llm-openai");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public CompletableFuture<JsonObject> ask(Request request) {
        JsonObject body = buildBody(request.SYSTEM, request.userText(), null, 300);
        return sendJson(request.askerId(), body).thenApply(res -> {
            try {
                JsonElement el = JsonParser.parseString(res.content());
                if (!el.isJsonObject()) throw new IllegalStateException("llm answer was not json");
                return el.getAsJsonObject();
            } catch (IllegalStateException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new IllegalStateException("llm answer was not understood");
            }
        });
    }

    @Override
    public CompletableFuture<String> order(UUID bot, UUID owner, String text) {
        return complete(owner, OrderParser.systemPrompt(), text, OrderParser.responseFormat(), 512)
            .thenApply(ChatResult::content);
    }

    /** Sends a single schema-constrained chat completion request and returns raw text + usage. */
    public CompletableFuture<ChatResult> complete(UUID requester, String system, String user,
                                                  JsonObject responseFormat, int maxTokens) {
        JsonObject body = buildBody(system, user, responseFormat, maxTokens);
        return sendJson(requester, body);
    }

    private JsonObject buildBody(String system, String user, JsonObject responseFormat, int maxTokens) {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("temperature", 0);
        body.addProperty("max_tokens", maxTokens);
        JsonObject kwargs = new JsonObject();
        kwargs.addProperty("enable_thinking", false);
        body.add("chat_template_kwargs", kwargs);
        JsonArray messages = new JsonArray();
        JsonObject sys = new JsonObject();
        sys.addProperty("role", "system");
        sys.addProperty("content", system);
        messages.add(sys);
        JsonObject usr = new JsonObject();
        usr.addProperty("role", "user");
        usr.addProperty("content", user);
        messages.add(usr);
        body.add("messages", messages);
        if (responseFormat != null) {
            body.add("response_format", responseFormat);
        }
        return body;
    }

    private CompletableFuture<ChatResult> sendJson(UUID requester, JsonObject body) {
        if (off) return CompletableFuture.failedFuture(new IllegalStateException("llm is off"));
        if (!budget.tryAcquire(requester)) {
            return CompletableFuture.failedFuture(new IllegalStateException("llm budget used up"));
        }
        String payload = body.toString();
        return CompletableFuture.supplyAsync(() -> sendOnce(payload), io);
    }

    private ChatResult sendOnce(String payload) {
        long startNs = System.nanoTime();
        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create(url))
            .timeout(timeout)
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload));
        if (key != null && !key.isBlank()) {
            reqBuilder.header("authorization", "Bearer " + key);
        }
        HttpResponse<InputStream> response;
        try {
            response = http.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new IllegalStateException(
                e instanceof java.net.http.HttpTimeoutException ? "llm request timed out" : "llm request could not be sent");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("llm request interrupted");
        }
        int status = response.statusCode();
        String text;
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_ANSWER_BYTES + 1);
            if (bytes.length > MAX_ANSWER_BYTES) throw new IllegalStateException("llm answer too large");
            text = new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("llm answer could not be read");
        }
        if (status == 401) {
            off = true;
            synchronized (this) {
                if (!loggedOff) {
                    loggedOff = true;
                    LOG.error("[autisnautics_npc] llm api key rejected (401); llm switched off");
                }
            }
            throw new IllegalStateException("llm api key rejected");
        }
        if (status != 200) throw new IllegalStateException("llm request failed with status " + status);

        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (!parsed.isJsonObject()) throw new IllegalStateException("llm answer was not understood");
            root = parsed.getAsJsonObject();
        } catch (IllegalStateException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalStateException("llm answer was not understood");
        }
        String content = null;
        if (root.has("choices") && root.get("choices").isJsonArray()) {
            JsonArray choices = root.getAsJsonArray("choices");
            if (!choices.isEmpty() && choices.get(0).isJsonObject()) {
                JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
                if (msg != null && msg.has("content") && msg.get("content").isJsonPrimitive()) {
                    content = msg.get("content").getAsString();
                }
            }
        }
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("llm answer had no content");
        }
        int promptTokens = 0, completionTokens = 0;
        if (root.has("usage") && root.get("usage").isJsonObject()) {
            JsonObject usage = root.getAsJsonObject("usage");
            if (usage.has("prompt_tokens")) promptTokens = usage.get("prompt_tokens").getAsInt();
            if (usage.has("completion_tokens")) completionTokens = usage.get("completion_tokens").getAsInt();
        }
        int total = promptTokens + completionTokens;
        budget.addTokens(total > 0 ? total : Math.max(1, (payload.length() + content.length()) / 4));
        long latencyMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new ChatResult(content.strip(), promptTokens, completionTokens, latencyMs);
    }

    public boolean isOff() {
        return off;
    }
}
