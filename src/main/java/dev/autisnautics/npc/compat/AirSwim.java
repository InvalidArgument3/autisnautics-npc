package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Server equivalent of the Helium Flamingo key. Artifacts owns charge and landing. */
public final class AirSwim {
    private static Object platform;
    private static Method data, swimming, toggle, sync, allowed;

    static void init() throws ReflectiveOperationException {
        platform = Class.forName("artifacts.platform.PlatformServices").getMethod("getPlatformHelper").invoke(null);
        data = Class.forName("artifacts.platform.PlatformHelper").getMethod("getSwimData",LivingEntity.class);
        var type = Class.forName("artifacts.component.SwimData");
        swimming = type.getMethod("isSwimming");
        toggle = type.getMethod("toggleSwimming",Player.class);
        sync = type.getMethod("syncSwimming",Player.class);
        allowed = Class.forName("artifacts.component.ability.SwimInAir").getMethod("canSwim",LivingEntity.class);
    }

    public static void brake(BotPlayer bot) {
        if (allowed == null || bot.onGround() || bot.isPassenger() || bot.isInWater() || bot.isInLava()
                || bot.onClimbable() || bot.isFallFlying() || bot.getDeltaMovement().y > -0.6
                || bot.jetpacks.ready(bot,1)) return;
        Compat.attempt("Helium Flamingo",false,() -> {
            if (!(boolean)allowed.invoke(null,bot)) return false;
            Object state = data.invoke(platform,bot);
            if (state == null || (boolean)swimming.invoke(state)) return false;
            toggle.invoke(state,bot);
            sync.invoke(state,bot);
            return true;
        });
    }
}
