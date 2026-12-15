package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** The slots other mods add for worn items (Curios, Accessories), and putting things on and off in general. */
public final class Wearables {
    public interface Slot {
        String name();
        ItemStack get();
        void set(ItemStack stack);
        boolean fits(ItemStack stack);
        /** False for what cannot be taken off (a curse). */
        boolean removable();
    }

    interface Provider {
        List<Slot> slots(BotPlayer bot);
    }

    static final List<Provider> PROVIDERS = new ArrayList<>(2);
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private Wearables() {}

    public static List<Slot> slots(BotPlayer bot) {
        if (PROVIDERS.isEmpty()) return List.of();
        List<Slot> out = new ArrayList<>();
        for (Provider p : PROVIDERS) out.addAll(p.slots(bot));
        return out;
    }

    /** Put on matching items from the inventory wherever a slot is free. Returns what was put on. */
    public static List<ItemStack> equip(BotPlayer bot, Predicate<ItemStack> which) {
        List<ItemStack> on = new ArrayList<>();
        List<Slot> extra = slots(bot);
        Inventory inv = bot.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !which.test(s)) continue;
            boolean done = false;
            for (Slot slot : extra) { // first, so that a backpack leaves the chestplate its place
                if (!slot.get().isEmpty() || !slot.fits(s)) continue;
                on.add(s.copyWithCount(1));
                slot.set(s.split(1));
                done = true;
                break;
            }
            for (int a = 0; a < ARMOR.length && !done; a++) {
                if (!bot.getItemBySlot(ARMOR[a]).isEmpty() || !s.canEquip(ARMOR[a], bot)) continue;
                on.add(s.copyWithCount(1));
                bot.setItemSlot(ARMOR[a], s.split(1));
                done = true;
            }
            if (done && s.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
        }
        return on;
    }

    /** Take matching worn items off, as far as there is room. Returns what came off. */
    public static List<ItemStack> unequip(BotPlayer bot, Predicate<ItemStack> which) {
        List<ItemStack> off = new ArrayList<>();
        Inventory inv = bot.getInventory();
        for (EquipmentSlot a : ARMOR) {
            ItemStack s = bot.getItemBySlot(a);
            if (s.isEmpty() || !which.test(s) || inv.getFreeSlot() < 0
                || net.minecraft.world.item.enchantment.EnchantmentHelper.has(s, net.minecraft.world.item.enchantment.EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE)) continue;
            bot.setItemSlot(a, ItemStack.EMPTY);
            inv.add(s.copy());
            off.add(s);
        }
        for (Slot slot : slots(bot)) {
            ItemStack s = slot.get();
            if (s.isEmpty() || !which.test(s) || inv.getFreeSlot() < 0 || !slot.removable()) continue;
            ItemStack copy = s.copy();
            slot.set(ItemStack.EMPTY);
            off.add(copy.copy());
            inv.add(copy);
        }
        return off;
    }
}
