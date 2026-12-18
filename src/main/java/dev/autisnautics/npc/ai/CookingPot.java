package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.item.Item;
import dev.autisnautics.npc.craft.CraftPlanning;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.items.IItemHandler;

/** Farmer's Delight 1.3. Use an idle heated pot, one batch at a time, by menu clicks. */
final class CookingPot {
    static boolean open(BotPlayer bot, BlockPos pos) {
        var menu = bot.containerMenu;
        if (pos == null || !menu.getClass().getName().equals(
                "vectorwing.farmersdelight.common.block.entity.container.CookingPotMenu")) return false;
        try {
            return menu.getClass().getField("blockEntity").get(menu) == bot.level().getBlockEntity(pos);
        } catch (ReflectiveOperationException e) { return false; }
    }

    static boolean available(BotPlayer bot, BlockPos pos) {
        var pot = bot.level().getBlockEntity(pos);
        if (pot == null) return false;
        if (NpcDebug.ON) NpcDebug.log("cooking pot at {} over {}", pos, bot.level().getBlockState(pos.below()));
        try {
            if (!(boolean)pot.getClass().getMethod("isHeated").invoke(pot)) return false;
            var slots = (IItemHandler)pot.getClass().getMethod("getInventory").invoke(pot);
            if (slots.getSlots() != 9) return false;
            for (int i=0; i<9; i++) if (!slots.getStackInSlot(i).isEmpty()) return false;
            return true;
        } catch (ReflectiveOperationException e) {
            if (NpcDebug.ON) NpcDebug.log("pot inspection failed {}", e.toString());
            return false;
        }
    }

    static boolean load(BotPlayer bot, RecipeHolder<?> recipe, List<Item> selected) {
        var menu = bot.containerMenu;
        var serving = CraftPlanning.servingContainer(recipe.value());
        int inputs = (int)recipe.value().getIngredients().stream().filter(in -> !in.isEmpty()).count();
        int portions = selected.size() - inputs;
        boolean success = false;
        try {
            if (!serving.isEmpty()) {
                while (portions > 0) {
                    Slot source = Clicks.find(bot, menu, s -> RecipeSupplies.plain(s) && s.is(serving.getItem()));
                    if (source == null) return false;
                    int n = Math.min(source.getItem().getCount(), portions);
                    if (Clicks.move(bot, menu, source, menu.getSlot(7), n) != n) return false;
                    portions -= n;
                }
            }
            for (int i=0; i<inputs; i++) {
                Item in = selected.get(i);
                Slot source = Clicks.find(bot, menu, s -> RecipeSupplies.plain(s) && s.is(in));
                if (source == null || Clicks.move(bot, menu, source, menu.getSlot(i), 1) != 1) return false;
            }
            success = (boolean)menu.getClass().getMethod("recipeMatches", RecipeHolder.class).invoke(menu, recipe);
            return success;
        } catch (ReflectiveOperationException e) {
            return false;
        } finally {
            if (!success) for (int i=0; i<=7; i++)
                if (i != 6 && menu.getSlot(i).hasItem()) Clicks.shift(bot, menu, menu.getSlot(i));
        }
    }
}
