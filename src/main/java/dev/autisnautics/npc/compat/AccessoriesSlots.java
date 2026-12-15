package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import io.wispforest.accessories.api.AccessoriesAPI;
import io.wispforest.accessories.api.AccessoriesCapability;
import io.wispforest.accessories.api.slot.SlotReference;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

final class AccessoriesSlots implements Wearables.Provider {
    static void init() throws ReflectiveOperationException {
        AccessoriesCapability.class.getMethod("getContainers");
        Wearables.PROVIDERS.add(new AccessoriesSlots());
    }

    @Override
    public List<Wearables.Slot> slots(BotPlayer bot) {
        return Compat.attempt("Accessories", List.of(), () -> {
            List<Wearables.Slot> out = new ArrayList<>();
            AccessoriesCapability cap = AccessoriesCapability.get(bot);
            if (cap == null) return out;
            cap.getContainers().forEach((name, c) -> {
                Container stacks = c.getAccessories();
                for (int i = 0; i < stacks.getContainerSize(); i++) out.add(new One(name, stacks, i, SlotReference.of(bot, name, i)));
            });
            return out;
        });
    }

    private record One(String name, Container stacks, int index, SlotReference at) implements Wearables.Slot {
        @Override
        public ItemStack get() {
            return index < stacks.getContainerSize() ? stacks.getItem(index) : ItemStack.EMPTY;
        }

        @Override
        public void set(ItemStack s) {
            if (index < stacks.getContainerSize()) stacks.setItem(index, s);
        }

        @Override
        public boolean fits(ItemStack s) {
            return index < stacks.getContainerSize() && AccessoriesAPI.canInsertIntoSlot(s, at);
        }

        @Override
        public boolean removable() {
            return get().isEmpty() || AccessoriesAPI.canUnequip(get(), at);
        }
    }
}
