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

    private final Method wearing, handle;
    private final Constructor<?> packet;
    private final Supplier<?> range, factor, maxSpeed, oneHook;
    private final Object cost, enabled;

    private final boolean sling;
    private final Supplier<?> tension;
    private final Object launchCost, swingEnabled;
    private final Method launch;
    private final java.util.Map<BotPlayer, Integer> charging = new java.util.WeakHashMap<>();

    HarnessGrapple(boolean sling) throws ReflectiveOperationException {
        this.sling = sling;
        Class<?> harnessConfig = Class.forName(ROOT + "config.HarnessConfig");
        swingEnabled = HarnessFuel.flagField(harnessConfig, "SWING_ENABLED");
        tension = config("SLINGSHOT_TENSION_SECONDS");
        launchCost = HarnessFuel.costField(harnessConfig, "SLINGSHOT_COST", "COST_SLINGSHOT");
        launch = Class.forName(ROOT + "ability.Grapple").getMethod("launch", ServerPlayer.class, float.class);
        wearing = Class.forName(ROOT + "harness.WornHarness").getMethod("wearing", LivingEntity.class);
        Class<?> grapple = Class.forName(ROOT + "network.C2S$Grapple");
        packet = grapple.getConstructor(int.class);
        handle = grapple.getMethod("handle", ServerPlayer.class);
        cost = HarnessFuel.costField(harnessConfig, "GRAPPLE_COST", "COST_GRAPPLE");
        range = config("GRAPPLE_RANGE");
        enabled = HarnessFuel.flagField(harnessConfig, sling ? "SLINGSHOT_ENABLED" : "ZIP_ENABLED");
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

    boolean canSwing(BotPlayer bot) {
        return Compat.attempt("Harness hold",false,() -> HarnessFuel.allowed(bot, swingEnabled) && (Boolean)wearing.invoke(null,bot)
                && HarnessFuel.prepare(bot,HarnessFuel.cost(bot,cost),false));
    }

    boolean hold(BotPlayer bot) {
        return Compat.attempt("Harness hold",false,() -> {
            if (!HarnessFuel.prepare(bot,HarnessFuel.cost(bot,cost),true)) return false;
            handle.invoke(packet.newInstance(0),bot);
            return true;
        });
    }

    void detach(BotPlayer bot) {
        Compat.attempt("Harness detach",false,() -> {
            handle.invoke(packet.newInstance(2),bot);
            return true;
        });
    }

    private int fuelCost(BotPlayer bot) throws ReflectiveOperationException {
        return HarnessFuel.cost(bot, cost) + (sling ? HarnessFuel.cost(bot, launchCost) : 0);
    }

    @Override
    public boolean ready(BotPlayer bot) {
        return Compat.attempt("Adventurer's Harness", false, () -> (Boolean) wearing.invoke(null, bot) && HarnessFuel.allowed(bot, enabled)
            && HarnessFuel.prepare(bot, fuelCost(bot), false));
    }

    @Override
    public double range(BotPlayer bot) {
        return number(range) - 1;
    }

    @Override
    public double flingSpeed() {
        return (sling ? 1.0 : number(factor)) * number(maxSpeed) * number(oneHook);
    }

    @Override
    public boolean fire(BotPlayer bot) {
        return Compat.attempt("Adventurer's Harness", false, () -> {
            if (!HarnessFuel.prepare(bot, fuelCost(bot), true)) return false;
            handle.invoke(packet.newInstance(sling ? 0 : ZIP), bot);
            if (sling) charging.put(bot, bot.tickCount + (int)Math.ceil(20 * number(tension)));
            return true;
        });
    }

    @Override
    public boolean tick(BotPlayer bot, Vec3 landing) {
        Integer until = charging.get(bot);
        if (until == null) return false;
        if (bot.tickCount < until) return true;
        Compat.attempt("Harness slingshot", false, () -> {
            launch.invoke(null, bot, 1f);
            return true;
        });
        release(bot);
        return false;
    }

    @Override
    public void release(BotPlayer bot) {
        if (charging.remove(bot) != null) Compat.attempt("Harness release", false, () -> {
            handle.invoke(packet.newInstance(2), bot);
            return true;
        });
    }
}
