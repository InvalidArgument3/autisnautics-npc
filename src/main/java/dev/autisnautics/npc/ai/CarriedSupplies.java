package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Plain supplies available to building and husbandry orders. */
public final class CarriedSupplies {
    private CarriedSupplies() {}

    private static boolean usable(ItemStack stack) {
        return RecipeSupplies.plain(stack) && !Packs.isPack(stack);
    }

    public static Map<Item,Integer> counts(BotPlayer bot) {
        var counts = new HashMap<Item,Integer>();
        for (var stack : bot.getInventory().items)
            if (usable(stack)) counts.merge(stack.getItem(),stack.getCount(),Integer::sum);
        for (var stack : Packs.contents(bot))
            if (usable(stack)) counts.merge(stack.getItem(),stack.getCount(),Integer::sum);
        return counts;
    }

    private static int carried(BotPlayer bot,Predicate<ItemStack> matches) {
        var items = bot.getInventory().items;
        for (int i=0;i<items.size();i++) {
            var stack = items.get(i);
            if (usable(stack) && matches.test(stack)) return i;
        }
        return -1;
    }

    static int slot(BotPlayer bot,Predicate<ItemStack> matches,java.util.function.IntSupplier needed) {
        int slot = carried(bot,matches);
        if (slot>=0) return slot;
        for (var stack : Packs.contents(bot)) {
            if (!usable(stack) || !matches.test(stack)) continue;
            int n = Math.min(stack.getMaxStackSize(),Math.max(1,needed.getAsInt()));
            if (Packs.retrieve(bot,stack,n)>0) return carried(bot,matches);
        }
        return -1;
    }
}
