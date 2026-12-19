package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Server-side movement input for Adventurer's Harness. Its own leg solver finds and validates holds. */
public final class HarnessClimb {
    private static Constructor<?> create;
    private static Method wearing, session, on, toggle, paused, report, count, update, origin, reach, feet;
    private static Supplier<?> speed, climbingCost;
    private Object legs;
    private Vec3 goal;
    private int remaining;

    static void init() throws ReflectiveOperationException {
        String root = "com.kompot.adventurersharness.";
        Class<?> mode = Class.forName(root + "ability.ClimbingMode");
        Class<?> server = Class.forName(root + "ability.HarnessServer");
        Class<?> solver = Class.forName(root + "ability.ClimbLegs");
        wearing = Class.forName(root + "harness.WornHarness").getMethod("wearing", LivingEntity.class);
        session = server.getMethod("peek", ServerPlayer.class);
        on = mode.getMethod("on", session.getReturnType());
        toggle = mode.getMethod("toggle", ServerPlayer.class);
        paused = mode.getMethod("paused", net.minecraft.world.entity.player.Player.class);
        report = mode.getMethod("reportLegs", ServerPlayer.class, Vec3[].class);
        count = mode.getDeclaredMethod("legs", session.getReturnType());
        count.setAccessible(true);
        reach = mode.getMethod("reach");
        update = solver.getMethod("update", Level.class, Entity.class, Vec3.class, Vec3.class, int.class, double.class);
        origin = solver.getMethod("origin", Entity.class, Vec3.class);
        feet = solver.getMethod("feet");
        climbingCost = (Supplier<?>)Class.forName(root + "config.HarnessConfig").getField("COST_CLIMBING").get(null);
        speed = (Supplier<?>)Class.forName(root + "config.HarnessConfig").getField("CLIMB_SPEED").get(null);
        create = solver.getConstructor();
    }

    public static boolean equipped(BotPlayer bot) {
        return wearing != null && Compat.attempt("Harness climbing", false, () -> (boolean)wearing.invoke(null,bot));
    }

    public boolean active() { return legs != null; }

    public boolean start(BotPlayer bot, Vec3 landing) {
        if (create == null || landing.y <= bot.getY() + 1 || landing.y > bot.getY() + 24) return false;
        boolean ok = Compat.attempt("Harness climbing", false, () -> {
            if (!(boolean)wearing.invoke(null, bot) || (boolean)on.invoke(null, session.invoke(null, bot))) return false;
            if (!HarnessFuel.prepare(bot, (int)climbingCost.get(), true)) return false;
            legs = create.newInstance();
            goal = landing;
            remaining = 200;
            toggle.invoke(null, bot);
            return (boolean)on.invoke(null, session.invoke(null, bot));
        });
        if (!ok) stop(bot);
        return ok;
    }

    public boolean tick(BotPlayer bot) {
        boolean ok = Compat.attempt("Harness climbing", false, () -> {
            Object current = session.invoke(null, bot);
            if (--remaining <= 0 || !(boolean)on.invoke(null, current) || (boolean)paused.invoke(null, bot)
                    || !(boolean)wearing.invoke(null, bot) || bot.position().distanceTo(goal) < 0.35) return false;
            int n = (int)count.invoke(null, current);
            if (n < 1 || !HarnessFuel.prepare(bot, (int)climbingCost.get(), true)) return false;
            Vec3 delta = goal.subtract(bot.position());
            // Clear the lip before moving across it. A diagonal step just below
            // the top collides with the wall and loses its horizontal component.
            Vec3 wish = delta.y > 0 ? new Vec3(delta.x * 0.12, 1, delta.z * 0.12).normalize()
                    : new Vec3(delta.x, 0, delta.z).normalize();
            boolean held = (boolean)update.invoke(legs, bot.level(), bot, origin.invoke(null, bot, bot.position()), wish, n, reach.invoke(null));
            report.invoke(null, bot, feet.invoke(legs));
            if (!held) return remaining > 192;
            Vec3 step = wish.scale(Math.min(delta.length(), ((Number)speed.get()).doubleValue()));
            if (!bot.level().noCollision(bot, bot.getBoundingBox().move(step))) step = new Vec3(0, step.y, 0);
            if (step.lengthSqr() < 0.0001 || !bot.level().noCollision(bot, bot.getBoundingBox().move(step))) return false;
            bot.setDeltaMovement(step);
            return true;
        });
        if (!ok) stop(bot);
        return ok;
    }

    public void stop(BotPlayer bot) {
        if (!active()) return;
        legs = null;
        Compat.attempt("Harness climbing", false, () -> {
            if ((boolean)on.invoke(null, session.invoke(null, bot))) toggle.invoke(null, bot);
            return true;
        });
    }
}
