package dev.autisnautics.npc.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The settings file as last read, the key, and the client built from the two. Call {@link #refresh} to
 * look again: a changed file or key makes a new client, while requests already sent finish on the old one.
 * The budget outlives the clients, so what was spent today stays spent.
 *
 * <p>A key belongs to the host it was first sent to. The hosts file holds one "key-digest host" line
 * per key; a key is not sent anywhere else until an operator says so with {@link #trust}.
 */
final class LlmRuntime {
    private static final Logger LOG = LoggerFactory.getLogger(LlmRuntime.class);

    private final Path file, hosts;
    private final BiFunction<String, String, String> profileKeys;
    private final LlmBudget budget = new LlmBudget(0, 0, 0);
    private LlmSettings settings = LlmSettings.DEFAULTS;
    @Nullable private String seen;
    @Nullable private String fileProblem;
    @Nullable private String offBecause;
    @Nullable private String built;
    @Nullable private LlmClient client;
    private final Map<String, String> builtProfiles = new HashMap<>();
    private final Map<String, LlmClient> profileClients = new HashMap<>();
    private int revision;

    /** @param keys the key to send to an endpoint, or empty */
    LlmRuntime(Path file, Path hosts, Function<String, String> keys) {
        this(file, hosts, (profile, url) -> keys.apply(url));
    }

    /** @param profileKeys (profileName, endpointUrl) -> key to send, or empty */
    LlmRuntime(Path file, Path hosts, BiFunction<String, String, String> profileKeys) {
        this.file = file;
        this.hosts = hosts;
        this.profileKeys = profileKeys;
    }

    private String keyFor(String profileName, String url) {
        return profileKeys.apply(profileName, url);
    }

    Path file() { return file; }
    LlmSettings settings() { return settings; }
    /** Why the file on disk is not what is running, or null. */
    @Nullable String fileProblem() { return fileProblem; }
    /** Why there is no client, or null when there is one. */
    @Nullable String offBecause() { return offBecause; }
    @Nullable LlmClient client() { return client; }
    @Nullable LlmClient clientFor(@Nullable String profileName) {
        if (profileName == null || profileName.isBlank()) return client;
        LlmClient override = profileClients.get(profileName);
        return override != null ? override : client;
    }
    int tokensToday() { return budget.tokensToday(); }
    /** Goes up every time the file is seen to have changed, so a form filled from an older one can be told apart. */
    int revision() { return revision; }

    /**
     * Reads the file and the key again. True when the client was replaced.
     *
     * @param force replace the client even if nothing changed, which also forgets a rejected key
     */
    boolean refresh(boolean force) {
        read();
        return apply(force);
    }

    /** Writes one setting to the file and applies it. A file that does not parse is left alone. */
    boolean set(String key, String value) throws LlmSettings.Invalid, IOException {
        read();
        requireGoodFile();
        return write(settings.with(key, value));
    }

    /**
     * Writes all settings at once, unless the file has changed since {@code seenRevision}.
     *
     * @return false when it had, and nothing was written
     */
    boolean save(int seenRevision, LlmSettings next) throws LlmSettings.Invalid, IOException {
        read();
        if (seenRevision != revision) {
            apply(false);
            return false;
        }
        requireGoodFile();
        write(next);
        return true;
    }

    private void requireGoodFile() throws LlmSettings.Invalid {
        if (seen != null && fileProblem != null)
            throw new LlmSettings.Invalid("fix " + file.getFileName() + " first: " + fileProblem);
    }

    private boolean write(LlmSettings next) throws IOException {
        Files.writeString(file, next.toToml());
        return refresh(false);
    }

    /** Switches the active default profile and persists to the settings file. */
    boolean useProfile(String name) throws LlmSettings.Invalid, IOException {
        read();
        requireGoodFile();
        return write(settings.withActiveProfile(name));
    }

    /** Whether there is a key for the current endpoint and whether it is tied to that host. Nothing else about it. */
    KeyState keyState() {
        return keyState(settings.activeProfile());
    }

    KeyState keyState(String profileName) {
        LlmSettings.Profile p = settings.profile(profileName);
        if (p == null) return KeyState.NONE;
        String url = p.url(), key = keyFor(p.name(), url);
        if (key.isBlank()) return KeyState.NONE;
        if (url.isEmpty() || LlmService.ASTRA_URL.equals(url)) return KeyState.UNBOUND;
        try {
            String bound = recorded(digest(key));
            return bound == null ? KeyState.UNBOUND : bound.equals(host(url)) ? KeyState.THIS_HOST : KeyState.OTHER_HOST;
        } catch (IOException | RuntimeException e) {
            return KeyState.UNBOUND;
        }
    }

    /** Lets the current key go to the current endpoint's host. Returns that host, or null if there is nothing to trust. */
    @Nullable
    String trust() throws IOException {
        return trust(settings.activeProfile());
    }

    @Nullable
    String trust(String profileName) throws IOException {
        read();
        LlmSettings.Profile p = settings.profile(profileName);
        if (p == null || p.url().isEmpty()) return null;
        String key = keyFor(p.name(), p.url());
        if (key.isBlank()) return null;
        String host = host(p.url());
        record(digest(key), host);
        return host;
    }

    /** Ties an unrecorded key to this endpoint now, before anything is sent: used when settings are carried over. */
    void bind(String url) {
        try {
            String key = keyFor(LlmSettings.DEFAULT_PROFILE, Providers.validate(url));
            if (!key.isBlank() && recorded(digest(key)) == null) record(digest(key), host(url));
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("[autisnautics_npc] could not record which host the llm key belongs to");
        }
    }

    private void read() {
        String text;
        try {
            text = Files.readString(file);
        } catch (NoSuchFileException e) {
            gone("the settings file is missing");
            return;
        } catch (IOException e) {
            gone("the settings file cannot be read");
            return;
        }
        if (text.equals(seen)) return;
        seen = text;
        revision++;
        try {
            settings = LlmSettings.parse(text);
            fileProblem = null;
            LOG.info("[autisnautics_npc] llm settings read from {}", file);
        } catch (LlmSettings.Invalid e) {
            problem(e.getMessage());
        }
    }

    private void gone(String why) {
        if (seen != null) revision++;
        seen = null;
        problem(why);
    }

    private void problem(String why) {
        if (why.equals(fileProblem)) return;
        fileProblem = why;
        LOG.warn("[autisnautics_npc] {}: {}; keeping the last good llm settings", file.getFileName(), why);
    }

    private boolean apply(boolean force) {
        budget.limits(settings.maxTokensPerDay(), settings.maxRequestsPerMinute(), settings.perPlayerPerMinute());
        boolean changed = false;
        if (force) {
            builtProfiles.clear();
            profileClients.clear();
        } else {
            profileClients.keySet().removeIf(name -> settings.profile(name) == null);
            builtProfiles.keySet().removeIf(name -> settings.profile(name) == null);
        }
        String activeName = settings.activeProfile();
        String activeWhy = null;
        for (String name : settings.profileNames()) {
            LlmSettings.Profile p = settings.profile(name);
            if (p == null) continue;
            String why = validateProfile(p);
            String key = why == null ? keyFor(p.name(), p.url()) : "";
            String id = why == null ? p.url() + '\n' + p.model() + '\n' + p.routineModel() + '\n' + digest(key) : null;
            if (name.equalsIgnoreCase(activeName)) activeWhy = why;
            String prev = builtProfiles.get(name);
            if (force || !Objects.equals(id, prev)) {
                builtProfiles.put(name, id);
                LlmClient nextClient = id == null ? null : new AnthropicClient(p.url(), p.model(), key, budget,
                    Duration.ofSeconds(p.url().endsWith("/chat/completions") ? 90 : 15), p.routineModel());
                if (nextClient != null) profileClients.put(name, nextClient);
                else profileClients.remove(name);
                if (nextClient != null) LOG.info("[autisnautics_npc] llm profile '{}' on (model {})", name, p.model());
                if (name.equalsIgnoreCase(activeName)) changed = true;
            }
        }
        if (activeWhy != null && !activeWhy.equals(offBecause)) LOG.info("[autisnautics_npc] llm off: {}", activeWhy);
        offBecause = activeWhy;
        LlmClient nextActive = profileClients.get(activeName);
        if (nextActive != client || force) {
            client = nextActive;
            built = builtProfiles.get(activeName);
            changed = true;
        }
        return changed;
    }

    @Nullable
    private String validateProfile(LlmSettings.Profile p) {
        String url = p.url(), model = p.model();
        if (!settings.enabled()) {
            return "disabled (enabled is false)";
        } else if (url.isEmpty() || model.isEmpty()) {
            return "not configured: set " + (!url.isEmpty() ? "model" : !model.isEmpty() ? "url" : "url and model");
        } else if (LlmService.ASTRA_URL.equals(url) != LlmService.ASTRA.equals(model)) {
            return "use the private Astra endpoint and model together";
        } else {
            String key = keyFor(p.name(), url);
            boolean local = url.matches("http://127[.]0[.]0[.]1:[0-9]+/v1/chat/completions");
            if (key.startsWith("sk-or-") && !LlmService.OPENROUTER.equals(url))
                return "an OpenRouter key needs the OpenRouter endpoint";
            else if (key.isBlank() && LlmService.ASTRA_URL.equals(url))
                return "no private Astra bridge secret";
            else if (key.isBlank() && !local)
                return LlmSettings.DEFAULT_PROFILE.equalsIgnoreCase(p.name())
                    ? "no key: put it in config/autisnautics_npc-llm.key or NPC_LLM_KEY"
                    : "no key: put it in config/autisnautics_npc-llm." + p.name() + ".key";
            else if (!key.isBlank() && !LlmService.ASTRA_URL.equals(url))
                return keyElsewhere(url, key);
        }
        return null;
    }

    /** Null when the key may go to this endpoint, recording the host the first time the key is used. */
    @Nullable
    private String keyElsewhere(String url, String key) {
        try {
            String digest = digest(key), host = host(url), bound = recorded(digest);
            if (bound == null) record(digest, host);
            else if (!bound.equals(host)) return "the key belongs to " + bound + " and was not sent to " + host
                + "; put that host's key in place, or run /npc llm trust";
            return null;
        } catch (IOException e) {
            return "cannot record which host the key belongs to; check that config/ is writable";
        }
    }

    @Nullable
    private String recorded(String digest) throws IOException {
        for (String line : lines()) {
            if (line.startsWith(digest + " ")) return line.substring(digest.length() + 1).strip();
        }
        return null;
    }

    private void record(String digest, String host) throws IOException {
        List<String> out = new ArrayList<>(lines());
        out.removeIf(line -> line.startsWith(digest + " "));
        out.add(digest + " " + host);
        Files.write(hosts, out);
    }

    private List<String> lines() throws IOException {
        try {
            return Files.readAllLines(hosts);
        } catch (NoSuchFileException e) {
            return List.of();
        }
    }

    static String host(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort() >= 0 ? uri.getPort() : scheme.equals("https") ? 443 : 80;
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }

    private static String digest(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
