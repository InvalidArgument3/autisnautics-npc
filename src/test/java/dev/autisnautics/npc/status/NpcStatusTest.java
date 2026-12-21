package dev.autisnautics.npc.status;

import dev.autisnautics.npc.skill.LifeTrace;
import dev.autisnautics.npc.skill.SkillRegistry;
import dev.autisnautics.npc.skill.Tier2Router;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NpcStatusTest {

    @Test
    void sanitizeLabelTrimsStripsControlsAndTruncates() {
        assertEquals("", NpcStatus.sanitizeLabel(null));
        assertEquals("", NpcStatus.sanitizeLabel(""));
        assertEquals("", NpcStatus.sanitizeLabel("   \t\r\n  "));
        assertEquals("Mine iron", NpcStatus.sanitizeLabel("  Mine\n\tiron\u0007  "));
        String longLabel = "abcdefghijklmnopqrstuvwxyz0123456789";
        String sanitized = NpcStatus.sanitizeLabel(longLabel);
        assertEquals(NpcStatus.MAX_LABEL_LENGTH, sanitized.length());
        assertEquals("abcdefghijklmnopqrstuvwx", sanitized);
    }

    @Test
    void modeByOrdinalHandlesOutOfRange() {
        assertEquals(NpcStatus.Mode.NONE, NpcStatus.Mode.byOrdinal(-1));
        assertEquals(NpcStatus.Mode.NONE, NpcStatus.Mode.byOrdinal(999));
        assertEquals(NpcStatus.Mode.THINKING, NpcStatus.Mode.byOrdinal(NpcStatus.Mode.THINKING.ordinal()));
        assertEquals(NpcStatus.Mode.DIVE, NpcStatus.Mode.byOrdinal(NpcStatus.Mode.DIVE.ordinal()));
    }

    @Test
    void trackerDeduplicatesUnchangedStates() {
        NpcStatus.Tracker tracker = new NpcStatus.Tracker();
        UUID bot = UUID.randomUUID();

        Optional<NpcStatus.Entry> first = tracker.set(bot, 42, NpcStatus.Mode.GATHER, false, "oak");
        assertTrue(first.isPresent());
        assertEquals("oak", first.get().displayText());

        Optional<NpcStatus.Entry> duplicate = tracker.set(bot, 42, NpcStatus.Mode.GATHER, false, "  oak\n");
        assertTrue(duplicate.isEmpty(), "identical sanitized state must not emit");

        Optional<NpcStatus.Entry> changed = tracker.set(bot, 42, NpcStatus.Mode.CRAFT, false, "");
        assertTrue(changed.isPresent());
        assertEquals("Craft", changed.get().displayText());

        Optional<NpcStatus.Entry> cleared = tracker.set(bot, 42, NpcStatus.Mode.NONE, false, "");
        assertTrue(cleared.isPresent());
        assertFalse(cleared.get().isActive());
        assertNull(tracker.get(bot));
    }

    @Test
    void thinkingRestoresPreviousModeOrNone() {
        NpcStatus.Tracker tracker = new NpcStatus.Tracker();
        UUID bot = UUID.randomUUID();

        // From NONE -> THINKING -> NONE
        assertTrue(tracker.beginThinking(bot, 7).isPresent());
        assertTrue(tracker.get(bot).thinking());
        assertEquals("Thinking...", tracker.get(bot).displayText());
        assertTrue(tracker.beginThinking(bot, 7).isEmpty(), "repeated beginThinking must dedupe");

        Optional<NpcStatus.Entry> backToNone = tracker.endThinking(bot);
        assertTrue(backToNone.isPresent());
        assertFalse(backToNone.get().isActive());
        assertNull(tracker.get(bot));
        assertTrue(tracker.endThinking(bot).isEmpty(), "repeated endThinking must be no-op");

        // From DIVE("kelp") -> THINKING -> DIVE("kelp")
        tracker.set(bot, 7, NpcStatus.Mode.DIVE, false, "kelp");
        assertTrue(tracker.beginThinking(bot, 7).isPresent());
        assertTrue(tracker.get(bot).thinking());
        assertEquals("Thinking...", tracker.get(bot).displayText());

        Optional<NpcStatus.Entry> restored = tracker.endThinking(bot);
        assertTrue(restored.isPresent());
        assertFalse(restored.get().thinking());
        assertEquals(NpcStatus.Mode.DIVE, restored.get().mode());
        assertEquals("kelp", restored.get().label());
    }

    @Test
    void trackerSnapshotAndRemove() {
        NpcStatus.Tracker tracker = new NpcStatus.Tracker();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        tracker.set(a, 1, NpcStatus.Mode.NAV, false, "");
        tracker.set(b, 2, NpcStatus.Mode.COMBAT, false, "");
        assertEquals(2, tracker.snapshot().size());

        tracker.remove(a);
        assertEquals(1, tracker.snapshot().size());
        assertNull(tracker.get(a));

        tracker.clear();
        assertTrue(tracker.snapshot().isEmpty());
    }

    @Test
    void tier2RouterInvokesThinkingCallbacksOnSuccessAndFailure(@TempDir Path tempDir) {
        SkillRegistry registry = new SkillRegistry(tempDir.resolve("verified.jsonl").toString());
        LifeTrace trace = new LifeTrace("navigate", List.of(), "none", 20, "",
            List.of("blocked"), Map.of(), false);
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger ends = new AtomicInteger();

        Tier2Router.Outcome ok = Tier2Router.handle(
            trace, Map.of(), registry, s -> true,
            t -> "{\"kind\":\"primitive_gap\",\"primitive\":\"swim\",\"reason\":\"missing\"}",
            Tier2Router.DEFAULT_THRESHOLD,
            starts::incrementAndGet, ends::incrementAndGet
        );
        assertEquals(Tier2Router.Status.PRIMITIVE_GAP, ok.status());
        assertEquals(1, starts.get());
        assertEquals(1, ends.get());

        Tier2Router.Outcome fail = Tier2Router.handle(
            trace, Map.of(), registry, s -> true,
            t -> { throw new RuntimeException("timeout"); },
            Tier2Router.DEFAULT_THRESHOLD,
            starts::incrementAndGet, ends::incrementAndGet
        );
        assertEquals(Tier2Router.Status.REJECTED, fail.status());
        assertEquals(2, starts.get());
        assertEquals(2, ends.get());
    }
}
