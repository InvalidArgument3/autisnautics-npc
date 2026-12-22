package dev.autisnautics.npc.llm;

import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Derive reservations from saved, unfinished orders. Release follows completion or replacement. */
final class StockClaims {
    private StockClaims(){}
    private static List<Order> withdrawals(BotPlayer b){
        var result=new ArrayList<Order>();
        for(var r:BotManager.get().botsOf(b.record.owner)){
            if(r==b.record || !b.level().dimension().equals(r.dimension))continue;
            for(Order o=r.order;o!=null;o=o.resume)
                if(o.type==Order.Type.WITHDRAW && o.pos!=null && (o.count==0 || o.progress<o.count))
                    result.add(o);
        }
        return result;
    }
    static String summary(BotPlayer b){
        var claims=withdrawals(b).stream().limit(8).map(o->o.pos.toShortString()+" "+
            (o.blocks==null?"any":o.blocks)+" x"+(o.count==0?"all":String.valueOf(o.count-o.progress))).toList();
        return claims.isEmpty()?"":" | Reserved by other workers: "+claims;
    }
    static String conflict(BotPlayer b,Order next){
        if(next.type!=Order.Type.WITHDRAW)return null;
        String id=next.blocks==null?null:ResourceLocation.parse(next.blocks).toString();
        long reserved=0;
        for(var o:withdrawals(b)){
            if(!o.pos.equals(next.pos))continue;
            if(id==null || o.blocks==null || o.blocks.startsWith("#"))return "Another worker is withdrawing from this storage.";
            if(!id.equals(ResourceLocation.parse(o.blocks).toString()))continue;
            if(o.count==0 || next.count==0)return "Another worker has reserved "+id;
            reserved+=o.count-o.progress;
        }
        if(reserved==0)return null;
        try{
            var reading=new Primitives(b).machine(next.pos);
            var stock=reading.getAsJsonObject("contents");
            if(stock!=null && !reading.get("partial").getAsBoolean() && stock.has(id) &&
               stock.get(id).getAsLong()>=reserved+next.count)return null;
        }catch(RuntimeException unavailable){ /* The existing reservation wins when stock cannot be checked. */ }
        return "Another worker reserved "+reserved+" "+id+" at "+next.pos.toShortString()+". Wait or use another source.";
    }
}
