package dev.autisnautics.npc.bot;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Per-bot owner-editable TODO checklist. Stored on {@link BotRecord} and persisted via NBT.
 * Deterministic execution runs in {@link TodoRunner} without requiring an LLM.
 */
public final class TodoList {
    public static final int MAX_STEPS = 32;
    public static final int MAX_TARGET_LENGTH = 96;
    public static final int MAX_NOTE_LENGTH = 80;
    public static final int MAX_STATUS_NOTE_LENGTH = 96;
    public static final int MIN_COUNT = 1;
    public static final int MAX_COUNT = 2304;
    public static final int DEFAULT_RADIUS = 32;
    public static final int MIN_RADIUS = 4;
    public static final int MAX_RADIUS = 128;
    public static final int MAX_COORD = 30_000_000;

    public enum Action {
        GATHER("gather"),
        CRAFT("craft"),
        WITHDRAW("withdraw"),
        GOTO("goto"),
        DEPOSIT("deposit");

        public final String key;

        Action(String key) {
            this.key = key;
        }

        public Action next() {
            Action[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }

        @Nullable
        public static Action parse(String raw) {
            if (raw == null) return null;
            String s = raw.strip().toLowerCase(Locale.ROOT);
            for (Action a : values()) {
                if (a.key.equals(s) || a.name().equalsIgnoreCase(s)) return a;
            }
            return null;
        }
    }

    public enum Status {
        PENDING("[ ]"),
        ACTIVE("[>]"),
        DONE("[x]"),
        BLOCKED("[!]"),
        SKIPPED("[-]");

        public final String mark;

        Status(String mark) {
            this.mark = mark;
        }

        public static Status byName(String name) {
            if (name == null) return PENDING;
            for (Status s : values()) {
                if (s.name().equalsIgnoreCase(name)) return s;
            }
            return PENDING;
        }
    }

    public static final class Step {
        public final String id;
        public Action action;
        public String target;
        public int count;
        public int radius;
        public int x, y, z;
        public String note;
        public Status status;
        public String statusNote;

        public Step(String id, Action action, String target, int count, int radius,
                    int x, int y, int z, String note, Status status, String statusNote) {
            this.id = id;
            this.action = action;
            this.target = target == null ? "" : target;
            this.count = count;
            this.radius = radius;
            this.x = x;
            this.y = y;
            this.z = z;
            this.note = note == null ? "" : note;
            this.status = status == null ? Status.PENDING : status;
            this.statusNote = statusNote == null ? "" : statusNote;
        }

        public Step copy() {
            return new Step(id, action, target, count, radius, x, y, z, note, status, statusNote);
        }

        public String describe() {
            String base = switch (action) {
                case GATHER -> "gather " + target + " x" + count + (radius != DEFAULT_RADIUS ? " r" + radius : "");
                case CRAFT -> "craft " + target + " x" + count;
                case WITHDRAW -> "withdraw " + target + " x" + count + " @ " + x + "," + y + "," + z;
                case GOTO -> "goto " + x + "," + y + "," + z;
                case DEPOSIT -> "deposit " + (target.isEmpty() ? "all" : target)
                    + (count > 0 ? " x" + count : " all") + " @ " + x + "," + y + "," + z;
            };
            if (!note.isBlank()) base += " (" + note + ")";
            if (!statusNote.isBlank() && status == Status.BLOCKED) base += " [" + statusNote + "]";
            return base;
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private int nextId = 1;
    public boolean running;
    @Nullable public transient String dispatchedStepId;
    public transient int dispatchedOrderTicks;

    public List<Step> steps() {
        return Collections.unmodifiableList(steps);
    }

    public int size() {
        return steps.size();
    }

    public boolean isEmpty() {
        return steps.isEmpty();
    }

    @Nullable
    public Step get(int index) {
        if (index < 0 || index >= steps.size()) return null;
        return steps.get(index);
    }

    @Nullable
    public Step activeOrNext() {
        for (Step s : steps) {
            if (s.status == Status.ACTIVE) return s;
        }
        for (Step s : steps) {
            if (s.status == Status.PENDING) return s;
        }
        return null;
    }

    public int indexOfId(@Nullable String id) {
        if (id == null) return -1;
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    /** Returns null if valid, or a clear error message for the player. */
    @Nullable
    public static String validate(Action action, String rawTarget, int count, int radius, int x, int y, int z, String note) {
        if (action == null) return "Unknown step action. Use: gather, craft, withdraw, goto, deposit.";
        String target = rawTarget == null ? "" : rawTarget.strip();
        if (target.length() > MAX_TARGET_LENGTH) return "Target is too long (max " + MAX_TARGET_LENGTH + " chars).";
        if (note != null && note.length() > MAX_NOTE_LENGTH) return "Note is too long (max " + MAX_NOTE_LENGTH + " chars).";
        if (Math.abs((long) x) > MAX_COORD || Math.abs((long) y) > MAX_COORD || Math.abs((long) z) > MAX_COORD) {
            return "Coordinates out of bounds.";
        }
        return switch (action) {
            case GATHER -> {
                if (target.isEmpty()) yield "Gather needs a block id, #tag, or pattern.";
                if (!validPatternOrId(target)) yield "Invalid block id/tag/pattern: " + target;
                if (count < MIN_COUNT || count > MAX_COUNT) yield "Count must be " + MIN_COUNT + ".." + MAX_COUNT + ".";
                if (radius < MIN_RADIUS || radius > MAX_RADIUS) yield "Radius must be " + MIN_RADIUS + ".." + MAX_RADIUS + ".";
                yield null;
            }
            case CRAFT -> {
                if (target.isEmpty()) yield "Craft needs an item id (e.g. minecraft:charcoal_block).";
                if (!validId(target)) yield "Invalid item id: " + target;
                if (count < MIN_COUNT || count > MAX_COUNT) yield "Count must be " + MIN_COUNT + ".." + MAX_COUNT + ".";
                yield null;
            }
            case WITHDRAW -> {
                if (target.isEmpty()) yield "Withdraw needs an item id (e.g. minecraft:oak_log).";
                if (!validIdOrTag(target)) yield "Invalid item id/tag: " + target;
                if (count < MIN_COUNT || count > MAX_COUNT) yield "Count must be " + MIN_COUNT + ".." + MAX_COUNT + ".";
                yield null;
            }
            case GOTO -> null;
            case DEPOSIT -> {
                if (!target.isEmpty() && !validIdOrTag(target)) yield "Invalid item id/tag: " + target;
                if (count < 0 || count > MAX_COUNT) yield "Count must be 0.." + MAX_COUNT + " (0 = all).";
                yield null;
            }
        };
    }

    /** Adds a validated step. Returns null on success, or an error message. */
    @Nullable
    public String add(Action action, String rawTarget, int count, int radius, int x, int y, int z, String note) {
        if (steps.size() >= MAX_STEPS) return "Todo list is full (max " + MAX_STEPS + " steps).";
        int r = action == Action.GATHER ? (radius == 0 ? DEFAULT_RADIUS : radius) : DEFAULT_RADIUS;
        String target = rawTarget == null ? "" : rawTarget.strip().toLowerCase(Locale.ROOT);
        String cleanNote = note == null ? "" : note.strip();
        String err = validate(action, target, count, r, x, y, z, cleanNote);
        if (err != null) return err;
        String id = "t" + (nextId++);
        steps.add(new Step(id, action, action == Action.GOTO ? "" : target,
            action == Action.GOTO ? 0 : count, r, x, y, z, cleanNote, Status.PENDING, ""));
        return null;
    }

    /** Edits an existing step (0-based index). Returns null on success, or an error message. */
    @Nullable
    public String edit(int index, Action action, String rawTarget, int count, int radius, int x, int y, int z, String note) {
        Step s = get(index);
        if (s == null) return "Step #" + (index + 1) + " does not exist.";
        int r = action == Action.GATHER ? (radius == 0 ? DEFAULT_RADIUS : radius) : DEFAULT_RADIUS;
        String target = rawTarget == null ? "" : rawTarget.strip().toLowerCase(Locale.ROOT);
        String cleanNote = note == null ? "" : note.strip();
        String err = validate(action, target, count, r, x, y, z, cleanNote);
        if (err != null) return err;
        s.action = action;
        s.target = action == Action.GOTO ? "" : target;
        s.count = action == Action.GOTO ? 0 : count;
        s.radius = r;
        s.x = x;
        s.y = y;
        s.z = z;
        s.note = cleanNote;
        s.status = Status.PENDING;
        s.statusNote = "";
        if (s.id.equals(dispatchedStepId)) {
            dispatchedStepId = null;
        }
        return null;
    }

    public boolean remove(int index) {
        if (index < 0 || index >= steps.size()) return false;
        Step removed = steps.remove(index);
        if (removed.id.equals(dispatchedStepId)) {
            dispatchedStepId = null;
        }
        return true;
    }

    public boolean moveUp(int index) {
        if (index <= 0 || index >= steps.size()) return false;
        Collections.swap(steps, index, index - 1);
        return true;
    }

    public boolean moveDown(int index) {
        if (index < 0 || index >= steps.size() - 1) return false;
        Collections.swap(steps, index, index + 1);
        return true;
    }

    public boolean setStatus(int index, Status status, String statusNote) {
        Step s = get(index);
        if (s == null) return false;
        s.status = status;
        s.statusNote = statusNote == null ? "" : trim(statusNote, MAX_STATUS_NOTE_LENGTH);
        if (status != Status.ACTIVE && s.id.equals(dispatchedStepId)) {
            dispatchedStepId = null;
        }
        return true;
    }

    public void clear() {
        steps.clear();
        running = false;
        dispatchedStepId = null;
    }

    public void reset() {
        for (Step s : steps) {
            s.status = Status.PENDING;
            s.statusNote = "";
        }
        running = false;
        dispatchedStepId = null;
    }

    public void start() {
        for (Step s : steps) {
            if (s.status == Status.BLOCKED) {
                s.status = Status.PENDING;
                s.statusNote = "";
            }
        }
        running = true;
        dispatchedStepId = null;
        dispatchedOrderTicks = 0;
    }

    public void stop() {
        running = false;
        dispatchedStepId = null;
        dispatchedOrderTicks = 0;
        for (Step s : steps) {
            if (s.status == Status.ACTIVE) {
                s.status = Status.PENDING;
            }
        }
    }

    /** Short text summary for LLM context or chat output. */
    public String summary() {
        if (steps.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(running ? "ACTIVE " : "PAUSED ").append("TODO (").append(steps.size()).append("): ");
        for (int i = 0; i < steps.size(); i++) {
            if (i > 0) sb.append(" | ");
            Step s = steps.get(i);
            sb.append(i + 1).append(". ").append(s.status.mark).append(' ').append(s.describe());
        }
        return sb.toString();
    }

    int nextId() { return nextId; }
    void setNextId(int value) { nextId = Math.max(1, value); }
    void addLoaded(Step step) {
        if (steps.size() < MAX_STEPS) steps.add(step);
    }

    public static boolean validId(String s) {
        return s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+");
    }

    public static boolean validIdOrTag(String s) {
        if (s.startsWith("#")) return validId(s.substring(1));
        return validId(s);
    }

    public static boolean validPatternOrId(String s) {
        if (s.startsWith("#")) return validId(s.substring(1));
        return s.matches("[a-z0-9_.*-]+:[a-z0-9_./*-]+");
    }

    private static String trim(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
