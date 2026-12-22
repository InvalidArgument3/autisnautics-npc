package dev.autisnautics.npc.llm;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Path 1 — One-shot natural-language player command to strict Team Order JSON.
 * Unifies the Experiment D undersea order parser into a schema-checked Java API.
 * After parsing succeeds, Tier 0 executes the order with zero tokens per tick.
 */
public final class OrderParser {
    private OrderParser() {
    }

    public static final int MAX_COUNT = 2304;
    public static final int MAX_AIR_RESERVE = 300;
    public static final Set<String> ALLOWED_HINTS = Set.of("auto", "shaft", "dive");
    private static final Set<String> REQUIRED_KEYS = Set.of("item", "count", "zone", "hint", "airReserve");

    public record OrderSpec(String item, int count, String zone, String hint, int airReserve) {
    }

    public record ParseResult(@Nullable OrderSpec order, @Nullable String error) {
        public boolean ok() {
            return order != null;
        }

        public static ParseResult ok(OrderSpec order) {
            return new ParseResult(order, null);
        }

        public static ParseResult fail(String message) {
            return new ParseResult(null, message);
        }
    }

    public static String systemPrompt() {
        return "Parse a Minecraft team order into JSON only. "
            + "Fields: item (namespaced id, e.g. minecraft:diamond), count (integer 1..2304), "
            + "zone (e.g. below_ocean, surface, cave), hint (auto, shaft, or dive), "
            + "airReserve (integer 0..300, default 80). No extra keys.";
    }

    public static JsonObject responseFormat() {
        JsonObject props = new JsonObject();
        JsonObject item = new JsonObject();
        item.addProperty("type", "string");
        props.add("item", item);
        JsonObject count = new JsonObject();
        count.addProperty("type", "integer");
        props.add("count", count);
        JsonObject zone = new JsonObject();
        zone.addProperty("type", "string");
        props.add("zone", zone);
        JsonObject hint = new JsonObject();
        hint.addProperty("type", "string");
        JsonArray hintEnum = new JsonArray();
        hintEnum.add("auto");
        hintEnum.add("shaft");
        hintEnum.add("dive");
        hint.add("enum", hintEnum);
        props.add("hint", hint);
        JsonObject air = new JsonObject();
        air.addProperty("type", "integer");
        props.add("airReserve", air);

        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", props);
        JsonArray req = new JsonArray();
        req.add("item");
        req.add("count");
        req.add("zone");
        req.add("hint");
        req.add("airReserve");
        schema.add("required", req);
        schema.addProperty("additionalProperties", false);

        JsonObject jsonSchema = new JsonObject();
        jsonSchema.addProperty("name", "order");
        jsonSchema.addProperty("strict", true);
        jsonSchema.add("schema", schema);

        JsonObject fmt = new JsonObject();
        fmt.addProperty("type", "json_schema");
        fmt.add("json_schema", jsonSchema);
        return fmt;
    }

    /** Strictly parses and validates a JSON string returned by the model. */
    public static ParseResult parseJson(String raw) {
        if (raw == null || raw.isBlank()) return ParseResult.fail("LLM returned an empty order.");
        if (raw.length() > 1024) return ParseResult.fail("Order JSON exceeded maximum size.");
        Map<String, Object> fields = new HashMap<>();
        try (JsonReader r = new JsonReader(new StringReader(raw))) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) return ParseResult.fail("Order must be a JSON object.");
            r.beginObject();
            while (r.hasNext()) {
                String key = r.nextName();
                if (!REQUIRED_KEYS.contains(key)) return ParseResult.fail("Unexpected order field: " + key);
                if (fields.containsKey(key)) return ParseResult.fail("Duplicate order field: " + key);
                switch (key) {
                    case "item", "zone", "hint" -> {
                        if (r.peek() != JsonToken.STRING) return ParseResult.fail(key + " must be a string.");
                        fields.put(key, r.nextString());
                    }
                    case "count", "airReserve" -> {
                        if (r.peek() != JsonToken.NUMBER) return ParseResult.fail(key + " must be an integer.");
                        String num = r.nextString();
                        if (num.contains(".") || num.contains("e") || num.contains("E"))
                            return ParseResult.fail(key + " must be a whole integer.");
                        fields.put(key, Integer.parseInt(num));
                    }
                }
            }
            r.endObject();
            if (r.peek() != JsonToken.END_DOCUMENT) return ParseResult.fail("Trailing data after order JSON.");
        } catch (IOException | IllegalStateException | NumberFormatException e) {
            return ParseResult.fail("Malformed order JSON.");
        }
        if (!fields.keySet().equals(REQUIRED_KEYS)) {
            return ParseResult.fail("Order JSON missing required fields.");
        }
        String item = (String) fields.get("item");
        String zone = (String) fields.get("zone");
        String hint = (String) fields.get("hint");
        int count = (Integer) fields.get("count");
        int airReserve = (Integer) fields.get("airReserve");
        if (item.isBlank() || !item.contains(":")) return ParseResult.fail("item must be a namespaced id.");
        if (zone.isBlank()) return ParseResult.fail("zone must not be empty.");
        if (!ALLOWED_HINTS.contains(hint)) return ParseResult.fail("hint must be auto, shaft, or dive.");
        if (count < 1 || count > MAX_COUNT) return ParseResult.fail("count out of range 1.." + MAX_COUNT + ".");
        if (airReserve < 0 || airReserve > MAX_AIR_RESERVE)
            return ParseResult.fail("airReserve out of range 0.." + MAX_AIR_RESERVE + ".");
        return ParseResult.ok(new OrderSpec(item, count, zone, hint, airReserve));
    }
}
