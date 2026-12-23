package dev.autisnautics.npc.llm;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.toml.TomlParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The server's live LLM settings, {@code autisnautics_npc-llm.toml}. Deliberately not a NeoForge config:
 * NeoForge replaces a config that does not parse with its defaults, and sends server configs to every client.
 * Here a bad file is refused as a whole, with a reason, and nothing leaves the server.
 */
public record LlmSettings(boolean enabled, String url, String model, String routineModel,
                          int maxTokensPerDay, int maxRequestsPerMinute, int perPlayerPerMinute,
                          String activeProfile, Map<String, Profile> profiles) {
    public static final String DEFAULT_PROFILE = "default";
    public static final String FILE = "autisnautics_npc-llm.toml";
    public static final LlmSettings DEFAULTS = new LlmSettings(false, "", "", "", 0, 20, 4, DEFAULT_PROFILE, Map.of());
    public static final List<String> KEYS = List.of("enabled", "url", "model", "routineModel",
        "maxTokensPerDay", "maxRequestsPerMinute", "perPlayerPerMinute");
    private static final List<String> PROFILE_KEYS = List.of("url", "model", "routineModel",
        "maxTokensPerDay", "maxRequestsPerMinute", "perPlayerPerMinute");

    public static final int MAX_TOKENS = 100_000_000, MAX_RATE = 10_000, MAX_URL = 2000, MAX_MODEL = 200;

    /** A named server LLM profile. Null limits inherit the top-level defaults. */
    public record Profile(String name, String url, String model, String routineModel,
                          @javax.annotation.Nullable Integer maxTokensPerDay,
                          @javax.annotation.Nullable Integer maxRequestsPerMinute,
                          @javax.annotation.Nullable Integer perPlayerPerMinute) {
        public int effectiveMaxTokens(LlmSettings root) {
            return maxTokensPerDay != null ? maxTokensPerDay : root.maxTokensPerDay;
        }
        public int effectiveMaxRequests(LlmSettings root) {
            return maxRequestsPerMinute != null ? maxRequestsPerMinute : root.maxRequestsPerMinute;
        }
        public int effectivePerPlayer(LlmSettings root) {
            return perPlayerPerMinute != null ? perPlayerPerMinute : root.perPlayerPerMinute;
        }
    }

    /** Backward-compatible 7-argument constructor (single default profile). */
    public LlmSettings(boolean enabled, String url, String model, String routineModel,
                       int maxTokensPerDay, int maxRequestsPerMinute, int perPlayerPerMinute) {
        this(enabled, url, model, routineModel, maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute,
            DEFAULT_PROFILE, Map.of());
    }

    /** Why a file or value was refused. The text never repeats the value: it may be a pasted secret. */
    public static final class Invalid extends Exception {
        Invalid(String why) {
            super(why);
        }
    }

    public static boolean validProfileName(String name) {
        return name != null && name.matches("[a-zA-Z0-9_-]{1,32}");
    }

    /** All known profile names, always including {@code "default"}. */
    public List<String> profileNames() {
        var names = new ArrayList<String>();
        names.add(DEFAULT_PROFILE);
        for (String n : profiles.keySet()) {
            if (!n.equalsIgnoreCase(DEFAULT_PROFILE)) names.add(n);
        }
        return List.copyOf(names);
    }

    /** Returns the named profile (or the top-level settings as {@code "default"}), or null if unknown. */
    @javax.annotation.Nullable
    public Profile profile(String name) {
        if (name == null || name.isBlank() || name.equalsIgnoreCase(DEFAULT_PROFILE)) {
            return new Profile(DEFAULT_PROFILE, url, model, routineModel,
                maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute);
        }
        return profiles.get(name);
    }

    /** Resolves a bot's optional profile override, falling back to {@link #activeProfile} then {@code "default"}. */
    public Profile effectiveProfile(@javax.annotation.Nullable String botProfile) {
        if (botProfile != null && !botProfile.isBlank()) {
            Profile p = profile(botProfile);
            if (p != null) return p;
        }
        Profile active = profile(activeProfile);
        return active != null ? active : profile(DEFAULT_PROFILE);
    }

    /** Returns a copy with {@link #activeProfile} switched, validating that the profile exists. */
    public LlmSettings withActiveProfile(String name) throws Invalid {
        if (!validProfileName(name)) throw new Invalid("invalid profile name");
        if (profile(name) == null) throw new Invalid("unknown profile: " + name);
        return new LlmSettings(enabled, url, model, routineModel, maxTokensPerDay, maxRequestsPerMinute,
            perPlayerPerMinute, name, profiles);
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
        String activeProfile = DEFAULT_PROFILE;
        Map<String, Profile> parsedProfiles = new LinkedHashMap<>();
        for (var entry : config.entrySet()) {
            String key = entry.getKey();
            if (key.equals("activeProfile")) {
                if (!(entry.getValue() instanceof String s)) throw new Invalid("activeProfile must be text in quotes");
                activeProfile = s.strip().isEmpty() ? DEFAULT_PROFILE : s.strip();
            } else if (key.equals("profiles")) {
                if (!(entry.getValue() instanceof Config table)) throw new Invalid("profiles must be a table");
                for (var pEntry : table.entrySet()) {
                    String pName = pEntry.getKey();
                    if (!validProfileName(pName)) throw new Invalid("invalid profile name");
                    if (!(pEntry.getValue() instanceof Config pCfg))
                        throw new Invalid("profile " + pName + " must be a table");
                    parsedProfiles.put(pName, parseProfile(pName, pCfg));
                }
            } else if (KEYS.contains(key)) {
                values.put(key, entry.getValue());
            } else {
                throw new Invalid("unknown setting; known settings are " + String.join(", ", KEYS));
            }
        }
        Object enabled = values.getOrDefault("enabled", DEFAULTS.enabled);
        if (!(enabled instanceof Boolean)) throw new Invalid("enabled must be true or false");
        LlmSettings base = checked((Boolean) enabled, string(values, "url"), string(values, "model"), string(values, "routineModel"),
            number(values, "maxTokensPerDay", DEFAULTS.maxTokensPerDay, MAX_TOKENS),
            number(values, "maxRequestsPerMinute", DEFAULTS.maxRequestsPerMinute, MAX_RATE),
            number(values, "perPlayerPerMinute", DEFAULTS.perPlayerPerMinute, MAX_RATE));
        Map<String, Profile> immutableProfiles = Collections.unmodifiableMap(new LinkedHashMap<>(parsedProfiles));
        LlmSettings full = new LlmSettings(base.enabled, base.url, base.model, base.routineModel,
            base.maxTokensPerDay, base.maxRequestsPerMinute, base.perPlayerPerMinute, activeProfile, immutableProfiles);
        if (full.profile(activeProfile) == null)
            throw new Invalid("activeProfile references unknown profile: " + activeProfile);
        return full;
    }

    private static Profile parseProfile(String name, Config cfg) throws Invalid {
        Map<String, Object> values = new TreeMap<>();
        for (var entry : cfg.entrySet()) {
            if (!PROFILE_KEYS.contains(entry.getKey()))
                throw new Invalid("unknown profile setting; known settings are " + String.join(", ", PROFILE_KEYS));
            values.put(entry.getKey(), entry.getValue());
        }
        String pUrl = string(values, "url").strip();
        String pModel = string(values, "model").strip();
        String pRoutine = string(values, "routineModel").strip();
        checkUrlAndModels(pUrl, pModel, pRoutine);
        Integer maxTokens = optionalNumber(values, "maxTokensPerDay", MAX_TOKENS);
        Integer maxRate = optionalNumber(values, "maxRequestsPerMinute", MAX_RATE);
        Integer perPlayer = optionalNumber(values, "perPlayerPerMinute", MAX_RATE);
        return new Profile(name, pUrl, pModel, pRoutine, maxTokens, maxRate, perPlayer);
    }

    /** This with one setting changed, the value as typed in a command. {@code ""} empties a text setting. */
    public LlmSettings with(String key, String raw) throws Invalid {
        String value = raw.strip();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\""))
            value = value.substring(1, value.length() - 1).strip();
        LlmSettings updated = switch (key) {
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
        return new LlmSettings(updated.enabled, updated.url, updated.model, updated.routineModel,
            updated.maxTokensPerDay, updated.maxRequestsPerMinute, updated.perPlayerPerMinute, activeProfile, profiles);
    }

    public Map<String, Object> asMap() {
        var map = new LinkedHashMap<String, Object>();
        List<Object> values = new ArrayList<>(List.of(enabled, url, model, routineModel,
            maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute));
        for (int i = 0; i < KEYS.size(); i++) map.put(KEYS.get(i), values.get(i));
        return map;
    }

    /** The address and model old server configs shipped with, never switched on, carry over as not set. */
    LlmSettings withoutOldDefaults() {
        boolean untouched = !enabled && url.equals("https://api.anthropic.com/v1/messages") && model.equals("claude-haiku-5-5");
        return untouched ? new LlmSettings(false, "", "", routineModel, maxTokensPerDay, maxRequestsPerMinute,
            perPlayerPerMinute, activeProfile, profiles) : this;
    }

    public String toToml() {
        StringBuilder sb = new StringBuilder("""
            # Live settings for the NPC language model. Edits apply to a running server within a second or two.
            # /npc llm status | set <setting> <value> | profiles | use <profile> | bot <name> <profile> | reload | test
            # API keys never go here: NPC_LLM_KEY or config/autisnautics_npc-llm.key (default),
            # or config/autisnautics_npc-llm.<profile>.key for named profiles.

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
                maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute));
        if (!DEFAULT_PROFILE.equals(activeProfile)) {
            sb.append("activeProfile = ").append(quote(activeProfile)).append('\n');
        }
        for (Profile p : profiles.values()) {
            sb.append("\n[profiles.").append(p.name()).append("]\n");
            sb.append("url = ").append(quote(p.url())).append('\n');
            sb.append("model = ").append(quote(p.model())).append('\n');
            if (!p.routineModel().isEmpty()) sb.append("routineModel = ").append(quote(p.routineModel())).append('\n');
            if (p.maxTokensPerDay() != null) sb.append("maxTokensPerDay = ").append(p.maxTokensPerDay()).append('\n');
            if (p.maxRequestsPerMinute() != null) sb.append("maxRequestsPerMinute = ").append(p.maxRequestsPerMinute()).append('\n');
            if (p.perPlayerPerMinute() != null) sb.append("perPlayerPerMinute = ").append(p.perPlayerPerMinute()).append('\n');
        }
        return sb.toString();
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
        checkUrlAndModels(url, model, routineModel);
        return new LlmSettings(enabled, url, model, routineModel, tokens, rate, perPlayer);
    }

    private static void checkUrlAndModels(String url, String model, String routineModel) throws Invalid {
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

    @javax.annotation.Nullable
    private static Integer optionalNumber(Map<String, Object> values, String key, int max) throws Invalid {
        if (!values.containsKey(key)) return null;
        return number(values, key, 0, max);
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
