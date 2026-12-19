package dev.autisnautics.npc.compat;

import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.neoforge.items.ItemStackHandler;

/** Fixed slots stored on portable items with mod-specific filters. */
final class SpecialtyBag extends ItemStackHandler {
    private final ItemStack bag;
    private final DataComponentType<ItemContainerContents> storage;
    private final Predicate<ItemStack> accepts;

    static SpecialtyBag open(ItemStack bag,boolean focus) {
        return Compat.attempt(focus ? "Focus pouch" : "Cassette bag",null,() -> {
            if (focus) {
                var components = Class.forName("com.leclowndu93150.thaumaturge.registry.TTDataComponents");
                var check = Class.forName("com.leclowndu93150.thaumaturge.content.spell.item.FocusItems")
                    .getMethod("isFocus",ItemStack.class);
                return new SpecialtyBag(18,bag,component(components,"POUCH_CONTENTS"),
                    s -> Compat.attempt("Focus filter",false,() -> (boolean)check.invoke(null,s)));
            }
            var components = Class.forName("com.palm1.analogaudio.registry.ModDataComponents");
            DataComponentType<?> tape = component(components,"CASSETTE_DATA");
            return new SpecialtyBag(18,bag,component(components,"BAG_CONTENTS"),s -> s.has(tape));
        });
    }

    static SpecialtyBag sack(ItemStack bag,dev.autisnautics.npc.bot.BotPlayer bot) {
        return Compat.attempt("Supplementaries sack",null,() -> {
            String root = "net.mehvahdjukaar.supplementaries.";
            var registry = Class.forName(root+"reg.ModComponents");
            var owner = bag.get(component(registry,"SAFE_OWNER"));
            if (owner!=null && !(boolean)owner.getClass().getMethod("canPlayerOpen",net.minecraft.world.entity.player.Player.class)
                    .invoke(owner,bot)) return null;
            var tile = Class.forName(root+"common.block.tiles.SackBlockTile");
            int size = (int)tile.getMethod("getUnlockedSlots").invoke(null);
            var check = Class.forName(root+"common.utils.MiscUtils")
                .getMethod("isAllowedInShulker",ItemStack.class,net.minecraft.world.level.Level.class);
            return new SpecialtyBag(size,bag,net.minecraft.core.component.DataComponents.CONTAINER,
                s -> Compat.attempt("Sack filter",false,() -> (boolean)check.invoke(null,s,bot.level())));
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> DataComponentType<T> component(Class<?> registry,String name) throws ReflectiveOperationException {
        return (DataComponentType<T>)((Supplier<?>)registry.getField(name).get(null)).get();
    }

    private SpecialtyBag(int size,ItemStack bag,DataComponentType<ItemContainerContents> storage,Predicate<ItemStack> accepts) {
        super(size);
        this.bag = bag;
        this.storage = storage;
        this.accepts = accepts;
        var contents = bag.getOrDefault(storage,ItemContainerContents.EMPTY);
        if (contents.getSlots()>getSlots()) throw new IllegalStateException("Unsupported bag size");
        contents.copyInto(stacks);
    }

    @Override public boolean isItemValid(int slot,ItemStack stack) {
        return !stack.isEmpty() && !Packs.isPack(stack) && accepts.test(stack);
    }

    @Override protected void onContentsChanged(int slot) {
        var contents = ItemContainerContents.fromItems(stacks);
        if (storage==net.minecraft.core.component.DataComponents.CONTAINER && contents.getSlots()==0) bag.remove(storage);
        else bag.set(storage,contents);
    }
}
