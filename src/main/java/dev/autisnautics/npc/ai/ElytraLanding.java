package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Emergency glide. Only supplies the flight request and look direction. */
public final class ElytraLanding {
    private Vec3 landing;

    public void tick(BotPlayer bot) {
        if (bot.onGround() || bot.isPassenger() || bot.isInWater() || bot.isInLava() || bot.onClimbable()) {
            landing = null;
            return;
        }
        if (!bot.isFallFlying()) {
            landing = null;
            if (bot.getDeltaMovement().y > -0.55 || bot.jetpacks.ready(bot,1) || !dev.autisnautics.npc.compat.CaelusFlight.start(bot)) return;
            landing = bot.position();
        }
        if (landing == null) return;
        // Look back toward the launch column to bleed speed instead of accelerating away.
        // Only adjust course for an unsafe surface once the ground is visible.
        if ((bot.tickCount & 3) == 0) {
            BlockPos origin = BlockPos.containing(landing.x,bot.getY(),landing.z);
            BlockPos below = surface(bot,origin);
            if (below != null && !safe(bot,below)) {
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
        return !Snapshots.isDanger(floor) && floor.isFaceSturdy(level,pos,Direction.UP)
            && level.isEmptyBlock(pos.above()) && level.isEmptyBlock(pos.above(2));
    }
}
