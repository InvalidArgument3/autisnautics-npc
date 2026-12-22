package dev.autisnautics.npc.skill;

import com.google.gson.stream.*;
import java.io.*;
import java.util.*;
import dev.autisnautics.npc.skill.LifeTrace.*;

public final class Undersea {
    public enum Route { DIRECT, SHAFT, DIVE, STOP }
    public enum Role { SUPPLIER, BUILDER, MINER, DIVER, WATCH }
    public record Choice(Route route, Score score, Noul guard) {}
    public record Order(String hint, int airReserve) {}

    // Single-ore fixture. Reject unknown fields, duplicates, coercions and larger jobs.
    public static Optional<Order> parse(String json) {
        if (json == null || json.length() > 512) return Optional.empty();
        try (var r = new JsonReader(new StringReader(json))) {
            var values = new HashMap<String,String>();
            r.beginObject();
            while (r.hasNext()) {
                String key = r.nextName();
                boolean number = key.equals("count") || key.equals("airReserve");
                if (r.peek() != (number ? JsonToken.NUMBER : JsonToken.STRING)
                        || values.put(key, r.nextString()) != null) return Optional.empty();
            }
            r.endObject();
            String hint = values.getOrDefault("hint", "auto");
            values.remove("hint");
            if (r.peek() == JsonToken.END_DOCUMENT && Set.of("auto","shaft","dive").contains(hint)
                    && values.equals(Map.of("item","minecraft:diamond","zone","below_ocean",
                                           "count","1","airReserve","80")))
                return Optional.of(new Order(hint, 80));
        } catch (IOException | IllegalStateException ignored) {}
        return Optional.empty();
    }

    public static boolean mustAbort(Order order, int air) {
        return air <= order.airReserve();
    }

    public static Choice choose(Order order, int gravel, boolean columns, int air) {
        boolean shaft = gravel >= 486;
        boolean dive = columns && air > order.airReserve() + 60;
        Route route = shaft && (!dive || !order.hint().equals("dive")) ? Route.SHAFT
                : dive ? Route.DIVE : Route.STOP;
        return new Choice(route, new Score(route == Route.STOP ? 0 : 1), new Noul(route != Route.STOP));
    }

    public static List<Role> dispatch(Route route) {
        return switch (route) {
            case SHAFT -> List.of(Role.SUPPLIER, Role.BUILDER, Role.MINER);
            case DIVE -> List.of(Role.WATCH, Role.WATCH, Role.DIVER);
            case DIRECT -> List.of(Role.WATCH, Role.WATCH, Role.MINER);
            case STOP -> List.of();
        };
    }

    public enum Action { GOTO, SUPPLY, DROP, DIG, DESCEND, MINE, ASCEND }
    public static List<Action> sequence(Route route, String json) throws IOException {
        try (var r = new JsonReader(new StringReader(json))) {
            r.beginObject();
            if (!r.nextName().equals("sequence")) throw new IOException();
            r.beginArray();
            var actions = new ArrayList<Action>();
            while (r.hasNext() && actions.size() < 6) actions.add(Action.valueOf(r.nextString()));
            r.endArray();
            r.endObject();
            if (r.peek() != JsonToken.END_DOCUMENT || !actions.equals(switch (route) {
                case DIRECT -> List.of(Action.GOTO, Action.MINE, Action.ASCEND);
                case SHAFT -> List.of(Action.SUPPLY, Action.DROP, Action.DIG, Action.MINE, Action.ASCEND);
                case DIVE -> List.of(Action.DESCEND, Action.MINE, Action.ASCEND);
                default -> throw new IOException();
            })) throw new IOException("Unsafe sequence");
            return List.copyOf(actions);
        }
    }
}
