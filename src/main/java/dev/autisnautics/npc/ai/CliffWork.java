package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.HarnessClimb;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** A work position on a cliff is temporary. Keep the legs active until the
 * bot returns to its approach, even if a new order cancels the drill. */
final class CliffWork {
    private final HarnessClimb legs = new HarnessClimb();
    private Gatherer owner;
    private Vec3 home, station;
    private boolean returning, attached;
    private int deadline;

    static BlockPos approach(BotPlayer bot, BlockPos ore) {
        int rise = ore.getY()-bot.getBlockY();
        if (rise<4 || rise>24 || Ships.under(bot)!=null || Ships.at(bot.level(),ore)!=null) return null;
        var level=bot.serverLevel();
        var fields=MachineFields.nearby(bot);
        BlockPos best=null;
        double distance=Double.MAX_VALUE;
        for (Direction d: Direction.Plane.HORIZONTAL) {
            BlockPos base=ore.relative(d).below(rise);
            double cost=bot.distanceToSqr(Vec3.atBottomCenterOf(base));
            if (cost>=distance || !level.isLoaded(base) || !level.getBlockState(base.below()).isFaceSturdy(level,base.below(),Direction.UP)) continue;
            var shaft=bot.getBoundingBox().move(Vec3.atBottomCenterOf(base).subtract(bot.position())).expandTowards(0,rise-1,0);
            if (!level.noCollision(bot,shaft) || MachineFields.unsafeVolume(bot,shaft,fields)) continue;
            boolean solid=true;
            for (int i=1;i<=rise;i++) {
                BlockPos p=ore.below(i);
                if (!level.getBlockState(p).isFaceSturdy(level,p,d) || !level.getFluidState(base.above(i)).isEmpty()) {
                    solid=false;
                    break;
                }
            }
            if (solid) { best=base; distance=cost; }
        }
        return best;
    }

    boolean start(BotPlayer bot,Gatherer worker,BlockPos base,BlockPos ore) {
        if (owner!=null || !bot.onGround() || !base.equals(approach(bot,ore))) return false;
        home=Vec3.atBottomCenterOf(base);
        station=home.add(0,ore.getY()-base.getY()-1,0);
        if (!legs.reserveTrip(bot,station.y-home.y) || !legs.start(bot,station)) return false;
        owner=worker;
        deadline=bot.tickCount+960;
        attached=returning=false;
        return true;
    }

    boolean working(Gatherer worker) { return owner==worker && attached && !returning; }

    void recall(Gatherer worker) {
        if (owner!=worker || returning) return;
        returning=true;
        legs.lowerTo(home);
    }

    void stop(BotPlayer bot) {
        legs.stop(bot);
        owner=null;
    }

    /** Own the movement during ascent and descent. At the work height the
     * regular gather state machine can run while the leg solver holds on. */
    boolean tick(BotPlayer bot) {
        if (owner==null) return false;
        if (!returning && (bot.tickCount>=deadline || !legs.returnFunded(bot,bot.getY()-home.y))) {
            owner.abortCliff();
        }
        if (returning) {
            if (!legs.tick(bot)) stop(bot);
            return true;
        }
        if (!attached && bot.position().distanceTo(station)<0.36) attached=true;
        if (attached) {
            if (legs.hold(bot)) return false;
            owner.abortCliff();
            return true;
        }
        if (legs.tick(bot)) return true;
        owner.abortCliff();
        stop(bot);
        return true;
    }
}
