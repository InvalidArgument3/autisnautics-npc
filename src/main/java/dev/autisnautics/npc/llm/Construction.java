package dev.autisnautics.npc.llm;

import com.google.gson.*;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import dev.autisnautics.npc.build.*;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import java.util.*;

/** A final-state checklist. Each approved pass sends disjoint missing cells to physical builders. */
final class Construction {
    private final JsonArray rows;
    private final Map<BlockPos,BlockState> cells=new LinkedHashMap<>();
    private final Map<BlockPos,String> workers=new HashMap<>();
    boolean attempted;
    private int matched;

    private static <T extends Comparable<T>> BlockState orient(BlockState state,Property<T> property,String value){
        return state.setValue(property,property.getValue(value).orElseThrow());
    }
    Construction(JsonArray input){
        if(input.isEmpty() || input.size()>64 || input.toString().length()>8000)
            throw new IllegalArgumentException("Provide 1-64 blueprint cells");
        rows=input.deepCopy();
        for(var row:rows){
            var cell=row.getAsJsonObject();
            var pos=new BlockPos(Program.integer(cell,"x",-30000000,30000000),Program.integer(cell,"y",-2048,2048),
                Program.integer(cell,"z",-30000000,30000000));
            var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(cell.get("block").getAsString())).orElseThrow();
            if(!(block.asItem() instanceof BlockItem item) || item.getBlock()!=block || cells.containsKey(pos))
                throw new IllegalArgumentException("Invalid or duplicate placement");
            var state=block.defaultBlockState();
            for(String key:cell.keySet()){
                if(Set.of("x","y","z","block","worker").contains(key))continue;
                if(!Set.of("axis","facing","horizontal_facing","rotation").contains(key))
                    throw new IllegalArgumentException("Unsupported property "+key);
                var property=block.getStateDefinition().getProperty(key);
                if(property==null)throw new IllegalArgumentException("Missing property "+key);
                state=orient(state,property,cell.get(key).getAsString());
            }
            cells.put(pos,state);
            if(cell.has("worker"))workers.put(pos,cell.get("worker").getAsString());
        }
    }
    String save(){return rows.toString();}
    String status(){return "Blueprint "+matched+"/"+cells.size()+" verified | "+rows;}
    private boolean matches(BotPlayer b,BlockPos p,BlockState state){
        var level=b.level();
        if(!level.isInWorldBounds(p) || !level.hasChunkAt(p) || !b.blockPosition().closerThan(p,129) ||
            !Protection.canUse(b,p) || Protection.protectedTerrain(b,p))return false;
        var actual=level.getBlockState(p);
        if(!actual.is(state.getBlock()))return false;
        for(var prop:state.getProperties())
            if(Set.of("axis","facing","horizontal_facing","rotation").contains(prop.getName()) &&
                !actual.getValue(prop).equals(state.getValue(prop)))return false;
        return true;
    }
    boolean complete(BotPlayer b){
        matched=0;
        cells.forEach((pos,state)->{if(matches(b,pos,state))matched++;});
        return matched==cells.size();
    }
    String materials(BotPlayer b){
        var counts=new TreeMap<String,Integer>();
        cells.forEach((pos,state)->{
            if(!matches(b,pos,state))counts.merge(BuiltInRegistries.ITEM.getKey(state.getBlock().asItem()).toString(),1,Integer::sum);
        });
        return "Missing placements "+counts;
    }
    Map<BotPlayer,Order> orders(BotPlayer lead){
        var batches=new LinkedHashMap<BotPlayer,Map<BlockPos,BlockState>>();
        for(var entry:cells.entrySet()){
            var pos=entry.getKey();
            var state=entry.getValue();
            if(matches(lead,pos,state))continue;
            var worker=lead;
            String name=workers.get(pos);
            if(name!=null && !name.equalsIgnoreCase(lead.record.name)){
                var r=BotManager.get().byName(name);
                if(r!=null && Assignment.eligible(lead,r))worker=r.entity;
            }
            var level=worker.serverLevel();
            if(!level.isInWorldBounds(pos) || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !lead.blockPosition().closerThan(pos,129) || !worker.blockPosition().closerThan(pos,129)
                || !level.mayInteract(worker,pos) || !Protection.canPlace(worker,pos) || Protection.protectedTerrain(worker,pos)
                || !level.isEmptyBlock(pos))
                throw new IllegalArgumentException("Blocked, unavailable or occupied at "+pos.toShortString());
            batches.computeIfAbsent(worker,k->new LinkedHashMap<>()).put(pos,state);
        }
        var orders=new LinkedHashMap<BotPlayer,Order>();
        batches.forEach((worker,part)->{
            var data=new CreateSchematic(lead.level().dimension().location().toString(),BuildPlan.targets(part),0,List.of(),Set.copyOf(cells.keySet()));
            orders.put(worker,Order.schematic(part.keySet().iterator().next(),data));
        });
        return orders;
    }
    static String preview(Map<BotPlayer,Order> orders){
        var lines=new ArrayList<String>();
        orders.forEach((worker,o)->lines.add(worker.record.name+" "+o.schematic.plan()));
        return "Build with carried supplies or fetch/craft missing materials. "+String.join(" | ",lines);
    }
}
