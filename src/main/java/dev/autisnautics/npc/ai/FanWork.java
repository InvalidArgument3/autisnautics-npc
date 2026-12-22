package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** One ingredient, processed by a live Create air current. No simulated yields. */
public final class FanWork {
    public static boolean washingAt(BotPlayer bot,BlockPos fan,BlockPos depot){
        try{
            var be=bot.level().getBlockEntity(fan);
            if(be==null || !fan(be.getBlockState()) || !allowed(bot,fan) || !allowed(bot,depot))return false;
            var stream=read(be);
            return stream!=null && kind(handlers(stream).get(depot))==Station.SPLASHING;
        }catch(ReflectiveOperationException | LinkageError unavailable){return false;}
    }
    private static final String TYPES="com.simibubi.create.content.kinetics.fan.processing.AllFanProcessingTypes";
    private record Stream(BlockEntity fan,Object air,Direction axis,Direction flow,int range) {
        Object type(int distance) throws ReflectiveOperationException {
            return air.getClass().getMethod("getTypeAt",float.class).invoke(air,distance-1f);
        }
        BlockPos cell(int distance) { return fan.getBlockPos().relative(axis,distance); }
    }
    private record Zone(Stream stream,BlockPos pos,Station kind,BlockEntity handler) {}
    private final Zone zone;
    private final ItemStack input, output;
    private final List<ItemStack> possible;
    private final boolean chance;
    private long deadline;
    private ItemEntity loose;
    boolean usesHandler(){return zone.handler!=null;}
    private boolean started;
    private int before;
    private FanBelt belt;
    private int drained, received;

    private FanWork(Zone zone,ItemStack input,ItemStack output,List<ItemStack> possible,boolean chance) {
        this.zone=zone;
        this.input=input;
        this.output=output;
        this.possible=possible;
        this.chance=chance;
    }

    static boolean fan(BlockState state) { return id(state).equals("create:encased_fan"); }
    static String id(BlockState state) { return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(); }
    static boolean allowed(BotPlayer bot,BlockPos p) {
        var level=bot.serverLevel();
        return level.isLoaded(p) && level.getWorldBorder().isWithinBounds(p) && level.mayInteract(bot,p) && Protection.canUse(bot,p);
    }
    static IItemHandler port(BotPlayer bot,BlockPos p) {
        return bot.serverLevel().getCapability(Capabilities.ItemHandler.BLOCK,p,Direction.UP);
    }
    static boolean empty(IItemHandler h) {
        if(h==null || h.getSlots()==0) return false;
        for(int i=0;i<h.getSlots();i++) if(!h.getStackInSlot(i).isEmpty()) return false;
        return true;
    }

    private static Stream read(BlockEntity fan) throws ReflectiveOperationException {
        var air=fan.getClass().getMethod("getAirCurrent").invoke(fan);
        var flow=(Direction)fan.getClass().getMethod("getAirFlowDirection").invoke(fan);
        if(air==null || flow==null || (float)fan.getClass().getMethod("getSpeed").invoke(fan)==0) return null;
        var axis=(Direction)air.getClass().getField("direction").get(air);
        boolean push=air.getClass().getField("pushing").getBoolean(air);
        if(axis==null || (push?axis:axis.getOpposite())!=flow) return null;
        int range=(int)Math.ceil(air.getClass().getField("maxDistance").getFloat(air));
        return new Stream(fan,air,axis,flow,Math.min(range,64));
    }

    static void addHeatFields(BlockEntity fan,List<AABB> fields) {
        try {
            var s=read(fan);
            if(s==null) return;
            for(int i=1;i<=s.range;i++) {
                var k=kind(s.type(i));
                if(k==Station.BLASTING || k==Station.SMOKING)
                    fields.add(new AABB(s.cell(i)).inflate(0.3,0,0.3));
            }
        } catch(ReflectiveOperationException | LinkageError e) {
            NpcDebug.log("fan heat scan {}",e.toString());
        }
    }

    // Create records the handlers it actually ticks, including depots below horizontal streams.
    private static Map<BlockPos,Object> handlers(Stream s) throws ReflectiveOperationException {
        var field=s.air.getClass().getDeclaredField("affectedItemHandlers");
        field.setAccessible(true);
        var result=new HashMap<BlockPos,Object>();
        for(Object pair:(List<?>)field.get(s.air)) {
            var entry=(Map.Entry<?,?>)pair;
            Object h=entry.getKey();
            result.put((BlockPos)h.getClass().getMethod("getPos").invoke(h),entry.getValue());
        }
        return result;
    }

    private static Station kind(Object type) throws ReflectiveOperationException {
        if(type==null) return null;
        var types=Class.forName(TYPES);
        for(var k:List.of(Station.SPLASHING,Station.HAUNTING,Station.SMOKING,Station.BLASTING))
            if(type==types.getField(k.name()).get(null)) return k;
        return null;
    }

    private static List<Zone> scan(BotPlayer bot,int radius) throws ReflectiveOperationException {
        var level=bot.serverLevel();
        var center=bot.blockPosition();
        int r=Math.min(32,radius);
        List<Zone> zones=new ArrayList<>();
        var conflicts=new HashSet<BlockPos>();
        var seen=new HashSet<BlockPos>();
        for(int x=(center.getX()-r)>>4;x<=(center.getX()+r)>>4;x++)
            for(int z=(center.getZ()-r)>>4;z<=(center.getZ()+r)>>4;z++) {
                var chunk=level.getChunkSource().getChunkNow(x,z);
                if(chunk==null) continue;
                for(var be:List.copyOf(chunk.getBlockEntities().values())) {
                    var fp=be.getBlockPos();
                    if(!fan(be.getBlockState()) || !fp.closerThan(center,r+1) || !allowed(bot,fp)) continue;
                    var s=read(be);
                    if(s==null) continue;
                    var affected=handlers(s);
                    for(var e:affected.entrySet()) {
                        var p=e.getKey();
                        if(!seen.add(p)) conflicts.add(p);
                        var k=kind(e.getValue());
                        if(k!=null && allowed(bot,p)) zones.add(new Zone(s,p,k,level.getBlockEntity(p)));
                    }
                    for(int i=1;i<=s.range;i++) {
                        var p=s.cell(i);
                        if(!level.isLoaded(p)) break;
                        if(affected.containsKey(p) || affected.containsKey(p.below())) continue;
                        if(!seen.add(p)) conflicts.add(p);
                        var k=kind(s.type(i));
                        if(k!=null && k!=Station.SMOKING && k!=Station.BLASTING && surface(bot,p,s.flow)) zones.add(new Zone(s,p,k,null));
                    }
                }
            }
        zones.removeIf(z->conflicts.contains(z.pos));
        zones.sort(Comparator.comparingDouble(z->z.pos.distSqr(center)+(z.handler==null?4096:0)));
        return zones;
    }

    private static boolean surface(BotPlayer bot,BlockPos p,Direction flow) {
        var level=bot.serverLevel();
        if(flow==Direction.UP || !allowed(bot,p) || !allowed(bot,p.below()) || !level.isEmptyBlock(p)) return false;
        var floor=level.getBlockState(p.below());
        if(floor.hasBlockEntity() || Snapshots.isDanger(floor) || !floor.isFaceSturdy(level,p.below(),Direction.UP)) return false;
        // The item needs a stop, otherwise the current carries it out before processing.
        var stop=p.relative(flow);
        return level.isLoaded(stop) && !Snapshots.isDanger(level.getBlockState(stop))
            && level.getBlockState(stop).isFaceSturdy(level,stop,flow.getOpposite());
    }

    static Set<Station> available(BotPlayer bot,int radius) {
        var types=EnumSet.noneOf(Station.class);
        try {
            for(var z:scan(bot,radius)) types.add(z.kind);
            if(types.contains(Station.SPLASHING)) types.add(Station.CHANCE_WASH);
        } catch(ReflectiveOperationException | LinkageError e) { NpcDebug.log("fan scan {}",e.toString()); }
        return types;
    }

    static FanWork find(BotPlayer bot,Station station,Recipe<?> recipe,Item ingredient,Item target,int radius) {
        boolean chance=station==Station.CHANCE_WASH;
        var k=chance?Station.SPLASHING:station;
        var in=new ItemStack(ingredient);
        var possible=new ArrayList<ItemStack>();
        try {
            Object type=Class.forName(TYPES).getField(k.name()).get(null);
            var level=bot.serverLevel();
            var args=new Class<?>[]{ItemStack.class,net.minecraft.world.level.Level.class};
            if(!(boolean)type.getClass().getMethod("canProcess",args).invoke(type,in.copy(),level)) return null;
            if(k==Station.SMOKING || k==Station.BLASTING) {
                var preview=(List<?>)type.getClass().getMethod("process",args).invoke(type,in.copy(),level);
                if(preview==null || preview.size()!=1 || !ItemStack.matches((ItemStack)preview.getFirst(),recipe.getResultItem(level.registryAccess()))) return null;
                possible.add(((ItemStack)preview.getFirst()).copy());
            } else {
                for(Object roll:(List<?>)recipe.getClass().getMethod("getRollableResults").invoke(recipe))
                    possible.add(((ItemStack)roll.getClass().getMethod("getStack").invoke(roll)).copy());
            }
            var out=possible.stream().filter(s->s.is(target)).findFirst().orElse(ItemStack.EMPTY);
            if(out.isEmpty() || possible.stream().anyMatch(s->s.is(ingredient))) return null;
            for(var z:scan(bot,radius)) {
                if(z.kind!=k) continue;
                var job=new FanWork(z,in,out,possible,chance);
                if(z.handler==null) {
                    if(!level.getEntitiesOfClass(ItemEntity.class,new AABB(z.pos).inflate(0.4)).isEmpty()) continue;
                } else if(id(z.handler.getBlockState()).equals("create:belt")) {
                    job.belt=FanBelt.find(bot,z.pos,handlers(z.stream),type);
                    if(job.belt==null) continue;
                } else if(!id(z.handler.getBlockState()).equals("create:depot") || !empty(port(bot,z.pos))) continue;
                job.deadline=level.getGameTime()+1800;
                if(job.belt!=null) job.deadline+=(long)Math.ceil(job.belt.line().size()/job.belt.speed());
                return job;
            }
        } catch(ReflectiveOperationException | LinkageError e) { NpcDebug.log("fan selection {}",e.toString()); }
        return null;
    }

    private boolean valid(BotPlayer bot) throws ReflectiveOperationException {
        var p=zone.stream.fan.getBlockPos();
        if(!allowed(bot,p) || !allowed(bot,zone.pos) || bot.level().getBlockEntity(p)!=zone.stream.fan) return false;
        var s=read(zone.stream.fan);
        if(s==null || s.axis!=zone.stream.axis || s.flow!=zone.stream.flow) return false;
        if(zone.handler!=null) return bot.level().getBlockEntity(zone.pos)==zone.handler && kind(handlers(s).get(zone.pos))==zone.kind;
        int d=p.distManhattan(zone.pos);
        return d<=s.range && kind(s.type(d))==zone.kind && surface(bot,zone.pos,s.flow);
    }

    private static boolean visible(BotPlayer bot,BlockPos p) {
        for(var side:Direction.values()) {
            var end=p.getCenter().relative(side,0.48);
            var hit=bot.level().clip(new ClipContext(bot.getEyePosition(),end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,bot));
            if(hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(p)) return true;
        }
        return false;
    }

    int tick(BotPlayer bot,Navigator nav) {
        try {
            if(bot.level().getGameTime()>deadline || !valid(bot)) return -1;
            var p=belt==null?zone.pos:started?belt.exit():belt.entry();
            if(belt!=null && !belt.valid(bot,false)) return -1;
            boolean blocked=zone.handler!=null && !visible(bot,p);
            if(!bot.canInteractWithBlock(p,-0.25) || blocked) {
                var state=nav.moveTo(Target.near(p.getCenter(),blocked?1.9:3.5),p.asLong());
                if(state==Navigator.State.FAILED || state==Navigator.State.ARRIVED) return -1;
                nav.tick();
                return 0;
            }
            if(loose==null) nav.stop();
            if(!started) {
                var inv=bot.getInventory();
                for(int i=0;i<inv.items.size();i++) {
                    if(!ItemStack.isSameItemSameComponents(inv.getItem(i),input)) continue;
                    before=inv.countItem(output.getItem());
                    if(zone.handler==null) {
                        Vec3 at=Vec3.atBottomCenterOf(p).add(0,0.15,0);
                        if(!bot.level().getEntitiesOfClass(ItemEntity.class,new AABB(p).inflate(0.4)).isEmpty()
                            || bot.level().clip(new ClipContext(bot.getEyePosition(),at,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,bot)).getType()!=HitResult.Type.MISS) return -1;
                        loose=new ItemEntity(bot.level(),at.x,at.y,at.z,input.copy(),0,0,0);
                        loose.setDefaultPickUpDelay();
                        if(!bot.level().addFreshEntity(loose)) return -1;
                    } else {
                        var h=port(bot,p);
                        if(!empty(h) || belt!=null && (!belt.valid(bot,true) || belt.inTransit(bot)) || !h.insertItem(0,input.copy(),false).isEmpty()) return -1;
                    }
                    inv.removeItem(i,1);
                    started=true;
                    if(Boolean.getBoolean("autisnautics_npc.fullPackTest")) System.out.println("NPC_FAN "+zone.kind+" "+(belt!=null?"belt":zone.handler==null?"surface":"depot")+" "+zone.stream.flow);
                    return 0;
                }
                return -1;
            }
            if(loose!=null) return collectLoose(bot,nav);
            var h=port(bot,p);
            if(h==null) return -1;
            if(belt!=null) {
                // A wash can split into multiple transported stacks, or consume the input with no drop.
                if(!empty(h)) {
                    int amount=CreateProcessing.collectOutputs(bot,h,output,possible,true);
                    if(amount==-1) return -1;
                    if(amount>0) received+=amount;
                }
                if(belt.inTransit(bot)) drained=0;
                else if(++drained>=12) return received>0?received:chance?CreateProcessing.NO_DROP:-1;
                return 0;
            }
            for(int i=0;i<h.getSlots();i++) if(ItemStack.isSameItemSameComponents(input,h.getStackInSlot(i))) return 0;
            return CreateProcessing.collectOutputs(bot,h,output,possible,chance);
        } catch(ReflectiveOperationException | LinkageError e) { NpcDebug.log("fan interrupted {}",e.toString()); return -1; }
    }

    private int collectLoose(BotPlayer bot,Navigator nav) {
        if(loose.isAlive() && loose.getItem().is(input.getItem())) return 0;
        var drops=bot.level().getEntitiesOfClass(ItemEntity.class,new AABB(zone.pos).inflate(0.8),
            e->possible.stream().anyMatch(s->ItemStack.isSameItemSameComponents(s,e.getItem())));
        int got=bot.getInventory().countItem(output.getItem())-before;
        if(drops.isEmpty()) return got>0?got:chance?CreateProcessing.NO_DROP:-1;
        var drop=drops.getFirst();
        if(drop.getBoundingBox().intersects(bot.getBoundingBox().inflate(1,0.5,1))) drop.playerTouch(bot);
        else {
            var state=nav.moveTo(Target.feet(drop.position().add(0,-0.45,0),1.24),drop.getId());
            if(state==Navigator.State.FAILED) return -1;
            nav.tick();
        }
        return 0;
    }
}
