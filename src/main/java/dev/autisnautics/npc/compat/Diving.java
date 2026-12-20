package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Select breathing equipment without replacing armor or claiming a tank with no air. */
public final class Diving {
    private static Method remaining, tanks;
    private static final Predicate<ItemStack> SNORKEL = s -> id(s).equals("artifacts:snorkel");
    private static final Predicate<ItemStack> HELMET = s -> switch (id(s)) {
        case "create:copper_diving_helmet", "create:netherite_diving_helmet" -> true;
        default -> false;
    };

    static void init() throws ReflectiveOperationException {
        var api = Class.forName("com.simibubi.create.content.equipment.armor.BacktankUtil");
        remaining = api.getMethod("hasAirRemaining",ItemStack.class);
        tanks = api.getMethod("getAllWithAir",LivingEntity.class);
    }

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    static boolean backtank(ItemStack stack) {
        return id(stack).equals("create:copper_backtank") || id(stack).equals("create:netherite_backtank");
    }

    private static boolean charged(ItemStack s) {
        return backtank(s) && Compat.attempt("Create backtank",false,() -> (boolean)remaining.invoke(null,s));
    }

    private static boolean available(BotPlayer bot,List<ItemStack> cargo,Predicate<ItemStack> match) {
        return bot.getInventory().items.stream().anyMatch(match) || cargo.stream().anyMatch(match);
    }

    private static boolean wear(BotPlayer bot,List<ItemStack> cargo,String item,EquipmentSlot slot) {
        if (!bot.getItemBySlot(slot).isEmpty()) return false;
        Predicate<ItemStack> match = s -> id(s).equals(item) && Wearables.automatic(s);
        return available(bot,cargo,match) && !Wearables.equipArmor(bot,match,slot).isEmpty();
    }

    public static void prepare(BotPlayer bot) {
        var cargo = Packs.contents(bot);
        wear(bot,cargo,"alexscaves:diving_leggings",EquipmentSlot.LEGS);
        Predicate<ItemStack> fins = s -> id(s).equals("artifacts:flippers") && Wearables.automatic(s);
        if (available(bot,cargo,fins)) Wearables.equip(bot,fins);
        if (bot.canBreatheUnderwater() || net.minecraft.world.effect.MobEffectUtil.hasWaterBreathing(bot)) return;
        if (wear(bot,cargo,"alexscaves:diving_helmet",EquipmentSlot.HEAD)) return;
        var snorkel = SNORKEL.and(Wearables::automatic);
        if (!bot.isEyeInFluid(net.minecraft.tags.FluidTags.WATER) && available(bot,cargo,snorkel) && !Wearables.equip(bot,snorkel).isEmpty()) return;
        if (tanks != null) prepareTank(bot,cargo);
        if (!bot.isEyeInFluid(net.minecraft.tags.FluidTags.WATER))
            wear(bot,cargo,"minecraft:turtle_helmet",EquipmentSlot.HEAD);
    }

    private static void prepareTank(BotPlayer bot,List<ItemStack> cargo) {
        var head = bot.getItemBySlot(EquipmentSlot.HEAD);
        var helmet = HELMET.and(Wearables::automatic);
        if (head.isEmpty() ? !available(bot,cargo,helmet) : !HELMET.test(head)) return;
        Predicate<ItemStack> tank = s -> charged(s) && Wearables.automatic(s);
        if (!supplied(bot)) {
            if (!available(bot,cargo,tank)) return;
            var worn=bot.getItemBySlot(EquipmentSlot.CHEST);
            if (worn.isEmpty()) Wearables.equipArmor(bot,tank,EquipmentSlot.CHEST);
            else replaceEmpty(bot,worn,cargo,tank);
        }
        if (head.isEmpty() && supplied(bot)) Wearables.equipArmor(bot,helmet,EquipmentSlot.HEAD);
    }

    private static void replaceEmpty(BotPlayer bot,ItemStack worn,List<ItemStack> cargo,Predicate<ItemStack> tank) {
        if (!bot.record.autoEquip || bot.isUsingItem() || bot.containerMenu!=bot.inventoryMenu
                || !Wearables.automatic(worn) || !backtank(worn)) return;
        // A missing capability or a failed air check must never authorize removal.
        if (!Compat.attempt("Create depleted backtank",false,()->!(boolean)remaining.invoke(null,worn))) return;
        var inv=bot.getInventory();
        var spare=tank.and(s->s.getCount()==1 && s.canEquip(EquipmentSlot.CHEST,bot));
        if (inv.items.stream().noneMatch(spare)) {
            for (var stack:cargo) if (spare.test(stack) && Packs.retrieve(bot,stack,1)==1) break;
        }
        for (int i=0;i<inv.items.size();i++) {
            var next=inv.getItem(i);
            if (!spare.test(next)) continue;
            if (bot.getItemBySlot(EquipmentSlot.CHEST)!=worn) return;
            inv.setItem(i,worn);
            bot.setItemSlot(EquipmentSlot.CHEST,next);
            inv.setChanged();
            return;
        }
    }

    private static boolean supplied(BotPlayer bot) {
        return Compat.attempt("Create air supply",false,() -> !((List<?>)tanks.invoke(null,bot)).isEmpty());
    }
}
