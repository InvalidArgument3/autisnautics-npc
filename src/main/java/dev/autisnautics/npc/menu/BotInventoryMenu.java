package dev.autisnautics.npc.menu;

import com.mojang.datafixers.util.Pair;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Wearables;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Custom container menu for a BotPlayer's inventory, armor, offhand, and wearable slots.
 * Slot indices: 0..3 = armor (head..feet), 4 = offhand, 5..8 = extra wearables/blank,
 * 9..35 = main inventory, 36..44 = hotbar (36 = mainhand), 45..53 = overflow wearables (if >4).
 */
public class BotInventoryMenu extends AbstractContainerMenu {
    private static final int BASE = 45;
    private static final EquipmentSlot[] ARMOR = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final ResourceLocation[] ARMOR_ICONS = {
        InventoryMenu.EMPTY_ARMOR_SLOT_HELMET,
        InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE,
        InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS,
        InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS
    };

    public static final int GRID_X = 86;
    public static final int GUI_WIDTH = 256;

    @Nullable
    private final BotPlayer bot;
    private final int botEntityId;
    private final UUID botUuid;
    private final Component botName;
    private final int botSlots;
    private final String[] accessories = new String[13];

    public int playerTop() { return sixth ? 149 : 131; }
    public int bagTop() { return sixth ? 65 : 47; }

    public String slotLabel(int i) {
        if (i<0 || i>=slots.size()) return "";
        if (i<5) return switch (i) {
            case 0 -> "Helmet";
            case 1 -> "Chest armor or harness";
            case 2 -> "Leggings";
            case 3 -> "Boots";
            default -> "Offhand";
        };
        if (i>=botSlots) return i<botSlots+27 ? "Your inventory" : "Your hotbar";
        if (i>=9 && i<BASE) return i<36 ? "Bot inventory" : "Bot hotbar";
        String name=accessories[i<9 ? i-5 : i-BASE+4];
        if (name==null) return "Accessory slot unavailable";
        return "Accessory · " + name.replace('_',' ');
    }
    private final boolean sixth;

    private int healthTimes10;
    private int maxHealthTimes10 = 200;
    private int armorValue;
    private int hungerValue = 20;
    private int orderOrdinal = -1;

    public static BotInventoryMenu open(int id, Inventory viewer, BotPlayer bot) {
        List<Wearables.Slot> worn = Wearables.slots(bot);
        return new BotInventoryMenu(id, viewer, bot, bot.getId(), bot.getUUID(), bot.getName(), worn, worn.size() > 4);
    }

    public static BotInventoryMenu fromNetwork(int id, Inventory viewer, RegistryFriendlyByteBuf buf) {
        int entityId = buf.readVarInt();
        UUID uuid = buf.readUUID();
        Component name = net.minecraft.network.chat.ComponentSerialization.STREAM_CODEC.decode(buf);
        int wornCount = buf.readVarInt();
        boolean sixth = wornCount > 4;
        var menu = new BotInventoryMenu(id, viewer, null, entityId, uuid, name, null, sixth, wornCount);
        for (int i=0; i<Math.min(wornCount,13); i++) menu.accessories[i]=buf.readUtf();
        return menu;
    }

    public static void writeExtraData(RegistryFriendlyByteBuf buf, BotPlayer bot) {
        buf.writeVarInt(bot.getId());
        buf.writeUUID(bot.getUUID());
        net.minecraft.network.chat.ComponentSerialization.STREAM_CODEC.encode(buf, bot.getName());
        var worn=Wearables.slots(bot);
        if (worn.size()>13) worn=fullFirst(worn);
        buf.writeVarInt(worn.size());
        for (int i=0;i<Math.min(worn.size(),13);i++) buf.writeUtf(worn.get(i).name());
    }

    private BotInventoryMenu(int id, Inventory viewer, @Nullable BotPlayer bot, int entityId, UUID uuid,
                             Component name, @Nullable List<Wearables.Slot> worn, boolean sixth) {
        this(id, viewer, bot, entityId, uuid, name, worn, sixth, worn != null ? worn.size() : 0);
    }

    private BotInventoryMenu(int id, Inventory viewer, @Nullable BotPlayer bot, int entityId, UUID uuid,
                             Component name, @Nullable List<Wearables.Slot> worn, boolean sixth, int wornCount) {
        super(NpcMod.BOT_INVENTORY.get(), id);
        this.bot = bot;
        this.botEntityId = entityId;
        this.botUuid = uuid;
        this.botName = name;
        this.sixth = sixth;
        int rows = sixth ? 6 : 5;
        this.botSlots = rows * 9;

        if (worn != null && worn.size() > 13) worn = fullFirst(worn);
        if (worn!=null) for (int i=0;i<Math.min(worn.size(),13);i++) accessories[i]=worn.get(i).name();
        Container view = bot != null ? new View(bot) : new SimpleContainer(BASE);

        for (int i = 0; i < botSlots; i++) {
            int col = i % 9;
            int row = i / 9;
            int x = GRID_X + col * 18;
            int y;
            if (row == 0) y = 18;
            else if (row <= 3) y = bagTop() + (row - 1) * 18;
            else if (row == 4) y = bagTop() + 56;
            else y = 36;

            int w = i >= 5 && i < 9 ? i - 5 : i >= BASE ? i - BASE + 4 : -1;
            if (w < 0) {
                addSlot(new BotSlot(view, i, x, y, bot));
            } else if (w < wornCount) {
                if (worn != null) addSlot(new WornSlot(worn.get(w), x, y));
                else addSlot(new ClientWornSlot(x, y));
            } else {
                addSlot(new Blank(x, y));
            }
        }

        int top = playerTop();
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(viewer, col + row * 9 + 9, GRID_X + col * 18, top + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(viewer, col, GRID_X + col * 18, top + 58));
        }

        addDataSlot(new DataSlot() {
            @Override public int get() { return bot != null ? Math.round(bot.getHealth() * 10f) : healthTimes10; }
            @Override public void set(int v) { healthTimes10 = v; }
        });
        addDataSlot(new DataSlot() {
            @Override public int get() { return bot != null ? Math.round(bot.getMaxHealth() * 10f) : maxHealthTimes10; }
            @Override public void set(int v) { maxHealthTimes10 = v; }
        });
        addDataSlot(new DataSlot() {
            @Override public int get() { return bot != null ? bot.getArmorValue() : armorValue; }
            @Override public void set(int v) { armorValue = v; }
        });
        addDataSlot(new DataSlot() {
            @Override public int get() { return bot != null ? bot.getFoodData().getFoodLevel() : hungerValue; }
            @Override public void set(int v) { hungerValue = v; }
        });
        addDataSlot(new DataSlot() {
            @Override public int get() {
                if (bot == null) return orderOrdinal;
                return bot.record != null && bot.record.order != null ? bot.record.order.type.ordinal() : -1;
            }
            @Override public void set(int v) { orderOrdinal = v; }
        });
    }

    public int getBotEntityId() { return botEntityId; }
    public UUID getBotUuid() { return botUuid; }
    public Component getBotName() { return botName; }
    public boolean hasSixthRow() { return sixth; }
    public float getBotHealth() { return healthTimes10 / 10f; }
    public float getBotMaxHealth() { return Math.max(1f, maxHealthTimes10 / 10f); }
    public int getBotArmor() { return armorValue; }
    public int getBotHunger() { return hungerValue; }

    public String getOrderLabel() {
        Order.Type[] types = Order.Type.values();
        if (orderOrdinal >= 0 && orderOrdinal < types.length) return types[orderOrdinal].name();
        return "IDLE";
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
        if (bot == null) return true;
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
        private final int menuIndex;
        private final int target;
        @Nullable private final BotPlayer bot;

        BotSlot(Container view, int index, int x, int y, @Nullable BotPlayer bot) {
            super(view, index, x, y);
            this.menuIndex = index;
            this.target = map(index);
            this.bot = bot;
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            if (target >= 36 && target <= 39) {
                return bot == null || stack.canEquip(ARMOR[39 - target], bot);
            }
            return true;
        }

        @Override
        public int getMaxStackSize(ItemStack stack) {
            return target >= 36 && target <= 39 ? 1 : super.getMaxStackSize(stack);
        }

        @Override
        @Nullable
        public Pair<ResourceLocation, ResourceLocation> getNoItemIcon() {
            if (menuIndex >= 0 && menuIndex < 4) {
                return Pair.of(InventoryMenu.BLOCK_ATLAS, ARMOR_ICONS[menuIndex]);
            }
            if (menuIndex == 4) {
                return Pair.of(InventoryMenu.BLOCK_ATLAS, InventoryMenu.EMPTY_ARMOR_SLOT_SHIELD);
            }
            return super.getNoItemIcon();
        }
    }

    /** Client-side placeholder for a Curios/Accessories slot. */
    private static final class ClientWornSlot extends Slot {
        ClientWornSlot(int x, int y) {
            super(new SimpleContainer(1), 0, x, y);
        }

        @Override public int getMaxStackSize() { return 1; }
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
