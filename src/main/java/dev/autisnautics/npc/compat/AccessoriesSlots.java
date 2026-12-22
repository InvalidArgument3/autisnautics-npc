package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import io.wispforest.accessories.api.AccessoriesAPI;
import io.wispforest.accessories.api.AccessoriesCapability;
import io.wispforest.accessories.api.slot.SlotReference;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class AccessoriesSlots implements Wearables.Provider {
    // Accessories' screen shows the real armor slot where these would be, so armor put here looks deleted
    // and protects nothing. They are listed only while they hold something, to get it back out.
    private static final Set<String> ARMOR = Set.of("accessories:head", "accessories:chest",
        "accessories:legs", "accessories:feet");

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
                boolean armor = ARMOR.contains(name);
                for (int i = 0; i < stacks.getContainerSize(); i++)
                    if (!armor || !stacks.getItem(i).isEmpty())
                        out.add(new One(name, stacks, i, SlotReference.of(bot, name, i), !armor));
            });
            return out;
        });
    }

    private record One(String name, Container stacks, int index, SlotReference at, boolean accepts) implements Wearables.Slot {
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
            return accepts && index < stacks.getContainerSize() && AccessoriesAPI.canInsertIntoSlot(s, at);
        }

        @Override
        public boolean removable() {
            return get().isEmpty() || AccessoriesAPI.canUnequip(get(), at);
        }
    }
}
