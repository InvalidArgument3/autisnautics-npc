package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class PersonalSettingsTest {
    @TempDir Path dir;

    @Test
    void settingsSurviveARestartAndHoldNoKey() throws Exception {
        var file = dir.resolve(PersonalSettings.FILE);
        assertEquals(PersonalSettings.DEFAULTS, PersonalSettings.load(file));
        var saved = new PersonalSettings("jane", Providers.CUSTOM, "https://example.test/v1/chat/completions",
            "qwen", "Says \"ahoy\" \\ waves", 1234);
        saved.save(file);
        assertEquals(saved, PersonalSettings.load(file));
        assertFalse(Files.readString(file).toLowerCase().contains("key ="));
        var models = new PersonalSettings("jane", Providers.CUSTOM, "https://api.nano-gpt.com/api/v1/models",
            "qwen", "Says \"ahoy\" \\ waves", 1234);
        models.save(file);
        assertEquals(models, PersonalSettings.load(file));
    }

    @Test
    void aNamedProviderKeepsItsOwnEndpointAndABrokenFileIsIgnored() throws Exception {
        var file = dir.resolve(PersonalSettings.FILE);
        Files.writeString(file, "provider = \"mistral\"\nurl = \"https://elsewhere.test/v1/chat/completions\"\n");
        assertEquals(Providers.MISTRAL.endpoint, PersonalSettings.load(file).url());
        Files.writeString(file, "provider = [");
        assertEquals(PersonalSettings.DEFAULTS, PersonalSettings.load(file));
    }
}
