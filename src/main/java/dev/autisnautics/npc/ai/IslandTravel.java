package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.AirMount;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;

/** Island crossings and safe surface rides. The server supplies motion for a rider without a client. */
final class IslandTravel {
    private LivingEntity mount;
    private Vec3 home,goal,bend;
    private boolean passedBend;
    private double altitude;
    private int phase,retry;
    private boolean returning, mounted;
    private int age,blocked,settle;
    private boolean intermediate;
    private double speed;
    private String mode="AIR";
    private boolean surface(BlockPos p,BotPlayer bot) {
        return mode.equals("LIQUID") && bot.level().getFluidState(p.below()).is(net.minecraft.tags.FluidTags.WATER)
            || pad(bot,p);
    }

    // Only ride a straight, supported corridor. Stop on land and replan at either end.
    private boolean surfaceRide(BotPlayer bot,Vec3 from,Vec3 to,double distance) {
        if(!dev.autisnautics.npc.compat.Cobble.ready() || distance<12 || distance>64 || Math.abs(from.y-to.y)>0.1 || !pad(bot,BlockPos.containing(to))) return false;
        boolean water=false;
        for(int i=0;i<=Math.ceil(distance);i++) {
            var p=BlockPos.containing(from.lerp(to,Math.min(1,i/distance)));
            if(!bot.level().isLoaded(p)) return false;
            if(bot.level().getFluidState(p.below()).is(net.minecraft.tags.FluidTags.WATER)) water=true;
            else if(!pad(bot,p)) return false;
        }
        if(!clear(bot,from.add(0,0.41,0),to.add(0,0.41,0),MachineFields.nearby(bot))) return false;
        mode=water?"LIQUID":"LAND";
        retry=bot.tickCount+60;
        mount=AirMount.launch(bot,mode);
        if(mount==null) return false;
        home=from; goal=to; age=blocked=0; mounted=returning=false;
        bend=null; phase=1;
        return true;
    }

    private static void debug(String s) {
        if(Boolean.getBoolean("autisnautics_npc.fullPackTest")) System.out.println("NPC_AIR "+s);
    }

    private static boolean pad(BotPlayer bot,BlockPos p) {
        return bot.level().isLoaded(p) && bot.level().getWorldBorder().isWithinBounds(p)
            && !Snapshots.isDanger(bot.level().getBlockState(p.below()))
            && !Snapshots.isDanger(bot.level().getBlockState(p))
            && !Snapshots.isDanger(bot.level().getBlockState(p.above()))
            && bot.level().getBlockState(p.below()).isFaceSturdy(bot.level(),p.below(),net.minecraft.core.Direction.UP)
            && bot.level().getFluidState(p).isEmpty() && !MachineFields.unsafeStep(bot,p.getX(),p.getY(),p.getZ());
    }

    boolean start(BotPlayer bot, Target t, GrappleTravel grapple, boolean harness) {
        if(mount!=null || bot.tickCount<retry || !bot.onGround() || bot.isPassenger()) return false;
        Vec3 from=bot.position(), to=Vec3.atBottomCenterOf(BlockPos.containing(t.pos()));
        double dist=to.subtract(from).horizontalDistance();
        if(dist<6 || dist>1024 || !bot.level().getWorldBorder().isWithinBounds(BlockPos.containing(to))) return false;
        mode="AIR";
        intermediate=dist>64 || Math.abs(to.y-from.y)>24 || !bot.level().isLoaded(BlockPos.containing(to));
        if(!intermediate && !t.reach() && !pad(bot,BlockPos.containing(to))) return false;
        int gap=0;
        for(int i=1;i<Math.min(64,dist);i++) {
            var p=BlockPos.containing(intermediate
                ? from.add((to.x-from.x)*i/dist,0,(to.z-from.z)*i/dist) : from.lerp(to,i/dist));
            if(!bot.level().isLoaded(p)) return false;
            boolean drop=true;
            for(int j=1;j<=6;j++) if(!bot.level().isEmptyBlock(p.below(j))) {drop=false;break;}
            gap=drop?gap+1:0;
            if(gap>=4) break;
        }
        if(!pad(bot,bot.blockPosition())) return false;
        if(gap<4) return !t.reach() && !intermediate && surfaceRide(bot,from,to,dist);
        if(harness && swingAcross(bot,grapple,from,to,t.reach())) {
            retry=bot.tickCount;
            return true;
        }
        retry=bot.tickCount+30;
        boolean stream=false;
        if(intermediate) {
            if(!AirMount.available(bot)) return false;
            Vec3 stop=waypoint(bot,from,to);
            if(stop!=null) to=stop;
            else {
                // Fly toward a known coordinate, checking each newly ticketed segment in flight.
                if(t.reach() || Math.abs(to.y-from.y)>64 || bot.record.lookaheadBlocked) return false;
                if(bot.level().isLoaded(BlockPos.containing(to)) && !pad(bot,BlockPos.containing(to))) return false;
                stream=true;
            }
            dist=to.subtract(from).horizontalDistance();
        } else if(t.reach()) {
            if(!harness && !AirMount.available(bot)) return false;
            to=workLanding(bot,t,from);
            if(to==null) return false;
            dist=to.subtract(from).horizontalDistance();
        }
        if(harness) {
            for(int i=(int)Math.min(12,dist);i>=6;i--) {
                var p=BlockPos.containing(from.lerp(to,i/dist));
                if(!pad(bot,p)) continue;
                Vec3 feet=Vec3.atBottomCenterOf(p);
                if(!hasRunout(bot,from,feet,to)) continue;
                if(grapple.start(feet)) return true;
            }
        }
        if(!AirMount.available(bot)) return false;
        home=from; goal=to;
        phase=0; returning=passedBend=false;
        if(stream) {
            altitude=Math.max(from.y,to.y)+8;
            bend=null;
            if(altitude+5>=bot.level().getMaxBuildHeight()
                || !clear(bot,from,new Vec3(from.x,altitude,from.z),MachineFields.nearby(bot))) return false;
        } else if(!route(bot,from,to) && !nearbyLanding(bot,from,to)) return false;
        age=blocked=0; mounted=false;
        mount=AirMount.launch(bot,mode);
        debug("launch "+mount);
        return mount!=null;
    }

    private boolean hasRunout(BotPlayer bot,Vec3 from,Vec3 feet,Vec3 dest) {
        if(feet.subtract(dest).horizontalDistance()<=3) return true;
        Vec3 forward=feet.subtract(from).multiply(1,0,1).normalize();
        return pad(bot,BlockPos.containing(feet.add(forward)));
    }

    // Try short swings before requiring a flyer or a loaded final destination.
    private boolean swingAcross(BotPlayer bot,GrappleTravel grapple,Vec3 from,Vec3 dest,boolean work) {
        Vec3 forward=dest.subtract(from).multiply(1,0,1).normalize();
        Vec3 side=new Vec3(-forward.z,0,forward.x);
        double distance=dest.subtract(from).horizontalDistance();
        int checked=0;
        for(int offset:new int[]{0,1,-1,2,-2}) {
            for(int d=(int)Math.min(12,distance);d>=6;d--) {
                var column=BlockPos.containing(from.add(forward.scale(d)).add(side.scale(offset)));
                if(work && column.getX()==(int)Math.floor(dest.x) && column.getZ()==(int)Math.floor(dest.z)) continue;
                for(int drop=0;drop<=2;drop++) {
                    var p=column.below(drop);
                    if(!pad(bot,p) || !bot.level().getWorldBorder().isWithinBounds(p)) continue;
                    Vec3 feet=Vec3.atBottomCenterOf(p);
                    // Leave room for momentum on a stepping stone.
                    if(!hasRunout(bot,from,feet,dest)) continue;
                    if(grapple.swingTo(feet)) return true;
                    if(++checked>=10) return false;
                }
            }
        }
        return false;
    }

    // Sample loaded columns in a narrow corridor. Each leg must make forward progress.
    private Vec3 waypoint(BotPlayer bot,Vec3 from,Vec3 dest) {
        Vec3 direction=new Vec3(dest.x-from.x,0,dest.z-from.z).normalize();
        Vec3 side=new Vec3(-direction.z,0,direction.x);
        var fields=MachineFields.nearby(bot);
        double distance=dest.subtract(from).horizontalDistance();
        int attempts=0;
        for(int d=(int)Math.min(64,distance-7);d>=12;d-=2) {
            for(int offset:new int[]{0,4,-4,8,-8}) {
                var column=BlockPos.containing(from.add(direction.scale(d)).add(side.scale(offset)));
                if(!bot.level().isLoaded(column) || !bot.level().getWorldBorder().isWithinBounds(column)) continue;
                for(int y=24;y>=-24;y--) {
                    var p=column.above(y);
                    if(bot.level().isEmptyBlock(p.below()) || !bot.level().isEmptyBlock(p) || !pad(bot,p)) continue;
                    var feet=Vec3.atBottomCenterOf(p);
                    if(feet.subtract(from).horizontalDistance()>64 || feet.subtract(dest).horizontalDistance()>distance-10
                        || !clear(bot,feet,feet.add(0,3,0),fields)) continue;
                    if(route(bot,from,feet)) return feet;
                    if(++attempts>=6) return null;
                }
            }
        }
        return null;
    }

    // Land beside the work, never on the block about to be removed.
    static Vec3 workLanding(BotPlayer bot,Target target,Vec3 from) {
        var level=bot.level();
        var work=BlockPos.containing(target.pos());
        var fields=MachineFields.nearby(bot);
        Vec3 best=null;
        double shortest=Double.POSITIVE_INFINITY;
        for(var p:BlockPos.betweenClosed(work.offset(-3,-3,-3),work.offset(3,3,3))) {
            if(p.getX()==work.getX() && p.getZ()==work.getZ()) continue;
            var feet=Vec3.atBottomCenterOf(p);
            var eye=feet.add(0,bot.getEyeHeight(),0);
            double distance=feet.subtract(from).horizontalDistance();
            if(distance<6 || distance>64 || distance>=shortest || Math.abs(feet.y-from.y)>24
                || eye.distanceTo(target.pos())>target.range() || !pad(bot,p)) continue;
            var hit=level.clip(new net.minecraft.world.level.ClipContext(eye,target.pos(),
                net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,bot));
            if(hit.getType()!=net.minecraft.world.phys.HitResult.Type.MISS && !hit.getBlockPos().equals(work)) continue;
            if(!clear(bot,feet,feet.add(0,3,0),fields)) continue;
            best=feet;
            shortest=distance;
        }
        return best;
    }

    // A canopy can leave room for a walker but block the mount's descent.
    private boolean nearbyLanding(BotPlayer bot,Vec3 from,Vec3 to) {
        var fields=MachineFields.nearby(bot);
        if(clear(bot,to,to.add(0,3,0),fields)) return false;
        var target=BlockPos.containing(to);
        for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL) {
            for(int i=0;i<=3;i++) {
                var p=target.relative(direction,i);
                if(!pad(bot,p)) break;
                var feet=Vec3.atBottomCenterOf(p);
                var body=bot.getBoundingBox().move(feet.subtract(from));
                if(!bot.level().noCollision(bot,body) || MachineFields.unsafeVolume(bot,body,fields)) break;
                if(i<2 || feet.subtract(from).horizontalDistance()>64) continue;
                if(route(bot,from,feet)) {
                    goal=feet;
                    return true;
                }
            }
        }
        return false;
    }

    // Prefer a low crossing. Try climbing above a ridge before taking a wide turn.
    private boolean route(BotPlayer bot,Vec3 from,Vec3 to) {
        var fields=MachineFields.nearby(bot);
        Vec3 side=new Vec3(from.z-to.z,0,to.x-from.x).normalize();
        bend=null;
        for(int rise:new int[]{3,6,10,15}) {
            altitude=Math.max(from.y,to.y)+rise;
            if(altitude+5>=bot.level().getMaxBuildHeight()) break;
            Vec3 a=new Vec3(from.x,altitude,from.z), b=new Vec3(to.x,altitude,to.z);
            if(!clear(bot,from,a,fields) || !clear(bot,to,b,fields)) break;
            if(clear(bot,a,b,fields)) return true;
            if(rise==3 || rise==10) {
                for(int offset:new int[]{5,-5,10,-10}) {
                    Vec3 via=a.lerp(b,0.5).add(side.scale(offset));
                    if(clear(bot,a,via,fields) && clear(bot,via,b,fields)) {
                        bend=via;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean clear(BotPlayer bot,Vec3 a,Vec3 b,java.util.List<AABB> fields) {
        int count=Math.max(1,(int)Math.ceil(a.subtract(b).horizontalDistance()));
        Vec3 step=b.subtract(a).scale(1.0/count);
        for(int i=0;i<count;i++) {
            Vec3 v=a.add(step.scale(i));
            var box=new AABB(v.x-1,v.y+(count==1?0.01:-0.4),v.z-1,v.x+1,v.y+5,v.z+1).expandTowards(step);
            if(!bot.level().hasChunksAt(BlockPos.containing(box.minX,v.y,box.minZ),BlockPos.containing(box.maxX,v.y,box.maxZ))
                    || !bot.level().noCollision(bot,box) || MachineFields.unsafeVolume(bot,box,fields)) return false;
        }
        return true;
    }

    // Stay on the launch island. Check both the sideways move and the full descent.
    private boolean alternateReturn(BotPlayer bot, Vec3 here) {
        var fields=MachineFields.nearby(bot);
        var origin=BlockPos.containing(home);
        for(int radius=1;radius<=3;radius++) {
            for(int x=-radius;x<=radius;x++) for(int z=-radius;z<=radius;z++) {
                if(Math.max(Math.abs(x),Math.abs(z))!=radius) continue;
                var p=origin.offset(x,0,z);
                if(p.equals(BlockPos.containing(goal)) || !pad(bot,p)) continue;
                var feet=Vec3.atBottomCenterOf(p);
                var above=new Vec3(feet.x,here.y,feet.z);
                if(!clear(bot,here,above,fields) || !clear(bot,feet,above,fields)) continue;
                goal=feet;
                altitude=here.y;
                phase=1;
                blocked=0;
                return true;
            }
        }
        return false;
    }

    private void turnBack() {
        // If we crossed the bend, retrace it before descending to the launch pad.
        if(!passedBend) bend=null;
        passedBend=false;
        returning=true;
        phase=0;
        goal=home;
    }

    // Follow the actual flight leg, including detours and emergency returns.
    ChunkPos lookahead(BotPlayer bot) {
        Vec3 from=bot.position();
        Vec3 to=bend!=null && !passedBend ? bend : goal;
        int steps=(int)Math.ceil(to.subtract(from).horizontalDistance());
        var current=bot.chunkPosition();
        for(int i=1;i<=steps;i++) {
            var next=new ChunkPos(BlockPos.containing(from.lerp(to,(double)i/steps)));
            if(!current.equals(next)) return next;
        }
        return null;
    }

    boolean active() { return mount!=null || settle>0; }

    private boolean rideSurface(BotPlayer bot,Vec3 here) {
        var delta=goal.subtract(here).multiply(1,0,1);
        var step=delta.normalize().scale(Math.min(speed,delta.length()));
        var ahead=BlockPos.containing(here.x+step.x,goal.y,here.z+step.z);
        var box=mount.getBoundingBox().expandTowards(step).expandTowards(0,2,0).deflate(0.02);
        mount.setDeltaMovement(Vec3.ZERO);
        if(delta.length()<0.35 || age>450 || !bot.level().isLoaded(ahead) || !surface(ahead,bot)
            || !bot.level().noCollision(mount,box) || MachineFields.unsafeVolume(bot,box,MachineFields.nearby(bot))) {
            bot.stopRiding();
            AirMount.recall(mount);
            mount=null; settle=10;
            return true;
        }
        Look.face(bot,goal.x,goal.z); mount.setYRot(bot.getYRot());
        double lift=mode.equals("LIQUID")?Math.clamp(goal.y-here.y,-0.12,0.18):0;
        mount.move(MoverType.SELF,step.add(0,lift,0));
        return true;
    }

    boolean tick(BotPlayer bot) {
        if(mount==null) {
            if(settle>0 && --settle>0 && !bot.onGround()) return true;
            settle=0;
            return false;
        }
        age++;
        if(!mounted && mount.isAlive()) {
            if(age<5) return true;
            if(age%5==0 && AirMount.ride(bot,mount)) {
                mounted=true;
                speed=AirMount.speed(mount,mode);
                debug("mounted");
                return true;
            }
            if(age<30) return true;
            debug("ride rejected "+mount);
            AirMount.recall(mount);
        }
        if(age%40==0) debug("phase "+phase+" "+mount.position());
        if(bot.getVehicle()!=mount || !mount.isAlive()) {
            if(mount.isAlive()) AirMount.recall(mount);
            mount=null; return false;
        }
        Vec3 here=mount.position();
        if(!mode.equals("AIR")) return rideSurface(bot,here);
        if(age>600+Math.ceil(goal.distanceTo(home)/0.24) && !returning) turnBack();
        Vec3 waypoint=phase==0?new Vec3(here.x,altitude,here.z):phase==1?new Vec3(goal.x,altitude,goal.z):goal;
        boolean turning=phase==1 && bend!=null && !passedBend;
        if(turning) waypoint=bend;
        Vec3 delta=waypoint.subtract(here);
        if(delta.length()<0.14) {
            if(turning) { passedBend=true; return true; }
            if(phase<2) {phase++; return true;}
            if(pad(bot,BlockPos.containing(goal))) {
                var landed=mount;
                mount=null;
                bot.stopRiding();
                AirMount.recall(landed);
                // A short gathering step can be followed immediately by a trip to a workstation.
                // Back off only after an aborted route.
                if(!returning) {
                    retry=bot.tickCount;
                    settle=20;
                    return true;
                }
                retry=bot.tickCount+40;
                return false;
            }
        }
        Vec3 step=delta.scale(Math.min(1,speed/Math.max(0.01,delta.length())));
        var box=mount.getBoundingBox().expandTowards(step).expandTowards(0,2,0).deflate(0.01);
        if(!bot.level().hasChunksAt(BlockPos.containing(box.minX,box.minY,box.minZ),
                BlockPos.containing(box.maxX,box.maxY,box.maxZ))) {
            mount.setDeltaMovement(Vec3.ZERO);
            if(!returning && ++blocked>=60) turnBack();
            else if(returning && ++blocked==120)
                bot.brain.say(net.minecraft.network.chat.Component.literal("Waiting for terrain on my flight back."));
            return true;
        }
        if(!bot.level().noCollision(mount,box) || MachineFields.unsafeVolume(bot,box,MachineFields.nearby(bot))
            || phase==2 && !pad(bot,BlockPos.containing(goal))) {
            if(!returning) turnBack();
            else if(phase==2 && blocked%20==0 && alternateReturn(bot,here)) return true;
            else if(++blocked==40) {
                bot.brain.say(net.minecraft.network.chat.Component.literal("My flight back is blocked. Clear a path to "+BlockPos.containing(home).toShortString()+"."));
            }
            return true;
        }
        blocked=0;
        if(phase==1) { Look.face(bot,waypoint.x,waypoint.z); mount.setYRot(bot.getYRot()); }
        mount.setDeltaMovement(Vec3.ZERO);
        mount.move(MoverType.SELF,step);
        return true;
    }
}
