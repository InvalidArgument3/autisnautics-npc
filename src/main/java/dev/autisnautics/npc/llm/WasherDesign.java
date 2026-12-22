package dev.autisnautics.npc.llm;

import com.google.gson.*;
import dev.autisnautics.npc.ai.*;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.*;

/** Fit a contained horizontal Create washing line to a loaded, powered axle. */
final class WasherDesign {
    final BlockPos fan,water,depot,stand,step;
    final Direction flow;
    private final JsonArray cells=new JsonArray();
    private WasherDesign(BlockPos fan,Direction flow,Direction side){
        this.fan=fan;
        this.flow=flow;
        water=fan.relative(flow);
        depot=water.relative(flow).below();
        stand=water.relative(side).above();
        step=stand.relative(side).below(2);
        for(var p:List.of(fan.below(),water.below(),water.below().relative(side),
            water.below().relative(side.getOpposite()),step,
            water.relative(side),water.relative(side.getOpposite())))add(p,"minecraft:glass");
        add(depot,"create:depot");
        add(depot.above(),"minecraft:iron_bars");
        add(fan,"create:encased_fan").addProperty("facing",flow.getName());
    }
    private JsonObject add(BlockPos p,String id){
        var row=new JsonObject();
        row.addProperty("x",p.getX());row.addProperty("y",p.getY());row.addProperty("z",p.getZ());
        row.addProperty("block",id);cells.add(row);
        return row;
    }
    private static BlockPos position(JsonObject row){
        return new BlockPos(row.get("x").getAsInt(),row.get("y").getAsInt(),row.get("z").getAsInt());
    }
    Construction construction(){return new Construction(cells);}
    String description(){return "Washer facing "+flow+" | water "+water.toShortString()+" | access "+stand.toShortString();}
    private static boolean accessible(BotPlayer b,BlockPos pos){
        var level=b.serverLevel();
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos) &&
            level.hasChunkAt(pos) && b.blockPosition().closerThan(pos,129) && level.mayInteract(b,pos) &&
            Protection.canUse(b,pos) && !Protection.protectedTerrain(b,pos);
    }
    private boolean fits(BotPlayer b){
        var level=b.serverLevel();
        for(var row:cells){
            var p=position(row.getAsJsonObject());
            if(!accessible(b,p) || !Protection.canPlace(b,p) || !level.isEmptyBlock(p) ||
                !level.getEntities(b,new AABB(p),e->e.isAlive() && e.isPickable()).isEmpty() || p.equals(b.blockPosition()))return false;
            if(p.getY()==depot.getY() && (!accessible(b,p.below()) ||
                !level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP)))return false;
        }
        for(var p:List.of(water,water.above(),stand,stand.above(),stand.above(2),step.above(),step.above(2),step.above(3)))
            if(!accessible(b,p) || !level.isEmptyBlock(p))return false;
        return Protection.canPlace(b,water);
    }
    static WasherDesign find(BotPlayer b){
        if(b.level().dimensionType().ultraWarm())throw new IllegalArgumentException("Water evaporates in this dimension");
        var origin=b.blockPosition();
        var level=b.serverLevel();
        var options=new ArrayList<WasherDesign>();
        for(int x=(origin.getX()-12)>>4;x<=(origin.getX()+12)>>4;x++)
            for(int z=(origin.getZ()-12)>>4;z<=(origin.getZ()+12)>>4;z++){
                var chunk=level.getChunkSource().getChunkNow(x,z);
                if(chunk==null)continue;
                for(var be:List.copyOf(chunk.getBlockEntities().values())){
                    var p=be.getBlockPos();
                    if(!origin.closerThan(p,13) || !accessible(b,p))continue;
                    var state=be.getBlockState();
                    String id=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if(!Set.of("create:shaft","create:creative_motor","create:cogwheel","create:large_cogwheel").contains(id))continue;
                    int speed=Primitives.rpm(be);
                    if(Math.abs(speed)<32)continue;
                    if(!state.hasProperty(BlockStateProperties.AXIS) && !state.hasProperty(BlockStateProperties.FACING))continue;
                    var axis=state.hasProperty(BlockStateProperties.AXIS)?state.getValue(BlockStateProperties.AXIS):
                        state.getValue(BlockStateProperties.FACING).getAxis();
                    if(axis.isVertical())continue;
                    var dir=Direction.fromAxisAndDirection(axis,speed>0?Direction.AxisDirection.POSITIVE:Direction.AxisDirection.NEGATIVE);
                    if(state.hasProperty(BlockStateProperties.FACING) && state.getValue(BlockStateProperties.FACING)!=dir)continue;
                    for(var side:List.of(dir.getClockWise(),dir.getCounterClockWise())){
                        var option=new WasherDesign(p.relative(dir),dir,side);
                        if(option.fits(b))options.add(option);
                    }
                }
            }
        return options.stream().min(Comparator.comparingDouble(o->o.stand.distSqr(origin)))
            .orElseThrow(()->new IllegalArgumentException("Need an accessible horizontal Create drive at least 32 RPM with a clear level work area"));
    }
    boolean running(BotPlayer b){
        return accessible(b,water) && accessible(b,fan) && accessible(b,depot) &&
            b.level().getBlockState(water).is(Blocks.WATER) && b.level().getFluidState(water).isSource() &&
            FanWork.washingAt(b,fan,depot);
    }
    boolean needsWater(BotPlayer b){
        return accessible(b,water) && b.level().isEmptyBlock(water);
    }
    void pour(BotPlayer b){
        var level=b.serverLevel();
        if(!needsWater(b) || !Protection.canPlace(b,water) || !Protection.canPlace(b,water.below()) ||
            !stand.equals(b.blockPosition()) || !b.onGround() || !construction().complete(b))
            throw new IllegalStateException("Check channel, position and permissions");
        var inv=b.getInventory();
        int slot=-1;
        for(int i=0;i<inv.items.size();i++)if(inv.getItem(i).is(Items.WATER_BUCKET) && inv.getItem(i).getComponentsPatch().isEmpty()){slot=i;break;}
        if(slot<0)throw new IllegalStateException("Need a water bucket");
        Look.at(b,water.getX()+0.5,water.getY()-0.01,water.getZ()+0.5);
        var hit=b.pick(b.blockInteractionRange(),1,false);
        if(!(hit instanceof BlockHitResult block) || hit.getType()!=HitResult.Type.BLOCK ||
            !block.getBlockPos().equals(water.below()) || block.getDirection()!=Direction.UP)
            throw new IllegalStateException("Channel floor out of sight");
        InventoryHelper.select(b,slot);
        b.gameMode.useItem(b,level,b.getMainHandItem(),InteractionHand.MAIN_HAND);
        if(!level.getBlockState(water).is(Blocks.WATER))throw new IllegalStateException("Water placement failed");
    }
    CompoundTag save(){
        var t=new CompoundTag();t.putLong("fan",fan.asLong());t.putString("flow",flow.getName());
        t.putLong("stand",stand.asLong());return t;
    }
    static WasherDesign load(CompoundTag t){
        var p=BlockPos.of(t.getLong("fan"));
        var dir=Objects.requireNonNull(Direction.byName(t.getString("flow")));
        var stand=BlockPos.of(t.getLong("stand"));
        var left=new WasherDesign(p,dir,dir.getCounterClockWise());
        return left.stand.equals(stand)?left:new WasherDesign(p,dir,dir.getClockWise());
    }
}
