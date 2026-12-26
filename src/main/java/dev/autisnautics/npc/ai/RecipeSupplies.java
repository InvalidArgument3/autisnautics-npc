package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.craft.CraftPlanning;
import dev.autisnautics.npc.craft.IngredientAllocation;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.inventory.RecipeBookMenu;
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

    static boolean supplyCandidate(ItemStack stack) {
        return plain(stack) || wornTool(stack);
    }

    static boolean wornTool(ItemStack stack) {
        if (stack.isEmpty() || stack.getMaxDamage() <= stack.getDamageValue()) return false;
        for (var entry : stack.getComponentsPatch().entrySet())
            if (entry.getKey() != DataComponents.DAMAGE && entry.getKey() != DataComponents.UNBREAKABLE) return false;
        return stack.isDamaged() || stack.has(DataComponents.UNBREAKABLE);
    }

    private static boolean reusable(CraftingRecipe recipe, int slot, ItemStack stack) {
        if (!wornTool(stack)) return false;
        var returned = CraftPlanning.remainder(recipe, slot, stack);
        if (returned.is(stack.getItem())) return true;
        // On its last use the tool disappears. Verify the same recipe returns a fresh one.
        var fresh = stack.copy();
        fresh.setDamageValue(0);
        var first = CraftPlanning.remainder(recipe, slot, fresh);
        return returned.isEmpty() && first.is(stack.getItem())
                && first.getDamageValue() >= stack.getMaxDamage() - stack.getDamageValue();
    }

    static boolean needsPlacement(BotPlayer bot, CraftingRecipe recipe) {
        for (var stack : bot.getInventory().items)
            if (wornTool(stack) && recipe.getIngredients().stream().anyMatch(i -> i.test(stack))) return true;
        for (var stack : Packs.contents(bot))
            if (wornTool(stack) && recipe.getIngredients().stream().anyMatch(i -> i.test(stack))) return true;
        return false;
    }

    /** Recipe-book autofill ignores damaged items. Place exact matched stacks with normal clicks. */
    static boolean place(BotPlayer bot, RecipeBookMenu<?, ?> menu, CraftingRecipe recipe) {
        var inputs = recipe.getIngredients();
        List<Predicate<ItemStack>> slots = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            int slot = i;
            var ingredient = inputs.get(i);
            if (!ingredient.isEmpty()) slots.add(s -> ingredient.test(s) && (plain(s) || InventoryHelper.usable(bot, s) && reusable(recipe, slot, s)));
        }
        var stacks = new ArrayList<ItemStack>();
        for (var stack : bot.getInventory().items) if (!stack.isEmpty()) stacks.add(stack);
        for (var stack : Packs.contents(bot)) if (!stack.isEmpty()) stacks.add(stack);
        stacks.sort(java.util.Comparator.comparing(RecipeSupplies::plain));
        int[] source = IngredientAllocation.match(slots, stacks, ItemStack::getCount);
        if (source == null) return false;
        var chosen = new ArrayList<ItemStack>();
        for (int index : source) chosen.add(stacks.get(index).copyWithCount(1));
        int width = CraftPlanning.gridWidth(recipe);
        for (int i = 0, j = 0; i < inputs.size(); i++) {
            if (inputs.get(i).isEmpty()) continue;
            var stack = chosen.get(j++);
            Predicate<ItemStack> match = s -> ItemStack.isSameItemSameComponents(s, stack);
            var from = Clicks.find(bot, menu, match);
            if (from == null) {
                if (Packs.fetch(bot, match, 1) == 0) {
                    var goods = Packs.goods(bot);
                    if (Packs.stow(bot, s -> goods.test(s) && chosen.stream().noneMatch(t -> t.is(s.getItem()))) == 0
                            || Packs.fetch(bot, match, 1) == 0) return false;
                }
                from = Clicks.find(bot, menu, match);
            }
            int target = 1 + i / width * menu.getGridWidth() + i % width;
            if (from == null || Clicks.move(bot, menu, from, menu.getSlot(target), 1) != 1) return false;
        }
        return true;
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
