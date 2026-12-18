package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Pulse Flight Lib's climb input during a fall. The mod owns thrust and air consumption. */
public final class Jetpacks {
    private static Object api, press, release;
    private static Method active, handle;
    private static Method tanks, air;
    private boolean held, climbing;

    public void climb(boolean on) { climbing = on; }

    public boolean ready(BotPlayer bot, int reserve) {
        if (air == null) return false;
        return Compat.attempt("Create Jetpack air", false, () -> {
            if (active.invoke(api, bot) == null) return false;
            for (Object stack : (Iterable<?>)tanks.invoke(null, bot))
                if ((int)air.invoke(null, stack) >= reserve) return true;
            return false;
        });
    }

    static void init() throws ReflectiveOperationException {
        String root = "com.possible_triangle.flightlib.";
        var type = Class.forName(root + "api.IFlightApi");
        var companion = type.getField("Companion").get(null);
        api = companion.getClass().getMethod("getINSTANCE").invoke(companion);
        active = type.getMethod("findActiveJetpack", LivingEntity.class);
        var key = Class.forName(root + "api.FlightKey");
        var event = Class.forName(root + "logic.network.KeyPressedEvent");
        var constructor = event.getConstructor(key, boolean.class, boolean.class);
        var up = key.getField("UP").get(null);
        press = constructor.newInstance(up, true, false);
        release = constructor.newInstance(up, false, false);
        handle = event.getMethod("access$handle", event, ServerPlayer.class);
        var util = Class.forName("com.simibubi.create.content.equipment.armor.BacktankUtil");
        tanks = util.getMethod("getAllWithAir", LivingEntity.class);
        air = util.getMethod("getAir", net.minecraft.world.item.ItemStack.class);
    }

    public void tick(BotPlayer bot) {
        if (handle == null) return;
        boolean brake = bot.getDeltaMovement().y < (held ? -0.12 : -0.55)
            && !bot.onGround() && !bot.isInWater() && !bot.isPassenger() && !bot.isFallFlying()
            && !bot.onClimbable();
        boolean thrust = climbing || brake;
        climbing = false;
        if (!held && !thrust) return;
        Compat.attempt("Create Jetpack", false, () -> {
            boolean up = thrust && active.invoke(api, bot) != null;
            if (held != up) {
                handle.invoke(null, up ? press : release, bot);
                held = up;
            }
            return true;
        });
    }
}
