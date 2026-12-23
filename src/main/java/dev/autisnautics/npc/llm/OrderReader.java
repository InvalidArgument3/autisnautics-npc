package dev.autisnautics.npc.llm;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.autisnautics.npc.ai.Gatherer;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.Comparator;

/**
 * Turns a checked JSON action object into one of the bot's own {@link Order}s, for a later LLM driver (L2).
 * Every field is type-checked and range-checked here; anything wrong comes back as one short English
 * sentence in {@link Result#error()}, never as an exception and never as a half-made order.
 */
public final class OrderReader {
    private OrderReader() {
    }

    /** The order, or why not. Exactly one of the two is set. */
    public record Result(@Nullable Order order, @Nullable String error) {
        static Result ok(Order order) {
            return new Result(order, null);
        }

        static Result err(String why) {
            return new Result(null, why);
        }
    }

    private static final int MAX_COUNT = 2304;
    private static final int MAX_GUARD_RADIUS = 48;
    private static final int MAX_DISTANCE = 128;
    private static final int ATTACK_RANGE = 32;
    private static final int SAY_MAX = 1200;

    public static Result read(JsonObject json, BotPlayer bot, ServerPlayer asker) {
        if (json == null) return Result.err("No action given.");
        if (!bot.record.owner.equals(asker.getUUID())) return Result.err("That bot is not yours.");
        String action = string(json, "action");
        if (action == null) {
            return json.has("action") ? Result.err("The action must be words.") : Result.err("No action given.");
        }
        return switch (action) {
            case "follow" -> Result.ok(Order.follow());
            case "stay" -> Result.ok(Order.stay(bot.blockPosition().immutable()));
            case "come" -> Result.ok(Order.goTo(asker.blockPosition().immutable()));
            case "none" -> Result.ok(Order.follow());
            case "goto" -> position(json, bot).map2(pos -> Result.ok(Order.goTo(pos)));
            case "guard" -> guard(json, bot);
            case "attack" -> attack(json, bot, asker);
            case "gather" -> gather(json, bot);
            case "craft" -> craft(json, bot);
            case "deposit", "withdraw" -> containers(json, bot, action.equals("deposit"));
            case "say" -> say(json);
            default -> Result.err("Unknown action: " + action + ".");
        };
    }

    // ------------------------------------------------------------------ helpers

    /** A checked position: the position, or why it was refused. */
    private record Checked(@Nullable BlockPos pos, @Nullable String error) {
        Result map2(java.util.function.Function<BlockPos, Result> f) {
            return error != null ? Result.err(error) : f.apply(pos);
        }
    }

    private static Checked position(JsonObject json, BotPlayer bot) {
        Integer x = integer(json, "x"), y = integer(json, "y"), z = integer(json, "z");
        if (x == null) return new Checked(null, json.has("x") ? "x must be a whole number." : "x is missing.");
        if (y == null) return new Checked(null, json.has("y") ? "y must be a whole number." : "y is missing.");
        if (z == null) return new Checked(null, json.has("z") ? "z must be a whole number." : "z is missing.");
        BlockPos pos = new BlockPos(x, y, z);
        if (bot.position().distanceToSqr(Vec3.atCenterOf(pos)) > (double) MAX_DISTANCE * MAX_DISTANCE)
            return new Checked(null, "That place is too far away.");
        if (!bot.level().hasChunkAt(pos)) return new Checked(null, "That place is not loaded.");
        return new Checked(pos.immutable(), null);
    }

    /** The field as a string, or null when missing or not a string. */
    @Nullable
    private static String string(JsonObject json, String field) {
        JsonElement e = json.get(field);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    /** The field as a whole number, or null when missing, mistyped, fractional or out of int range. */
    @Nullable
    private static Integer integer(JsonObject json, String field) {
        JsonElement e = json.get(field);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return null;
        double d = e.getAsDouble();
        if (Math.floor(d) != d || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) return null;
        return (int) d;
    }

    /** A count field (optional with default), range-checked; null result comes with error in errOut[0]. */
    @Nullable
    private static Integer count(JsonObject json, String field, int fallback, String[] errOut) {
        if (!json.has(field)) return fallback;
        Integer n = integer(json, field);
        if (n == null) {
            errOut[0] = field + " must be a whole number.";
            return null;
        }
        if (n < 0 || n > MAX_COUNT) {
            errOut[0] = field + " must be between 0 and " + MAX_COUNT + ".";
            return null;
        }
        return n;
    }

    @Nullable
    private static Integer radius(JsonObject json, int fallback, int maximum, String[] errOut) {
        if (!json.has("radius")) return fallback;
        Integer n = integer(json, "radius");
        if (n == null) {
            errOut[0] = "radius must be a whole number.";
            return null;
        }
        if (n < 1 || n > maximum) {
            errOut[0] = "radius must be between 1 and " + maximum + ".";
            return null;
        }
        return n;
    }

    /** An existing item id, or null with errOut set; tags ("#...") are not items. */
    @Nullable
    private static Item item(String id, String[] errOut) {
        ResourceLocation loc = ResourceLocation.tryParse(id);
        Item item = loc == null ? null : BuiltInRegistries.ITEM.getOptional(loc).orElse(null);
        if (item == null) errOut[0] = "Unknown item: " + id + ".";
        return item;
    }

    // ------------------------------------------------------------------ actions

    private static Result guard(JsonObject json, BotPlayer bot) {
        String[] err = new String[1];
        Integer r = radius(json, 4, MAX_GUARD_RADIUS, err);
        if (r == null) return Result.err(err[0]);
        return Result.ok(Order.guard(bot.blockPosition().immutable(), r));
    }

    private static Result gather(JsonObject json, BotPlayer bot) {
        String block = string(json, "block");
        if (block == null) return Result.err(json.has("block") ? "The block must be words." : "block is missing.");
        block=Gatherer.oreFamily(block);
        if (block.length() > 200) return Result.err("The block is too long.");
        var kinds = block.contains("*") && !block.contains(";") ? Gatherer.matching(block) : null;
        if (kinds != null && kinds.size() > Gatherer.MAX_PATTERN_BLOCKS)
            return Result.err("That pattern names too many kinds of block: " + block + ".");
        if (Gatherer.parse(block) == null) return Result.err("Unknown block: " + block + ".");
        String[] err = new String[1];
        Integer n = count(json, "count", 0, err);
        if (n == null) return Result.err(err[0]);
        Integer r = radius(json, dev.autisnautics.npc.config.NpcConfig.CRAFT_SEARCH_RADIUS.get(), dev.autisnautics.npc.config.NpcConfig.MAX_RESOURCE_RADIUS, err);
        if (r == null) return Result.err(err[0]);
        return Result.ok(Order.gather(block, bot.blockPosition().immutable(), r, n));
    }

    private static Result craft(JsonObject json, BotPlayer bot) {
        String itemId = string(json, "item");
        if (itemId == null) return Result.err(json.has("item") ? "The item must be words." : "item is missing.");
        String[] err = new String[1];
        Item item = item(itemId, err);
        if (item == null) return Result.err(err[0]);
        Integer n = count(json, "count", 1, err);
        if (n == null) return Result.err(err[0]);
        if (n == 0) return Result.err("count must be at least 1.");
        return Result.ok(Order.craft(itemId, n, bot.blockPosition().immutable(),
            dev.autisnautics.npc.config.NpcConfig.CRAFT_SEARCH_RADIUS.get(), null));
    }

    private static Result containers(JsonObject json, BotPlayer bot, boolean deposit) {
        String itemId = json.has("item") ? string(json, "item") : null;
        if (json.has("item") && itemId == null) return Result.err("The item must be words.");
        if (itemId != null) {
            String[] err = new String[1];
            if (item(itemId, err) == null) return Result.err(err[0]);
        }
        String[] err = new String[1];
        Integer n = count(json, "count", 0, err);
        if (n == null) return Result.err(err[0]);
        return position(json, bot).map2(pos -> Result.ok(deposit
            ? Order.deposit(pos, itemId, n, null)
            : Order.withdraw(pos, itemId, n, null)));
    }

    private static Result say(JsonObject json) {
        String text = string(json, "text");
        if (text == null && json.has("text") && !json.get("text").isJsonNull()) {
            JsonElement e = json.get("text");
            if (e.isJsonPrimitive()) text = e.getAsString();
            else if (e.isJsonObject()) {
                JsonObject obj = e.getAsJsonObject();
                for (String k : new String[]{"text", "message", "reply", "content"}) {
                    text = string(obj, k);
                    if (text != null) break;
                }
            } else if (e.isJsonArray()) {
                StringBuilder sb = new StringBuilder();
                for (JsonElement item : e.getAsJsonArray()) {
                    if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                        if (!sb.isEmpty()) sb.append(' ');
                        sb.append(item.getAsString());
                    }
                }
                if (!sb.isEmpty()) text = sb.toString();
            }
        }
        if (text == null) return Result.err(json.has("text") ? "The text must be words." : "text is missing.");
        if (text.length() > SAY_MAX) text = text.substring(0, SAY_MAX);
        return Result.ok(Order.say(text, null));
    }

    private static Result attack(JsonObject json, BotPlayer bot, ServerPlayer asker) {
        String typeId = string(json, "entity_type");
        if (typeId == null) return Result.err(json.has("entity_type") ? "The entity_type must be words." : "entity_type is missing.");
        ResourceLocation loc = ResourceLocation.tryParse(typeId);
        EntityType<?> type = loc == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(loc).orElse(null);
        if (type == null) return Result.err("Unknown entity type: " + typeId + ".");
        if (type == EntityType.PLAYER) return Result.err("I cannot attack a player.");
        AABB box = bot.getBoundingBox().inflate(ATTACK_RANGE);
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Entity e : bot.level().getEntitiesOfClass(LivingEntity.class, box)) {
            if (e.getType() != type || !(e instanceof LivingEntity living) || e instanceof Player) continue;
            boolean untamedAnimal = e instanceof Animal && !(e instanceof TamableAnimal t && t.isTame());
            if (!untamedAnimal && !bot.brain.combat.isThreat(living, asker)) continue;
            double d = e.distanceToSqr(bot);
            if (d < bestDist) {
                bestDist = d;
                best = living;
            }
        }
        if (best == null) return Result.err("No " + typeId + " nearby to attack.");
        return Result.ok(Order.attack(best.getUUID(), null));
    }
}
