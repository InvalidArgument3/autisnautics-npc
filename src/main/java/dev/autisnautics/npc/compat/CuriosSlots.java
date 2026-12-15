package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.item.ItemStack;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.SlotContext;
import top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler;

import java.util.ArrayList;
import java.util.List;

final class CuriosSlots implements Wearables.Provider {
    static void init() throws ReflectiveOperationException {
        CuriosApi.class.getMethod("getCuriosInventory", net.minecraft.world.entity.LivingEntity.class);
        Wearables.PROVIDERS.add(new CuriosSlots());
    }

    @Override
    public List<Wearables.Slot> slots(BotPlayer bot) {
        return Compat.attempt("Curios", List.of(), () -> {
            List<Wearables.Slot> out = new ArrayList<>();
            CuriosApi.getCuriosInventory(bot).ifPresent(inv -> inv.getCurios().forEach((id, h) -> {
                for (int i = 0; i < h.getSlots(); i++) out.add(new One(new SlotContext(id, bot, i, false, true), h.getStacks()));
            }));
            return out;
        });
    }

    private record One(SlotContext at, IDynamicStackHandler stacks) implements Wearables.Slot {
        @Override
        public String name() {
            return at.identifier();
        }

        @Override
        public ItemStack get() {
            return at.index() < stacks.getSlots() ? stacks.getStackInSlot(at.index()) : ItemStack.EMPTY;
        }

        @Override
        public void set(ItemStack s) {
            if (at.index() < stacks.getSlots()) stacks.setStackInSlot(at.index(), s);
        }

        @Override
        public boolean fits(ItemStack s) {
            return at.index() < stacks.getSlots() && CuriosApi.isStackValid(at, s) && CuriosApi.getCurio(s).map(c -> c.canEquip(at)).orElse(true);
        }

        @Override
        public boolean removable() {
            return CuriosApi.getCurio(get()).map(c -> c.canUnequip(at)).orElse(true);
        }
    }
}
