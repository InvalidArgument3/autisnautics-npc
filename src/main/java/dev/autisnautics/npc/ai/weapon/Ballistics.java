package dev.autisnautics.npc.ai.weapon;

/** Minecraft projectile motion in blocks and game ticks. */
public final class Ballistics {
    private Ballistics() {}

    /** Unit direction or null if unreachable. Use zero vertical movement for grounded mobs. */
    public static double[] aim(double dx, double dy, double dz, double vx, double vy, double vz,
                               double speed, double gravity, double drag) {
        if (!(speed > 0 && drag > 0 && drag <= 1)) return null;
        double t = Math.sqrt(dx * dx + dy * dy + dz * dz) / speed;
        double loss = 1 - drag;
        double logDrag = Math.log(drag);
        double x = 0, y = 0, z = 0, length = 0;
        for (int i = 0; i < 6; i++) {
            // Minecraft moves the entity before applying drag and gravity each tick.
            double fall = drag == 1 ? gravity * t * (t - 1) / 2
                : gravity * (t + Math.expm1(t * logDrag) / loss) / loss;
            x = dx + vx * t;
            y = dy + vy * t + fall;
            z = dz + vz * t;
            length = Math.sqrt(x * x + y * y + z * z);
            if (!(length > 0) || length * loss >= speed) return null;
            t = drag == 1 ? length / speed : Math.log1p(-length * loss / speed) / logDrag;
            if (!(t <= 100)) return null;
        }
        return new double[]{x / length, y / length, z / length};
    }
}
