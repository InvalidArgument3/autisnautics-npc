package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.EntityCapability;
import net.neoforged.neoforge.items.IItemHandler;

/** The Antique Book Bag opens a player inventory. Its menu adds a book filter to the raw handler. */
record AntiqueBooks(IItemHandler books) implements IItemHandler {
    private static Object capability;
    private static Method get, inventory, isBook;

    static void init() throws ReflectiveOperationException {
        var registry = Class.forName("auviotre.enigmatic.legacy.registries.EnigmaticCapability");
        capability = registry.getField("ANTIQUE_BAG_INVENTORY").get(null);
        inventory = Class.forName("auviotre.enigmatic.legacy.contents.capability.IAntiqueBagHandler").getMethod("getInventory");
        isBook = Class.forName("auviotre.enigmatic.legacy.contents.item.legacy.AntiqueBag").getMethod("isBook",ItemStack.class);
        get = registry.getMethod("get",LivingEntity.class,EntityCapability.class);
    }

    static IItemHandler open(BotPlayer bot) {
        if (get == null) return null;
        return Compat.attempt("Antique Book Bag",null,() -> {
            var bag = (Optional<?>)get.invoke(null,bot,capability);
            return bag.isEmpty() ? null : new AntiqueBooks((IItemHandler)inventory.invoke(bag.get()));
        });
    }

    public int getSlots() { return books.getSlots(); }
    public int getSlotLimit(int slot) { return books.getSlotLimit(slot); }
    public ItemStack getStackInSlot(int slot) { return books.getStackInSlot(slot); }
    public boolean isItemValid(int slot,ItemStack stack) {
        return !stack.isEmpty() && !Packs.isPack(stack) && books.isItemValid(slot,stack)
            && Compat.attempt("Antique book filter",false,() -> (boolean)isBook.invoke(null,stack));
    }
    public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
        return isItemValid(slot,stack) ? books.insertItem(slot,stack,simulate) : stack;
    }
    public ItemStack extractItem(int slot,int count,boolean simulate) {
        return books.extractItem(slot,count,simulate);
    }
}
