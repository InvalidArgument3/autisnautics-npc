package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Server-controlled wearer input using the harness's shared rope solver. */
public final class HarnessSwing {
    private static final String ROOT = "com.kompot.adventurersharness.ability.";
    private static HarnessSwing api;
    private final Method peek, body, steer, constrain, undo, reel;
    private final Field grapple, anchors;
    private final HarnessGrapple hook;

    static void init() throws ReflectiveOperationException { api = new HarnessSwing(); }

    private HarnessSwing() throws ReflectiveOperationException {
        hook = new HarnessGrapple(false);
        peek = Class.forName(ROOT+"HarnessServer").getMethod("peek",ServerPlayer.class);
        grapple = peek.getReturnType().getField("grapple");
        anchors = grapple.getType().getDeclaredField("anchor");
        anchors.setAccessible(true);
        Class<?> rope = Class.forName(ROOT+"GrappleRope");
        body = rope.getMethod("body",Entity.class,Vec3.class);
        steer = rope.getMethod("steer",float.class,float.class,float.class);
        constrain = rope.getMethod("constrain",Vec3.class,Vec3.class,Vec3.class,double.class);
        undo = rope.getMethod("undoAirDrag",Vec3.class);
        reel = rope.getMethod("reel",double.class,boolean.class,boolean.class,double.class);
    }

    public static double range(BotPlayer bot) {
        return api != null && api.hook.canSwing(bot) ? api.hook.range(bot) : 0;
    }

    public static Vec3 anchor(BotPlayer bot) {
        if (api == null) return null;
        return Compat.attempt("Harness anchor",null,() -> {
            Object session = api.peek.invoke(null,bot);
            Object state = session == null ? null : api.grapple.get(session);
            return state == null ? null : ((Vec3[])api.anchors.get(state))[0];
        });
    }

    public static Cord attach(BotPlayer bot, Vec3 expected) {
        if (api == null || anchor(bot)!=null || !api.hook.hold(bot)) return null;
        Vec3 point = anchor(bot);
        if (point == null) return null;
        Cord cord = Compat.attempt("Harness cord",null,() -> {
            if (point.distanceTo(expected)>0.6) return null;
            Vec3 center = (Vec3)api.body.invoke(null,bot,bot.position());
            return new Cord(point,center);
        });
        if (cord==null) api.hook.detach(bot);
        return cord;
    }

    public static final class Cord {
        private final Vec3 point;
        private final double minimum;
        private double length;

        Cord(Vec3 point, Vec3 center) {
            this.point = point;
            length = point.distanceTo(center);
            minimum = Math.max(2,point.y-center.y-1.25);
        }

        public boolean step(BotPlayer bot) {
            if (!point.equals(anchor(bot))) return false;
            return Compat.attempt("Harness swing",false,() -> {
                Vec3 center = (Vec3)api.body.invoke(null,bot,bot.position());
                length = Math.max(minimum,(double)api.reel.invoke(null,length,true,false,api.hook.range(bot)));
                Vec3 v = bot.getDeltaMovement();
                if (!bot.onGround()) {
                    v = (Vec3)api.undo.invoke(null,v);
                    v = v.add((Vec3)api.steer.invoke(null,bot.getYRot(),1f,0f));
                } else bot.zza = 1;
                bot.setDeltaMovement((Vec3)api.constrain.invoke(null,center,v,point,length));
                return true;
            });
        }

        public void close(BotPlayer bot) {
            if (point.equals(anchor(bot))) api.hook.detach(bot);
        }
    }
}
