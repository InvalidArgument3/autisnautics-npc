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
    private BlockPos destination, hop, compass;
    private boolean returning, scanning;
    private int elapsed, retries, retryAt;
    private static final int SPACING = 24;
    private static final int RINGS=(NpcConfig.MAX_RESOURCE_RADIUS+39)/40;
    static final int MAX_POINTS=2+4*RINGS*(RINGS+1);

    ResourceSearch(BotPlayer bot, Navigator nav) {
        this.bot = bot;
        this.nav = nav;
        leads = new BlockFinder(bot);
    }

    void reset() {
        leads.reset();
        retries = retryAt = 0;
        destination = hop = compass = null;
        returning = scanning = false;
        elapsed = 0;
    }

    boolean allowed(Order o) {
        return NpcConfig.EXPLORE_RADIUS.get() > 0 && o.scoutStops < MAX_POINTS && !bot.isPassenger()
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
            if(o.scoutIndex==0) compass=dev.autisnautics.npc.compat.BiomeCompass.lead(bot,item,o.pos,radius);
            leads.start(blocks, o.pos, radius, BlockFinder.Mode.SURFACE);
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

    // Probe the nearby corridor first. Farther out, 40-block rings keep adjacent
    // collection areas overlapping, including the outer edge of the configured range.
    private static BlockPos waypoint(BlockPos origin,int index,int range) {
        if(index==0) return origin.east(Math.min(SPACING,range));
        if(index==1 && range>=48) return origin.east(48);
        index-=range>=48 ? 2 : 1;
        for(int ring=1;ring<=RINGS;ring++) {
            int distance=Math.min(range,ring*40);
            int points=8*ring;
            if(index<points) {
                double angle=2*Math.PI*index/points;
                int x=(int)Math.round(distance*Math.cos(angle));
                int z=(int)Math.round(distance*Math.sin(angle));
                if(x*x+z*z>range*range) {
                    if(Math.abs(x)>Math.abs(z)) x-=Integer.signum(x);
                    else z-=Integer.signum(z);
                }
                return origin.offset(x,0,z);
            }
            if(distance==range) break;
            index-=points;
        }
        return null;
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
        if (destination == null && compass!=null && !returning) {
            destination=compass;
            compass=null;
        }
        if (destination == null) {
            if (o.scoutIndex >= MAX_POINTS) return Result.EXHAUSTED;
            BlockPos candidate = waypoint(o.pos, o.scoutIndex++, range);
            if (candidate==null) return Result.EXHAUSTED;
            destination = candidate;
        }
        if (++elapsed > (returning ? 1800 : 600) + Math.max(0,range-96)*8 || !bot.level().getWorldBorder().isWithinBounds(destination)) return failed(o);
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
            // A ticket boundary can leave the full hop unloaded. Advance to the
            // loaded edge before giving up the compass bearing.
            double distance = delta.horizontalDistance();
            for (double stride = Math.min(13, distance); ; stride -= 4) {
                double scale = distance == 0 ? 1 : stride / distance;
                BlockPos point = BlockPos.containing(bot.getX() + delta.x * scale, bot.getY(), bot.getZ() + delta.z * scale);
                hop = landing(returning && scale == 1 ? destination : point);
                if (hop != null || stride <= 8) break;
            }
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
                retryAt = elapsed + bot.brain.practice.work().choose(20,12,28);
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
        // Prefer nearby walkable ground over a roof directly above a blocked tile.
        for (int i = 0; i <= 16; i++) {
            for (int d = 0; d <= 3; d++) {
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    BlockPos p = point.relative(side, d);
                    if (!level.isLoaded(p) || !level.getWorldBorder().isWithinBounds(p)) continue;
                    BlockPos feet = p.above((i % 2 == 0 ? 1 : -1) * ((i + 1) / 2));
                    if (!Snapshots.isDanger(level.getBlockState(feet.below())) && level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)
                        && level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above())) return feet;
                    if (d == 0) break;
                }
            }
        }
        return null;
    }
}
