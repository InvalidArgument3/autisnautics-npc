package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import dev.autisnautics.npc.craft.CraftPlanning;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.items.IItemHandler;

/** Farmer's Delight and Dungeon's Delight. Use an idle heated pot, one batch at a time, by menu clicks. */
final class CookingPot {
    static boolean open(BotPlayer bot, BlockPos pos) {
        var menu = bot.containerMenu;
        String name=menu.getClass().getName();
        if (pos == null || !(name.equals("umpaz.brewinandchewin.common.block.entity.container.KegMenu") || name.equals("vectorwing.farmersdelight.common.block.entity.container.CookingPotMenu")
                || name.equals("net.yirmiri.dungeonsdelight.common.block.monster_pot.MonsterPotMenu"))) return false;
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

    static boolean kegReady(BotPlayer bot,BlockPos pos,RecipeHolder<?> recipe) {
        var be=bot.level().getBlockEntity(pos);
        if(be==null || !open(bot,pos)) return false;
        for(int i=0;i<6;i++) if(bot.containerMenu.getSlot(i).hasItem()) return false;
        try {
            var type=be.getClass();
            var fluid=type.getMethod("getOutput").invoke(be);
            if(!(boolean)type.getMethod("getOutput").getReturnType().getMethod("isEmpty").invoke(fluid)) return false;
            int required=(int)recipe.value().getClass().getMethod("getTemperature").invoke(recipe.value());
            int actual=(int)type.getMethod("getTemperature").invoke(be);
            return (boolean)type.getMethod("isValidTemp",int.class,int.class).invoke(null,actual,required);
        } catch(ReflectiveOperationException | LinkageError e) { return false; }
    }

    static boolean load(BotPlayer bot, RecipeHolder<?> recipe, List<Item> selected) {
        var menu = bot.containerMenu;
        boolean keg=menu.getClass().getName().endsWith(".KegMenu");
        var serving = keg ? ItemStack.EMPTY : CraftPlanning.servingContainer(recipe.value());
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
            if (!success) for (int i=0; i<=(keg?3:7); i++)
                if (i != 6 && menu.getSlot(i).hasItem()) Clicks.shift(bot, menu, menu.getSlot(i));
        }
    }
}
