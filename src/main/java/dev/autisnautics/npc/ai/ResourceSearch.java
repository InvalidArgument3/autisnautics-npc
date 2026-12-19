package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.function.Predicate;

/** One excursion per missing ingredient. Only the normal navigator can move the bot or request terrain. */
final class ResourceSearch {
    enum Result { MOVING, CHECK_SITE, HOME, EXHAUSTED, STRANDED }
    private final BotPlayer bot;
    private final Navigator nav;
    private final BlockFinder leads;
    private BlockPos destination, hop;
    private boolean returning, scanning;
    private int elapsed, retries, retryAt;
    private static final int SPACING = 24;

    ResourceSearch(BotPlayer bot, Navigator nav) {
        this.bot = bot;
        this.nav = nav;
        leads = new BlockFinder(bot);
    }

    void reset() {
        leads.reset();
        retries = retryAt = 0;
        destination = hop = null;
        returning = scanning = false;
        elapsed = 0;
    }

    boolean allowed(Order o) {
        return NpcConfig.EXPLORE_RADIUS.get() > 0 && o.scoutStops < 64 && !bot.isPassenger()
            && Ships.under(bot) == null && Ships.at(bot.level(), o.pos) == null;
    }

    void start(Order o, Item item, Predicate<BlockState> blocks) {
        reset();
        o.scoutAway = true;
        nav.stop();
        bot.brain.say(Component.literal("Exploring for ").append(item.getDescription()).append("."));
        int radius = NpcConfig.EXPLORE_RADIUS.get();
        if (o.scoutSite != null && o.scoutSite.distSqr(o.pos) <= (double)radius * radius) {
            destination = o.scoutSite;
        } else if (item == Items.MILK_BUCKET || item == Items.EGG) {
            Vec3 origin = Vec3.atCenterOf(o.pos);
            // Loaded animals and loose drops are better leads than a blind walk.
            destination = bot.level().getEntities(bot, new AABB(origin, origin).inflate(radius, 20, radius),
                    e -> e.isAlive() && e.distanceToSqr(origin) <= radius * radius
                    && (e instanceof ItemEntity d && d.getItem().is(item)
                        || e instanceof Animal a && !a.isBaby() && (item == Items.EGG ? a instanceof Chicken : a instanceof Cow))
                    && Protection.canUse(bot, Ships.nativeBlock(e)))
                .stream().min(Comparator.comparingDouble(bot::distanceToSqr)).map(Entity::blockPosition).orElse(null);
        } else if (blocks != null) {
            leads.start(blocks, o.pos, Math.min(80, radius), BlockFinder.Mode.SURFACE);
            scanning = true;
        }
    }

    void next(Order o) {
        nav.stop();
        retries = retryAt = 0;
        hop = destination = o.scoutSite = null;
        elapsed = 0;
    }

    void home(Order o) {
        next(o);
        returning = true;
        destination = o.pos;
    }

    String status() {
        return (returning ? "returning" : "exploring") + (destination == null ? "" : " toward " + destination.toShortString());
    }

    // Clockwise square rings, starting east. Each search resumes at the next unvisited point.
    private static BlockPos waypoint(BlockPos origin, int index, int range) {
        // Probe one more stride along the opening corridor before turning away from its loading edge.
        if (range >= 2 * SPACING) {
            if (index == 1) index = 8;
            else if (index >= 2 && index <= 8) index--;
        }
        int ring = 1;
        while (index >= 8 * ring) {
            index -= 8 * ring;
            ring++;
        }
        int x = ring, z = 0;
        if (index <= ring) z = index;
        else if (index <= 3 * ring) { x = 2 * ring - index; z = ring; }
        else if (index <= 5 * ring) { x = -ring; z = 4 * ring - index; }
        else if (index <= 7 * ring) { x = index - 6 * ring; z = -ring; }
        else z = index - 8 * ring;
        int stride = Math.min(SPACING, range);
        return origin.offset(x * stride, 0, z * stride);
    }

    Result tick(Order o) {
        if (scanning) {
            if (++elapsed > 200) {
                leads.reset();
                scanning = false;
                elapsed = 0;
                return Result.MOVING;
            }
            if (!leads.step()) return Result.MOVING;
            scanning = false;
            destination = leads.result();
            elapsed = 0;
        }
        int range = NpcConfig.EXPLORE_RADIUS.get();
        if (!returning && !allowed(o)) return Result.EXHAUSTED;
        if (destination == null) {
            if (o.scoutIndex >= 80) return Result.EXHAUSTED;
            BlockPos candidate = waypoint(o.pos, o.scoutIndex++, range);
            if (candidate.distSqr(o.pos) > (double)range * range) return Result.MOVING;
            destination = candidate;
        }
        if (++elapsed > (returning ? 1800 : 600) || !bot.level().getWorldBorder().isWithinBounds(destination)) return failed(o);
        BlockPos here = bot.blockPosition();
        if (hop == null) {
            if (nav.shortcut(destination)) return Result.MOVING;
            Vec3 delta = Vec3.atBottomCenterOf(destination).subtract(bot.position());
            if (delta.horizontalDistance() <= 3 && Math.abs(delta.y) <= (returning ? 2 : 8)) {
                nav.stop();
                if (returning) return Result.HOME;
                o.scoutStops++;
                o.scoutSite = here;
                return Result.CHECK_SITE;
            }
            // Short, loaded hops allow the existing remote work area to move along with us.
            double scale = Math.min(1, 13 / Math.max(1, delta.horizontalDistance()));
            BlockPos point = BlockPos.containing(bot.getX() + delta.x * scale, bot.getY(), bot.getZ() + delta.z * scale);
            hop = landing(returning && scale == 1 ? destination : point);
            if (hop == null) return failed(o);
        }
        if (elapsed < retryAt) return Result.MOVING;
        Target goal = Target.feet(Vec3.atBottomCenterOf(hop), 1.4);
        Navigator.State state = nav.scoutTo(goal, hop.asLong() ^ 0x52c017L);
        if (state == Navigator.State.FAILED) {
            nav.stop();
            if (++retries <= 3) {
                Snapshots snapshots = BotManager.get().thinking.snapshots;
                for (BlockPos p : BlockPos.betweenClosed(here, hop)) {
                    if ((p.getX() & 15) == 0 || (p.getZ() & 15) == 0) snapshots.changed(bot.serverLevel(), p);
                }
                snapshots.changed(bot.serverLevel(), here);
                snapshots.changed(bot.serverLevel(), hop);
                retryAt = elapsed + 20;
                return Result.MOVING;
            }
            // Check the reachable end of a partial path before abandoning the site.
            if (!returning && here.distSqr(destination) <= 13 * 13) {
                o.scoutStops++;
                o.scoutSite = here;
                return Result.CHECK_SITE;
            }
            return failed(o);
        }
        if (state == Navigator.State.ARRIVED) {
            nav.stop();
            retries = retryAt = 0;
            hop = null;
        }
        return Result.MOVING;
    }

    private Result failed(Order o) {
        next(o);
        return returning ? Result.STRANDED : Result.MOVING;
    }

    private BlockPos landing(BlockPos point) {
        var level = bot.level();
        for (int d = 0; d <= 3; d++) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos p = point.relative(side, d);
                if (!level.isLoaded(p) || !level.getWorldBorder().isWithinBounds(p)) continue;
                for (int i = 0; i <= 16; i++) {
                    BlockPos feet = p.above((i % 2 == 0 ? 1 : -1) * ((i + 1) / 2));
                    if (!Snapshots.isDanger(level.getBlockState(feet.below())) && level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)
                        && level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above())) return feet;
                }
                if (d == 0) break;
            }
        }
        return null;
    }
}
