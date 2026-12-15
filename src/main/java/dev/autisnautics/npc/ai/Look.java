package dev.autisnautics.npc.ai;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** Sets where a bot looks, the way mouse movement would. */
public final class Look {
    private Look() {}

    public static void at(Player p, double x, double y, double z) {
        double dx = x - p.getX(), dy = y - p.getEyeY(), dz = z - p.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f;
        float pitch = (float) -(Mth.atan2(dy, h) * Mth.RAD_TO_DEG);
        set(p, yaw, pitch);
    }

    /** Turn to face a point horizontally, looking slightly down like a walking player. */
    public static void face(Player p, double x, double z) {
        double dx = x - p.getX(), dz = z - p.getZ();
        if (dx * dx + dz * dz < 1.0e-4) return;
        set(p, (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f, 10f);
    }

    private static void set(Player p, float yaw, float pitch) {
        p.setYRot(yaw);
        p.setXRot(Mth.clamp(pitch, -90f, 90f));
        p.setYHeadRot(yaw);
        p.yBodyRot = yaw;
    }
}
