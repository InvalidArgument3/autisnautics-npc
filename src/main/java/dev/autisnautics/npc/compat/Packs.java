package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.bot.BotPlayer;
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
        return !s.isEmpty() && (s.is(NpcTags.BACKPACKS) || s.getItem() instanceof net.minecraft.world.item.BundleItem);
    }

    @Nullable
    private static IItemHandler open(BotPlayer bot,ItemStack pack) {
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(pack.getItem());
        if (id.toString().equals("enigmaticlegacyplus:antique_bag")) return AntiqueBooks.open(bot);
        if (id.getNamespace().equals("roots")) return RootsStorage.open(bot,id.getPath(),pack);
        if (pack.getItem() instanceof net.minecraft.world.item.BundleItem) return new BundleStorage(pack);
        if (id.toString().equals("supplementaries:sack")) {
            if (pack.getCount()!=1 || pack.has(net.minecraft.core.component.DataComponents.CONTAINER_LOOT)
                    || pack.has(net.minecraft.core.component.DataComponents.LOCK)) return null;
            return SpecialtyBag.sack(pack,bot);
        }
        if (id.toString().equals("analogaudio:cassette_bag")) return SpecialtyBag.open(pack,false);
        if (id.toString().equals("thaumaturge:focus_pouch")) return SpecialtyBag.open(pack,true);
        if (id.toString().equals("tide:fish_satchel")) return FishSatchel.open(pack);
        if (id.toString().equals("quark:seed_pouch")) return new SeedPouch(pack);
        if (id.toString().equals("quark:backpack")) {
            if (bot.getItemBySlot(EquipmentSlot.CHEST)!=pack) return null;
            return Compat.attempt("Quark backpack",null,() -> (IItemHandler)Class.forName(
                "org.violetmoon.quark.addons.oddities.inventory.BackpackItemHandler").getConstructor(ItemStack.class).newInstance(pack));
        }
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
        if (h != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(pack.getItem())
                .toString().equals("immersiveengineering:toolbox")) {
            return new EngineeringToolbox(h);
        }
        return h;
    }

    /** Worn ones first. */
    static List<IItemHandler> all(BotPlayer bot) {
        List<IItemHandler> out = new ArrayList<>(1);
        add(bot,out, bot.getItemBySlot(EquipmentSlot.CHEST));
        for (Wearables.Slot s : Wearables.slots(bot)) add(bot,out, s.get());
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) add(bot,out, bot.getInventory().getItem(i));
        HarnessStorage.add(bot,out);
        return out;
    }

    private static void add(BotPlayer bot,List<IItemHandler> out, ItemStack s) {
        if (!isPack(s)) return;
        IItemHandler h = open(bot,s);
        if (h instanceof AntiqueBooks && out.stream().anyMatch(AntiqueBooks.class::isInstance)) return;
        if (h != null && h.getSlots() > 0) out.add(h);
    }

    /** Keep pre-existing food in the inventory and leave non-fish loot alone. */
    public static void stowCatch(BotPlayer bot,ItemStack caught,int count) {
        if (count<=0) return;
        var inv = bot.getInventory();
        for (var handler : all(bot)) {
            if (!(handler instanceof FishSatchel) || !handler.isItemValid(0,caught)) continue;
            for (var stack : inv.items) {
                if (!ItemStack.isSameItemSameComponents(stack,caught)) continue;
                int n = Math.min(stack.getCount(),count);
                int moved = n-ItemHandlerHelper.insertItemStacked(handler,stack.copyWithCount(n),false).getCount();
                if (moved>0) {
                    stack.shrink(moved);
                    inv.setChanged();
                    count -= moved;
                }
                if (count==0) return;
            }
        }
    }

    /** Epic Knights consumes the entire bag on use and drops any overflow. */
    public static String unpackMedieval(BotPlayer bot,Predicate<ItemStack> filter) {
        var inv = bot.getInventory();
        if (bot.containerMenu!=bot.inventoryMenu || bot.isUsingItem() || bot.isCreative()) return "I cannot unpack right now.";
        for (int i=0;i<inv.items.size();i++) {
            var bag = inv.getItem(i);
            if (bag.isEmpty() || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(bag.getItem())
                    .toString().equals("magistuarmory:medieval_bag") || filter!=null && !filter.test(bag)) continue;
            var contents = bag.get(net.minecraft.core.component.DataComponents.CONTAINER);
            if (contents==null || contents.nonEmptyStream().findAny().isEmpty()) continue;
            var room = new net.neoforged.neoforge.items.ItemStackHandler(inv.items.size());
            for (int slot=0;slot<inv.items.size();slot++) if (slot!=i) room.setStackInSlot(slot,inv.getItem(slot).copy());
            for (var cargo : contents.nonEmptyItems()) {
                if (!ItemHandlerHelper.insertItemStacked(room,cargo.copy(),false).isEmpty()) return "I need room for the whole bag.";
            }
            InventoryHelper.select(bot,i);
            var result = bot.gameMode.useItem(bot,bot.serverLevel(),bag,net.minecraft.world.InteractionHand.MAIN_HAND);
            return result.consumesAction() ? "Unpacked a medieval bag." : "I could not open the bag.";
        }
        return "I need a filled medieval bag in my inventory.";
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

    /** Retrieve one suitable tool only after the survey found a block we cannot harvest. */
    public static boolean retrieveTool(BotPlayer bot, net.minecraft.world.level.block.state.BlockState state) {
        if (state == null || InventoryHelper.canHarvest(bot, state)) return false;
        float hardness = Math.max(0.01f, state.getDestroySpeed(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO));
        var best = contents(bot).stream()
            .filter(s -> !isPack(s) && InventoryHelper.usable(bot, s) && s.isCorrectToolForDrops(state))
            .reduce((a, b) -> InventoryHelper.rate(b, state, b.getDestroySpeed(state) / hardness / 30)
                .betterThan(InventoryHelper.rate(a, state, a.getDestroySpeed(state) / hardness / 30)) ? b : a).orElse(ItemStack.EMPTY);
        return !best.isEmpty() && fetch(bot, s -> ItemStack.isSameItemSameComponents(s, best), 1) == 1;
    }

    public static int room(Inventory inv, ItemStack s) {
        int room = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            ItemStack in = inv.getItem(i);
            if (in.isEmpty()) room += s.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(in, s)) room += Math.max(0, in.getMaxStackSize() - in.getCount());
        }
        return room;
    }

    /** Copy before extraction because a handler may shrink its live stack in place. */
    public static int retrieve(BotPlayer bot, ItemStack packed, int amount) {
        if (packed.isEmpty() || amount <= 0 || isPack(packed)) return 0;
        var sample = packed.copyWithCount(1);
        if (room(bot.getInventory(), sample) == 0 && !freeOneSlot(bot)) return 0;
        return fetch(bot, s -> ItemStack.isSameItemSameComponents(s, sample), amount);
    }

    /** Free just one main inventory slot for an immediate need. Skip partial transfers. */
    public static boolean freeOneSlot(BotPlayer bot) {
        var inv = bot.getInventory();
        if (inv.getFreeSlot() >= 0) return true;
        var goods = goods(bot);
        var packs = all(bot);
        for (int i = Inventory.INVENTORY_SIZE - 1; i >= 0; i--) {
            ItemStack s = inv.getItem(i);
            if (!goods.test(s) || !s.getComponentsPatch().isEmpty() || s.is(net.minecraft.tags.ItemTags.ARROWS)) continue;
            for (var pack : packs) {
                if (!ItemHandlerHelper.insertItemStacked(pack, s.copy(), true).isEmpty()) continue;
                var rest = ItemHandlerHelper.insertItemStacked(pack, s.copy(), false);
                inv.setItem(i, rest);
                inv.setChanged();
                return rest.isEmpty();
            }
        }
        return false;
    }

    /** Full hands on the job: put away what is not gear or food. True if a slot came free. */
    public static boolean stowExtra(BotPlayer bot) {
        return stow(bot, goods(bot)) > 0 && bot.getInventory().getFreeSlot() >= 0;
    }

    /** What to put away without being told: goods, except the stack it climbs and bridges with. */
    public static Predicate<ItemStack> goods(BotPlayer bot) {
        int slot = InventoryHelper.scaffoldSlot(bot);
        ItemStack keep = slot < 0 ? null : bot.getInventory().getItem(slot);
        return s -> s != keep && isGoods(bot, s);
    }

    /** Things to haul, as opposed to what a bot works, fights and lives with. */
    public static boolean isGoods(BotPlayer bot, ItemStack s) {
        return !s.isEmpty() && !s.isDamageableItem() && !isPack(s) && !Trainer.breedingEgg(s)
            && !s.is(NpcTags.BANK_CARDS) && !s.is(NpcTags.AUTHORIZED_CARDS) && !s.is(NpcTags.ID_CARDS)
            && s.getFoodProperties(bot) == null;
    }
}
