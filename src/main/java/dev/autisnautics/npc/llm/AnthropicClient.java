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
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Messages API client: JDK HttpClient and gson, nothing else. Runs on its own threads, never the
 * server thread. The API key is sent in a header and appears in no log line and no exception text.
 * One retry on 429 and 5xx after the time the server asked for; 401 switches the client off for good
 * (one log line); answers over 1 MB are cut off unread; only one request per bot may be open at a time.
 */
public final class AnthropicClient implements LlmClient {
    private static final Logger LOG = LoggerFactory.getLogger(AnthropicClient.class);
    private static final int MAX_ANSWER_BYTES = 1_000_000;
    private static final int MAX_RETRY_AFTER_SECONDS = 20;

    private final HttpClient http;
    private final ExecutorService io;
    private final String url, model, key, routine;
    private final boolean chat;
    private final LlmBudget budget;
    private final Duration timeout;
    private final Set<Object> inFlight = ConcurrentHashMap.newKeySet();
    private OpenAiChatClient orders;
    private volatile boolean off;
    private boolean loggedOff;

    public AnthropicClient(String url, String model, String key, LlmBudget budget) {
        this(url, model, key, budget, Duration.ofSeconds(url.endsWith("/chat/completions")?90:15));
    }

    AnthropicClient(String url, String model, String key, LlmBudget budget, Duration timeout) {
        this(url,model,key,budget,timeout,"");
    }

    AnthropicClient(String url,String model,String key,LlmBudget budget,Duration timeout,String routine){
        this.routine=routine.strip();
        this.url = url.endsWith("/models") ? Providers.inferenceEndpoint(url) : url;
        chat=URI.create(this.url).getPath().endsWith("/chat/completions");
        this.model = model;
        this.key = key;
        this.budget = budget;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
        this.io = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "npc-llm");
            t.setDaemon(true);
            return t;
        });
    }

    String select(Request request){
        if(!routine.isEmpty() && !request.development() && request.workers().isEmpty()
                && request.orderText().startsWith("WORK LOOP | routine | "))return routine;
        return model;
    }

    @Override
    public CompletableFuture<JsonObject> ask(Request request) {
        var selected = select(request);
        var payload = chat ? request.toChatJson(selected) : request.toApiJson(selected);
        if (Providers.OPENAI.endpoint.equals(url)) {
            payload.remove("temperature");
            payload.remove("max_tokens");
            payload.addProperty("max_completion_tokens", 4096);
        }
        return submit(request.botId(), request.askerId(), payload);
    }

    @Override
    public CompletableFuture<String> order(UUID bot, UUID owner, String text) {
        // chat completions has its own schema-constrained form of this question
        if (chat) return orders().order(bot, owner, text);
        JsonObject body = new Request(bot, owner, "", "", 0, 0, 0, 0,
            java.util.Map.of(), java.util.List.of(), java.util.List.of(), java.util.List.of(), null).toApiJson(model);
        body.addProperty("system", OrderParser.systemPrompt());
        body.getAsJsonArray("messages").get(0).getAsJsonObject().addProperty("content", text);
        body.getAsJsonArray("tools").get(0).getAsJsonObject().add("input_schema",
            OrderParser.responseFormat().getAsJsonObject("json_schema").get("schema"));
        return submit(bot, owner, body).thenApply(JsonObject::toString);
    }

    private CompletableFuture<JsonObject> submit(UUID bot, UUID owner, JsonObject payload) {
        if (off) return failed("llm is off");
        if (!inFlight.add(bot)) return failed("already waiting for an answer for that bot");
        if (!budget.tryAcquire(owner)) {
            inFlight.remove(bot);
            return failed("llm budget used up");
        }
        String body = payload.toString();
        CompletableFuture<JsonObject> out = CompletableFuture.supplyAsync(() -> send(body, 0, body.length()), io);
        out.whenComplete((answer, err) -> inFlight.remove(bot));
        return out;
    }

    private record Answer(JsonObject input, int tokens) {
    }

    private JsonObject send(String body, int attempt, int requestChars) {
        Answer answer = sendWithRetry(body, attempt, !chat);
        budget.addTokens(answer.tokens() > 0 ? answer.tokens() : Math.max(1, (requestChars + 1000) / 4));
        return answer.input();
    }

    private Answer sendWithRetry(String body, int attempt, boolean allowToolChoiceRetry) {
        try {
            return sendOnce(body, attempt, allowToolChoiceRetry);
        } catch (ToolChoiceUnsupported e) {
            return sendWithRetry(e.retryBody, attempt, false);
        } catch (RateLimited e) {
            return sendWithRetry(body, attempt + 1, allowToolChoiceRetry);
        }
    }

    static boolean isToolChoiceUnsupported(int status, String responseBody) {
        if (status != 400 || responseBody == null || responseBody.isEmpty()) return false;
        String lower = responseBody.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("tool_choice_unsupported")
            || (lower.contains("does not support") && lower.contains("tool_choice"));
    }

    static String withAutoToolChoice(String body) {
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) return null;
            JsonObject obj = parsed.getAsJsonObject();
            if (!obj.has("tool_choice") || !obj.get("tool_choice").isJsonObject()) return null;
            JsonObject choice = obj.getAsJsonObject("tool_choice");
            if (choice.has("type") && "auto".equals(choice.get("type").getAsString())) return null;
            JsonObject auto = new JsonObject();
            auto.addProperty("type", "auto");
            obj.add("tool_choice", auto);
            return obj.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class RateLimited extends RuntimeException {
        private RateLimited() {
            super(null, null, false, false);
        }
    }

    private static final class ToolChoiceUnsupported extends RuntimeException {
        private final String retryBody;

        private ToolChoiceUnsupported(String retryBody) {
            super(null, null, false, false);
            this.retryBody = retryBody;
        }
    }

    private Answer sendOnce(String body, int attempt, boolean allowToolChoiceRetry) {
        var builder=HttpRequest.newBuilder(URI.create(url)).timeout(timeout);
        if(chat) {
            if(!key.isBlank()) builder.header("Authorization","Bearer "+key);
        } else builder.header("x-api-key",key).header("anthropic-version","2023-06-01");
        HttpRequest request=builder
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            // fixed texts only: nothing from the request or its headers goes into a message
            throw new IllegalStateException(timeoutText(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("llm request interrupted");
        }
        int status = response.statusCode();
        String text;
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_ANSWER_BYTES + 1);
            if (bytes.length > MAX_ANSWER_BYTES) throw new IllegalStateException("llm answer too large");
            text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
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
        if (status == 429 || status >= 500) {
            if (attempt == 0) {
                sleepRetryAfter(response);
                throw new RateLimited();
            }
            throw new IllegalStateException("llm request failed with status " + status);
        }
        if (allowToolChoiceRetry && isToolChoiceUnsupported(status, text)) {
            String retryBody = withAutoToolChoice(body);
            if (retryBody != null) throw new ToolChoiceUnsupported(retryBody);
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
        if(chat) {
            try {
                String data=root.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message").get("content").getAsString();
                data=data.strip();
                if(data.startsWith("```json") && data.endsWith("```") && data.length()>=10)
                    data=data.substring(7,data.length()-3).strip();
                var usage=root.getAsJsonObject("usage");
                return new Answer(JsonParser.parseString(data).getAsJsonObject(),
                    usage!=null && usage.has("total_tokens")?usage.get("total_tokens").getAsInt():0);
            } catch(RuntimeException invalid) { throw new IllegalStateException("Invalid chat action"); }
        }
        JsonObject input = null;
        JsonArray content = root.has("content") && root.get("content").isJsonArray() ? root.getAsJsonArray("content") : null;
        if (content != null) {
            for (JsonElement block : content) {
                if (block.isJsonObject()) {
                    JsonObject b = block.getAsJsonObject();
                    if (b.has("type") && "tool_use".equals(b.get("type").getAsString())
                        && b.has("name") && "give_order".equals(b.get("name").getAsString())
                        && b.has("input") && b.get("input").isJsonObject()) {
                        input = b.getAsJsonObject("input");
                        break;
                    }
                }
            }
        }
        if (input == null) throw new IllegalStateException("llm answer had no order in it");
        int tokens = 0;
        if (root.has("usage") && root.get("usage").isJsonObject()) {
            JsonObject usage = root.getAsJsonObject("usage");
            if (usage.has("input_tokens")) tokens += usage.get("input_tokens").getAsInt();
            if (usage.has("output_tokens")) tokens += usage.get("output_tokens").getAsInt();
        }
        return new Answer(input, tokens);
    }

    private void sleepRetryAfter(HttpResponse<?> response) {
        long seconds = 1;
        try {
            String header = response.headers().firstValue("Retry-After").orElse(null);
            if (header != null) seconds = Long.parseLong(header.trim());
        } catch (RuntimeException ignored) {
            seconds = 1;
        }
        seconds = Math.max(0, Math.min(seconds, MAX_RETRY_AFTER_SECONDS));
        try {
            Thread.sleep(Duration.ofSeconds(seconds).toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("llm request interrupted");
        }
    }

    private String timeoutText(IOException e) {
        return e instanceof java.net.http.HttpTimeoutException ? "llm request timed out" : "llm request could not be sent";
    }

    private static <T> CompletableFuture<T> failed(String why) {
        return CompletableFuture.failedFuture(new IllegalStateException(why));
    }

    private synchronized OpenAiChatClient orders() {
        if (orders == null) orders = new OpenAiChatClient(url, model, key, budget, timeout);
        return orders;
    }

    @Override
    public boolean isOff() {
        return off;
    }
}
