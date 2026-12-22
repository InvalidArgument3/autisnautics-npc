package dev.autisnautics.npc.command;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PatternSuggestionsTest {
    @Test
    void offersEachNamespaceThatAPatternCanName() {
        var offered = PatternSuggestions.of(Stream.concat(
            Collections.nCopies(4, "minecraft").stream(), Collections.nCopies(5, "huge").stream()), 4);

        assertTrue(offered.contains("minecraft:*"), offered.toString());
        assertTrue(offered.contains("*_log"), offered.toString());
        assertFalse(offered.contains("huge:*"), offered.toString());
    }
}
