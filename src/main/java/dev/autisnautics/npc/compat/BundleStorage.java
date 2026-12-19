package dev.autisnautics.npc.compat;

import java.util.ArrayList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.neoforged.neoforge.items.IItemHandler;

/** The final virtual slot accepts new types. Minecraft computes the shared weight limit. */
record BundleStorage(ItemStack bundle) implements IItemHandler {
    private BundleContents contents() {
        return bundle.getOrDefault(DataComponents.BUNDLE_CONTENTS,BundleContents.EMPTY);
    }

    public int getSlots() { return contents().size()+1; }
    public int getSlotLimit(int slot) { return 64; }

    public ItemStack getStackInSlot(int slot) {
        var data = contents();
        return slot<data.size() ? data.getItemUnsafe(slot).copy() : ItemStack.EMPTY;
    }

    public boolean isItemValid(int slot,ItemStack stack) {
        if (stack.isEmpty() || Packs.isPack(stack) || !stack.canFitInsideContainerItems()) return false;
        var old = getStackInSlot(slot);
        return old.isEmpty() || ItemStack.isSameItemSameComponents(old,stack);
    }

    public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
        if (!isItemValid(slot,stack)) return stack;
        var next = new BundleContents.Mutable(contents());
        var rest = stack.copy();
        if (next.tryInsert(rest)<=0) return stack;
        if (!simulate) bundle.set(DataComponents.BUNDLE_CONTENTS,next.toImmutable());
        return rest;
    }

    public ItemStack extractItem(int slot,int amount,boolean simulate) {
        var data = contents();
        if (amount<=0 || slot>=data.size()) return ItemStack.EMPTY;
        var items = new ArrayList<>(data.itemCopyStream().toList());
        var out = items.get(slot).split(amount);
        if (!simulate) {
            if (items.get(slot).isEmpty()) items.remove(slot);
            bundle.set(DataComponents.BUNDLE_CONTENTS,new BundleContents(items));
        }
        return out;
    }
}
