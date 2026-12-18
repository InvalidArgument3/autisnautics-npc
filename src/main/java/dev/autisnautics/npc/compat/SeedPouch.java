package dev.autisnautics.npc.compat;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/** Quark stores a one-item sample and a separate bulk count. */
record SeedPouch(ItemStack pouch) implements IItemHandler {
    private static final String NAME = "Quark seed pouch";

    private Object read() throws ReflectiveOperationException {
        return pouch.getItem().getClass().getMethod("getContents", ItemStack.class).invoke(null,pouch);
    }

    private void save(Object data) throws ReflectiveOperationException {
        data.getClass().getMethod("writeToStack",ItemStack.class).invoke(data,pouch);
    }

    public int getSlots() { return 1; }

    public int getSlotLimit(int slot) {
        return Compat.attempt(NAME,0,() -> Class.forName(
            "org.violetmoon.quark.content.tools.module.SeedPouchModule").getField("maxItems").getInt(null));
    }

    public ItemStack getStackInSlot(int slot) {
        return Compat.attempt(NAME,ItemStack.EMPTY,() -> {
            var data = read();
            int count = (int)data.getClass().getMethod("getCount").invoke(data);
            if (count <= 0) return ItemStack.EMPTY;
            return ((ItemStack)data.getClass().getMethod("getContents").invoke(data)).copyWithCount(count);
        });
    }

    public boolean isItemValid(int slot,ItemStack stack) {
        return !stack.isEmpty() && Compat.attempt(NAME,false,() -> {
            var data = read();
            return (boolean)data.getClass().getMethod("canFit",ItemStack.class).invoke(data,stack);
        });
    }

    public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
        if (stack.isEmpty()) return stack;
        return Compat.attempt(NAME,stack,() -> {
            var data = read();
            var rest = stack.copy();
            if (!(boolean)data.getClass().getMethod("absorb",ItemStack.class).invoke(data,rest)) return stack;
            if (!simulate) save(data);
            return rest;
        });
    }

    public ItemStack extractItem(int slot,int amount,boolean simulate) {
        if (amount <= 0) return ItemStack.EMPTY;
        return Compat.attempt(NAME,ItemStack.EMPTY,() -> {
            var data = read();
            var sample = (ItemStack)data.getClass().getMethod("getContents").invoke(data);
            if (sample.isEmpty()) return ItemStack.EMPTY;
            var out = (ItemStack)data.getClass().getMethod("split",int.class).invoke(data,Math.min(amount,sample.getMaxStackSize()));
            if (!simulate && !out.isEmpty()) save(data);
            return out;
        });
    }
}
