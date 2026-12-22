package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;

/** Checked locally on the server. Timers use wall time even if the world stops ticking. */
public record Wake(String event,long deadline,String item,int count,String dimension,BlockPos pos) {
    Wake(String event,long deadline,String item,int count){this(event,deadline,item,count,"",null);}
    static Wake timer(long seconds){
        if(seconds<1 || seconds>31536000) throw new IllegalArgumentException();
        return new Wake("timer",System.currentTimeMillis()+seconds*1000,"",0);
    }
    public static Wake parse(BotPlayer b,JsonObject spec){
        String event=spec.get("event").getAsString();
        return switch(event){
            case "timer" -> timer(spec.get("seconds").getAsBigDecimal().longValueExact());
            case "day","night" -> new Wake(event,0,"",0);
            case "stock" -> {
                String id=ResourceLocation.parse(spec.get("item").getAsString()).toString();
                int n=spec.get("count").getAsBigDecimal().intValueExact();
                if(n<1 || n>2304 || BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow()==Items.AIR)
                    throw new IllegalArgumentException();
                yield new Wake(event,0,id,n);
            }
            case "contents","energy","rpm","fluid" -> {
                var pos=new BlockPos(Program.integer(spec,"x",-30000000,30000000),Program.integer(spec,"y",-2048,2048),
                    Program.integer(spec,"z",-30000000,30000000));
                if(!b.level().isInWorldBounds(pos))throw new IllegalArgumentException();
                String item=event.equals("contents")?BuiltInRegistries.ITEM.getKey(Primitives.item(spec.get("item").getAsString())).toString():"";
                yield new Wake(event,0,item,Program.integer(spec,"count",1,Integer.MAX_VALUE),
                    b.level().dimension().location().toString(),pos);
            }
            default -> throw new IllegalArgumentException();
        };
    }
    boolean ready(BotPlayer b){
        return switch(event){
            case "timer" -> System.currentTimeMillis()>=deadline;
            case "day" -> b.level().isDay();
            case "night" -> b.level().isNight();
            case "stock" -> BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(item))
                .map(i->b.getInventory().countItem(i)>=count).orElse(false);
            case "contents","energy","rpm","fluid" -> {
                if(pos==null || !dimension.equals(b.level().dimension().location().toString()))yield false;
                var query=new JsonObject();query.addProperty("source",event);
                query.addProperty("x",pos.getX());query.addProperty("y",pos.getY());query.addProperty("z",pos.getZ());
                if(!item.isEmpty())query.addProperty("item",item);
                try{yield new Primitives(b).measure(query)>=count;}
                catch(RuntimeException unavailable){yield false;}
            }
            default -> false;
        };
    }
    String description(){
        return switch(event){
            case "timer" -> Math.max(0,(deadline-System.currentTimeMillis()+999)/1000)+"s";
            case "stock" -> count+" "+item;
            case "contents","energy","rpm","fluid" -> event+" "+item+" at least "+count+" at "+dimension+" "+pos.toShortString();
            default -> event;
        };
    }
    CompoundTag save(){
        var t=new CompoundTag();
        t.putString("event",event); t.putLong("deadline",deadline);
        if(pos!=null){t.putLong("pos",pos.asLong());t.putString("dimension",dimension);}
        t.putString("item",item); t.putInt("count",count);return t;
    }
    static Wake load(CompoundTag t){
        return new Wake(t.getString("event"),t.getLong("deadline"),t.getString("item"),t.getInt("count"),
            t.getString("dimension"),t.contains("pos")?BlockPos.of(t.getLong("pos")):null);
    }
}
