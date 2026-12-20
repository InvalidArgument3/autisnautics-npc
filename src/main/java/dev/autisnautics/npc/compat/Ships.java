package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Sable ships and contraptions. A ship's blocks live in a far-away plot of the same level; its pose maps plot
 * coordinates to where the ship is in the world. A position on a ship is therefore kept in plot coordinates
 * ("native" below): it stays right while the ship moves.
 * <p>
 * Works through the bundled Sable Companion library, which answers "no ships" when Sable is not installed.
 */
public final class Ships {
    /** What bots need from Sable itself rather than its companion library. */
    interface Physics {
        void tick(BotPlayer bot, Runnable playerTick);
        void moved(BotPlayer bot);
        void landed(BotPlayer bot,@Nullable SubLevelAccess deck);
    }

    @Nullable static Physics physics;

    private Ships() {}

    /** Runs {@code ServerPlayer.tick} for a bot. */
    public static void tick(BotPlayer bot, Runnable playerTick) {
        if (physics == null) playerTick.run();
        else physics.tick(bot, playerTick);
    }

    public static void landed(BotPlayer bot,@Nullable SubLevelAccess deck) {
        if(physics!=null) physics.landed(bot,deck);
    }

    /** After the bot's body has moved. */
    public static void moved(BotPlayer bot) {
        if (physics != null) physics.moved(bot);
    }

    /** The ship whose plot contains this block or point, or null for ordinary world positions. */
    @Nullable
    public static SubLevelAccess at(Level level, BlockPos pos) {
        return SableCompanion.INSTANCE.getContaining(level, pos);
    }

    @Nullable
    public static SubLevelAccess at(Level level, Vec3 pos) {
        return SableCompanion.INSTANCE.getContaining(level, pos);
    }

    /** The ship the entity stands on or rides, or null. */
    @Nullable
    public static SubLevelAccess under(Entity e) {
        return SableCompanion.INSTANCE.getTrackingOrVehicleSubLevel(e);
    }

    public static Vec3 toWorld(@Nullable SubLevelAccess ship, Vec3 local) {
        return ship == null ? local : ship.logicalPose().transformPosition(local);
    }

    public static Vec3 toLocal(@Nullable SubLevelAccess ship, Vec3 world) {
        return ship == null ? world : ship.logicalPose().transformPositionInverse(world);
    }

    /** Where a native position is in the world right now. */
    public static Vec3 toWorld(Level level, Vec3 pos) {
        return toWorld(at(level, pos), pos);
    }

    /** How far the part of the ship at this point of the world moved in the last tick. */
    public static Vec3 motion(@Nullable SubLevelAccess ship, Vec3 world) {
        if (ship == null) return Vec3.ZERO;
        return ship.logicalPose().transformPosition(ship.lastPose().transformPositionInverse(world)).subtract(world);
    }

    /** Whether the ship moves or turns noticeably (faster than about 0.4 blocks per second at its middle or edge). */
    public static boolean moving(@Nullable SubLevelAccess ship) {
        if (ship == null) return false;
        var b = ship.boundingBox();
        return motion(ship, new Vec3(b.minX(), b.minY(), b.minZ())).lengthSqr() > 4.0e-4
            || motion(ship, new Vec3(b.maxX(), b.maxY(), b.maxZ())).lengthSqr() > 4.0e-4;
    }

    /** The entity's feet: in plot coordinates if it is on a ship, else in the world. */
    public static Vec3 nativePos(Entity e) {
        return toLocal(under(e), e.position());
    }

    /** As {@link #nativePos}, as a block; a hair of rounding on a tilted deck must not mean the block below. */
    public static BlockPos nativeBlock(Entity e) {
        SubLevelAccess s = under(e);
        if (s == null) return e.blockPosition();
        Vec3 p = toLocal(s, e.position());
        return BlockPos.containing(p.x, p.y + 0.1, p.z);
    }

    /** Adds the ships that touch a box in the world to {@code out}. */
    public static void collect(Level level, AABB box, List<SubLevelAccess> out) {
        for (SubLevelAccess s : SableCompanion.INSTANCE.getAllIntersecting(level,
                new BoundingBox3d(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ))) {
            if (!out.contains(s)) out.add(s);
        }
    }
}
