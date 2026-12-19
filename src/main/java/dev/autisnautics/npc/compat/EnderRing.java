package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.ItemLike;

/** Use the same access checks and personal chest menu as EnderRingKeyPacket. */
public final class EnderRing {
    private static Method cursed,wearing;
    private static final ResourceLocation RING = ResourceLocation.parse("enigmaticlegacyplus:ender_ring");

    static void init() throws ReflectiveOperationException {
        var api = Class.forName("auviotre.enigmatic.legacy.handlers.EnigmaticHandler");
        cursed = api.getMethod("isTheCursedOne",LivingEntity.class);
        wearing = api.getMethod("hasCurio",LivingEntity.class,ItemLike.class);
    }

    public static boolean available(BotPlayer bot) {
        return wearing!=null && Compat.attempt("Ender Ring",false,() ->
            (boolean)cursed.invoke(null,bot) || (boolean)wearing.invoke(null,bot,BuiltInRegistries.ITEM.get(RING)));
    }

    public static boolean open(BotPlayer bot) {
        if (bot.containerMenu!=bot.inventoryMenu || !bot.containerMenu.getCarried().isEmpty() || !available(bot)) return false;
        var chest = bot.getEnderChestInventory();
        bot.openMenu(new SimpleMenuProvider((id,inv,player) -> ChestMenu.threeRows(id,inv,chest),
            Component.translatable("container.enderchest")));
        return bot.containerMenu instanceof ChestMenu menu && menu.getContainer()==chest;
    }
}
