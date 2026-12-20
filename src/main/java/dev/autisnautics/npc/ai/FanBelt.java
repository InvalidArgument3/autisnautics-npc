package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Trace the running belt back to its loading end and forward to its pickup end. */
record FanBelt(BlockPos entry,BlockPos exit,List<BlockEntity> line,Direction direction,float speed,
               BlockEntity feeder,BlockEntity receiver) {
    private static Object call(Object o,String method) throws ReflectiveOperationException {
        return o.getClass().getMethod(method).invoke(o);
    }
    private static int duration() throws ReflectiveOperationException {
        var server=Class.forName("com.simibubi.create.infrastructure.config.AllConfigs").getMethod("server").invoke(null);
        var kinetics=server.getClass().getField("kinetics").get(server);
        return (int)call(kinetics.getClass().getField("fanProcessingTime").get(kinetics),"get");
    }
    static FanBelt find(BotPlayer bot,BlockPos segment,Map<BlockPos,Object> affected,Object type) throws ReflectiveOperationException {
        var level=bot.serverLevel();
        var be=level.getBlockEntity(segment);
        var controller=call(be,"getControllerBE");
        if(controller==null) return null;
        var dir=(Direction)call(be,"getMovementFacing");
        float speed=Math.abs((float)call(be,"getBeltMovementSpeed"));
        if(speed<=0 || dir==null || dir.getAxis().isVertical()) return null;
        int length=be.getClass().getField("beltLength").getInt(controller);
        if(length<2 || length>64) return null;
        var start=segment;
        for(int i=1;i<length;i++) {
            var prev=start.relative(dir.getOpposite());
            if(!level.isLoaded(prev)) return null;
            var other=level.getBlockEntity(prev);
            if(!be.getClass().isInstance(other) || call(other,"getControllerBE")!=controller) break;
            start=prev;
        }
        var line=new ArrayList<BlockEntity>();
        int streak=0,longest=0;
        for(int i=0;i<length;i++) {
            var p=start.relative(dir,i);
            if(!FanWork.allowed(bot,p)) return null;
            var part=level.getBlockEntity(p);
            if(!be.getClass().isInstance(part) || call(part,"getControllerBE")!=controller) return null;
            line.add(part);
            if(affected.get(p)==type) {
                streak++;
                longest=Math.max(longest,streak);
            } else {
                if(affected.get(p)!=null) return null;
                streak=0;
            }
        }
        if(longest/speed<duration()+4) return null;
        var end=line.getLast().getBlockPos();
        var input=start.above();
        var output=end.below();
        BlockEntity feed=null,receive=null;
        if(!FanWork.allowed(bot,input) || !FanWork.allowed(bot,output)) return null;
        if(level.getBlockState(input).is(Blocks.HOPPER)) {
            if(level.getBlockState(input).getValue(HopperBlock.FACING)!=Direction.DOWN) return null;
            feed=level.getBlockEntity(input);
            if(feed==null) return null;
        }
        if(level.getBlockState(output).is(Blocks.HOPPER)) {
            var dest=output.relative(level.getBlockState(output).getValue(HopperBlock.FACING));
            if(!FanWork.allowed(bot,output) || !FanWork.empty(FanWork.port(bot,output)) || !FanWork.allowed(bot,dest)
                || !(level.getBlockState(dest).is(Blocks.BARREL) || level.getBlockState(dest).is(Blocks.CHEST))) return null;
            receive=level.getBlockEntity(dest);
            if(receive==null) return null;
            output=dest;
        }
        var belt=new FanBelt(feed==null?start:input,receive==null?end:output,line,dir,speed,feed,receive);
        return belt.valid(bot,true) && !belt.inTransit(bot)?belt:null;
    }

    boolean valid(BotPlayer bot,boolean loading) throws ReflectiveOperationException {
        var level=bot.serverLevel();
        if(!FanWork.allowed(bot,entry) || !FanWork.allowed(bot,exit)
                || feeder!=null && level.getBlockEntity(entry)!=feeder
                || receiver!=null && level.getBlockEntity(exit)!=receiver) return false;
        if(feeder!=null && level.getBlockState(entry).getValue(HopperBlock.FACING)!=Direction.DOWN) return false;
        if(receiver!=null) {
            var funnel=line.getLast().getBlockPos().below();
            if(!FanWork.allowed(bot,funnel)) return false;
            var state=level.getBlockState(funnel);
            if(!state.is(Blocks.HOPPER) || !funnel.relative(state.getValue(HopperBlock.FACING)).equals(exit)
                || loading && !FanWork.empty(FanWork.port(bot,funnel))) return false;
        }
        for(var part:line) {
            if(part.isRemoved() || !level.isLoaded(part.getBlockPos()) || loading && !FanWork.allowed(bot,part.getBlockPos())) return false;
            if(loading && !FanWork.empty(FanWork.port(bot,part.getBlockPos()))) return false;
        }
        var first=line.getFirst();
        return call(first,"getMovementFacing")==direction && Math.abs((float)call(first,"getBeltMovementSpeed"))==speed
            && (!loading || FanWork.empty(FanWork.port(bot,entry)) && FanWork.empty(FanWork.port(bot,exit)));
    }
    boolean inTransit(BotPlayer bot) throws ReflectiveOperationException {
        if(feeder!=null && !FanWork.empty(FanWork.port(bot,entry))) return true;
        if(receiver!=null && !FanWork.empty(FanWork.port(bot,line.getLast().getBlockPos().below()))) return true;
        var inventory=call(line.getFirst(),"getInventory");
        return !((List<?>)call(inventory,"getTransportedItems")).isEmpty();
    }
}
