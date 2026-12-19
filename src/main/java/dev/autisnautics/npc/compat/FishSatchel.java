package dev.autisnautics.npc.compat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/** Tide stores a compact list of individual fish. Keep slot indices stable during a transfer. */
final class FishSatchel implements IItemHandler {
    private static final String NAME = "Tide fish satchel";
    private static Object key;
    private static Method read,write,items,accept;
    private static Constructor<?> contents;
    private static int capacity;
    private final ItemStack bag;
    private final ItemStack[] slots;

    static void init() throws ReflectiveOperationException {
        var type = Class.forName("com.li64.tide.data.item.SatchelContents");
        contents = type.getConstructor(List.class);
        items = type.getMethod("items");
        var api = Class.forName("com.li64.tide.data.ItemDataKey");
        read = api.getMethod("get",ItemStack.class);
        write = api.getMethod("set",ItemStack.class,Object.class);
        key = Class.forName("com.li64.tide.data.item.TideItemData").getField("SATCHEL_CONTENTS").get(null);
        accept = Class.forName("com.li64.tide.registries.items.FishSatchelItem").getMethod("canPutInSatchel",ItemStack.class);
        capacity = type.getField("MAX_STACKS").getInt(null);
    }

    static FishSatchel open(ItemStack bag) {
        return capacity==0 ? null : Compat.attempt(NAME,null,() -> new FishSatchel(bag));
    }

    private FishSatchel(ItemStack bag) throws ReflectiveOperationException {
        this.bag = bag;
        slots = new ItemStack[capacity];
        java.util.Arrays.fill(slots,ItemStack.EMPTY);
        var data = read.invoke(key,bag);
        if (data!=null) {
            int i = 0;
            for (var fish : (List<?>)items.invoke(data)) slots[i++] = ((ItemStack)fish).copy();
        }
    }

    private boolean replace(int slot,ItemStack value) {
        var next = slots.clone();
        next[slot] = value;
        return Compat.attempt(NAME,false,() -> {
            var list = java.util.Arrays.stream(next).filter(s -> !s.isEmpty()).toList();
            write.invoke(key,bag,contents.newInstance(list));
            slots[slot] = value;
            return true;
        });
    }

    public int getSlots() { return slots.length; }
    public int getSlotLimit(int slot) { return 1; }
    public ItemStack getStackInSlot(int slot) { return slots[slot]; }

    public boolean isItemValid(int slot,ItemStack stack) {
        return !stack.isEmpty() && stack.getItem().canFitInsideContainerItems()
            && Compat.attempt(NAME,false,() -> (boolean)accept.invoke(null,stack));
    }

    public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
        if (!slots[slot].isEmpty() || !isItemValid(slot,stack)) return stack;
        if (!simulate && !replace(slot,stack.copyWithCount(1))) return stack;
        return stack.copyWithCount(stack.getCount()-1);
    }

    public ItemStack extractItem(int slot,int amount,boolean simulate) {
        var old = slots[slot];
        if (old.isEmpty() || amount<=0) return ItemStack.EMPTY;
        int n = Math.min(old.getCount(),amount);
        if (!simulate && !replace(slot,old.copyWithCount(old.getCount()-n))) return ItemStack.EMPTY;
        return old.copyWithCount(n);
    }
}
