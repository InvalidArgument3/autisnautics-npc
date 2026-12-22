package dev.autisnautics.npc.llm;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * What the F8 screen remembers between game sessions, in the client's {@code autisnautics_npc-client.toml}.
 * There is deliberately no field for a key, and no packet carries any of this to a server.
 */
public record PersonalSettings(String npc, Providers provider, String url, String model,
                               String personality, int tokensPerDay) {
    public static final String FILE = "autisnautics_npc-client.toml";
    public static final PersonalSettings DEFAULTS =
        new PersonalSettings("*", Providers.OPENAI, Providers.OPENAI.endpoint, "", "", 50000);

    /** The saved settings, or the defaults when there is no usable file. */
    public static PersonalSettings load(Path file) {
        try {
            Config config = new TomlParser().parse(Files.readString(file));
            var provider = Providers.valueOf(text(config, "provider", DEFAULTS.provider.name()).toUpperCase(Locale.ROOT));
            Object tokens = config.get("tokensPerDay");
            return new PersonalSettings(text(config, "npc", DEFAULTS.npc), provider,
                provider == Providers.CUSTOM ? text(config, "url", "") : provider.endpoint,
                text(config, "model", ""), text(config, "personality", ""),
                tokens instanceof Number n ? n.intValue() : DEFAULTS.tokensPerDay);
        } catch (NoSuchFileException e) {
            return DEFAULTS;
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(PersonalSettings.class)
                .warn("[autisnautics_npc] {} could not be read; using defaults", file.getFileName());
            return DEFAULTS;
        }
    }

    public void save(Path file) throws IOException {
        Config config = Config.inMemory();
        config.set("npc", npc);
        config.set("provider", provider.name());
        config.set("url", url);
        config.set("model", model);
        config.set("personality", personality);
        config.set("tokensPerDay", tokensPerDay);
        Files.writeString(file, "# Personal (F8) NPC provider settings, written by the game. API keys are never saved.\n"
            + new TomlWriter().writeToString(config));
    }

    private static String text(Config config, String key, String fallback) {
        Object value = config.get(key);
        return value instanceof String s ? s : fallback;
    }
}
