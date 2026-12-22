package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import net.minecraft.nbt.CompoundTag;
import java.util.*;

/** A helper performs an independent resource order and physically hands the goods to the lead. */
public final class Assignment {
    private UUID lead;
    private String item;
    private int count,elapsed;
    private Order root;
    public boolean busy(){return lead!=null;}
    static boolean eligible(BotPlayer b,BotRecord r){
        return r!=b.record && r.llmMode && r.owner.equals(b.record.owner) && r.personal==b.record.personal &&
            r.entity!=null && r.entity.isAlive() && r.entity.level()==b.level() && r.entity.distanceTo(b)<=128 &&
            r.trainingPlan.isEmpty() && !r.assignment.busy() && r.entity.brain.availableForTeam() &&
            (r.order.type==Order.Type.STAY || r.order.type==Order.Type.FOLLOW);
    }
    public static String roster(BotPlayer b){
        var names=new ArrayList<String>();
        for(var r:BotManager.get().botsOf(b.record.owner)){
            if(eligible(b,r))names.add(r.name+" idle");
            else if(b.record.id.equals(r.assignment.lead))names.add(r.name+" delivering "+r.assignment.count+" "+r.assignment.item);
        }
        return names.toString();
    }
    static void start(BotPlayer b,JsonObject spec){
        var r=BotManager.get().byName(spec.get("worker").getAsString());
        if(r==null || !eligible(b,r))throw new IllegalArgumentException("Helper unavailable");
        String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(Primitives.item(spec.get("item").getAsString())).toString();
        int n=Program.integer(spec,"count",1,2304);
        var helper=r.entity;
        var a=r.assignment;
        int missing=n-helper.getInventory().countItem(Primitives.item(id));
        Order order;
        if(missing<=0)order=Order.give(b.record.id,id,n,null);
        else{
            var make=spec.deepCopy();
            make.addProperty("action",make.has("block")?"gather":"craft");make.addProperty("count",missing);
            var read=OrderReader.read(make,helper,BotManager.get().onlineOwner(r));
            if(read.error()!=null)throw new IllegalArgumentException(read.error());
            order=read.order();
        }
        a.lead=b.record.id;a.count=n;a.item=id;a.elapsed=0;a.root=order;
        helper.brain.accept(order);
    }
    static void build(BotPlayer parent,BotPlayer helper,Order order){
        var a=helper.record.assignment;
        a.lead=parent.record.id;a.item="construction";a.count=order.schematic.plan().size();a.elapsed=0;a.root=order;
        helper.brain.accept(order);
    }
    static boolean building(BotRecord parent){
        for(var r:BotManager.get().botsOf(parent.owner))
            if(parent.id.equals(r.assignment.lead) && "construction".equals(r.assignment.item))return true;
        return false;
    }
    public boolean finish(BotPlayer b,Order order,boolean failed,String report){
        if(!busy() || order!=root)return false;
        if(order.type==Order.Type.BUILD){
            end(b,"Build pass finished. "+report);
            return true;
        }
        if(order.type!=Order.Type.GIVE && b.getInventory().countItem(Primitives.item(item))>=count){
            root=Order.give(lead,item,count,null);b.brain.accept(root);
        } else {
            boolean delivered=order.type==Order.Type.GIVE && order.progress>=count;
            end(b,(delivered?"Delivered ":"Incomplete ")+count+" "+item+" "+report);
        }
        return true;
    }
    public void lost(BotRecord worker){
        if(!busy())return;
        var parent=BotManager.get().byId(lead);
        var order=worker.order;
        while(order.resume!=null)order=order.resume;
        int delivered=order==root && order.type==Order.Type.GIVE?order.progress:0;
        lead=null;
        if(order==root)worker.order=Order.stay(worker.lastPos);
        root=null;
        if(parent!=null && parent.owner.equals(worker.owner))
            parent.currentWork().helperResult(worker.name+" unavailable. Delivered "+delivered+" of "+count+" "+item+
                ". Check stock and reassign only the shortage to an idle helper.");
    }
    public void cancel(BotPlayer b){if(busy())end(b,"Assignment cancelled");}
    private void end(BotPlayer b,String message){
        var parent=BotManager.get().byId(lead);
        lead=null;root=null;
        if(parent!=null && parent.owner.equals(b.record.owner))
            parent.currentWork().helperResult(b.record.name+" "+message);
        b.brain.accept(Order.stay(b.blockPosition()));
    }
    public void tick(BotPlayer b){
        if(!busy())return;
        var parent=BotManager.get().byId(lead);
        if(parent==null || !parent.owner.equals(b.record.owner) || !parent.currentWork().active() ||
            !b.record.llmMode || parent.entity==null || parent.entity.level()!=b.level() || (elapsed+=20)>12000){
            cancel(b);return;
        }
        for(Order o=b.record.order;o!=null;o=o.resume)if(o==root)return;
        lead=null;root=null;
        parent.currentWork().helperResult(b.record.name+" received a different order");
    }
    static void release(BotRecord parent){
        for(var r:BotManager.get().botsOf(parent.owner))if(parent.id.equals(r.assignment.lead)){
            if(r.entity!=null)r.assignment.cancel(r.entity);
            else {r.assignment.lead=null;r.assignment.root=null;r.order=Order.stay(r.lastPos);}
        }
    }
    public CompoundTag save(){
        var t=new CompoundTag();
        if(busy()){t.putUUID("lead",lead);t.putString("item",item);t.putInt("count",count);t.putInt("elapsed",elapsed);}
        return t;
    }
    public void load(CompoundTag t,Order order){
        if(!t.hasUUID("lead"))return;
        lead=t.getUUID("lead");item=t.getString("item");count=t.getInt("count");elapsed=t.getInt("elapsed");
        root=order;while(root.resume!=null)root=root.resume;
    }
}
