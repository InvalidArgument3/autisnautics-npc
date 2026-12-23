package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PersonalProfilesTest {
    @TempDir Path dir;

    @Test
    void migratesLegacySingleProfileSettings() throws Exception {
        var file = dir.resolve(PersonalSettings.FILE);
        var legacy = new PersonalSettings("hollis", Providers.OPENROUTER, Providers.OPENROUTER.endpoint,
            "deepseek/deepseek-r1", "Careful miner", 25000);
        legacy.save(file);

        var loaded = PersonalProfiles.load(file);
        assertEquals(1, loaded.profiles().size());
        assertEquals("default", loaded.active());
        var p = loaded.selected();
        assertEquals("hollis", p.npc());
        assertEquals(Providers.OPENROUTER, p.provider());
        assertEquals("deepseek/deepseek-r1", p.model());
        assertEquals("Careful miner", p.personality());
        assertEquals(25000, p.tokensPerDay());
    }

    @Test
    void supportsMultipleProfilesCrudWithoutKeysInToml() throws Exception {
        var file = dir.resolve(PersonalSettings.FILE);
        var p1 = new PersonalProfiles.Profile("nanogpt", "*", Providers.CUSTOM,
            "https://nano-gpt.com/api/v1/chat/completions", "deepseek-r1", "Think carefully", 40000);
        var p2 = new PersonalProfiles.Profile("openrouter", "hollis", Providers.OPENROUTER,
            Providers.OPENROUTER.endpoint, "anthropic/claude-3.5-sonnet", "Fast builder", 60000);
        var store = new PersonalProfiles("nanogpt", List.of(p1, p2));
        store.save(file);

        String toml = Files.readString(file).toLowerCase();
        assertFalse(toml.contains("sk-"));
        assertFalse(toml.contains("apikey"));
        assertFalse(toml.contains("key ="));

        var reloaded = PersonalProfiles.load(file);
        assertEquals("nanogpt", reloaded.active());
        assertEquals(2, reloaded.profiles().size());
        assertEquals("hollis", reloaded.find("openrouter").orElseThrow().npc());

        // Duplicate, rename, delete
        var duped = reloaded.duplicate("nanogpt", "nanogpt-copy");
        assertEquals(3, duped.profiles().size());
        var renamed = duped.rename("nanogpt-copy", "backup");
        assertTrue(renamed.find("backup").isPresent());
        assertTrue(renamed.find("nanogpt-copy").isEmpty());
        var deleted = renamed.delete("backup");
        assertEquals(2, deleted.profiles().size());
    }

    @Test
    void keyStoreEncryptsAtRestAndRoundTrips() throws Exception {
        String secret = "sk-test-super-secret-12345";
        PersonalKeyStore.put(dir, "nanogpt", secret);
        assertEquals(secret, PersonalKeyStore.get(dir, "nanogpt"));

        String rawSecrets = Files.readString(dir.resolve(PersonalKeyStore.SECRETS_FILE));
        assertFalse(rawSecrets.contains(secret), "secrets file must not contain plaintext key");
        assertTrue(Files.exists(dir.resolve(PersonalKeyStore.KEY_FILE)));

        PersonalKeyStore.copy(dir, "nanogpt", "backup");
        assertEquals(secret, PersonalKeyStore.get(dir, "backup"));
        PersonalKeyStore.rename(dir, "backup", "moved");
        assertEquals("", PersonalKeyStore.get(dir, "backup"));
        assertEquals(secret, PersonalKeyStore.get(dir, "moved"));
        PersonalKeyStore.remove(dir, "moved");
        assertEquals("", PersonalKeyStore.get(dir, "moved"));
    }
}
