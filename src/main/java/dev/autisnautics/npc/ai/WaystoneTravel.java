package dev.autisnautics.npc.ai;

import com.mojang.datafixers.util.Either;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Consumer;

public final class WaystoneTravel {
    private static final String API = "net.blay09.mods.waystones.api.";
    private WaystoneTravel() {}

    record Route(BlockPos from, BlockPos to, BlockPos goal) {}

    static Route find(BotPlayer bot, BlockPos goal) {
        try {
            Class<?> api = Class.forName(API + "WaystonesAPI");
            Class<?> stone = Class.forName(API + "Waystone");
            Object type = Class.forName(API + "WaystoneTypes").getField("WAYSTONE").get(null);
            Collection<?> known = (Collection<?>) api.getMethod("getActivatedWaystones", Player.class).invoke(null, bot);
            BlockPos from = null, to = null;
            double approach = 12 * 12, remaining = bot.blockPosition().distSqr(goal);
            for (Object entry : known) {
                if (!bot.level().dimension().equals(stone.getMethod("getDimension").invoke(entry))
                    || !type.equals(stone.getMethod("getWaystoneType").invoke(entry))
                    || !(boolean) stone.getMethod("isValid").invoke(entry)) continue;
                BlockPos pos = (BlockPos) stone.getMethod("getPos").invoke(entry);
                if (!bot.level().getWorldBorder().isWithinBounds(pos)) continue;
                double distance = bot.blockPosition().distSqr(pos);
                if (distance <= approach && bot.level().isLoaded(pos) && Protection.canUse(bot,pos)) {
                    approach = distance;
                    from = pos;
                }
                if (pos.distSqr(goal) < remaining) {
                    remaining = pos.distSqr(goal);
                    to = pos;
                }
            }
            // The approach ends within click range, not inside the source block.
            double walking = Math.max(0, Math.sqrt(approach) - 3);
            if (from != null && to != null && walking + Math.sqrt(remaining) + 12
                    <= Math.sqrt(bot.blockPosition().distSqr(goal))) return new Route(from, to, goal);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            // Optional integration. Walking remains available.
        }
        return null;
    }

    public static String use(BotPlayer bot, BlockPos pos, BlockPos destination) {
        if (!bot.canInteractWithBlock(pos, 0) || !Protection.canUse(bot, pos) || bot.isPassenger())
            return "Stand beside an accessible waystone first.";
        try {
            Class<?> api = Class.forName(API + "WaystonesAPI");
            Class<?> stone = Class.forName(API + "Waystone");
            Object type = Class.forName(API + "WaystoneTypes").getField("WAYSTONE").get(null);
            Object from = ((Optional<?>) api.getMethod("getWaystoneAt", ServerLevel.class, BlockPos.class)
                .invoke(null, bot.serverLevel(), pos)).orElse(null);
            if (from == null || !type.equals(stone.getMethod("getWaystoneType").invoke(from)))
                return "Select a regular waystone.";
            var active = api.getMethod("isWaystoneActivated", Player.class, stone);
            if (destination == null) {
                var inventory = bot.getInventory();
                int selected = inventory.selected;
                int free = inventory.getFreeSlot();
                if (free < 0) return "Free one inventory slot first.";
                boolean swap = free >= net.minecraft.world.entity.player.Inventory.getSelectionSize();
                try {
                    if (swap) java.util.Collections.swap(inventory.items, selected, free);
                    else inventory.selected = free;
                    Clicks.open(bot, pos);
                } finally {
                    Clicks.close(bot);
                    if (swap) java.util.Collections.swap(inventory.items, selected, free);
                    inventory.selected = selected;
                    inventory.setChanged();
                }
                return (boolean) active.invoke(null, bot, from) ? null : "Activation refused.";
            }
            if (!(boolean) active.invoke(null, bot, from)) return "Activate the source first.";
            Collection<?> known = (Collection<?>) api.getMethod("getActivatedWaystones", Player.class).invoke(null, bot);
            for (Object to : known) {
                if (!destination.equals(stone.getMethod("getPos").invoke(to))
                    || !bot.level().dimension().equals(stone.getMethod("getDimension").invoke(to))
                    || !type.equals(stone.getMethod("getWaystoneType").invoke(to)) || from.equals(to)) continue;
                Class<?> context = Class.forName(API + "WaystoneTeleportContext");
                Consumer<Object> source = c -> {
                    try { context.getMethod("setFromWaystone", stone).invoke(c, from); }
                    catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                };
                var request = (Either<?,?>) api.getMethod("createDefaultTeleportContext", Entity.class, stone, Consumer.class)
                    .invoke(null, bot, to, source);
                if (request.left().isEmpty()) return "Travel refused " + request.right().get();
                var result = (Either<?,?>) api.getMethod("tryTeleport", context).invoke(null, request.left().get());
                return result.left().isPresent() ? null : "Travel failed " + result.right().get();
            }
            return "Unknown destination.";
        } catch (ReflectiveOperationException | LinkageError e) {
            return "Waystones unavailable " + (e.getCause() == null ? e : e.getCause());
        }
    }
}
