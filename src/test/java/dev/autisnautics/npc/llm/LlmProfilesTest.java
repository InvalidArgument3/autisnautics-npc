package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LlmProfilesTest {
    @Test
    void parsesLegacySingleProfileFile() throws Exception {
        String toml = """
            enabled = true
            url = "https://nano-gpt.com/api/v1/chat/completions"
            model = "deepseek-r1"
            routineModel = "deepseek-chat"
            maxTokensPerDay = 100000
            maxRequestsPerMinute = 30
            perPlayerPerMinute = 6
            """;
        var s = LlmSettings.parse(toml);
        assertTrue(s.enabled());
        assertEquals("default", s.activeProfile());
        assertEquals(List.of("default"), s.profileNames());
        assertEquals("deepseek-r1", s.effectiveProfile(null).model());
        assertEquals("deepseek-r1", s.effectiveProfile("unknown").model());
    }

    @Test
    void parsesMultipleProfilesAndResolvesOverrides() throws Exception {
        String toml = """
            enabled = true
            url = "https://api.openai.com/v1/chat/completions"
            model = "gpt-4o-mini"
            maxTokensPerDay = 50000
            maxRequestsPerMinute = 20
            perPlayerPerMinute = 4
            activeProfile = "nanogpt"

            [profiles.nanogpt]
            url = "https://nano-gpt.com/api/v1/chat/completions"
            model = "deepseek-r1"
            routineModel = "deepseek-chat"
            maxTokensPerDay = 80000

            [profiles.local]
            url = "http://127.0.0.1:11434/v1/chat/completions"
            model = "qwen2.5:14b"
            """;
        var s = LlmSettings.parse(toml);
        assertEquals("nanogpt", s.activeProfile());
        assertEquals(List.of("default", "nanogpt", "local"), s.profileNames());
        assertEquals("deepseek-r1", s.effectiveProfile(null).model());
        assertEquals("qwen2.5:14b", s.effectiveProfile("local").model());
        assertEquals("gpt-4o-mini", s.effectiveProfile("default").model());

        // Inherited limits vs overridden limits
        var nano = s.profile("nanogpt");
        assertNotNull(nano);
        assertEquals(80000, nano.effectiveMaxTokens(s));
        assertEquals(20, nano.effectiveMaxRequests(s));
        var local = s.profile("local");
        assertNotNull(local);
        assertEquals(50000, local.effectiveMaxTokens(s));

        // Round-trip through toToml()
        var reparsed = LlmSettings.parse(s.toToml());
        assertEquals("nanogpt", reparsed.activeProfile());
        assertEquals(s.profileNames(), reparsed.profileNames());
    }

    @Test
    void rejectsUnknownActiveProfileAndBadProfileName() {
        String badActive = """
            enabled = false
            activeProfile = "missing"
            """;
        assertThrows(LlmSettings.Invalid.class, () -> LlmSettings.parse(badActive));

        String badName = """
            enabled = false
            [profiles."bad name"]
            url = "https://example.test/v1/chat/completions"
            model = "m"
            """;
        assertThrows(LlmSettings.Invalid.class, () -> LlmSettings.parse(badName));
        assertThrows(LlmSettings.Invalid.class, () -> LlmSettings.DEFAULTS.withActiveProfile("nope"));
    }
}
