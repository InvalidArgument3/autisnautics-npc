package dev.autisnautics.npc.compat;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.lang.reflect.Method;

/** IE's raw item capability has no slot filters. Follow the same category priority as its quick insertion. */
final class EngineeringToolbox implements IItemHandler {
    private final IItemHandler storage;
    private static Object[] categories;
    private static Method accepts;
    private static int[][] slots;

    EngineeringToolbox(IItemHandler storage) {
        this.storage = storage;
    }

    static void init() throws ReflectiveOperationException {
        Class<?> category = Class.forName("blusunrize.immersiveengineering.api.tool.ToolboxHandler$ToolboxCategory");
        categories = category.getEnumConstants();
        accepts = category.getMethod("accepts",ItemStack.class);
        Method getSlots = category.getMethod("getSlots");
        int[][] mapping = new int[categories.length][];
        for (int i = 0; i < categories.length; i++) mapping[i] = (int[]) getSlots.invoke(categories[i]);
        slots = mapping;
    }

    @Override public boolean isItemValid(int slot, ItemStack stack) {
        if (slots == null || !stack.canFitInsideContainerItems() || Packs.isPack(stack) || !storage.isItemValid(slot,stack)) return false;
        return Compat.attempt("Immersive Engineering toolbox",false,() -> {
            for (int i=0;i<categories.length;i++) {
                if (!(boolean)accepts.invoke(categories[i],stack)) continue;
                for (int allowed : slots[i]) if (allowed==slot) return true;
                return false;
            }
            return false;
        });
    }

    @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        return isItemValid(slot,stack) ? storage.insertItem(slot,stack,simulate) : stack;
    }
    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
        return storage.extractItem(slot,amount,simulate);
    }
    @Override public int getSlots() { return storage.getSlots(); }
    @Override public int getSlotLimit(int slot) { return storage.getSlotLimit(slot); }
    @Override public ItemStack getStackInSlot(int slot) { return storage.getStackInSlot(slot); }
}
