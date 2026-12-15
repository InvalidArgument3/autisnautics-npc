package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Backpacks a bot wears or carries, through the item-handler capability the backpack item offers, so its own rules
 * (filters, stack upgrades) apply. Which items count is the item tag autisnautics_npc:backpacks.
 */
public final class Packs {
    private static final String NAME = "Sophisticated Backpacks";

    private Packs() {}

    /** A Sophisticated backpack has no storage until it is first opened. This opens it. */
    @Nullable private static MethodHandle wrapperOf, inventoryOf;

    static void init() throws ReflectiveOperationException {
        Class<?> wrapper = Class.forName("net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.BackpackWrapper");
        MethodHandles.Lookup l = MethodHandles.publicLookup();
        wrapperOf = l.unreflect(wrapper.getMethod("fromStack", ItemStack.class));
        inventoryOf = l.unreflect(Class.forName("net.p3pp3rf1y.sophisticatedcore.api.IStorageWrapper").getMethod("getInventoryHandler"));
    }

    public static boolean isPack(ItemStack s) {
        return !s.isEmpty() && s.is(NpcTags.BACKPACKS);
    }

    @Nullable
    private static IItemHandler open(ItemStack pack) {
        IItemHandler h = pack.getCapability(Capabilities.ItemHandler.ITEM);
        if ((h == null || h.getSlots() == 0) && wrapperOf != null && pack.getItem().getClass().getName().startsWith("net.p3pp3rf1y.")) {
            Compat.attempt(NAME, null, () -> {
                try {
                    return inventoryOf.invoke(wrapperOf.invoke(pack));
                } catch (Exception | Error e) {
                    throw e;
                } catch (Throwable t) {
                    throw new IllegalStateException(t);
                }
            });
            h = pack.getCapability(Capabilities.ItemHandler.ITEM);
        }
        return h;
    }

    /** Worn ones first. */
    private static List<IItemHandler> all(BotPlayer bot) {
        List<IItemHandler> out = new ArrayList<>(1);
        add(out, bot.getItemBySlot(EquipmentSlot.CHEST));
        for (Wearables.Slot s : Wearables.slots(bot)) add(out, s.get());
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) add(out, bot.getInventory().getItem(i));
        return out;
    }

    private static void add(List<IItemHandler> out, ItemStack s) {
        if (!isPack(s)) return;
        IItemHandler h = open(s);
        if (h != null && h.getSlots() > 0) out.add(h);
    }

    public static boolean has(BotPlayer bot) {
        return !all(bot).isEmpty();
    }

    /** Every stack in the bot's backpacks; not to be changed. */
    public static List<ItemStack> contents(BotPlayer bot) {
        List<ItemStack> out = new ArrayList<>();
        for (IItemHandler h : all(bot)) {
            for (int i = 0; i < h.getSlots(); i++) if (!h.getStackInSlot(i).isEmpty()) out.add(h.getStackInSlot(i));
        }
        return out;
    }

    /** Put matching items from the inventory away. Returns how many were moved. */
    public static int stow(BotPlayer bot, Predicate<ItemStack> which) {
        List<IItemHandler> packs = all(bot);
        Inventory inv = bot.getInventory();
        int moved = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || isPack(s) || !which.test(s)) continue;
            ItemStack rest = s;
            for (IItemHandler h : packs) {
                rest = ItemHandlerHelper.insertItemStacked(h, rest, false);
                if (rest.isEmpty()) break;
            }
            moved += s.getCount() - rest.getCount();
            if (rest.getCount() != s.getCount()) inv.setItem(i, rest);
        }
        return moved;
    }

    /** Take up to {@code n} matching items out into the inventory. Returns how many were moved. */
    public static int fetch(BotPlayer bot, Predicate<ItemStack> which, int n) {
        int got = 0;
        for (IItemHandler h : all(bot)) {
            for (int i = 0; i < h.getSlots() && got < n; i++) {
                ItemStack in = h.getStackInSlot(i);
                if (in.isEmpty() || !which.test(in)) continue;
                int room = room(bot.getInventory(), in);
                ItemStack out = h.extractItem(i, Math.min(n - got, Math.min(room, in.getMaxStackSize())), false);
                if (out.isEmpty()) continue;
                got += out.getCount();
                bot.getInventory().placeItemBackInInventory(out);
                i--; // more of the same may be left in a big slot
            }
        }
        return got;
    }

    private static int room(Inventory inv, ItemStack s) {
        int room = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            ItemStack in = inv.getItem(i);
            if (in.isEmpty()) room += s.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(in, s)) room += Math.max(0, in.getMaxStackSize() - in.getCount());
        }
        return room;
    }

    /** Full hands on the job: put away what is not gear or food. True if a slot came free. */
    public static boolean stowExtra(BotPlayer bot) {
        return stow(bot, goods(bot)) > 0 && bot.getInventory().getFreeSlot() >= 0;
    }

    /** What to put away without being told: goods, except the stack it climbs and bridges with. */
    public static Predicate<ItemStack> goods(BotPlayer bot) {
        int slot = InventoryHelper.scaffoldSlot(bot);
        ItemStack keep = slot < 0 ? null : bot.getInventory().getItem(slot);
        return s -> s != keep && isGoods(s);
    }

    /** Things to haul, as opposed to what a bot works, fights and lives with. */
    public static boolean isGoods(ItemStack s) {
        return !s.isDamageableItem() && s.get(DataComponents.FOOD) == null && !isPack(s);
    }
}
