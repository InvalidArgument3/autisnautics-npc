package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.ModConfigSpec;
import java.util.function.Supplier;

/** Keep a working reserve. The harness itself bills each action. */
public final class HarnessFuel {
    // Half a vanilla coal item. Leave additional fuel in the pack for other tasks.
    private static final int RESERVE = 800;

    public static void maintain(BotPlayer bot) {
        if (find==null || bot.containerMenu!=bot.inventoryMenu) return;
        Compat.attempt("Harness fuel",false,() -> {
            if (((ItemStack)find.invoke(null,bot)).isEmpty()) return false;
            return prepare(bot,RESERVE,true);
        });
    }

    /** Only request fuel if one ordinary item can actually restore the reserve. */
    public static boolean needsSupply(BotPlayer bot) {
        if(find==null || bot.containerMenu!=bot.inventoryMenu) return false;
        return Compat.attempt("Harness reserve",false,()->{
            var harness=(ItemStack)find.invoke(null,bot);
            if(harness.isEmpty() || (boolean)canPay.invoke(null,bot,RESERVE)) return false;
            if(prepare(bot,RESERVE,true)) return false;
            return (int)insert.invoke(null,harness.copy(),new ItemStack(Items.COAL))==1
                && Packs.freeOneSlot(bot);
        });
    }

    private static Method find, canPay, insert, funded, kindsAllows, kindsCost, configBool, configInt;
    private static boolean configReady;

    static void init() throws ReflectiveOperationException {
        String root = "com.kompot.adventurersharness.";
        var fuel = Class.forName(root + "harness.HarnessFuel");
        find = Class.forName(root + "harness.WornHarness").getMethod("find", LivingEntity.class);
        canPay = Class.forName(root + "ability.HarnessServer").getMethod("canPay", ServerPlayer.class, int.class);
        funded = fuel.getMethod("canPay", ItemStack.class, int.class);
        insert = fuel.getMethod("insert", ItemStack.class, ItemStack.class);
        initConfig();
    }

    static void initConfig() throws ReflectiveOperationException {
        if (configReady) return;
        String root = "com.kompot.adventurersharness.";
        var config = Class.forName(root + "config.HarnessConfig");
        try { configBool = config.getMethod("get", ModConfigSpec.BooleanValue.class); } catch (NoSuchMethodException ignored) {}
        try { configInt = config.getMethod("get", ModConfigSpec.IntValue.class); } catch (NoSuchMethodException ignored) {}
        try {
            var kinds = Class.forName(root + "harness.HarnessKinds");
            kindsAllows = kinds.getMethod("allows", LivingEntity.class, ModConfigSpec.BooleanValue[].class);
            kindsCost = kinds.getMethod("cost", LivingEntity.class, ModConfigSpec.IntValue[].class);
        } catch (ReflectiveOperationException ignored) {}
        configReady = true;
    }

    static Object flagField(Class<?> config, String name) throws ReflectiveOperationException {
        initConfig();
        Object value = config.getField(name).get(null);
        if (value instanceof ModConfigSpec.BooleanValue[]) {
            if (kindsAllows == null) throw new NoSuchMethodException("HarnessKinds.allows missing for array config " + name);
            return value;
        }
        if (value instanceof ModConfigSpec.BooleanValue || value instanceof Supplier<?>) return value;
        throw new IllegalArgumentException("Unsupported harness boolean config " + name + ": " + value);
    }

    static Object costField(Class<?> config, String arrayName, String legacyName) throws ReflectiveOperationException {
        initConfig();
        if (kindsCost != null) {
            try {
                Object array = config.getField(arrayName).get(null);
                if (array instanceof ModConfigSpec.IntValue[]) return array;
            } catch (NoSuchFieldException ignored) {}
        }
        Object value = config.getField(legacyName).get(null);
        if (value instanceof ModConfigSpec.IntValue || value instanceof Supplier<?>) return value;
        throw new IllegalArgumentException("Unsupported harness int config " + legacyName + ": " + value);
    }

    static boolean allowed(LivingEntity bot, Object value) throws ReflectiveOperationException {
        if (value == null) return true;
        if (value instanceof ModConfigSpec.BooleanValue[] array) return (boolean)kindsAllows.invoke(null, bot, array);
        if (value instanceof ModConfigSpec.BooleanValue single && configBool != null) return (boolean)configBool.invoke(null, single);
        return (boolean)((Supplier<?>)value).get();
    }

    static int cost(LivingEntity bot, Object value) throws ReflectiveOperationException {
        if (value instanceof ModConfigSpec.IntValue[] array) return (int)kindsCost.invoke(null, bot, array);
        if (value instanceof ModConfigSpec.IntValue single && configInt != null) return (int)configInt.invoke(null, single);
        return ((Number)((Supplier<?>)value).get()).intValue();
    }

    private static boolean plain(ItemStack stack) {
        return (stack.is(Items.COAL) || stack.is(Items.CHARCOAL)) && stack.getComponentsPatch().isEmpty();
    }

    static boolean prepare(BotPlayer bot, int cost, boolean commit) throws ReflectiveOperationException {
        if (canPay == null) return false;
        if ((boolean)canPay.invoke(null,bot,cost)) return true;
        if (insert == null || bot.containerMenu != bot.inventoryMenu) return false;
        var harness = (ItemStack)find.invoke(null,bot);
        if (harness.isEmpty()) return false;
        var inv = bot.getInventory();
        var inHand = inv.items.stream().filter(HarnessFuel::plain).findFirst();
        var source = inHand.orElseGet(() -> Packs.contents(bot).stream().filter(HarnessFuel::plain)
                .findFirst().orElse(ItemStack.EMPTY));
        if (source.isEmpty()) return false;
        var unit = source.copyWithCount(1);
        var trial = harness.copy();
        if ((int)insert.invoke(null,trial,unit) != 1 || !(boolean)funded.invoke(null,trial,cost)) return false;
        if (!commit) return true;
        if (inHand.isEmpty()) {
            if (Packs.retrieve(bot,unit,1) != 1) return false;
            source = inv.items.stream().filter(s -> ItemStack.isSameItemSameComponents(s,unit))
                    .findFirst().orElse(ItemStack.EMPTY);
        }
        // HarnessFuel.insert copies its argument and returns the accepted count.
        if (source.isEmpty() || (int)insert.invoke(null,harness,unit) != 1) return false;
        source.shrink(1);
        inv.setChanged();
        return (boolean)canPay.invoke(null,bot,cost);
    }
}
