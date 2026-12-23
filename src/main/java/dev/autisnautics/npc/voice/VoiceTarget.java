package dev.autisnautics.npc.voice;

import dev.autisnautics.npc.llm.Address;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure transcript cleanup and NPC target matching for spoken commands. */
final class VoiceTarget {
    static final int MAX_TEXT_LENGTH = 300;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern BRACKETED = Pattern.compile("^[\\[(][^\\])]+[\\])]$");
    private static final Pattern GREETING = Pattern.compile(
        "^(?:(?:hey|hi|ok|okay|yo|excuse me)[,!.\\s]+)+", Pattern.CASE_INSENSITIVE);
    private static final Pattern PUNCT_ONLY = Pattern.compile("^[\\p{Punct}\\s]+$");

    record Named(String name, String message) {}

    record ListenerCandidate(UUID id, String dimension, double distanceSqr, boolean connected, boolean playing) {}

    /** Select up to {@code availableSlots} connected, non-playing listeners in the bot's dimension within {@code radius}. */
    static Set<UUID> selectListeners(List<ListenerCandidate> candidates, String botDimension,
                                     double radius, int availableSlots) {
        if (botDimension == null || radius <= 0 || availableSlots <= 0 || candidates.isEmpty()) {
            return Set.of();
        }
        double radiusSqr = radius * radius;
        Set<UUID> selected = new LinkedHashSet<>();
        for (ListenerCandidate c : candidates) {
            if (selected.size() >= availableSlots) break;
            if (!c.connected() || c.playing()) continue;
            if (!botDimension.equals(c.dimension())) continue;
            if (c.distanceSqr() > radiusSqr) continue;
            selected.add(c.id());
        }
        return selected.isEmpty() ? Set.of() : Collections.unmodifiableSet(selected);
    }

    /** Clean raw STT output and drop blanks or common non-speech artifacts. */
    static String clean(String raw) {
        if (raw == null) return null;
        String text = WHITESPACE.matcher(raw.strip()).replaceAll(" ");
        if (text.isEmpty() || text.length() > MAX_TEXT_LENGTH) return null;
        if (PUNCT_ONLY.matcher(text).matches()) return null;
        if (BRACKETED.matcher(text).matches()) return null;
        return text;
    }

    /**
     * Match an owned bot named in the sentence. Returns:
     * - {@code Named(botName, command)} when a bot is named (message may be empty if only the name was spoken),
     * - {@code null} when no owned bot name appears in the sentence.
     */
    static Named matchNamed(String cleanText, List<String> ownedNames) {
        if (cleanText == null || cleanText.isEmpty() || ownedNames.isEmpty()) return null;

        // 1. Reuse existing explicit relay / @mention parser ("tell Ada to mine iron").
        Address relay = Address.parse(cleanText, true);
        if (relay != null) {
            for (String name : ownedNames) {
                if (name.equalsIgnoreCase(relay.name())) {
                    return new Named(name, relay.message());
                }
            }
        }

        // 2. Leading vocative after optional greeting ("Hey Ada, come here").
        String withoutGreeting = GREETING.matcher(cleanText).replaceFirst("");
        Named bestVocative = null;
        for (String name : ownedNames) {
            Pattern p = Pattern.compile("^" + Pattern.quote(name) + "(?:[,:;!.]+\\s*|\\s+|$)(.*)$",
                Pattern.CASE_INSENSITIVE);
            Matcher m = p.matcher(withoutGreeting);
            if (m.matches()) {
                if (bestVocative == null || name.length() > bestVocative.name().length()) {
                    bestVocative = new Named(name, m.group(1).strip());
                }
            }
        }
        if (bestVocative != null) return bestVocative;

        // 3. Whole-word mention anywhere in the sentence (earliest position, then longest name).
        String lower = cleanText.toLowerCase(Locale.ROOT);
        String bestName = null;
        int bestPos = Integer.MAX_VALUE;
        for (String name : ownedNames) {
            int pos = findWholeWord(lower, name.toLowerCase(Locale.ROOT));
            if (pos >= 0 && (pos < bestPos || (pos == bestPos && name.length() > bestName.length()))) {
                bestPos = pos;
                bestName = name;
            }
        }
        return bestName == null ? null : new Named(bestName, cleanText);
    }

    private static int findWholeWord(String haystack, String needle) {
        int from = 0;
        while (true) {
            int idx = haystack.indexOf(needle, from);
            if (idx < 0) return -1;
            int end = idx + needle.length();
            boolean startOk = idx == 0 || !Character.isLetterOrDigit(haystack.charAt(idx - 1)) && haystack.charAt(idx - 1) != '_';
            boolean endOk = end == haystack.length() || !Character.isLetterOrDigit(haystack.charAt(end)) && haystack.charAt(end) != '_';
            if (startOk && endOk) return idx;
            from = idx + 1;
        }
    }
}
