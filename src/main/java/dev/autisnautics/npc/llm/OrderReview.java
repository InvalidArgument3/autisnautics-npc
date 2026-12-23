package dev.autisnautics.npc.llm;

import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import java.util.*;
import net.minecraft.network.chat.Component;

/** One transient, owner-only decision. No approval survives replacing the order or a reload. */
public final class OrderReview {
    public static final int OFF=-1;
    public static final List<String> OPTIONS=List.of("craft","gather","deposit","withdraw","delegate","goto","guard","follow","skill");
    private record Decision(UUID owner,String dimension,int expiry,String description,Runnable execute){}
    private Decision pending;
    public void clear(){pending=null;}
    public boolean waiting(){return pending!=null;}
    private void tell(BotPlayer b,String msg){BotManager.get().tell(b.record,Component.literal(msg));}
    public void dispatch(BotPlayer b,Order order,Runnable execute){
        Runnable checked=()->{
            String reason=StockClaims.conflict(b,order);
            if(reason==null)execute.run();
            else {
                tell(b,reason);
                b.record.currentWork().reservationConflict(b,reason);
            }
        };
        boolean review=switch(order.type){
            case ATTACK -> true;
            case CRAFT,GATHER,WITHDRAW,DEPOSIT -> b.record.reviewAbove>=0 && (order.count<=0 || order.count>b.record.reviewAbove);
            default -> false;
        };
        if(review || b.record.reviewActions.contains(order.type.name().toLowerCase(Locale.ROOT)))
            request(b,order.describe().getString()+(order.blocks==null?"":" | "+order.blocks+" x"+order.count)+
            (order.pos==null?"":" at "+order.pos.toShortString()),checked);
        else checked.run();
    }
    public void request(BotPlayer b,String description,Runnable execute){
        pending=new Decision(b.record.owner,b.level().dimension().location().toString(),b.tickCount+1200,description,execute);
        tell(b,"Review: "+description+". Reply approve order or deny order within 60 seconds.");
    }
    public void tick(BotPlayer b){
        if(pending!=null && b.tickCount>pending.expiry)decline(b,"Order approval expired.");
    }
    private void decline(BotPlayer b,String reason){
        clear();
        if(b.brain.behavior.revising())b.brain.behavior.cancel();
        b.record.currentWork().pause(b.record);
        tell(b,reason);
    }
    public boolean command(BotPlayer b,String input){
        String key=input.strip().toLowerCase(Locale.ROOT);
        if(key.equals("review off")){
            b.record.reviewAbove=OFF;
            tell(b,"Automatic supply review off. Additional reviews "+b.record.reviewActions+".");
            return true;
        }
        if(key.startsWith("review above ")){
            try{
                int n=Integer.parseInt(key.substring(13));
                if(n<0 || n>2304)throw new NumberFormatException();
                b.record.reviewAbove=n;
                tell(b,"Review supply orders above "+n+" units.");
            }catch(NumberFormatException invalid){tell(b,"Choose a number from 0 through 2304, or review off.");}
            return true;
        }
        if(key.startsWith("review always ") || key.startsWith("review default ")){
            String action=key.substring(key.indexOf(' ',7)+1).strip();
            if(!OPTIONS.contains(action)){
                tell(b,"Choose one of "+OPTIONS);
                return true;
            }
            if(key.startsWith("review always "))b.record.reviewActions.add(action);
            else b.record.reviewActions.remove(action);
            tell(b,"Additional reviews "+b.record.reviewActions);
            return true;
        }
        if(key.equals("review")){
            String threshold=b.record.reviewAbove<0?"Automatic supply review off.":"Review above "+b.record.reviewAbove+" units.";
            tell(b,pending==null?threshold+" Additional reviews "+b.record.reviewActions+". No pending order.":pending.description);
            return true;
        }
        if(!key.equals("approve order") && !key.equals("deny order"))return false;
        var decision=pending;
        if(decision==null){tell(b,"No pending order.");return true;}
        if(!key.equals("approve order") || !decision.owner.equals(b.record.owner) || b.tickCount>decision.expiry ||
            !b.level().dimension().location().toString().equals(decision.dimension)){
            decline(b,"Order cancelled.");return true;
        }
        clear();
        try{decision.execute.run();}
        catch(RuntimeException invalid){decline(b,"The approved action is no longer available.");}
        return true;
    }
}
