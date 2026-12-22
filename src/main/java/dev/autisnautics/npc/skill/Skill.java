package dev.autisnautics.npc.skill;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.*;

public record Skill(String id, int version, String status, String preconditions, List<Object> steps,
                    String abort_if, String postconditions) {
    public Skill {
        boolean combat = id.equals("combat");
        Set<String> allowed = combat ? Set.of("retreat","acquire","equip","engage")
                                     : Set.of("backoff","detour","advance");
        if ((!combat && !id.equals("path")) || version < 1 || !Set.of("candidate","verified").contains(status)
                || !preconditions.equals(combat ? "undergeared" : "stuck")
                || !abort_if.equals("unsafe") || !postconditions.equals(combat ? "engaged" : "arrived")
                || steps.isEmpty() || steps.size() > 4)
            throw new IllegalArgumentException("Invalid card");
        steps = validate(steps, allowed, 0);
    }

    // A list is an implicit sequence. Only these three single-key objects can nest.
    private static List<Object> validate(List<?> nodes, Set<String> allowed, int depth) {
        if (depth > 2 || nodes.isEmpty() || nodes.size() > 4) throw new IllegalArgumentException();
        List<Object> result = new ArrayList<>();
        for (Object node : nodes) {
            if (node instanceof String action && allowed.contains(action)) result.add(action);
            else if (node instanceof Map<?,?> map && map.size() == 1) {
                var entry = map.entrySet().iterator().next();
                if ("guard".equals(entry.getKey()) && "safe".equals(entry.getValue()))
                    result.add(Map.of("guard", "safe"));
                else if (Set.of("sequence","fallback").contains(entry.getKey())
                        && entry.getValue() instanceof List<?> children)
                    result.add(Map.of(entry.getKey(), validate(children, allowed, depth + 1)));
                else throw new IllegalArgumentException();
            } else throw new IllegalArgumentException();
        }
        return List.copyOf(result);
    }

    private static List<Object> nodes(JsonReader r, int depth) throws IOException {
        if (depth > 2) throw new IllegalArgumentException();
        List<Object> result = new ArrayList<>();
        r.beginArray();
        while (r.hasNext()) {
            if (r.peek() == JsonToken.BEGIN_OBJECT) {
                r.beginObject();
                String key = r.nextName();
                result.add(Map.of(key, key.equals("guard") ? r.nextString() : nodes(r, depth+1)));
                r.endObject();
            } else result.add(r.nextString());
        }
        r.endArray();
        return result;
    }

    public static Skill parse(String json) {
        if (json.length() > 1024) throw new IllegalArgumentException();
        try (JsonReader r = new JsonReader(new StringReader(json))) {
            Skill card = read(r);
            if (r.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
            return card;
        } catch (IOException | IllegalStateException | NullPointerException e) {
            throw new IllegalArgumentException("Malformed card", e);
        }
    }

    static Skill read(JsonReader r) throws IOException {
        Map<String,String> fields = new HashMap<>();
        List<Object> steps = new ArrayList<>();
        r.beginObject();
        while (r.hasNext()) {
            String key = r.nextName();
            if (fields.put(key, "") != null) throw new IllegalArgumentException();
            switch (key) {
                case "steps" -> {
                    steps = nodes(r, 0);
                }
                case "version" -> {
                    if (r.peek() != JsonToken.NUMBER) throw new IllegalArgumentException();
                    fields.put(key, r.nextString());
                }
                case "id", "status", "preconditions", "abort_if", "postconditions" ->
                    fields.put(key, r.nextString());
                default -> throw new IllegalArgumentException();
            }
        }
        r.endObject();
        return new Skill(fields.get("id"), Integer.parseInt(fields.get("version")), fields.get("status"),
                fields.get("preconditions"), steps, fields.get("abort_if"), fields.get("postconditions"));
    }

    public interface Arena {
        boolean check(String condition);
        boolean perform(String primitive);
    }

    boolean trial(Arena arena) {
        if (!arena.check(preconditions)) return false;
        return run(arena, steps, false) && !arena.check(abort_if) && arena.check(postconditions);
    }

    private boolean run(Arena arena, List<?> nodes, boolean selector) {
        for (Object node : nodes) {
            if (arena.check(abort_if)) return false;
            boolean ok;
            if (node instanceof String action) ok = arena.perform(action);
            else {
                var entry = ((Map<?,?>) node).entrySet().iterator().next();
                ok = entry.getKey().equals("guard") ? arena.check("safe")
                        : run(arena, (List<?>) entry.getValue(), entry.getKey().equals("fallback"));
            }
            if (ok == selector) return ok;
        }
        return !selector;
    }

    public boolean execute(Arena arena) {
        return status.equals("verified") && trial(arena);
    }
}
