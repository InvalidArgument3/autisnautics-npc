package dev.autisnautics.npc.llm;

import dev.autisnautics.npc.status.NpcStatus;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** One server-thread status transition on either side of an asynchronous acquisition request. */
public final class AskOrder {
    private AskOrder() {}

    public static final String OFF = "LLM mode is off.";
    public record Arguments(String name, String text) {}

    public static Arguments arguments(String raw, Predicate<String> knownBot) {
        String[] parts = raw.strip().split("\\s+", 2);
        String name = knownBot.test(parts[0]) ? parts[0] : null;
        String text = name == null ? raw.strip() : parts.length == 2 ? parts[1] : "";
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\""))
            text = text.substring(1, text.length() - 1).strip();
        return new Arguments(name, text);
    }

    public static String start(UUID bot, int entityId, UUID owner, String text, Executor server,
                               NpcStatus.Tracker tracker, Consumer<NpcStatus.Entry> sync,
                               Consumer<OrderParser.ParseResult> finish) {
        var client = LlmService.client();
        if (client == null) return OFF;
        var old = tracker.get(bot);
        if (old != null && old.thinking()) return "Already thinking about an order.";
        var pending = tracker.beginThinking(bot, entityId).orElseThrow();
        sync.accept(pending);
        CompletableFuture.supplyAsync(() -> client.order(bot, owner, text))
            .thenCompose(f -> f).orTimeout(35, TimeUnit.SECONDS)
            .thenApplyAsync(OrderParser::parseJson)
            .whenCompleteAsync((parsed, error) -> {
                if (tracker.get(bot) != pending) return;
                try {
                    if (error != null) {
                        Throwable cause = error instanceof java.util.concurrent.CompletionException ? error.getCause() : error;
                        finish.accept(OrderParser.ParseResult.fail("llm budget used up".equals(cause.getMessage())
                            ? "LLM budget exceeded." : "LLM gateway unavailable or timed out."));
                    } else if (!parsed.ok()) {
                        finish.accept(OrderParser.ParseResult.fail("Invalid order returned by LLM."));
                    } else finish.accept(parsed);
                } finally {
                    tracker.endThinking(bot).ifPresent(sync);
                }
            }, server);
        return "Thinking...";
    }
}
