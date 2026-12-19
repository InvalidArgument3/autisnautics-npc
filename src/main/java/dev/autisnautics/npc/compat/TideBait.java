package dev.autisnautics.npc.compat;

import java.lang.reflect.Method;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Restrict automatic bait loading to dedicated bait items, leaving food and crops alone. */
public final class TideBait {
    private static final TagKey<Item> BAIT = TagKey.create(Registries.ITEM,ResourceLocation.parse("tide:bait_items"));
    private static Class<?> rod;
    private static Method hasBait, isBait;

    private TideBait() {}

    static void init() throws ReflectiveOperationException {
        var utils=Class.forName("com.li64.tide.util.BaitUtils");
        hasBait=utils.getMethod("hasBait",ItemStack.class);
        isBait=utils.getMethod("isBait",ItemStack.class);
        rod=Class.forName("com.li64.tide.registries.items.TideFishingRodItem");
    }

    public static boolean empty(ItemStack stack) {
        return rod!=null && rod.isInstance(stack.getItem())
                && Compat.attempt("Tide rod bait",false,() -> !(boolean)hasBait.invoke(null,stack));
    }

    public static boolean accepts(ItemStack stack) {
        return stack.is(BAIT) && Compat.attempt("Tide bait",false,() -> (boolean)isBait.invoke(null,stack));
    }
}
