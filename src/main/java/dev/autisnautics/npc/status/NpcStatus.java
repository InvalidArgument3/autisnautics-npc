package dev.autisnautics.npc.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure-Java status model and change-deduplicating tracker for NPC floating nametag indicators.
 * Never mutates a bot's GameProfile name, display name, or tab-list entry.
 */
public final class NpcStatus {
    public static final int MAX_LABEL_LENGTH = 24;

    private NpcStatus() {
    }

    public enum Mode {
        NONE("", 0x00000000),
        THINKING("Thinking...", 0xD0CCCCCC),
        SKILL("Skill", 0xFF7FD1FF),
        GATHER("Gather", 0xFF9DE090),
        CRAFT("Craft", 0xFFFFD180),
        NAV("Nav", 0xFF90CAF9),
        COMBAT("Combat", 0xFFFF8A80),
        DIVE("Dive", 0xFF4DD0E1),
        REFERRING("Referring", 0xFFCE93D8);

        private final String label;
        private final int color;

        Mode(String label, int color) {
            this.label = label;
            this.color = color;
        }

        public String label() {
            return label;
        }

        public int color() {
            return color;
        }

        public static Mode byOrdinal(int ordinal) {
            Mode[] values = values();
            return ordinal >= 0 && ordinal < values.length ? values[ordinal] : NONE;
        }
    }

    public record Entry(int entityId, Mode mode, boolean thinking, String label) {
        public Entry {
            mode = mode == null ? Mode.NONE : mode;
            label = sanitizeLabel(label);
        }

        public boolean isActive() {
            return thinking || mode != Mode.NONE;
        }

        public String displayText() {
            if (thinking) return Mode.THINKING.label();
            if (!label.isEmpty()) return label;
            return mode.label();
        }
    }

    /**
     * Strips control chars/newlines, collapses whitespace, and caps length to {@link #MAX_LABEL_LENGTH}.
     */
    public static String sanitizeLabel(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), MAX_LABEL_LENGTH));
        boolean lastSpace = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c <= 0x1F || c == 0x7F) {
                if (!lastSpace && sb.length() < MAX_LABEL_LENGTH) {
                    sb.append(' ');
                    lastSpace = true;
                }
                continue;
            }
            if (Character.isWhitespace(c)) {
                if (!lastSpace && sb.length() < MAX_LABEL_LENGTH) {
                    sb.append(' ');
                    lastSpace = true;
                }
                continue;
            }
            if (sb.length() >= MAX_LABEL_LENGTH) break;
            sb.append(c);
            lastSpace = false;
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') end--;
        return sb.substring(0, end);
    }

    /**
     * Thread-safe, change-only status tracker keyed by bot UUID.
     * Tracks previous non-thinking state so {@link #endThinking(UUID)} reliably restores it.
     */
    public static final class Tracker {
        private final Map<UUID, Entry> current = new HashMap<>();
        private final Map<UUID, Entry> previous = new HashMap<>();

        /**
         * Updates a bot's status. Returns the new entry only if it changed from the last recorded state.
         */
        public synchronized Optional<Entry> set(UUID botId, int entityId, Mode mode, boolean thinking, String label) {
            Objects.requireNonNull(botId, "botId");
            Entry next = new Entry(entityId, mode, thinking, label);
            Entry prev = current.get(botId);
            if (next.equals(prev)) {
                return Optional.empty();
            }
            if (!thinking) {
                if (next.isActive()) {
                    previous.put(botId, next);
                } else {
                    previous.remove(botId);
                }
            }
            if (next.isActive()) {
                current.put(botId, next);
            } else {
                current.remove(botId);
            }
            return Optional.of(next);
        }

        /**
         * Marks a bot as thinking while preserving its previous non-thinking state.
         * Returns the new entry only if it changed.
         */
        public synchronized Optional<Entry> beginThinking(UUID botId, int entityId) {
            Objects.requireNonNull(botId, "botId");
            Entry prev = current.get(botId);
            if (prev != null && !prev.thinking()) {
                previous.put(botId, prev);
            }
            Mode baseMode = prev != null && !prev.thinking() ? prev.mode() : Mode.THINKING;
            String baseLabel = prev != null && !prev.thinking() ? prev.label() : "";
            Entry next = new Entry(entityId, baseMode, true, baseLabel);
            if (next.equals(prev)) {
                return Optional.empty();
            }
            current.put(botId, next);
            return Optional.of(next);
        }

        /**
         * Clears the thinking flag and restores the previous non-thinking state (or NONE).
         * Returns the restored entry only if state actually changed.
         */
        public synchronized Optional<Entry> endThinking(UUID botId) {
            Objects.requireNonNull(botId, "botId");
            Entry prev = current.get(botId);
            if (prev == null || !prev.thinking()) {
                return Optional.empty();
            }
            Entry restored = previous.remove(botId);
            if (restored == null || !restored.isActive()) {
                current.remove(botId);
                return Optional.of(new Entry(prev.entityId(), Mode.NONE, false, ""));
            }
            Entry next = new Entry(prev.entityId(), restored.mode(), false, restored.label());
            current.put(botId, next);
            return Optional.of(next);
        }

        public synchronized Entry get(UUID botId) {
            return current.get(botId);
        }

        public synchronized void remove(UUID botId) {
            current.remove(botId);
            previous.remove(botId);
        }

        public synchronized void clear() {
            current.clear();
            previous.clear();
        }

        public synchronized List<Entry> snapshot() {
            return new ArrayList<>(current.values());
        }
    }
}
