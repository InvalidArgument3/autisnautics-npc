package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;

/** Roots stores pouch contents on the stack and enforces the filters in its menu slots. */
final class RootsStorage extends InvWrapper {
    private static final Map<String,Constructor<?>> types = new HashMap<>();
    private final Slot[] slots;

    static void init() throws ReflectiveOperationException {
        for (String kind : new String[]{"herb","component","sylvan","apothecary"}) {
            String name = Character.toUpperCase(kind.charAt(0))+kind.substring(1);
            types.put(kind+"_pouch",Class.forName("mysticmods.roots.inventory.pouch."+kind+"."+name+"PouchMenu")
                .getConstructor(ItemStack.class));
        }
        types.put("wildwood_quiver",Class.forName("mysticmods.roots.inventory.quiver.QuiverMenu").getConstructor(ItemStack.class));
    }

    static IItemHandler open(BotPlayer bot,String id,ItemStack stack) {
        var type = types.get(id);
        if (type == null) return null;
        return Compat.attempt("Roots "+id,null,() -> new RootsStorage(bot,(Container)type.newInstance(stack)));
    }

    private RootsStorage(BotPlayer bot,Container storage) {
        super(storage);
        slots = new Slot[storage.getContainerSize()];
        var menu = ((MenuProvider)storage).createMenu(0,bot.getInventory(),bot);
        for (Slot slot : menu.slots) if (slot.container==storage) slots[slot.getContainerSlot()] = slot;
    }

    @Override public boolean isItemValid(int index,ItemStack stack) {
        return slots[index]!=null && !Packs.isPack(stack) && slots[index].mayPlace(stack) && super.isItemValid(index,stack);
    }

    @Override public ItemStack insertItem(int index,ItemStack stack,boolean simulate) {
        return isItemValid(index,stack) ? super.insertItem(index,stack,simulate) : stack;
    }

    @Override public ItemStack extractItem(int index,int amount,boolean simulate) {
        return slots[index]==null ? ItemStack.EMPTY : super.extractItem(index,amount,simulate);
    }
}
