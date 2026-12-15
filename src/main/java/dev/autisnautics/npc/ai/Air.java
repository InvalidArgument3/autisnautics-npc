package dev.autisnautics.npc.ai;

import net.minecraft.world.phys.Vec3;

/** How a player moves through the air: gravity, drag, and the little that steering does. */
final class Air {
    static final double DRAG = 0.91, DRAG_Y = 0.98, GRAVITY = 0.08;
    /** Speed gained per tick by steering while sprinting. */
    static final double STEER = 0.0255;

    private Air() {}

    /** Ticks until a body with this upward speed has come down by {@code h}. */
    static int ticks(double h, double vy) {
        int n = 0;
        for (; n < 60 && (h > 0 || vy > 0); n++) {
            h += vy;
            vy = (vy - GRAVITY) * DRAG_Y;
        }
        return n;
    }

    /** How far off the target (horizontally) the body would come down at the target's height without steering. */
    static Vec3 miss(Vec3 pos, Vec3 v, Vec3 target) {
        double vy = v.y, h = pos.y - target.y, glide = 0, drag = 1;
        for (int n = 0; n < 60 && (h > 0 || vy > 0); n++) {
            h += vy;
            vy = (vy - GRAVITY) * DRAG_Y;
            glide += drag;
            drag *= DRAG;
        }
        return new Vec3(target.x - (pos.x + v.x * glide), 0, target.z - (pos.z + v.z * glide));
    }
}
