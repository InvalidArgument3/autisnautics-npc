package dev.autisnautics.npc.craft;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads what breaking a block gives on average from its loot table (in its JSON form). Understands what vanilla-style
 * tables use; anything that needs silk touch, shears or circumstances a bot does not arrange is left out.
 */
final class LootReader {
    /** item id -> amount per block; keys of states are "prop=value,..." or "" for any state. */
    final Map<String, Map<String, Double>> byState = new LinkedHashMap<>();

    static LootReader read(JsonElement table) {
        LootReader r = new LootReader();
        if (table.isJsonObject() && table.getAsJsonObject().get("pools") instanceof JsonArray pools) {
            for (JsonElement p : pools) if (p instanceof JsonObject o) r.pool(o);
        }
        return r;
    }

    private record Chance(double p, String state) {
        Chance and(Chance o) {
            return new Chance(p * o.p, o.state.isEmpty() ? state : o.state);
        }
    }

    private void pool(JsonObject pool) {
        Chance c = conditions(pool);
        if (c == null) return;
        double rolls = pool.has("rolls") ? number(pool.get("rolls")) : 1;
        if (!(pool.get("entries") instanceof JsonArray entries)) return;
        double total = 0;
        for (JsonElement e : entries) total += weight(e);
        for (JsonElement e : entries) {
            if (e instanceof JsonObject o && total > 0) entry(o, c.and(new Chance(rolls * weight(e) / total, "")));
        }
    }

    private static double weight(JsonElement e) {
        return e instanceof JsonObject o && o.has("weight") ? o.get("weight").getAsDouble() : 1;
    }

    /** Returns the chance that this entry did not apply, for "alternatives". */
    private double entry(JsonObject e, Chance c) {
        Chance own = conditions(e);
        if (own == null) return 1;
        Chance now = c.and(own);
        String type = str(e, "type");
        JsonArray children = e.get("children") instanceof JsonArray a ? a : new JsonArray();
        switch (type) {
            case "item" -> {
                double n = 1;
                if (e.get("functions") instanceof JsonArray fs) {
                    for (JsonElement f : fs) {
                        if (!(f instanceof JsonObject o) || !str(o, "function").equals("set_count") || !o.has("count")) continue;
                        Chance fc = conditions(o);
                        if (fc == null || !fc.state.isEmpty() || fc.p < 1) continue;
                        double v = number(o.get("count"));
                        n = o.has("add") && o.get("add").getAsBoolean() ? n + v : v;
                    }
                }
                if (e.has("name")) byState.computeIfAbsent(now.state, k -> new LinkedHashMap<>()).merge(e.get("name").getAsString(), n * now.p, Double::sum);
            }
            case "alternatives" -> {
                double rest = 1;
                for (JsonElement ch : children) {
                    if (!(ch instanceof JsonObject o) || rest <= 0) continue;
                    rest *= entry(o, new Chance(now.p * rest, now.state));
                }
            }
            case "group", "sequence" -> {
                for (JsonElement ch : children) if (ch instanceof JsonObject o) entry(o, now);
            }
            default -> { }
        }
        return own.state.isEmpty() ? 1 - Math.min(1, own.p) : 1;
    }

    /** null: never true for a bot with an ordinary tool. */
    private static Chance conditions(JsonObject o) {
        Chance c = new Chance(1, "");
        if (!(o.get("conditions") instanceof JsonArray cs)) return c;
        for (JsonElement e : cs) {
            if (!(e instanceof JsonObject k)) return null;
            Chance one = condition(k);
            if (one == null) return null;
            c = c.and(one);
        }
        return c;
    }

    private static Chance condition(JsonObject k) {
        switch (str(k, "condition")) {
            // An empty decoded predicate accepts every tool. Modded tables can
            // put this before a fallback drop in an alternatives entry.
            case "match_tool" -> {
                return k.get("predicate") instanceof JsonObject p && p.isEmpty() ? new Chance(1, "") : null;
            }
            case "survives_explosion" -> { return new Chance(1, ""); }
            case "random_chance" -> { return new Chance(number(k.has("chance") ? k.get("chance") : null), ""); }
            case "table_bonus" -> {
                return k.get("chances") instanceof JsonArray a && !a.isEmpty() ? new Chance(a.get(0).getAsDouble(), "") : null;
            }
            case "block_state_property" -> {
                if (!(k.get("properties") instanceof JsonObject props)) return new Chance(1, "");
                TreeMap<String, String> m = new TreeMap<>();
                for (var p : props.entrySet()) {
                    if (!p.getValue().isJsonPrimitive()) return null;
                    m.put(p.getKey(), p.getValue().getAsString());
                }
                StringBuilder b = new StringBuilder();
                m.forEach((a, v) -> b.append(b.isEmpty() ? "" : ",").append(a).append('=').append(v));
                return new Chance(1, b.toString());
            }
            case "inverted" -> { // "not with shears or silk touch"
                return k.get("term") instanceof JsonObject t && onlyTools(t) ? new Chance(1, "") : null;
            }
            default -> { return null; } // match_tool (silk touch, shears), places, killers
        }
    }

    private static boolean onlyTools(JsonObject t) {
        String type = str(t, "condition");
        if (type.equals("match_tool")) return t.get("predicate") instanceof JsonObject p && !p.isEmpty();
        if (!type.equals("any_of") && !type.equals("all_of") || !(t.get("terms") instanceof JsonArray a)) return false;
        for (JsonElement e : a) if (!(e instanceof JsonObject o) || !onlyTools(o)) return false;
        return true;
    }

    private static double number(JsonElement e) {
        if (e == null) return 1;
        if (e.isJsonPrimitive()) return e.getAsDouble();
        if (e instanceof JsonObject o) {
            if (o.has("value")) return number(o.get("value"));
            if (o.has("min") && o.has("max")) return (number(o.get("min")) + number(o.get("max"))) / 2;
            if (o.has("n") && o.has("p")) return number(o.get("n")) * number(o.get("p"));
        }
        return 1;
    }

    private static String str(JsonObject o, String key) {
        String s = o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
        return s.startsWith("minecraft:") ? s.substring(10) : s;
    }
}
