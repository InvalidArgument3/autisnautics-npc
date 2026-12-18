package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/** React to current exposure reported by NuclearCraft. Leave occupied armor slots alone. */
public final class Radiation {
    private static final Map<EquipmentSlot,String> SUIT = Map.of(
        EquipmentSlot.HEAD, "nuclearcraftneohaul:hazmat_helmet",
        EquipmentSlot.CHEST, "nuclearcraftneohaul:hazmat_chestplate",
        EquipmentSlot.LEGS, "nuclearcraftneohaul:hazmat_leggings",
        EquipmentSlot.FEET, "nuclearcraftneohaul:hazmat_boots");
    private static Method radiation, negligible;
    private static Method percent, rate, buffer, allowedAway, allowedX, resistance, usedX;
    private static final String FAST = "nuclearcraftneohaul:radaway";
    private static final String SLOW = "nuclearcraftneohaul:radaway_slow";
    private static final String X = "nuclearcraftneohaul:rad_x";

    static void initMedicine() throws ReflectiveOperationException {
        var type = Class.forName("com.nred.nuclearcraft.capability.radiation.entity.IEntityRads");
        rate = type.getMethod("getRadiationLevel");
        buffer = type.getMethod("getRadawayBuffer",boolean.class);
        allowedAway = type.getMethod("canConsumeRadaway");
        allowedX = type.getMethod("canConsumeRadX");
        usedX = type.getMethod("getRadXUsed");
        resistance = type.getMethod("getInternalRadiationResistance");
        percent = type.getMethod("getRadsPercentage");
    }

    public static boolean treating(BotPlayer bot) {
        if (!bot.isUsingItem() || percent == null) return false;
        return switch (BuiltInRegistries.ITEM.getKey(bot.getUseItem().getItem()).toString()) {
            case FAST, SLOW, X -> true;
            default -> false;
        };
    }

    public static boolean treat(BotPlayer bot) {
        if (percent == null || radiation == null || !bot.record.autoEquip || bot.isUsingItem()
                || bot.containerMenu != bot.inventoryMenu || bot.brain.miner.busy()) return false;
        return Compat.attempt("NuclearCraft medicine",false,() -> {
            Object rads = radiation.invoke(null,bot);
            if (rads == null) return false;
            double load = (double)percent.invoke(rads);
            if (load >= 30 && (boolean)allowedAway.invoke(rads) && (double)buffer.invoke(rads,false)<=0) {
                boolean slowActive = (double)buffer.invoke(rads,true)>0;
                if ((!slowActive || load >= 40) && use(bot,FAST)) return true;
                if (!slowActive && use(bot,SLOW)) return true;
            }
            return (double)rate.invoke(rads)>=0.05 && (boolean)allowedX.invoke(rads)
                    && !(boolean)usedX.invoke(rads) && (double)resistance.invoke(rads)<=0 && use(bot,X);
        });
    }

    private static boolean use(BotPlayer bot,String id) {
        var item = BuiltInRegistries.ITEM.getOptional(net.minecraft.resources.ResourceLocation.parse(id)).orElse(null);
        if (item == null || bot.getCooldowns().isOnCooldown(item)) return false;
        java.util.function.Predicate<net.minecraft.world.item.ItemStack> plain =
                s -> s.is(item) && s.getComponentsPatch().isEmpty();
        var inv = bot.getInventory();
        if (inv.items.stream().noneMatch(plain) && Packs.fetch(bot,plain,1)!=1) return false;
        for (int i=0;i<inv.items.size();i++) {
            if (!plain.test(inv.getItem(i))) continue;
            dev.autisnautics.npc.ai.InventoryHelper.select(bot,i);
            bot.gameMode.useItem(bot,bot.serverLevel(),bot.getMainHandItem(),net.minecraft.world.InteractionHand.MAIN_HAND);
            return treating(bot);
        }
        return false;
    }

    static void init() throws ReflectiveOperationException {
        var read = Class.forName("com.nred.nuclearcraft.radiation.RadiationHelper")
            .getMethod("getEntityRadiation",LivingEntity.class);
        negligible = read.getReturnType().getMethod("isRadiationNegligible");
        radiation = read;
    }

    public static void protect(BotPlayer bot) {
        if (radiation == null || !bot.record.autoEquip || bot.isUsingItem() || bot.containerMenu != bot.inventoryMenu
                || SUIT.keySet().stream().noneMatch(slot -> bot.getItemBySlot(slot).isEmpty())) return;
        boolean exposed = Compat.attempt("NuclearCraft exposure",false,() -> {
            Object rads = radiation.invoke(null,bot);
            return rads != null && !(boolean)negligible.invoke(rads);
        });
        if (!exposed) return;
        SUIT.forEach((slot,id) -> {
            if (bot.getItemBySlot(slot).isEmpty())
                Wearables.equipArmor(bot,s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(id)
                        && Wearables.automatic(s),slot);
        });
    }
}
