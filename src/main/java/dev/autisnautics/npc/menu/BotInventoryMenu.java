package dev.autisnautics.npc.menu;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Wearables;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * The bot's whole player inventory in a chest screen, so no client-side code is needed: row 1 = helmet, chestplate,
 * leggings, boots, offhand; rows 2-4 = main inventory; row 5 = hotbar. Slots other mods add for worn items come after
 * the offhand and, if there are more than four, in a sixth row. Cells without a slot show a grey pane.
 */
public class BotInventoryMenu extends AbstractContainerMenu {
    private static final int BASE = 45;
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private final BotPlayer bot;
    private final int botSlots;

    public static BotInventoryMenu open(int id, Inventory viewer, BotPlayer bot) {
        List<Wearables.Slot> worn = Wearables.slots(bot);
        return new BotInventoryMenu(id, viewer, bot, worn, worn.size() > 4);
    }

    private BotInventoryMenu(int id, Inventory viewer, BotPlayer bot, List<Wearables.Slot> worn, boolean sixth) {
        super(sixth ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x5, id);
        this.bot = bot;
        int rows = sixth ? 6 : 5;
        botSlots = rows * 9;
        if (worn.size() > 13) worn = fullFirst(worn);
        View view = new View(bot);
        for (int i = 0; i < botSlots; i++) {
            int x = 8 + i % 9 * 18, y = 18 + i / 9 * 18;
            int w = i >= 5 && i < 9 ? i - 5 : i >= BASE ? i - BASE + 4 : -1;
            if (w < 0) addSlot(new BotSlot(view, i, x, y));
            else if (w < worn.size()) addSlot(new WornSlot(worn.get(w), x, y));
            else addSlot(new Blank(x, y));
        }
        int top = 18 + rows * 18 + 13;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) addSlot(new Slot(viewer, col + row * 9 + 9, 8 + col * 18, top + row * 18));
        }
        for (int col = 0; col < 9; col++) addSlot(new Slot(viewer, col, 8 + col * 18, top + 58));
    }

    /** More slots than cells: those in use must be among the ones shown. */
    private static List<Wearables.Slot> fullFirst(List<Wearables.Slot> in) {
        List<Wearables.Slot> out = new ArrayList<>(in);
        out.sort((a, b) -> Boolean.compare(a.get().isEmpty(), b.get().isEmpty()));
        return out;
    }

    /** Menu slot index -> bot inventory index. */
    static int map(int i) {
        if (i < 4) return 39 - i;        // armor: inventory 39 = head ... 36 = feet
        if (i == 4) return 40;           // offhand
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
        if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index < botSlots) {
            if (!moveItemStackTo(stack, botSlots, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            boolean moved = false;
            for (int a = 0; a < botSlots && !moved; a++) { // what can be worn goes on
                Slot s = slots.get(a);
                boolean wear = a < 4 || s instanceof WornSlot;
                if (wear && !s.hasItem() && s.mayPlace(stack)) moved = moveItemStackTo(stack, a, a + 1, false);
            }
            if (!moved && !moveItemStackTo(stack, 9, BASE, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.set(stack);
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
            if (target >= 36 && target <= 39) return stack.canEquip(ARMOR[39 - target], bot);
            return true;
        }

        @Override
        public int getMaxStackSize(ItemStack stack) {
            return target >= 36 && target <= 39 ? 1 : super.getMaxStackSize(stack);
        }
    }

    /** A slot of Curios or Accessories. */
    private static final class WornSlot extends Slot {
        private final Wearables.Slot worn;

        WornSlot(Wearables.Slot worn, int x, int y) {
            super(new SimpleContainer(0), 0, x, y);
            this.worn = worn;
        }

        @Override public ItemStack getItem() { return worn.get(); }
        @Override public void set(ItemStack s) { worn.set(s); }
        @Override public void setChanged() { }
        @Override public boolean mayPlace(ItemStack s) { return worn.fits(s); }
        @Override public boolean mayPickup(Player p) { return worn.removable(); }
        @Override public int getMaxStackSize() { return 1; }
        @Override public int getMaxStackSize(ItemStack s) { return 1; }

        @Override
        public ItemStack remove(int n) {
            ItemStack left = worn.get().copy(); // set anew, so that the other mod notices
            ItemStack out = left.split(n);
            worn.set(left);
            return out;
        }
    }

    /** Nothing here; a pane shows that. */
    private static final class Blank extends Slot {
        private final ItemStack pane = new ItemStack(Items.GRAY_STAINED_GLASS_PANE);

        Blank(int x, int y) {
            super(new SimpleContainer(0), 0, x, y);
            pane.set(DataComponents.CUSTOM_NAME, Component.literal(" "));
        }

        @Override public ItemStack getItem() { return pane; }
        @Override public void set(ItemStack s) { }
        @Override public void setChanged() { }
        @Override public ItemStack remove(int n) { return ItemStack.EMPTY; }
        @Override public boolean mayPlace(ItemStack s) { return false; }
        @Override public boolean mayPickup(Player p) { return false; }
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

        @Override public int getContainerSize() { return BASE; }
        @Override public boolean isEmpty() { return inv().isEmpty(); }
        @Override public ItemStack getItem(int i) { return inv().getItem(map(i)); }
        @Override public ItemStack removeItem(int i, int n) { return inv().removeItem(map(i), n); }
        @Override public ItemStack removeItemNoUpdate(int i) { return inv().removeItemNoUpdate(map(i)); }
        @Override public void setItem(int i, ItemStack s) { inv().setItem(map(i), s); }
        @Override public void setChanged() { inv().setChanged(); }
        @Override public boolean stillValid(Player p) { return bot.isAlive(); }
        @Override public void clearContent() { }
    }
}
