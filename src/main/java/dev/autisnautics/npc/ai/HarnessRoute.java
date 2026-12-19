package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import javax.annotation.Nullable;

/** Plan a walk to the near side of a cliff, a vertical traverse, then a fresh
 * route from the far side. Only solid ledges and loaded, clear shafts qualify. */
record HarnessRoute(BlockPos approach, BlockPos landing) {
    @Nullable static HarnessRoute plan(BotPlayer bot, Target target) {
        BlockPos from = bot.blockPosition(), to = BlockPos.containing(target.pos());
        int rise = to.getY()-from.getY();
        if (Math.abs(rise)<2 || !bot.onGround() || bot.isPassenger() || Ships.under(bot)!=null
                || Ships.at(bot.level(),target.pos())!=null) return null;
        int dx=to.getX()-from.getX(), dz=to.getZ()-from.getZ();
        int length=Math.max(Math.abs(dx),Math.abs(dz));
        var level=bot.serverLevel();
        var fields=MachineFields.nearby(bot);
        HarnessRoute best=null;
        double bestCost=Double.MAX_VALUE;
        // Inspect the line to the goal and the two adjacent lanes. Each wall
        // can be an intermediate step even if the destination is higher.
        for (int i=0; i<=Math.min(length,32); i++) {
            int x=from.getX()+Math.round((float)dx*i/Math.max(length,1));
            int z=from.getZ()+Math.round((float)dz*i/Math.max(length,1));
            for (int side=-1; side<=1; side++) {
                BlockPos base=new BlockPos(x+(Math.abs(dx)<Math.abs(dz)?side:0),from.getY(),
                        z+(Math.abs(dx)>=Math.abs(dz)?side:0));
                if (!level.isLoaded(base) || !floor(bot,base)) continue;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    BlockPos wall=base.relative(d);
                    if (!level.isLoaded(wall)) continue;
                    boolean up=rise>0;
                    BlockPos low=up?base:wall, high=up?wall:base;
                    int height=0;
                    while (height<24 && height<Math.abs(rise)+1) {
                        BlockPos solid=up?wall.above(height):base.below(height+1);
                        BlockPos clear=up?base.above(height):wall.below(height+1);
                        if (!level.getBlockState(solid).isFaceSturdy(level,solid,up ? d.getOpposite() : d)
                                || !level.getBlockState(clear).getCollisionShape(level,clear).isEmpty()) break;
                        height++;
                    }
                    if (height<2) continue;
                    if (up) high=high.above(height);
                    else low=low.below(height);
                    BlockPos end=up?high:low;
                    double cost=base.distSqr(from)+end.distSqr(to);
                    if (cost>=bestCost || !floor(bot,end) || !level.getFluidState(end).isEmpty()) continue;
                    var shaft=bot.getBoundingBox().move(Vec3.atBottomCenterOf(low).subtract(bot.position())).expandTowards(0,height+0.25,0);
                    var lip=bot.getBoundingBox().move(Vec3.atBottomCenterOf(high).subtract(bot.position())).expandTowards(0,0.25,0);
                    if (!level.noCollision(bot,shaft) || !level.noCollision(bot,lip)
                            || MachineFields.unsafeVolume(bot,shaft,fields) || MachineFields.unsafeVolume(bot,lip,fields)) continue;
                    best=new HarnessRoute(base,end);
                    bestCost=cost;
                }
            }
        }
        return best;
    }

    private static boolean floor(BotPlayer bot,BlockPos feet) {
        var level=bot.level();
        BlockPos floor=feet.below();
        return level.getBlockState(floor).isFaceSturdy(level,floor,Direction.UP)
            && level.getBlockState(feet).getCollisionShape(level,feet).isEmpty();
    }
}
