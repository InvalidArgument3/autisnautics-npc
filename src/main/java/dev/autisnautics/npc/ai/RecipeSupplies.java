package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.craft.CraftPlanning;
import dev.autisnautics.npc.craft.IngredientAllocation;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

final class RecipeSupplies {
    static boolean plain(ItemStack stack) {
        return !stack.isEmpty() && stack.getComponentsPatch().isEmpty();
    }

    /** Order follows the recipe, with serving containers reserved after food inputs. */
    static List<Item> prepare(BotPlayer bot, RecipeHolder<?> recipe, boolean pot, boolean fetch) {
        List<Predicate<ItemStack>> slots = new ArrayList<>();
        for (var input : CraftPlanning.inputs(recipe.value())) if (!input.isEmpty()) slots.add(input);
        if (pot) {
            var bowl = CraftPlanning.servingContainer(recipe.value());
            if (!bowl.isEmpty()) {
                int portions = recipe.value().getResultItem(bot.level().registryAccess()).getCount();
                for (int i = 0; i < portions; i++) slots.add(s -> s.is(bowl.getItem()));
            }
        }
        return allocate(bot, slots, fetch);
    }

    static List<Item> allocate(BotPlayer bot, List<? extends Predicate<ItemStack>> slots, boolean fetch) {
        var stacks = new ArrayList<ItemStack>();
        for (var s : bot.getInventory().items) if (plain(s)) stacks.add(s);
        int carried = stacks.size();
        int[] source = IngredientAllocation.match(slots, stacks, ItemStack::getCount);
        if (source == null && fetch) {
            for (var s : Packs.contents(bot)) if (plain(s)) stacks.add(s);
            source = IngredientAllocation.match(slots, stacks, ItemStack::getCount);
        }
        if (source == null) return null;
        var chosen = new ArrayList<Item>(slots.size());
        for (int index : source) chosen.add(stacks.get(index).getItem());
        for (int i = 0; i < source.length; i++) {
            if (source[i] < carried) continue;
            Item item = chosen.get(i);
            Predicate<ItemStack> match = s -> plain(s) && s.is(item);
            if (Packs.fetch(bot, match, 1) == 0) {
                var goods = Packs.goods(bot);
                if (Packs.stow(bot, s -> goods.test(s) && !chosen.contains(s.getItem())) == 0
                        || Packs.fetch(bot, match, 1) == 0) return null;
            }
        }
        return chosen;
    }
}
