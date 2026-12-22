package dev.autisnautics.npc.command;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The patterns suggested for "gather wildcard". Plain Java, so it can be unit tested. */
final class PatternSuggestions {
    private PatternSuggestions() {}

    /**
     * Common families, ore tags, and "namespace:*" for each namespace with no more blocks than a pattern may name.
     * Takes one namespace per block and counts them in one pass.
     */
    static List<String> of(Stream<String> blockNamespaces, int limit) {
        var patterns = new ArrayList<>(List.of("*_log", "*_ore", "*_wool", "#c:ores/*", "#minecraft:*_ores"));
        blockNamespaces.collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
            .forEach((namespace, count) -> { if (count <= limit) patterns.add(namespace + ":*"); });
        return List.copyOf(patterns);
    }
}
