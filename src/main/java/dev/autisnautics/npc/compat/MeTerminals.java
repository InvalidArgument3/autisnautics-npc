package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Predicate;

/** AE2 19.x. Use the opened menu's filtered storage, energy source and player action source. */
public final class MeTerminals {
    private static Class<?> menu, item;
    private static Method preview, previewExtract;
    private static Object simulate;
    private static Field storage, energy;
    private static Method insert, extract, source, keyOf, stackOf, available, keys, link, connected;

    static void init() throws ReflectiveOperationException {
        menu = Class.forName("appeng.menu.me.common.MEStorageMenu");
        item = Class.forName("appeng.api.stacks.AEItemKey");
        Class<?> me = Class.forName("appeng.api.storage.MEStorage");
        Class<?> helper = Class.forName("appeng.api.storage.StorageHelper");
        Class<?>[] args = {Class.forName("appeng.api.networking.energy.IEnergySource"), me,
                Class.forName("appeng.api.stacks.AEKey"), long.class, Class.forName("appeng.api.networking.security.IActionSource")};
        storage = menu.getDeclaredField("storage");
        energy = menu.getDeclaredField("energySource");
        storage.setAccessible(true);
        energy.setAccessible(true);
        insert = helper.getMethod("poweredInsert", args);
        var previewArgs = java.util.Arrays.copyOf(args, args.length + 1);
        Class<?> action = Class.forName("appeng.api.config.Actionable");
        previewArgs[args.length] = action;
        preview = helper.getMethod("poweredInsert", previewArgs);
        previewExtract = helper.getMethod("poweredExtraction",previewArgs);
        simulate = action.getField("SIMULATE").get(null);
        extract = helper.getMethod("poweredExtraction", args);
        source = menu.getMethod("getActionSource");
        keyOf = item.getMethod("of", ItemStack.class);
        stackOf = item.getMethod("toStack");
        available = me.getMethod("getAvailableStacks");
        keys = Class.forName("appeng.api.stacks.KeyCounter").getMethod("keySet");
        link = menu.getMethod("getLinkStatus");
        connected = Class.forName("appeng.api.storage.ILinkStatus").getMethod("connected");
    }

    public static boolean linkedTo(BotPlayer bot, ItemStack device, net.minecraft.core.BlockPos pos) {
        return Compat.attempt("AE2 wireless link", false, () -> {
            Object link = device.getItem().getClass().getMethod("getLinkedPosition", ItemStack.class)
                .invoke(device.getItem(), device);
            return net.minecraft.core.GlobalPos.of(bot.level().dimension(), pos).equals(link);
        });
    }

    public static boolean supports(AbstractContainerMenu m) {
        return menu != null && menu.isInstance(m);
    }

    public static boolean connected(BotPlayer bot) throws ReflectiveOperationException {
        var m = bot.containerMenu;
        return supports(m) && m.stillValid(bot) && (boolean)connected.invoke(link.invoke(m));
    }

    public static int transfer(BotPlayer bot, boolean deposit, Predicate<ItemStack> filter, int left) {
        return Compat.attempt("AE2 terminal", 0, () -> {
            var m = bot.containerMenu;
            if (!connected(bot)) return 0;
            var inv = bot.getInventory();
            Object power = energy.get(m), store = storage.get(m), actor = source.invoke(m);
            if (deposit) {
                int moved = insertCarried(bot, filter, left, power, store, actor);
                if (moved > 0) return moved;
                // A partitioned cell may refuse carried items but accept a different packed stack.
                for (ItemStack packed : Packs.contents(bot)) {
                    if (packed.isEmpty() || !filter.test(packed)) continue;
                    int count = Math.min(left, Math.min(packed.getCount(), packed.getMaxStackSize()));
                    ItemStack sample = packed.copyWithCount(1);
                    Object key = keyOf.invoke(null, sample);
                    int accepted = (int)(long)preview.invoke(null, power, store, key, (long)count, actor, simulate);
                    if (accepted <= 0) continue;
                    Predicate<ItemStack> same = s -> ItemStack.isSameItemSameComponents(s, sample);
                    int fetched = Packs.retrieve(bot, sample, accepted);
                    if (fetched <= 0) continue;
                    return insertCarried(bot, same, fetched, power, store, actor);
                }
            } else {
                for (Object key : (Iterable<?>)keys.invoke(available.invoke(store))) {
                    if (!item.isInstance(key)) continue;
                    ItemStack s = (ItemStack)stackOf.invoke(key);
                    if (!filter.test(s)) continue;
                    int slot = inv.getSlotWithRemainingSpace(s);
                    if (slot < 0) slot = inv.getFreeSlot();
                    if (slot < 0 && Packs.freeOneSlot(bot)) slot = inv.getFreeSlot();
                    if (slot < 0) continue;
                    ItemStack old = inv.getItem(slot);
                    int room = Math.min(left, s.getMaxStackSize() - old.getCount());
                    if (room <= 0) continue;
                    int n = (int)(long)extract.invoke(null, power, store, key, (long)room, actor);
                    if (n > 0) {
                        inv.setItem(slot, s.copyWithCount(old.getCount() + n));
                        inv.setChanged();
                        return n;
                    }
                }
            }
            return 0;
        });
    }

    public static boolean hasFluid(BotPlayer bot,ItemStack filled,int buckets) {
        return Compat.attempt("AE2 fluid availability",false,() -> {
            var m = bot.containerMenu;
            if (!connected(bot) || !bucket(filled)) return false;
            var fluid = FluidUtil.getFluidContained(filled.copy()).orElseThrow();
            var key = Class.forName("appeng.api.stacks.AEFluidKey").getMethod("of",FluidStack.class).invoke(null,fluid);
            long amount = (long)buckets*fluid.getAmount();
            return (long)previewExtract.invoke(null,energy.get(m),storage.get(m),key,amount,source.invoke(m),simulate)==amount;
        });
    }

    /** Use the active terminal's powered extraction for a recipe-sized jerrycan refill. */
    public static int drawBatch(BotPlayer bot,ItemStack filled,int batch) {
        return Compat.attempt("AE2 metered fluid withdrawal",0,() -> {
            var m=bot.containerMenu;
            if (!connected(bot) || !m.getCarried().isEmpty() || !bucket(filled) || batch<=0 || batch>1000) return 0;
            var fluid=FluidUtil.getFluidContained(filled.copy()).orElseThrow();
            var key=Class.forName("appeng.api.stacks.AEFluidKey").getMethod("of",FluidStack.class).invoke(null,fluid);
            var power=energy.get(m);
            var store=storage.get(m);
            var actor=source.invoke(m);
            var inv=bot.getInventory();
            for (int i=0;i<inv.items.size();i++) {
                var stack=inv.getItem(i);
                if (stack.getCount()!=1 || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())
                        .toString().equals("immersiveengineering:jerrycan")) continue;
                var trial=FluidUtil.getFluidHandler(stack.copy()).orElse(null);
                if (trial==null) continue;
                var action=net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
                int missing=batch-FluidUtil.getFluidContained(stack.copy()).orElse(FluidStack.EMPTY).getAmount();
                if (missing<=0 || trial.fill(fluid.copyWithAmount(missing),action)!=missing) continue;
                if ((long)previewExtract.invoke(null,power,store,key,(long)missing,actor,simulate)!=missing) continue;
                int moved=(int)(long)extract.invoke(null,power,store,key,(long)missing,actor);
                if (moved<=0) return 0;
                if (moved!=missing) {
                    trial=FluidUtil.getFluidHandler(stack.copy()).orElseThrow();
                    trial.fill(fluid.copyWithAmount(moved),action);
                }
                inv.setItem(i,trial.getContainer());
                inv.setChanged();
                return moved;
            }
            return 0;
        });
    }

    public static boolean bucket(ItemStack filled) {
        if (filled.isEmpty() || filled.getMaxStackSize()!=1) return false;
        var fluid = FluidUtil.getFluidContained(filled.copy()).orElse(FluidStack.EMPTY);
        return fluid.getAmount()==net.neoforged.neoforge.fluids.FluidType.BUCKET_VOLUME
            && ItemStack.isSameItemSameComponents(filled,FluidUtil.getFilledBucket(fluid));
    }

    /** Give AE2 one bucket on the menu cursor so its own transaction handles power and fluid capacity. */
    public static int exchange(BotPlayer bot,boolean empty,ItemStack filled) {
        return Compat.attempt("AE2 buckets",0,() -> {
            var m = bot.containerMenu;
            if (!connected(bot) || !m.getCarried().isEmpty() || !bucket(filled)) return 0;
            var fluid = FluidUtil.getFluidContained(filled.copy()).orElseThrow();
            var key = Class.forName("appeng.api.stacks.AEFluidKey").getMethod("of",FluidStack.class).invoke(null,fluid);
            var actions = Class.forName("appeng.helpers.InventoryAction");
            var action = actions.getField(empty ? "EMPTY_ITEM" : "FILL_ITEM").get(null);
            var click = menu.getDeclaredMethod("handleNetworkInteraction",net.minecraft.server.level.ServerPlayer.class,
                Class.forName("appeng.api.stacks.AEKey"),actions);
            click.setAccessible(true);
            var inv = bot.getInventory();
            var input = empty ? filled : new ItemStack(Items.BUCKET);
            var output = empty ? new ItemStack(Items.BUCKET) : filled;
            Predicate<ItemStack> match = s -> ItemStack.isSameItemSameComponents(s,input);
            if (inv.items.stream().noneMatch(match)) Packs.fetch(bot,match,1);
            for (int i=0;i<inv.items.size();i++) {
                var stack = inv.getItem(i);
                if (!match.test(stack) || stack.getCount()>1 && Packs.room(inv,output)==0) continue;
                m.setCarried(stack.split(1));
                try {
                    click.invoke(m,bot,key,action);
                    return ItemStack.isSameItemSameComponents(m.getCarried(),output) ? 1 : 0;
                } finally {
                    var result = m.getCarried();
                    m.setCarried(ItemStack.EMPTY);
                    if (inv.getItem(i).isEmpty()) inv.setItem(i,result);
                    else if (!result.isEmpty()) inv.placeItemBackInInventory(result);
                    inv.setChanged();
                }
            }
            return 0;
        });
    }

    private static int insertCarried(BotPlayer bot, Predicate<ItemStack> filter, int left,
                                     Object power, Object store, Object actor) throws ReflectiveOperationException {
        var inv = bot.getInventory();
        for (ItemStack s : inv.items) {
            if (s.isEmpty() || !filter.test(s)) continue;
            int n = (int)(long)insert.invoke(null, power, store, keyOf.invoke(null, s), (long)Math.min(left, s.getCount()), actor);
            if (n > 0) {
                s.shrink(n);
                inv.setChanged();
                return n;
            }
        }
        return 0;
    }
}
