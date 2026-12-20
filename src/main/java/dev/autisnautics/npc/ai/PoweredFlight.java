package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Short powered crossings in loaded terrain. Fly above the obstruction, then descend onto solid ground. */
final class PoweredFlight {
    private final BotPlayer bot;
    private Vec3 landing, requested, bend, launch, passedBend;
    private boolean returning;
    private double altitude;
    private long until;
    private boolean crossing;
    private boolean jumping, airborne, boosted, angel;

    PoweredFlight(BotPlayer bot) { this.bot = bot; }

    boolean start(Target target) {
        if (!bot.onGround() || bot.isPassenger() || bot.isInWater()
                || Ships.under(bot) != null || Ships.at(bot.level(), target.pos()) != null) return false;
        Vec3 from = bot.position(), to = target.pos();
        requested=to;
        returning=false;
        passedBend=null;
        if (target.reach()) {
            double horizontal=to.subtract(from).horizontalDistance();
            if (horizontal<6 || horizontal>31 || !bot.level().isLoaded(BlockPos.containing(to))
                    || !bot.jetpacks.ready(bot,35) && !bot.jetpacks.hasSpare(bot,35)) return false;
            to=IslandTravel.workLanding(bot,target,from);
            if (to==null) return false;
        }
        double distance = to.subtract(from).horizontalDistance();
        double rise = to.y - from.y;
        jumping = false;
        // Jump from the foot of a wall. Reserve clearance above both the
        // takeoff and landing columns for the second impulse and its apex.
        if (distance >= 0.7 && distance <= 1.55 && (Math.abs(rise-2)<0.05 || rise>=4.95 && rise<=6.05)
                && bot.getDeltaMovement().horizontalDistance()<0.05 && safeLanding(to)) {
            angel = rise>3;
            if (angel ? dev.autisnautics.npc.compat.Spellstones.angelBoost(bot,false) : bot.artifacts.ready(bot)) {
                double height = angel ? 9 : 3;
                Vec3 top = from.add(0,height,0);
                Vec3 above = new Vec3(to.x,top.y,to.z);
                if (clear(from,top) && clear(top,above) && clear(to,above)) {
                    jumping = true;
                    airborne = boosted = false;
                    landing = to;
                    until = bot.level().getGameTime()+45;
                    return true;
                }
            }
        }
        if (distance > 28 || rise > 16 || rise < -7 || distance < 3 && rise < 2
                || !safeLanding(to)) return false;
        boolean ready=bot.jetpacks.ready(bot,35);
        if (!ready && !bot.jetpacks.hasSpare(bot,35)) return false;
        double bottom = Math.max(from.y, to.y) + 0.8;
        bend=null;
        // Prefer a straight crossing. Only try a lateral waypoint if every
        // direct altitude is blocked. Keep the entire route within flight range.
        for (int pass=0; pass<(distance>=6 ? 2 : 1); pass++) {
          for (double y = bottom; y <= bottom + 6; y++) {
            Vec3 a = new Vec3(from.x, y, from.z), b = new Vec3(to.x, y, to.z);
            if (!clear(from, a) || !clear(to, b)) break;
            // Momentum carries the bot above the release point.
            if (pass==0) {
                if (!corridor(a,b)) continue;
            } else {
                bend=detour(a,b);
                if (bend==null) continue;
            }
            if (!ready && !bot.jetpacks.equipSpare(bot,35)) return false;
            landing = to;
            launch=from;
            altitude = y;
            crossing = false;
            until = bot.level().getGameTime() + 850;
            return true;
          }
        }
        return false;
    }

    private boolean corridor(Vec3 a,Vec3 b) {
        return clear(a,b) && clear(a.add(0,1,0),b.add(0,1,0));
    }

    private Vec3 detour(Vec3 a,Vec3 b) {
        var side=b.subtract(a).normalize().cross(new Vec3(0,1,0));
        var center=a.lerp(b,0.5);
        for (int offset=3;offset<=9;offset+=2) {
            for (int sign:new int[]{1,-1}) {
                var via=center.add(side.scale(sign*offset));
                if (a.distanceTo(via)+via.distanceTo(b)>28) return null;
                if (corridor(a,via) && corridor(via,b)) return via;
            }
        }
        return null;
    }

    private boolean safeLanding(Vec3 to) {
        BlockPos floor = BlockPos.containing(to.add(0,-0.01,0));
        var level = bot.level();
        if (!level.isLoaded(floor) || !level.getWorldBorder().isWithinBounds(floor)) return false;
        var state = level.getBlockState(floor);
        return !Snapshots.isDanger(state) && state.isFaceSturdy(level, floor, Direction.UP)
            && Math.abs(floor.getY() + 1 - to.y) < 0.01;
    }

    private boolean clear(Vec3 start, Vec3 end) {
        int n = Math.max(1, (int)Math.ceil(start.distanceTo(end) * 2));
        var level = bot.serverLevel();
        var fields = MachineFields.nearby(bot);
        for (int i=0; i<=n; i++) {
            Vec3 p = start.lerp(end, (double)i / n);
            AABB box = bot.getDimensions(bot.getPose()).makeBoundingBox(p).inflate(0.08,0,0.08);
            for (var field : fields) if (field.intersects(box)) return false;
            for (BlockPos cell : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                    BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                if (!level.isLoaded(cell) || !level.getWorldBorder().isWithinBounds(cell)) return false;
                var state = level.getBlockState(cell);
                if (Snapshots.isDanger(state) || !state.getFluidState().isEmpty()) return false;
            }
            if (!level.noCollision(bot, box)) return false;
        }
        return true;
    }

    private boolean jump(Vec3 p) {
        if (bot.onGround()) {
            if (airborne) return false;
            bot.setJumping(true);
            return true;
        }
        airborne = true;
        Vec3 v = bot.getDeltaMovement();
        if (!boosted) {
            // Boost at the first apex. Angel's Blessing amplifies existing motion.
            if (v.y>0.01) return true;
            if (v.y < -0.09 || !clear(p,p.add(0,angel ? 7.5 : 1.4,0))) return false;
            if (angel) {
                bot.setXRot(-90);
                if (!dev.autisnautics.npc.compat.Spellstones.angelBoost(bot,true)) return false;
            } else if (!bot.artifacts.doubleJump(bot)) return false;
            boosted = true;
        }
        Vec3 steer = landing.subtract(p).subtract(v.scale(4));
        if (steer.horizontalDistance()>0.05) {
            Look.face(bot,p.x+steer.x,p.z+steer.z);
            bot.setSprinting(true);
            bot.zza = (float)Math.min(1,steer.horizontalDistance()*3);
        }
        return true;
    }

    private boolean turnBack(Vec3 p) {
        if (returning || bot.onGround() || !safeLanding(launch)) return false;
        var aboveLaunch=new Vec3(launch.x,altitude,launch.z);
        var aboveHere=new Vec3(p.x,altitude,p.z);
        if (!clear(launch,aboveLaunch) || !clear(p,aboveHere)) return false;
        if (passedBend==null ? !corridor(aboveHere,aboveLaunch)
                : !corridor(aboveHere,passedBend) || !corridor(passedBend,aboveLaunch)) return false;
        returning=true;
        bend=passedBend;
        landing=launch;
        crossing=p.y>=altitude-0.2;
        until=bot.level().getGameTime()+850;
        return true;
    }

    boolean returned() { return returning && bot.onGround() && bot.position().distanceTo(launch)<1.5; }

    boolean tick(Target target) {
        Vec3 p = bot.position();
        if (bot.level().getGameTime() > until || bot.isPassenger() || bot.isInWater()) return false;
        if (jumping) return target.pos().distanceToSqr(requested)<=1 && safeLanding(landing) && jump(p);
        if (!bot.jetpacks.ready(bot,2)) return false;
        if ((!returning && target.pos().distanceToSqr(requested)>1 || !safeLanding(landing)
                || !clear(landing,landing)) && !turnBack(p)) return false;
        if (!returning && crossing && bot.tickCount%4==0) {
            var next=bend==null ? landing : bend;
            var ahead=new Vec3(next.x,altitude,next.z);
            if (!clear(new Vec3(p.x,altitude,p.z),ahead) && !turnBack(p)) return false;
        }
        double distance = p.subtract(landing).horizontalDistance();
        if (NpcDebug.ON && bot.tickCount % 10 == 0) NpcDebug.log("jetpack to {} from {} at {}", landing, p, bot.getDeltaMovement());
        if (crossing && bot.onGround()) return false;
        if (!crossing && p.y >= altitude - 0.2) crossing = true;
        if (crossing && bend!=null && bend.subtract(p).horizontalDistance()<0.55
                && clear(p,landing.add(0,p.y-landing.y,0))) {
            passedBend=bend;
            bend=null;
        }
        boolean descend = crossing && bend==null && distance < 0.5;
        var velocity = bot.getDeltaMovement();
        boolean climb = !descend && p.y + Math.max(0, velocity.y) * 2 < altitude;
        if (climb && !clear(p, p.add(0, 0.65, 0))) return false;
        if (climb && bot.onGround()) bot.setJumping(true);
        // Brake before the emergency fall threshold on a planned descent.
        boolean brake=descend && p.y-landing.y>0.35 && velocity.y < -0.38;
        bot.jetpacks.climb(climb || brake);
        if (crossing) {
            // Counter horizontal momentum before the landing pad.
            Vec3 steer = (bend==null ? landing : bend).subtract(p).subtract(velocity.scale(5));
            double error = steer.horizontalDistance();
            if (error > 0.09) {
                Look.face(bot, p.x + steer.x, p.z + steer.z);
                bot.zza = (float)Math.min(1, error * 1.4);
            }
            if (bot.horizontalCollision || !clear(p, p.add(velocity.x * 2, 0, velocity.z * 2))) return false;
        }
        return true;
    }
}
