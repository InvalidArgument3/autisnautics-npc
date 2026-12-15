package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.GrappleTool;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Gets a bot over what it cannot walk around with a grapple, if it has one: picks something to hook onto that
 * brings it to the landing, shoots, and steers in the air until it stands again.
 */
final class GrappleTravel {
    private static final int TIMEOUT = 260;
    /** Looking for an anchor takes a few hundred ray casts, so a failed try is not repeated at once. */
    private static final int RETRY_TICKS = 20;
    private static final double MIN_DISTANCE = 4, MIN_RISE = 2;
    /** A hook must sit this far above the landing: hauled in, the feet hang two blocks below it. */
    private static final double HOOK_ABOVE = 1.0;
    private static final double MAX_DROP = 4.5;

    private final BotPlayer bot;
    @Nullable private GrappleTool tool;
    private Vec3 landing = Vec3.ZERO; // native: stays right on a ship that moves
    private boolean attached, flown;
    private int ticks, nextTry;

    GrappleTravel(BotPlayer bot) {
        this.bot = bot;
    }

    /** A spot further from the target to try from, if the bot has a grapple and is too close under it to see anything; else null. */
    @Nullable
    Vec3 roomFor(Vec3 target) {
        if (GrappleTool.TOOLS.isEmpty() || !NpcConfig.USE_GRAPPLES.get()) return null;
        double dx = bot.getX() - target.x, dz = bot.getZ() - target.z, across = Math.sqrt(dx * dx + dz * dz), rise = target.y - bot.getY();
        for (GrappleTool t : GrappleTool.TOOLS) {
            if (!t.ready(bot)) continue;
            double range = t.range(bot) * 0.85, want = Math.sqrt(Math.max(0, range * range - rise * rise));
            if (rise < MIN_RISE || want < across + 3) continue;
            if (across < 0.5) return bot.position().add(want, 0, 0);
            return new Vec3(target.x + dx / across * want, bot.getY(), target.z + dz / across * want);
        }
        return null;
    }

    /** Shoots if that looks like it gets the bot to the target. */
    boolean start(Vec3 target) {
        if (GrappleTool.TOOLS.isEmpty() || !NpcConfig.USE_GRAPPLES.get() || bot.tickCount < nextTry || !bot.onGround() || bot.isPassenger()) return false;
        Vec3 eyes = bot.getEyePosition();
        double dx = target.x - bot.getX(), dz = target.z - bot.getZ(), across = Math.sqrt(dx * dx + dz * dz), rise = target.y - bot.getY();
        if (across < MIN_DISTANCE && rise < MIN_RISE) return false;
        for (GrappleTool t : GrappleTool.TOOLS) {
            if (!t.ready(bot)) continue;
            nextTry = bot.tickCount + RETRY_TICKS;
            if (eyes.distanceTo(target) > t.range(bot) + 8) continue;
            Vec3 floor = floorUnder(target);
            if (floor == null) return false;
            Vec3 at = Ships.toWorld(bot.level(), floor);
            Vec3 anchor = t.flingSpeed() > 0 ? flingAnchor(t, eyes, at) : haulAnchor(t, eyes, at);
            if (NpcDebug.ON) NpcDebug.log("{} grapple {} to {}: anchor {}", bot.getGameProfile().getName(), t.getClass().getSimpleName(), at, anchor);
            if (anchor == null) continue;
            Vec3 aim = t.aim(eyes, anchor);
            Look.at(bot, aim.x, aim.y, aim.z);
            if (!t.fire(bot)) continue;
            tool = t;
            landing = floor;
            attached = true;
            flown = false;
            ticks = 0;
            return true;
        }
        return false;
    }

    /** One tick of the trip. False when it is over, well or badly. */
    boolean tick() {
        if (tool == null) return false;
        Vec3 at = Ships.toWorld(bot.level(), landing);
        if (attached) {
            attached = tool.tick(bot, at);
            if (tool.flingSpeed() > 0) attached = false;
        }
        boolean down = bot.onGround() || bot.isInWater() || bot.onClimbable();
        if (!down) flown = true;
        // a fling takes a moment to arrive; a hook that missed leaves the bot standing
        boolean over = down && !attached && (flown || ticks > 15);
        if (over || ++ticks > TIMEOUT) {
            if (NpcDebug.ON) NpcDebug.log("{} grapple over after {} ticks at {}, wanted {}", bot.getGameProfile().getName(), ticks, bot.position(), at);
            if (flown && bot.position().distanceTo(at) < 3) nextTry = bot.tickCount + 10;
            stop();
            return false;
        }
        if (!down && !attached) {
            Vec3 miss = Air.miss(bot.position(), bot.getDeltaMovement(), at);
            double off = miss.horizontalDistance();
            if (off > 0.05) {
                Look.face(bot, bot.getX() + miss.x, bot.getZ() + miss.z);
                bot.zza = (float) Math.min(1, off * 4);
                bot.setSprinting(true);
            }
        } else if (!down) {
            Look.face(bot, at.x, at.z);
            bot.zza = 0.6f;
        }
        return true;
    }

    void stop() {
        if (tool != null) tool.release(bot);
        tool = null;
        attached = false;
    }

    /** The floor at or a little below the target (in native coordinates). */
    @Nullable
    private Vec3 floorUnder(Vec3 target) {
        Vec3 from = target.add(0, 0.6, 0);
        BlockHitResult hit = bot.level().clip(new ClipContext(from, from.add(0, -3.5, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot));
        return hit.getType() == HitResult.Type.BLOCK && !hit.isInside() ? hit.getLocation() : null;
    }

    @Nullable
    private Vec3 ray(Vec3 from, Vec3 to) {
        BlockHitResult hit = bot.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot));
        return hit.getType() == HitResult.Type.BLOCK ? Ships.toWorld(bot.level(), hit.getLocation()) : null;
    }

    /** For a cable that hauls in: something visible just above and around the landing (a tree, a wall, a ceiling). */
    @Nullable
    private Vec3 haulAnchor(GrappleTool t, Vec3 eyes, Vec3 at) {
        double range = t.range(bot);
        Vec3 best = null;
        double bestScore = Double.MAX_VALUE;
        for (double y = HOOK_ABOVE + 0.5; y <= 6.5; y += 1) {
            for (double x = -3; x <= 3; x += 1) {
                for (double z = -3; z <= 3; z += 1) {
                    Vec3 dir = at.add(x, y, z).subtract(eyes).normalize();
                    Vec3 hit = ray(eyes, eyes.add(dir.scale(range)));
                    if (hit == null || hit.y < at.y + HOOK_ABOVE) continue;
                    double side = Math.hypot(hit.x - at.x, hit.z - at.z);
                    if (side > 3.2) continue;
                    double score = side + Math.abs(hit.y - at.y - 2.5) * 0.5;
                    if (score < bestScore) {
                        bestScore = score;
                        best = hit;
                    }
                }
            }
        }
        return best;
    }

    /** For a single pull: try steeper and steeper shots and work out where each would bring the bot down. */
    @Nullable
    private Vec3 flingAnchor(GrappleTool t, Vec3 eyes, Vec3 at) {
        double range = t.range(bot);
        Vec3 to = at.subtract(eyes);
        double level = to.horizontalDistance(), up = Math.toDegrees(Math.atan2(to.y, level));
        double yaw = Math.atan2(to.z, to.x);
        Vec3 best = null;
        double bestMiss = 1.2;
        for (double turn : new double[]{0, -12, 12}) {
            for (double pitch = Math.max(-10, up - 5); pitch <= 85; pitch += 3) {
                double p = Math.toRadians(pitch), w = yaw + Math.toRadians(turn);
                Vec3 dir = new Vec3(Math.cos(w) * Math.cos(p), Math.sin(p), Math.sin(w) * Math.cos(p));
                Vec3 hit = ray(eyes, eyes.add(dir.scale(range)));
                if (hit == null || hit.distanceTo(eyes) < 3) continue;
                double miss = fly(hit, t.flingSpeed(), at);
                if (miss < bestMiss) {
                    bestMiss = miss;
                    best = hit;
                    if (miss < 0.6) return best;
                }
            }
        }
        return best;
    }

    /** Plays out a pull towards {@code anchor} with steering. How far from the landing it ends; huge if it hurts. */
    private double fly(Vec3 anchor, double speed, Vec3 at) {
        Level level = bot.level();
        AABB box = bot.getBoundingBox();
        Vec3 pos = bot.position();
        Vec3 v = anchor.subtract(pos.add(0, bot.getBbHeight() * 0.5, 0)).normalize().scale(speed);
        if (v.y < 0.3) v = new Vec3(v.x, 0.3, v.z);
        double top = pos.y;
        // it stands on the ground in the tick it is flung, and ground friction takes its share of the first step
        double drag = Air.DRAG * level.getBlockState(bot.getOnPos()).getBlock().getFriction();
        for (int n = 0; n < 90; n++, drag = Air.DRAG) {
            Vec3 miss = Air.miss(pos, v, at);
            double off = miss.horizontalDistance();
            if (off > 0.05) v = v.add(miss.scale(Math.min(1, off * 4) * Air.STEER / off));
            Vec3 moved = Entity.collideBoundingBox(bot, v, box, level, List.of());
            pos = pos.add(moved);
            box = box.move(moved);
            top = Math.max(top, pos.y);
            boolean landed = v.y < 0 && moved.y > v.y + 1.0e-5;
            if (landed) return top - pos.y > MAX_DROP ? Double.MAX_VALUE : pos.distanceTo(at);
            if (pos.y < at.y - 6 && v.y < 0) return Double.MAX_VALUE;
            v = new Vec3(Math.abs(moved.x - v.x) > 1.0e-5 ? 0 : v.x * drag, (moved.y < v.y - 1.0e-5 ? 0 : v.y) - Air.GRAVITY, Math.abs(moved.z - v.z) > 1.0e-5 ? 0 : v.z * drag);
            v = new Vec3(v.x, v.y * Air.DRAG_Y, v.z);
        }
        return Double.MAX_VALUE;
    }
}
