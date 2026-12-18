package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import java.util.ArrayList;
import java.util.List;

/** A single input on an initially empty, dedicated machine. Create rolls all outputs. */
record CreateProcessing(BlockPos pos, Station station, BlockEntity machine, ItemStack output,
                        List<ItemStack> possible, long deadline) {
    private static IItemHandler port(BotPlayer bot, BlockPos pos, Station station) {
        var level = bot.serverLevel();
        if (!level.isLoaded(pos) || !Protection.canUse(bot, pos) || !level.mayInteract(bot, pos)
                || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString().equals(station.item)) return null;
        if (station == Station.PRESS) {
            var top = pos.above(2);
            if (!level.isEmptyBlock(pos.above()) || !Protection.canUse(bot, top) || !level.mayInteract(bot, top)
                    || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(top).getBlock()).toString().equals("create:mechanical_press")) return null;
        }
        return level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
    }

    static boolean empty(BotPlayer bot, BlockPos pos, Station station) {
        var handler = port(bot, pos, station);
        if (handler == null || handler.getSlots() == 0) return false;
        for (int i = 0; i < handler.getSlots(); i++)
            if (!handler.getStackInSlot(i).isEmpty()) return false;
        var motor = bot.level().getBlockEntity(station == Station.PRESS ? pos.above(2) : pos);
        if (motor == null) return false;
        try {
            return (float)motor.getClass().getMethod("getSpeed").invoke(motor) != 0;
        } catch (ReflectiveOperationException e) { return false; }
    }

    static CreateProcessing start(BotPlayer bot, BlockPos pos, int slot, Station station, Recipe<?> recipe) {
        if (!empty(bot, pos, station) || !bot.canInteractWithBlock(pos, 0)) return null;
        var handler = port(bot, pos, station);
        var inv = bot.getInventory();
        var input = inv.getItem(slot);
        var output = recipe.getResultItem(bot.level().registryAccess()).copy();
        var possible = new ArrayList<ItemStack>();
        try {
            var rolls = (List<?>)recipe.getClass().getMethod("getRollableResults").invoke(recipe);
            for (var roll : rolls) possible.add(((ItemStack)roll.getClass().getMethod("getStack").invoke(roll)).copy());
        } catch (ReflectiveOperationException e) { return null; }
        if (handler == null || input.isEmpty() || input.is(output.getItem()) || possible.isEmpty()
                || !ItemStack.matches(possible.getFirst(), output)
                || !handler.insertItem(0, input.copyWithCount(1), false).isEmpty()) return null;
        inv.removeItem(slot, 1);
        return new CreateProcessing(pos, station, bot.level().getBlockEntity(pos), output, possible, bot.level().getGameTime() + 1200);
    }

    /** Return actual primary yield, zero while processing, or -1 on interruption. */
    int collect(BotPlayer bot) {
        if (bot.level().getGameTime() >= deadline || !bot.canInteractWithBlock(pos, 0)) return -1;
        var handler = port(bot, pos, station);
        if (handler == null || bot.level().getBlockEntity(pos) != machine) return -1;
        if (station == Station.PRESS && !handler.getStackInSlot(0).isEmpty()
                && !ItemStack.isSameItemSameComponents(output, handler.getStackInSlot(0))) return 0;
        int primary = 0;
        var pending = new ArrayList<ItemStack>(possible);
        for (int i = 0; i < handler.getSlots(); i++) {
            var available = handler.extractItem(i, Integer.MAX_VALUE, true);
            if (available.isEmpty()) continue;
            if (ItemStack.isSameItemSameComponents(output, available)) primary += available.getCount();
            // Refuse foreign stock, including more of an output than one roll can generate.
            int remaining = available.getCount();
            for (int j = 0; j < pending.size() && remaining > 0; j++) {
                var stack = pending.get(j);
                if (!ItemStack.isSameItemSameComponents(stack, available)) continue;
                int take = Math.min(remaining, stack.getCount());
                pending.set(j, stack.copyWithCount(stack.getCount() - take));
                remaining -= take;
            }
            if (remaining > 0) return -1;
        }
        if (primary < output.getCount()) return 0;
        int received = 0;
        for (int i = 0; i < handler.getSlots(); i++) {
            var actual = handler.extractItem(i, Integer.MAX_VALUE, false);
            if (actual.isEmpty()) continue;
            if (ItemStack.isSameItemSameComponents(output, actual)) received += actual.getCount();
            bot.getInventory().placeItemBackInInventory(actual);
        }
        return received == primary ? received : -1;
    }
}
