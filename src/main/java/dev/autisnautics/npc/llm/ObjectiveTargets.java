package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;

import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToIntFunction;

/** Pure-Java parser for {@code objective} target lists so unit tests run without Minecraft classes. */
public final class ObjectiveTargets {
    private ObjectiveTargets() {}

    public static Map<String, Integer> parse(JsonObject answer, ToIntFunction<String> currentCount) {
        Map<String, Integer> totals = new TreeMap<>();
        if (answer.has("targets") && answer.get("targets").isJsonArray()) {
            for (var entry : answer.getAsJsonArray("targets")) {
                if (!entry.isJsonObject()) throw new IllegalArgumentException();
                addTarget(totals, entry.getAsJsonObject(), currentCount);
            }
        } else if (answer.has("item") && answer.get("item").isJsonPrimitive() && answer.get("item").getAsJsonPrimitive().isString()) {
            addTarget(totals, answer, currentCount);
        }
        return totals;
    }

    private static void addTarget(Map<String, Integer> totals, JsonObject target, ToIntFunction<String> currentCount) {
        if (!target.has("item") || !target.get("item").isJsonPrimitive() || !target.get("item").getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Target missing string item");
        String raw = target.get("item").getAsString().strip().toLowerCase(java.util.Locale.ROOT);
        String id = raw.contains(":") ? raw : "minecraft:" + raw;
        if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("Invalid item id: " + id);
        int n = 1;
        if (target.has("count") && !target.get("count").isJsonNull()) {
            var amount = target.getAsJsonPrimitive("count");
            if (!amount.isNumber()) throw new IllegalArgumentException("Target count not a number: " + amount);
            n = amount.getAsBigDecimal().intValueExact();
        }
        if (n < 1 || n > 2304)
            throw new IllegalArgumentException("Target count out of range (1..2304): " + n);
        if (!totals.containsKey(id) && totals.size() >= 16)
            throw new IllegalArgumentException("Too many targets (max 16)");
        int current = currentCount.applyAsInt(id);
        boolean add = target.has("additional")
            && target.get("additional").isJsonPrimitive()
            && target.get("additional").getAsJsonPrimitive().isBoolean()
            && target.get("additional").getAsBoolean();
        int total = n + (add ? current : 0);
        totals.merge(id, total, (a, b) -> Math.min(2304, Math.max(a, b)));
    }

    static final int MAX_REJECTION_LEN = 160;
    private static final String FALLBACK_REJECTION = "I need a valid item, quantity or reachable destination for that task.";
    private static final java.util.regex.Pattern EXCEPTION_PREFIX = java.util.regex.Pattern.compile(
        "^(?:[\\w$]+\\.)*[\\w$]*(?:Exception|Error):\\s*");

    public static String rejectionWhisper(Throwable bad) {
        if (bad == null) return FALLBACK_REJECTION;
        return formatRejectionReason(bad.getMessage());
    }

    public static String formatRejectionReason(String raw) {
        if (raw == null || raw.isBlank()) return FALLBACK_REJECTION;
        String msg = raw.strip().replaceAll("\\s+", " ");
        while (true) {
            String stripped = EXCEPTION_PREFIX.matcher(msg).replaceFirst("");
            if (stripped.equals(msg)) break;
            msg = stripped.strip();
        }
        if (msg.isEmpty() || msg.equalsIgnoreCase("No value present") || msg.equalsIgnoreCase("null"))
            return FALLBACK_REJECTION;
        if (msg.length() > MAX_REJECTION_LEN) {
            return msg.substring(0, MAX_REJECTION_LEN - 3).stripTrailing() + "...";
        }
        return msg;
    }
}
