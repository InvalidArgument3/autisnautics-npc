package dev.autisnautics.npc.sort;

import java.util.*;
import java.util.function.Predicate;

/**
 * Pure Java filter DSL and priority destination selector for Copper-Golem-style NPC sorting.
 * Kept free of Minecraft runtime classes so JUnit tests run cleanly offline.
 */
public final class SortFilter {
    public static final int MAX_RULES_PER_CONTAINER = 32;
    public static final int MAX_RULE_LENGTH = 128;

    private SortFilter() {}

    public enum Role {
        NONE("None"),
        INBOX("Inbox"),
        FILTERED("Filtered"),
        OVERFLOW("Overflow");

        public final String label;

        Role(String label) {
            this.label = label;
        }

        public static Role byName(String name) {
            if (name == null) return NONE;
            for (Role r : values()) {
                if (r.name().equalsIgnoreCase(name.trim())) return r;
            }
            return NONE;
        }

        public Role next() {
            Role[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public enum MatchKind {
        NONE,
        EXACT,
        TAG,
        WILDCARD,
        SMART,
        OVERFLOW
    }

    public record Rule(
        String raw,
        boolean negated,
        boolean explicitTag,
        boolean wildcard,
        String pattern
    ) {
        public boolean matchesExact(String itemId) {
            if (explicitTag || wildcard || itemId == null) return false;
            return pattern.equals(itemId.toLowerCase(Locale.ROOT));
        }

        public boolean matchesTag(Collection<String> itemTags) {
            if (wildcard || itemTags == null || itemTags.isEmpty()) return false;
            for (String tag : itemTags) {
                if (tag != null && pattern.equals(normalizeTag(tag))) return true;
            }
            return false;
        }

        public boolean matchesWildcard(String itemId, Collection<String> itemTags) {
            if (!wildcard) return false;
            if (explicitTag) {
                if (itemTags == null) return false;
                for (String tag : itemTags) {
                    if (tag != null && globMatches(pattern, normalizeTag(tag))) return true;
                }
                return false;
            }
            if (itemId != null && globMatches(pattern, itemId.toLowerCase(Locale.ROOT))) {
                return true;
            }
            if (itemTags != null) {
                for (String tag : itemTags) {
                    if (tag != null && globMatches(pattern, normalizeTag(tag))) return true;
                }
            }
            return false;
        }

        public boolean matchesAny(String itemId, Collection<String> itemTags) {
            return matchesExact(itemId) || matchesTag(itemTags) || matchesWildcard(itemId, itemTags);
        }
    }

    public record ContainerEntry(
        String dimension,
        long posLong,
        UUID owner,
        Role role,
        List<Rule> rules,
        boolean smartMatch
    ) {
        public boolean isExcluded(String itemId, Collection<String> itemTags) {
            for (Rule r : rules) {
                if (r.negated() && r.matchesAny(itemId, itemTags)) {
                    return true;
                }
            }
            return false;
        }

        public boolean matchesExact(String itemId, Collection<String> itemTags) {
            if (isExcluded(itemId, itemTags)) return false;
            for (Rule r : rules) {
                if (!r.negated() && r.matchesExact(itemId)) return true;
            }
            return false;
        }

        public boolean matchesTagOrWildcard(String itemId, Collection<String> itemTags) {
            if (isExcluded(itemId, itemTags)) return false;
            for (Rule r : rules) {
                if (r.negated()) continue;
                if (r.matchesTag(itemTags) || r.matchesWildcard(itemId, itemTags)) return true;
            }
            return false;
        }
    }

    public record Destination(long posLong, MatchKind kind) {}

    /** Returns null if valid, or a short user-facing error message if invalid. */
    public static String validate(String raw) {
        if (raw == null) return "Rule cannot be empty";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "Rule cannot be empty";
        if (trimmed.length() > MAX_RULE_LENGTH) return "Rule too long (max " + MAX_RULE_LENGTH + ")";

        String body = trimmed;
        if (body.startsWith("!")) {
            body = body.substring(1).trim();
            if (body.isEmpty()) return "Missing pattern after '!'";
            if (body.startsWith("!")) return "Multiple '!' not allowed";
        }
        if (body.startsWith("#")) {
            body = body.substring(1).trim();
            if (body.isEmpty()) return "Missing tag after '#'";
            if (body.startsWith("#")) return "Multiple '#' not allowed";
        }

        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '_' || c == '.' || c == ':' || c == '/' || c == '*' || c == '-';
            if (!ok) {
                return "Invalid character: '" + c + "'";
            }
        }
        return null;
    }

    /** Parse a single rule expression, returning null if malformed. */
    public static Rule parseRule(String raw) {
        if (validate(raw) != null) return null;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        boolean negated = false;
        if (s.startsWith("!")) {
            negated = true;
            s = s.substring(1).trim();
        }
        boolean explicitTag = false;
        if (s.startsWith("#")) {
            explicitTag = true;
            s = s.substring(1).trim();
        }
        boolean wildcard = s.indexOf('*') >= 0;
        return new Rule(raw.trim(), negated, explicitTag, wildcard, s);
    }

    /** Validate, parse, and cap a list of rule strings. Malformed entries are dropped. */
    public static List<Rule> sanitizeRules(Collection<String> rawRules) {
        if (rawRules == null || rawRules.isEmpty()) return List.of();
        List<Rule> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : rawRules) {
            if (out.size() >= MAX_RULES_PER_CONTAINER) break;
            Rule parsed = parseRule(raw);
            if (parsed == null) continue;
            String key = (parsed.negated() ? "!" : "") + (parsed.explicitTag() ? "#" : "") + parsed.pattern();
            if (seen.add(key)) {
                out.add(parsed);
            }
        }
        return List.copyOf(out);
    }

    /**
     * Select the best destination in strict priority order:
     * 1. Explicit exact item match
     * 2. Explicit tag / wildcard match (respecting '!' exclusions)
     * 3. Smart match (permitted container that already holds the item type)
     * 4. Designated Overflow / Misc container
     */
    public static Destination selectDestination(
        String itemId,
        Collection<String> itemTags,
        List<ContainerEntry> candidates,
        Predicate<Long> permitted,
        Predicate<Long> hasItem
    ) {
        if (itemId == null || itemId.isEmpty() || candidates == null || candidates.isEmpty()) {
            return null;
        }
        String normId = itemId.toLowerCase(Locale.ROOT);
        Collection<String> tags = itemTags == null ? List.of() : itemTags;

        // 1. Exact item destination
        for (ContainerEntry c : candidates) {
            if (c.role() != Role.FILTERED || !permitted.test(c.posLong())) continue;
            if (c.matchesExact(normId, tags)) {
                return new Destination(c.posLong(), MatchKind.EXACT);
            }
        }

        // 2. Tag / wildcard destination (respecting '!' exclusions)
        for (ContainerEntry c : candidates) {
            if (c.role() != Role.FILTERED || !permitted.test(c.posLong())) continue;
            if (c.matchesTagOrWildcard(normId, tags)) {
                return new Destination(c.posLong(), MatchKind.TAG);
            }
        }

        // 3. Smart match: existing permitted container already holding this item type
        for (ContainerEntry c : candidates) {
            if ((c.role() != Role.FILTERED && c.role() != Role.NONE) || !c.smartMatch()) continue;
            if (!permitted.test(c.posLong())) continue;
            if (c.isExcluded(normId, tags)) continue;
            if (hasItem.test(c.posLong())) {
                return new Destination(c.posLong(), MatchKind.SMART);
            }
        }

        // 4. Designated Overflow container
        for (ContainerEntry c : candidates) {
            if (c.role() != Role.OVERFLOW || !permitted.test(c.posLong())) continue;
            if (!c.isExcluded(normId, tags)) {
                return new Destination(c.posLong(), MatchKind.OVERFLOW);
            }
        }

        return null;
    }

    /** Glob matching supporting '*' (zero or more of any character). */
    public static boolean globMatches(String pattern, String value) {
        if (pattern == null || value == null) return false;
        int p = 0, v = 0, starIdx = -1, matchIdx = 0;
        while (v < value.length()) {
            if (p < pattern.length() && pattern.charAt(p) == value.charAt(v)) {
                p++;
                v++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                starIdx = p++;
                matchIdx = v;
            } else if (starIdx != -1) {
                p = starIdx + 1;
                v = ++matchIdx;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') {
            p++;
        }
        return p == pattern.length();
    }

    private static String normalizeTag(String tag) {
        String s = tag.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("#") ? s.substring(1) : s;
    }

    /** Pure transfer abstraction for simulate-before-extract + insert-remainder handling. */
    public interface TransferEndpoint {
        int extract(int amount, boolean simulate);
        int insert(int amount, boolean simulate);
    }

    /**
     * Move up to {@code maxAmount} items from {@code source} to {@code dest}.
     * Simulates both sides first, then extracts, inserts, and returns any remainder
     * to {@code source} so zero items are lost or duplicated.
     *
     * @return actual number of items moved to {@code dest}
     */
    public static int safeTransfer(TransferEndpoint source, TransferEndpoint dest, int maxAmount) {
        if (maxAmount <= 0) return 0;
        int canExtract = source.extract(maxAmount, true);
        if (canExtract <= 0) return 0;
        int canInsert = dest.insert(canExtract, true);
        if (canInsert <= 0) return 0;
        int extracted = source.extract(canInsert, false);
        if (extracted <= 0) return 0;
        int inserted = dest.insert(extracted, false);
        int remainder = extracted - inserted;
        if (remainder > 0) {
            source.insert(remainder, false);
        }
        return inserted;
    }
}
