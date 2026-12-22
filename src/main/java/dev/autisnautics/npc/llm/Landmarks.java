package dev.autisnautics.npc.llm;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import java.util.*;

/** Identify a place by dimension, coordinates and the original block. Never load chunks to check it. */
public final class Landmarks {
    private record Place(String dimension,BlockPos pos,String block){}
    private final Map<String,Place> places=new LinkedHashMap<>();
    private String current(BotPlayer b,BlockPos p){
        var level=b.level();
        if(!level.isInWorldBounds(p) || !b.blockPosition().closerThan(p,129) || !level.hasChunkAt(p)
             || !Protection.canUse(b,p) || Protection.protectedTerrain(b,p))return null;
        return BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString();
    }
    private String describe(BotPlayer b,String name){
        Place p=places.get(name);
        if(p==null)return "Unknown place "+name;
        String actual=p.dimension.equals(b.level().dimension().location().toString())?current(b,p.pos):null;
        String state=actual==null?"unverified":actual.equals(p.block)?"verified":"changed to "+actual;
        return name+" "+p.dimension+" "+p.pos.toShortString()+" "+p.block+" ("+state+")";
    }
    public String context(BotPlayer b,String task){
        if(places.isEmpty())return "";
        String normalized=task.toLowerCase(Locale.ROOT);
        var names=places.keySet().stream().sorted(Comparator.comparing(name->!normalized.contains(name))).limit(6).toList();
        return " | Saved places: "+String.join(" | ",names.stream().map(name->describe(b,name)).toList());
    }
    public String command(BotPlayer b,String text){
        var args=text.strip().toLowerCase(Locale.ROOT).split(" +");
        if(args[0].equals("places"))return places.isEmpty()?"No saved places.":String.join(" | ",places.keySet());
        if(args.length==2 && args[0].equals("locate"))return describe(b,args[1]);
        if(args.length==2 && args[0].equals("unmark"))return places.remove(args[1])==null?"Unknown place.":"Removed "+args[1];
        if(!args[0].equals("mark"))return null;
        if((args.length!=2 && args.length!=5) || !args[1].matches("[a-z0-9_-]{1,32}"))return "Use mark NAME or mark NAME X Y Z.";
        if(places.size()>=64 && !places.containsKey(args[1]))return "Remove a place with unmark NAME first.";
        try{
            var pos=args.length==2?b.blockPosition().below():new BlockPos(Integer.parseInt(args[2]),Integer.parseInt(args[3]),Integer.parseInt(args[4]));
            String id=current(b,pos);
            if(id==null)return "I can't verify that location.";
            places.put(args[1],new Place(b.level().dimension().location().toString(),pos,id));
            return describe(b,args[1]);
        }catch(NumberFormatException invalid){return "Use whole block coordinates.";}
    }
    public CompoundTag save(){
        var t=new CompoundTag();
        places.forEach((name,p)->{
            var row=new CompoundTag();row.putString("dimension",p.dimension);row.putLong("pos",p.pos.asLong());
            row.putString("block",p.block);t.put(name,row);
        });
        return t;
    }
    public void load(CompoundTag t){
        for(String name:t.getAllKeys()){
            var row=t.getCompound(name);
            places.put(name,new Place(row.getString("dimension"),BlockPos.of(row.getLong("pos")),row.getString("block")));
        }
    }
}
