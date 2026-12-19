package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;

/** Caelus extends the client jump check. Bots make the equivalent request on the server. */
public final class CaelusFlight {
    private static Object api;
    private static Method allowed;

    static void init() throws ReflectiveOperationException {
        var type = Class.forName("com.illusivesoulworks.caelus.api.CaelusApi");
        api = type.getMethod("getInstance").invoke(null);
        allowed = type.getMethod("canFallFly",LivingEntity.class,boolean.class);
    }

    public static boolean start(BotPlayer bot) {
        if (bot.hasEffect(MobEffects.LEVITATION)) return false;
        if (allowed == null) return bot.tryToStartFallFlying();
        boolean chest = bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).canElytraFly(bot);
        if (!Compat.attempt("Caelus",false,() -> (boolean)allowed.invoke(api,bot,chest))) return false;
        bot.startFallFlying();
        return bot.isFallFlying();
    }
}
