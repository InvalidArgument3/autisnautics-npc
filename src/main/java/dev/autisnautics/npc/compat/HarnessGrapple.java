package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Supplier;

/**
 * Adventurer's Harness, "tap the Grapple key": the hook grips a block and flings the wearer at it once. Costs
 * harness fuel like it does for anyone. Reflection only, so the mod stays optional.
 */
final class HarnessGrapple implements GrappleTool {
    private static final String ROOT = "com.kompot.adventurersharness.";
    private static final int ZIP = 3;

    private final Method wearing, canPay, handle;
    private final Constructor<?> packet;
    private final Supplier<?> cost, range, enabled, factor, maxSpeed, oneHook;

    HarnessGrapple() throws ReflectiveOperationException {
        wearing = Class.forName(ROOT + "harness.WornHarness").getMethod("wearing", LivingEntity.class);
        canPay = Class.forName(ROOT + "ability.HarnessServer").getMethod("canPay", ServerPlayer.class, int.class);
        Class<?> grapple = Class.forName(ROOT + "network.C2S$Grapple");
        packet = grapple.getConstructor(int.class);
        handle = grapple.getMethod("handle", ServerPlayer.class);
        cost = config("COST_GRAPPLE");
        range = config("GRAPPLE_RANGE");
        enabled = config("ZIP_ENABLED");
        factor = config("ZIP_SPEED_FACTOR");
        maxSpeed = config("SLINGSHOT_MAX_SPEED");
        oneHook = config("SLINGSHOT_ONE_HOOK_FACTOR");
    }

    private static Supplier<?> config(String name) throws ReflectiveOperationException {
        Field f = Class.forName(ROOT + "config.HarnessConfig").getField(name);
        return (Supplier<?>) f.get(null); // a NeoForge config value
    }

    private static double number(Supplier<?> s) {
        return ((Number) s.get()).doubleValue();
    }

    @Override
    public boolean ready(BotPlayer bot) {
        return Compat.attempt("Adventurer's Harness", false, () -> (Boolean) wearing.invoke(null, bot) && (Boolean) enabled.get()
            && (Boolean) canPay.invoke(null, bot, (int) number(cost)));
    }

    @Override
    public double range(BotPlayer bot) {
        return number(range) - 1;
    }

    @Override
    public double flingSpeed() {
        return number(factor) * number(maxSpeed) * number(oneHook);
    }

    @Override
    public boolean fire(BotPlayer bot) {
        return Compat.attempt("Adventurer's Harness", false, () -> {
            handle.invoke(packet.newInstance(ZIP), bot);
            return true;
        });
    }

    @Override
    public boolean tick(BotPlayer bot, Vec3 landing) {
        return false; // the harness flings and lets go by itself
    }

    @Override
    public void release(BotPlayer bot) {
    }
}
