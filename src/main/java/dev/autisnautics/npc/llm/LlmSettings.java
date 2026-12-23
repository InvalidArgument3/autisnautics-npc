package dev.autisnautics.npc.llm;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.toml.TomlParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The server's live LLM settings, {@code autisnautics_npc-llm.toml}. Deliberately not a NeoForge config:
 * NeoForge replaces a config that does not parse with its defaults, and sends server configs to every client.
 * Here a bad file is refused as a whole, with a reason, and nothing leaves the server.
 */
public record LlmSettings(boolean enabled, String url, String model, String routineModel,
                          int maxTokensPerDay, int maxRequestsPerMinute, int perPlayerPerMinute) {
    public static final String FILE = "autisnautics_npc-llm.toml";
    public static final LlmSettings DEFAULTS = new LlmSettings(false, "", "", "", 0, 20, 4);
    public static final List<String> KEYS = List.of("enabled", "url", "model", "routineModel",
        "maxTokensPerDay", "maxRequestsPerMinute", "perPlayerPerMinute");

    public static final int MAX_TOKENS = 100_000_000, MAX_RATE = 10_000, MAX_URL = 2000, MAX_MODEL = 200;

    /** Why a file or value was refused. The text never repeats the value: it may be a pasted secret. */
    public static final class Invalid extends Exception {
        Invalid(String why) {
            super(why);
        }
    }

    public static LlmSettings parse(String text) throws Invalid {
        if (text.isBlank()) throw new Invalid("the file is empty");
        Config config;
        try {
            config = new TomlParser().parse(text);
        } catch (RuntimeException e) {
            throw new Invalid("the file is not valid TOML");
        }
        Map<String, Object> values = new TreeMap<>();
        for (var entry : config.entrySet()) {
            if (!KEYS.contains(entry.getKey()))
                throw new Invalid("unknown setting; known settings are " + String.join(", ", KEYS));
            values.put(entry.getKey(), entry.getValue());
        }
        Object enabled = values.getOrDefault("enabled", DEFAULTS.enabled);
        if (!(enabled instanceof Boolean)) throw new Invalid("enabled must be true or false");
        return checked((Boolean) enabled, string(values, "url"), string(values, "model"), string(values, "routineModel"),
            number(values, "maxTokensPerDay", DEFAULTS.maxTokensPerDay, MAX_TOKENS),
            number(values, "maxRequestsPerMinute", DEFAULTS.maxRequestsPerMinute, MAX_RATE),
            number(values, "perPlayerPerMinute", DEFAULTS.perPlayerPerMinute, MAX_RATE));
    }

    /** This with one setting changed, the value as typed in a command. {@code ""} empties a text setting. */
    public LlmSettings with(String key, String raw) throws Invalid {
        String value = raw.strip();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\""))
            value = value.substring(1, value.length() - 1).strip();
        return switch (key) {
            case "enabled" -> {
                if (!value.equals("true") && !value.equals("false")) throw new Invalid("enabled must be true or false");
                yield checked(value.equals("true"), url, model, routineModel, maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute);
            }
            case "url" -> checked(enabled, value, model, routineModel, maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute);
            case "model" -> checked(enabled, url, value, routineModel, maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute);
            case "routineModel" -> checked(enabled, url, model, value, maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute);
            case "maxTokensPerDay" -> checked(enabled, url, model, routineModel, typed(key, value, MAX_TOKENS), maxRequestsPerMinute, perPlayerPerMinute);
            case "maxRequestsPerMinute" -> checked(enabled, url, model, routineModel, maxTokensPerDay, typed(key, value, MAX_RATE), perPlayerPerMinute);
            case "perPlayerPerMinute" -> checked(enabled, url, model, routineModel, maxTokensPerDay, maxRequestsPerMinute, typed(key, value, MAX_RATE));
            default -> throw new Invalid("unknown setting; known settings are " + String.join(", ", KEYS));
        };
    }

    public Map<String, Object> asMap() {
        var map = new java.util.LinkedHashMap<String, Object>();
        List<Object> values = new ArrayList<>(List.of(enabled, url, model, routineModel,
            maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute));
        for (int i = 0; i < KEYS.size(); i++) map.put(KEYS.get(i), values.get(i));
        return map;
    }

    /** The address and model old server configs shipped with, never switched on, carry over as not set. */
    LlmSettings withoutOldDefaults() {
        boolean untouched = !enabled && url.equals("https://api.anthropic.com/v1/messages") && model.equals("claude-haiku-5-5");
        return untouched ? new LlmSettings(false, "", "", routineModel, maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute) : this;
    }

    public String toToml() {
        return """
            # Live settings for the NPC language model. Edits apply to a running server within a second or two.
            # /npc llm status | set <setting> <value> | reload | test do the same from the game (operators).
            # The API key never goes here: NPC_LLM_KEY or config/autisnautics_npc-llm.key.

            # Let bots be driven by a language model.
            enabled = %s
            # Messages API or chat completions endpoint: https, or http on this machine. Empty: not configured.
            url = %s
            # Model to ask. Empty: not configured.
            model = %s
            # Optional second model on the same endpoint for routine steps. Empty uses model.
            routineModel = %s
            # Token budget per day, all players together. 0 means unlimited.
            maxTokensPerDay = %d
            # Requests per minute, all players together.
            maxRequestsPerMinute = %d
            # Requests per minute, per player.
            perPlayerPerMinute = %d
            """.formatted(enabled, quote(url), quote(model), quote(routineModel),
                maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute);
    }

    /** Values from anywhere (a file, a command, the settings screen, the old server config) pass the same checks. */
    public static LlmSettings checked(boolean enabled, String url, String model, String routineModel,
                               int tokens, int rate, int perPlayer) throws Invalid {
        url = url.strip();
        model = model.strip();
        routineModel = routineModel.strip();
        range("maxTokensPerDay", tokens, MAX_TOKENS);
        range("maxRequestsPerMinute", rate, MAX_RATE);
        range("perPlayerPerMinute", perPlayer, MAX_RATE);
        if (url.length() > MAX_URL) throw new Invalid("url is too long");
        if (!url.isEmpty()) {
            try {
                Providers.validate(url);
            } catch (IllegalArgumentException e) {
                throw new Invalid("url must be https (or http on this machine), end in /chat/completions, /messages, or /models, "
                    + "and have no user name or query");
            }
        }
        for (String id : new String[]{model, routineModel}) {
            if (id.length() > MAX_MODEL || id.chars().anyMatch(c -> c < 0x20 || c == 0x7f))
                throw new Invalid("a model name must be at most 200 printable characters");
        }
        return new LlmSettings(enabled, url, model, routineModel, tokens, rate, perPlayer);
    }

    private static String string(Map<String, Object> values, String key) throws Invalid {
        Object value = values.getOrDefault(key, "");
        if (!(value instanceof String text)) throw new Invalid(key + " must be text in quotes");
        return text;
    }

    private static int number(Map<String, Object> values, String key, int fallback, int max) throws Invalid {
        Object value = values.getOrDefault(key, fallback);
        if (!(value instanceof Integer || value instanceof Long)) throw new Invalid(key + " must be a whole number");
        long n = ((Number) value).longValue();
        range(key, n, max);
        return (int) n;
    }

    private static void range(String key, long n, int max) throws Invalid {
        if (n < 0 || n > max) throw new Invalid(key + " must be from 0 to " + max);
    }

    private static int typed(String key, String value, int max) throws Invalid {
        try {
            int n = Integer.parseInt(value);
            if (n >= 0 && n <= max) return n;
        } catch (NumberFormatException ignored) {
        }
        throw new Invalid(key + " must be a whole number from 0 to " + max);
    }

    private static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
