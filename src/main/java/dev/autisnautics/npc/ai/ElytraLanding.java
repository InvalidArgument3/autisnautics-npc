package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Emergency glide. Steers toward ledges and charges an equipped Ornithopter over open air. */
public final class ElytraLanding {
    private Vec3 landing;
    private final dev.autisnautics.npc.compat.Ornithopter wing=new dev.autisnautics.npc.compat.Ornithopter();
    private boolean needLift, rising;

    private void reset() {
        landing=null;
        needLift=rising=false;
        wing.cancel();
    }

    public void tick(BotPlayer bot) {
        if (bot.onGround() || bot.isPassenger() || bot.isInWater() || bot.isInLava() || bot.onClimbable()) {
            reset();
            return;
        }
        if (!bot.isFallFlying()) {
            reset();
            if (bot.getDeltaMovement().y > -0.55 || bot.jetpacks.ready(bot,1) || !dev.autisnautics.npc.compat.CaelusFlight.start(bot)) return;
            landing = bot.position();
        }
        if (landing == null) return;
        if (rising && bot.getDeltaMovement().y>0.55) {
            bot.setXRot(-90);
            return;
        }
        rising=false;
        // Look back toward the launch column to bleed speed instead of accelerating away.
        // Only adjust course for an unsafe surface once the ground is visible.
        if ((bot.tickCount & 3) == 0) {
            BlockPos origin = BlockPos.containing(landing.x,bot.getY(),landing.z);
            BlockPos below = surface(bot,origin);
            needLift=false;
            if (below == null) {
                Vec3 ledge = findLedge(bot);
                if (ledge != null) landing = ledge;
                else needLift=wing.available(bot) && nearbyShelf(bot);
            } else if (!safe(bot,below)) {
                for (int radius=1; radius<=5; radius++) {
                    boolean found = false;
                    for (Direction dir : Direction.Plane.HORIZONTAL) {
                        BlockPos candidate = surface(bot,origin.relative(dir,radius));
                        if (candidate != null && safe(bot,candidate)) {
                            landing = Vec3.atBottomCenterOf(candidate.above());
                            found = true;
                            break;
                        }
                    }
                    if (found) break;
                }
            }
        }
        Vec3 toward = landing.subtract(bot.position());
        if (toward.horizontalDistanceSqr() > 0.25) Look.face(bot,landing.x,landing.z);
        else if (bot.getDeltaMovement().horizontalDistanceSqr() > 0.01)
            Look.face(bot,bot.getX()-bot.getDeltaMovement().x,bot.getZ()-bot.getDeltaMovement().z);
        bot.setXRot(-12);
        if (needLift && clearAbove(bot)) {
            rising=wing.tick(bot);
            if (rising) needLift=false;
        } else wing.cancel();
    }

    private static boolean nearbyShelf(BotPlayer bot) {
        for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
            if(dx==0 && dz==0) continue;
            for(int distance=2;distance<=8;distance++) {
                var p=surface(bot,bot.blockPosition().offset(dx*distance,10,dz*distance));
                if(p!=null && safe(bot,p)) return true;
            }
        }
        return false;
    }

    private static boolean clearAbove(BotPlayer bot) {
        var box=bot.getBoundingBox().inflate(0.75,0,0.75).expandTowards(0,22,0);
        return box.maxY<bot.level().getMaxBuildHeight()
            && !MachineFields.unsafeVolume(bot,box,MachineFields.nearby(bot))
            && bot.level().noCollision(bot,box);
    }

    // When falling over a gap, look along eight bearings for an exposed shelf.
    // Aim one block inland where possible so braking does not carry us off the lip.
    private static Vec3 findLedge(BotPlayer bot) {
        var origin=bot.blockPosition();
        var fields=MachineFields.nearby(bot);
        for(int radius=1;radius<=8;radius++) {
            for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
                if(dx==0 && dz==0) continue;
                var floor=surface(bot,origin.offset(dx*radius,0,dz*radius));
                if(floor==null || floor.getY()+2>=bot.getY() || !safe(bot,floor)) continue;
                var inland=floor.offset(dx,0,dz);
                if(bot.level().isLoaded(inland) && safe(bot,inland)) floor=inland;
                Vec3 target=Vec3.atBottomCenterOf(floor.above());
                Vec3 delta=target.subtract(bot.position());
                if(delta.horizontalDistance()>-delta.y*1.5) continue;
                var step=delta.multiply(1,0,1).scale(1.0/(radius+1));
                var box=bot.getBoundingBox().expandTowards(step);
                boolean clear=true;
                for(int i=0;i<=radius;i++) {
                    var part=box.move(step.scale(i));
                    if(MachineFields.unsafeVolume(bot,part,fields) || !bot.level().noCollision(bot,part)) {
                        clear=false;
                        break;
                    }
                }
                var descent=bot.getBoundingBox().move(delta).expandTowards(0,-delta.y,0);
                if(clear && !MachineFields.unsafeVolume(bot,descent,fields)
                        && bot.level().noCollision(bot,descent)) return target;
            }
        }
        return null;
    }

    private static BlockPos surface(BotPlayer bot, BlockPos origin) {
        var level = bot.level();
        if (!level.isLoaded(origin)) return null;
        for (int i=0;i<=12;i++) {
            BlockPos p = origin.below(i);
            var state = level.getBlockState(p);
            if (Snapshots.isDanger(state) || !state.getCollisionShape(level,p).isEmpty()) return p;
        }
        return null;
    }

    private static boolean safe(BotPlayer bot, BlockPos pos) {
        var level = bot.level();
        var floor = level.getBlockState(pos);
        return level.getWorldBorder().isWithinBounds(pos)
            && !MachineFields.unsafeStep(bot,pos.getX(),pos.getY()+1,pos.getZ())
            && !Snapshots.isDanger(floor) && floor.isFaceSturdy(level,pos,Direction.UP)
            && level.isEmptyBlock(pos.above()) && level.isEmptyBlock(pos.above(2));
    }
}
