package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.path.Costs;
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
    private static Supplier<?> speed;
    private static Object climbingCost, climbEnabled;
    private Object legs;
    private Vec3 goal;
    private int remaining;
    private boolean descending;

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
        var config = Class.forName(root + "config.HarnessConfig");
        climbingCost = HarnessFuel.costField(config, "CLIMBING_COST", "COST_CLIMBING");
        try { climbEnabled = HarnessFuel.flagField(config, "CLIMB_ENABLED"); } catch (NoSuchFieldException ignored) {}
        speed = (Supplier<?>)config.getField("CLIMB_SPEED").get(null);
        create = solver.getConstructor();
    }

    public static boolean equipped(BotPlayer bot) {
        return wearing != null && Compat.attempt("Harness climbing", false, () -> (boolean)wearing.invoke(null,bot));
    }

    public static boolean available(BotPlayer bot) {
        return equipped(bot) && create!=null && Compat.attempt("Harness climb fuel",false,
                () -> HarnessFuel.allowed(bot,climbEnabled) && HarnessFuel.prepare(bot,HarnessFuel.cost(bot,climbingCost),false));
    }

    /** Worn, switched on and fuelled for the whole of a {@link Costs#CAUGHT_FALL} drop. */
    public static boolean canCatch(BotPlayer bot) {
        return equipped(bot) && create!=null && Compat.attempt("Harness climb fuel",false, () -> {
            int ticks=travelTicks(Costs.CAUGHT_FALL);
            return ticks<=240 && HarnessFuel.allowed(bot,climbEnabled)
                    && HarnessFuel.prepare(bot,HarnessFuel.cost(bot,climbingCost)*ticks,false);
        });
    }

    public static boolean engaged(BotPlayer bot) {
        return on!=null && Compat.attempt("Harness climbing",false,
            () -> (boolean)on.invoke(null,session.invoke(null,bot)));
    }

    private static int travelTicks(double height) {
        return (int)Math.ceil((Math.max(height,0)+2)/((Number)speed.get()).doubleValue())+20;
    }

    public boolean reserveTrip(BotPlayer bot, double height) {
        return Compat.attempt("Cliff fuel",false,() -> {
            int ticks=travelTicks(height);
            return ticks<240 && HarnessFuel.prepare(bot,(2*ticks+140)*HarnessFuel.cost(bot,climbingCost)+100,true);
        });
    }

    public boolean returnFunded(BotPlayer bot,double height) {
        return Compat.attempt("Cliff fuel",false,() ->
            HarnessFuel.prepare(bot,(travelTicks(height)+40)*HarnessFuel.cost(bot,climbingCost)+80,true));
    }

    public void lowerTo(Vec3 home) {
        goal=home;
        descending=true;
        remaining=240;
    }

    /** Replant on every tick. Mining can reduce the number of available legs. */
    public boolean hold(BotPlayer bot) {
        return Compat.attempt("Harness hold",false,() -> {
            Object current=session.invoke(null,bot);
            if (!active() || !(boolean)on.invoke(null,current) || (boolean)paused.invoke(null,bot)) return false;
            int n=(int)count.invoke(null,current);
            if (n<1 || !(boolean)update.invoke(legs,bot.level(),bot,origin.invoke(null,bot,bot.position()),
                    new Vec3(0,1,0),n,reach.invoke(null))) return false;
            report.invoke(null,bot,feet.invoke(legs));
            bot.setDeltaMovement(Vec3.ZERO);
            return true;
        });
    }

    public boolean active() { return legs != null; }

    public boolean start(BotPlayer bot, Vec3 landing) {
        if (create == null || Math.abs(landing.y-bot.getY())<=1 || Math.abs(landing.y-bot.getY())>24) return false;
        boolean ok = Compat.attempt("Harness climbing", false, () -> {
            if (!(boolean)wearing.invoke(null, bot) || !HarnessFuel.allowed(bot, climbEnabled) || (boolean)on.invoke(null, session.invoke(null, bot))) return false;
            // Budget for the whole traverse before leaving solid ground.
            int ticks = travelTicks(Math.abs(landing.y-bot.getY()));
            if (ticks>240 || !HarnessFuel.prepare(bot,HarnessFuel.cost(bot,climbingCost)*ticks,true)) return false;
            legs = create.newInstance();
            goal = landing;
            descending = landing.y < bot.getY();
            remaining = 240;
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
            if (n < 1 || !HarnessFuel.prepare(bot, HarnessFuel.cost(bot, climbingCost), true)) return false;
            Vec3 delta = goal.subtract(bot.position());
            // Clear the lip before moving across it. A diagonal step just below
            // the top collides with the wall and loses its horizontal component.
            Vec3 wish = delta.y > 0 ? new Vec3(delta.x * 0.12, 1, delta.z * 0.12).normalize()
                    : new Vec3(delta.x, 0, delta.z).normalize();
            if (descending) {
                // Move the entire body over the edge before lowering the legs.
                wish = delta.horizontalDistance()>0.14 ? new Vec3(delta.x,0,delta.z).normalize() : delta.normalize();
            }
            boolean held = (boolean)update.invoke(legs, bot.level(), bot, origin.invoke(null, bot, bot.position()), wish, n, reach.invoke(null));
            report.invoke(null, bot, feet.invoke(legs));
            // On the way down, stay in climb mode in mid-air: the legs catch the ground before the body does.
            if (!held) return descending || remaining > 232;
            Vec3 step = wish.scale(Math.min(delta.length(), ((Number)speed.get()).doubleValue()));
            if (descending && delta.horizontalDistance()>0.14 && step.length()>delta.horizontalDistance())
                step = wish.scale(delta.horizontalDistance());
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
