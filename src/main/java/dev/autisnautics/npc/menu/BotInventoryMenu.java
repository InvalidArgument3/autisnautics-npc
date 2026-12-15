package dev.autisnautics.npc.menu;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The bot's whole player inventory in a 9x5 chest screen, so no client-side code is needed:
 * row 1 = helmet, chestplate, leggings, boots, offhand; rows 2-4 = main inventory; row 5 = hotbar.
 */
public class BotInventoryMenu extends AbstractContainerMenu {
    private static final int BOT_SLOTS = 45;
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private final BotPlayer bot;

    public BotInventoryMenu(int id, Inventory viewer, BotPlayer bot) {
        super(MenuType.GENERIC_9x5, id);
        this.bot = bot;
        View view = new View(bot);
        for (int row = 0; row < 5; row++) {
            for (int col = 0; col < 9; col++) {
                int i = row * 9 + col;
                addSlot(new BotSlot(view, i, 8 + col * 18, 18 + row * 18));
            }
        }
        int top = 18 + 5 * 18 + 13;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(viewer, col + row * 9 + 9, 8 + col * 18, top + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(viewer, col, 8 + col * 18, top + 58));
    }

    /** Menu slot index -> bot inventory index, or -1 for an unused cell. */
    static int map(int i) {
        if (i < 4) return 39 - i;        // armor: inventory 39 = head ... 36 = feet
        if (i == 4) return 40;           // offhand
        if (i < 9) return -1;
        if (i < 36) return i;            // main inventory 9..35
        return i - 36;                   // hotbar 0..8
    }

    @Override
    public boolean stillValid(Player player) {
        return bot.isAlive() && !bot.isRemoved() && player.level() == bot.level() && player.distanceToSqr(bot) < 12 * 12;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index < BOT_SLOTS) {
            if (!moveItemStackTo(stack, BOT_SLOTS, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            boolean moved = false;
            for (int a = 0; a < 4 && !moved; a++) {
                Slot armor = slots.get(a);
                if (!armor.hasItem() && armor.mayPlace(stack)) moved = moveItemStackTo(stack, a, a + 1, false);
            }
            if (!moved && !moveItemStackTo(stack, 9, BOT_SLOTS, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return copy;
    }

    private static final class BotSlot extends Slot {
        private final int target;
        private final BotPlayer bot;

        BotSlot(View view, int index, int x, int y) {
            super(view, index, x, y);
            this.target = map(index);
            this.bot = view.bot;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            if (target < 0) return false;
            if (target >= 36 && target <= 39) return stack.canEquip(ARMOR[39 - target], bot);
            return true;
        }

        @Override
        public boolean mayPickup(Player player) {
            return target >= 0;
        }

        @Override
        public int getMaxStackSize(ItemStack stack) {
            return target >= 36 && target <= 39 ? 1 : super.getMaxStackSize(stack);
        }

        @Override
        public boolean isActive() {
            return target >= 0;
        }
    }

    /** A live view of the bot's inventory in menu order. */
    private static final class View implements Container {
        final BotPlayer bot;

        View(BotPlayer bot) {
            this.bot = bot;
        }

        private Inventory inv() {
            return bot.getInventory();
        }

        @Override public int getContainerSize() { return BOT_SLOTS; }
        @Override public boolean isEmpty() { return inv().isEmpty(); }
        @Override public ItemStack getItem(int i) { int t = map(i); return t < 0 ? ItemStack.EMPTY : inv().getItem(t); }
        @Override public ItemStack removeItem(int i, int n) { int t = map(i); return t < 0 ? ItemStack.EMPTY : inv().removeItem(t, n); }
        @Override public ItemStack removeItemNoUpdate(int i) { int t = map(i); return t < 0 ? ItemStack.EMPTY : inv().removeItemNoUpdate(t); }
        @Override public void setItem(int i, ItemStack s) { int t = map(i); if (t >= 0) inv().setItem(t, s); }
        @Override public void setChanged() { inv().setChanged(); }
        @Override public boolean stillValid(Player p) { return bot.isAlive(); }
        @Override public void clearContent() { }
    }
}
