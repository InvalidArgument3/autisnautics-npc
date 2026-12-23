package dev.autisnautics.npc.llm;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Multiple named personal (F8) NPC provider profiles saved in {@code autisnautics_npc-client.toml}.
 * API keys are NEVER stored in this file; they live encrypted in {@link PersonalKeyStore}.
 */
public record PersonalProfiles(String active, List<Profile> profiles) {
    public static final String DEFAULT_NAME = "default";
    public static final Profile DEFAULT_PROFILE = new Profile(
        DEFAULT_NAME, "*", Providers.CUSTOM, "", "", "", 50000);
    public static final PersonalProfiles DEFAULTS =
        new PersonalProfiles(DEFAULT_NAME, List.of(DEFAULT_PROFILE));

    public record Profile(String name, String npc, Providers provider, String url,
                          String model, String personality, int tokensPerDay) {
        public PersonalSettings toSettings() {
            return new PersonalSettings(npc, provider, url, model, personality, tokensPerDay);
        }

        public static Profile fromSettings(String name, PersonalSettings s) {
            return new Profile(sanitizeName(name), s.npc(), s.provider(), s.url(),
                s.model(), s.personality(), s.tokensPerDay());
        }
    }

    public static String sanitizeName(String raw) {
        String s = raw == null ? "" : raw.strip().replaceAll("[^a-zA-Z0-9_-]", "");
        if (s.length() > 32) s = s.substring(0, 32);
        return s.isEmpty() ? DEFAULT_NAME : s;
    }

    public static boolean validName(String raw) {
        return raw != null && raw.matches("[a-zA-Z0-9_-]{1,32}");
    }

    public Profile selected() {
        return find(active).orElse(profiles.isEmpty() ? DEFAULT_PROFILE : profiles.getFirst());
    }

    public Optional<Profile> find(String name) {
        for (Profile p : profiles) {
            if (p.name().equalsIgnoreCase(name)) return Optional.of(p);
        }
        return Optional.empty();
    }

    public PersonalProfiles withActive(String name) {
        Optional<Profile> found = find(name);
        return found.map(p -> new PersonalProfiles(p.name(), profiles)).orElse(this);
    }

    public PersonalProfiles upsert(Profile profile) {
        List<Profile> next = new ArrayList<>();
        boolean replaced = false;
        for (Profile p : profiles) {
            if (p.name().equalsIgnoreCase(profile.name())) {
                next.add(profile);
                replaced = true;
            } else {
                next.add(p);
            }
        }
        if (!replaced) next.add(profile);
        return new PersonalProfiles(profile.name(), List.copyOf(next));
    }

    public PersonalProfiles delete(String name) {
        List<Profile> next = new ArrayList<>();
        for (Profile p : profiles) {
            if (!p.name().equalsIgnoreCase(name)) next.add(p);
        }
        if (next.isEmpty()) next.add(DEFAULT_PROFILE);
        String nextActive = next.stream().anyMatch(p -> p.name().equalsIgnoreCase(active))
            ? active : next.getFirst().name();
        return new PersonalProfiles(nextActive, List.copyOf(next));
    }

    public PersonalProfiles duplicate(String sourceName, String newName) {
        Profile src = find(sourceName).orElse(selected());
        String clean = uniqueName(sanitizeName(newName));
        return upsert(new Profile(clean, src.npc(), src.provider(), src.url(),
            src.model(), src.personality(), src.tokensPerDay()));
    }

    public PersonalProfiles rename(String oldName, String newName) {
        String clean = sanitizeName(newName);
        if (find(clean).isPresent()) return this;
        List<Profile> next = new ArrayList<>();
        boolean found = false;
        for (Profile p : profiles) {
            if (p.name().equalsIgnoreCase(oldName)) {
                next.add(new Profile(clean, p.npc(), p.provider(), p.url(),
                    p.model(), p.personality(), p.tokensPerDay()));
                found = true;
            } else {
                next.add(p);
            }
        }
        if (!found) return this;
        String nextActive = active.equalsIgnoreCase(oldName) ? clean : active;
        return new PersonalProfiles(nextActive, List.copyOf(next));
    }

    private String uniqueName(String base) {
        if (find(base).isEmpty()) return base;
        for (int i = 2; i < 1000; i++) {
            String candidate = base + "-" + i;
            if (find(candidate).isEmpty()) return candidate;
        }
        return base + "-" + System.currentTimeMillis();
    }

    /** Load profiles from TOML, migrating legacy single-profile settings into {@code "default"}. */
    public static PersonalProfiles load(Path file) {
        try {
            Config config = new TomlParser().parse(Files.readString(file));
            Object listObj = config.get("profiles");
            if (listObj instanceof List<?> list && !list.isEmpty()) {
                List<Profile> loaded = new ArrayList<>();
                for (Object item : list) {
                    if (!(item instanceof Config entry)) continue;
                    String name = sanitizeName(text(entry, "name", DEFAULT_NAME));
                    Providers provider = parseProvider(text(entry, "provider", Providers.CUSTOM.name()));
                    Object tokens = entry.get("tokensPerDay");
                    String url = provider == Providers.CUSTOM ? text(entry, "url", "") : provider.endpoint;
                    loaded.add(new Profile(name, text(entry, "npc", "*"), provider, url,
                        text(entry, "model", ""), text(entry, "personality", ""),
                        tokens instanceof Number n ? n.intValue() : 50000));
                }
                if (!loaded.isEmpty()) {
                    String candidate = text(config, "active", loaded.getFirst().name());
                    String active = loaded.stream().anyMatch(p -> p.name().equalsIgnoreCase(candidate))
                        ? candidate : loaded.getFirst().name();
                    return new PersonalProfiles(active, List.copyOf(loaded));
                }
            }
            // Legacy single-profile migration
            PersonalSettings legacy = PersonalSettings.load(file);
            return new PersonalProfiles(DEFAULT_NAME, List.of(Profile.fromSettings(DEFAULT_NAME, legacy)));
        } catch (NoSuchFileException e) {
            return DEFAULTS;
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(PersonalProfiles.class)
                .warn("[autisnautics_npc] {} could not be read; using defaults", file.getFileName());
            return DEFAULTS;
        }
    }

    public void save(Path file) throws IOException {
        Config root = Config.inMemory();
        root.set("active", active);
        List<Config> list = new ArrayList<>();
        for (Profile p : profiles) {
            Config entry = Config.inMemory();
            entry.set("name", p.name());
            entry.set("npc", p.npc());
            entry.set("provider", p.provider().name());
            entry.set("url", p.url());
            entry.set("model", p.model());
            entry.set("personality", p.personality());
            entry.set("tokensPerDay", p.tokensPerDay());
            list.add(entry);
        }
        root.set("profiles", list);
        Files.createDirectories(file.getParent());
        Files.writeString(file,
            "# Personal (F8) NPC provider profiles, written by the game. API keys are stored encrypted separately in "
                + PersonalKeyStore.SECRETS_FILE + ".\n"
                + new TomlWriter().writeToString(root));
    }

    private static Providers parseProvider(String raw) {
        try {
            return Providers.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Providers.CUSTOM;
        }
    }

    private static String text(Config config, String key, String fallback) {
        Object value = config.get(key);
        return value instanceof String s ? s : fallback;
    }
}
