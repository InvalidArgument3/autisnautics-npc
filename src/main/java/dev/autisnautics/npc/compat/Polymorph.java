package dev.autisnautics.npc.compat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;

/** Resolve a competing recipe only when the actual crafting grid matches our planned recipe. */
public final class Polymorph {
    private static Constructor<?> selection;
    private static Method handle;

    static void init() throws ReflectiveOperationException {
        Class<?> packet=Class.forName("com.illusivesoulworks.polymorph.common.network.client.CPacketPlayerRecipeSelection");
        selection=packet.getConstructor(ResourceLocation.class);
        handle=packet.getMethod("handle",packet,ServerPlayer.class);
    }

    public static void select(ServerPlayer player,RecipeBookMenu<?,?> menu,RecipeHolder<?> planned) {
        if(handle==null || menu!=player.containerMenu || !(planned.value() instanceof CraftingRecipe recipe)) return;
        var grid=new java.util.ArrayList<ItemStack>();
        int width=menu.getGridWidth(), height=menu.getGridHeight();
        for(int i=0;i<=width*height;i++)
            if(i!=menu.getResultSlotIndex()) grid.add(menu.getSlot(i).getItem().copy());
        if(!recipe.matches(CraftingInput.of(width,height,grid),player.level())) return;
        Compat.attempt("Polymorph",false,()->{
            handle.invoke(null,selection.newInstance(planned.id()),player);
            return true;
        });
    }
}
