package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.path.Goal;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/**
 * Where to go, in native coordinates: a point on a ship is given in the ship's own plot coordinates and so
 * moves with it. The navigator turns it into a search {@link Goal} in whatever frame it searches.
 *
 * @param reach true: get within range with the eyes (to mine or hit it); false: stand within range of it
 */
public record Target(Vec3 pos, double range, boolean reach) {
    /** Stand within {@code range} of a point. */
    public static Target feet(Vec3 pos, double range) {
        return new Target(pos, range, false);
    }

    /** Get a point within {@code range} of the eyes. */
    public static Target near(Vec3 pos, double range) {
        return new Target(pos, range, true);
    }

    public Vec3 in(Level level, @Nullable SubLevelAccess frame) {
        SubLevelAccess own = Ships.at(level, pos);
        return own == frame ? pos : Ships.toLocal(frame, Ships.toWorld(own, pos));
    }

    Goal goal(Vec3 p) {
        return reach ? Goal.near(p.x, p.y, p.z, range) : Goal.feet(p.x, p.y, p.z, range);
    }
}
