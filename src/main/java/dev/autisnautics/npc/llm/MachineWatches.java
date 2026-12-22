package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import java.util.*;

/** Local low-water alarms with a short depletion forecast. No chunk loads or provider calls. */
public final class MachineWatches {
    private static final class Watch {
        String source,item,dimension;
        BlockPos pos;
        int limit;
        int allowance;
        boolean maintain,make,continuous,waitingInput;
        BlockPos input;
        String ingredient;
        int units,batch,healthy;
        long withdrawn,collected,delivered;
        long retryAt;
        String upkeep(){
            if(!maintain)return "";
            return " | refill allowance "+(continuous?"continuous":String.valueOf(allowance))+
                (make?" with crafting":" carried only")+
                (input==null?"":" | source "+input.toShortString()+" "+units+" "+ingredient+" per "+batch+
                    (waitingInput?" waiting for input":""))+
                " | withdrawn "+withdrawn+", Create collected "+collected+", delivered "+delivered;
        }
        final StockTrend trend=new StockTrend();
        long last=-1,at;
        boolean alerted,unavailable;
        String label(){if(source.equals("threats"))return "nearby hostiles";return source+" "+item+" at "+pos.toShortString()+" below "+limit;}
        long value(Primitives api){
            if(source.equals("threats")){
                var query=new JsonObject();query.addProperty("source","threats");
                return api.read(query);
            }
            var reading=api.machine(pos);
            if(source.equals("contents")){
                var contents=reading.getAsJsonObject("contents");
                if(contents==null || reading.get("partial").getAsBoolean())throw new IllegalStateException();
                return contents.has(item)?contents.get(item).getAsLong():0;
            }
            return Math.abs(reading.get(source).getAsLong());
        }
    }
    private final List<Watch> watches=new ArrayList<>();
    private Watch servicing;
    private Order order;
    private boolean suspended;
    public void stop(BotPlayer b){
        suspended=true;
        if(servicing!=null){
            var root=b.record.order;
            while(root.resume!=null)root=root.resume;
            boolean ours=root==order;
            reconcile();
            if(ours)b.brain.accept(Order.stay(b.blockPosition()));
        }
    }
    public void changing(Order next){
        if(servicing==null)return;
        while(next.resume!=null)next=next.resume;
        if(next!=order)reconcile();
    }
    private void reconcile(){
        if(order!=null)switch(order.type){
            case DEPOSIT -> {
                servicing.delivered+=order.progress;
                if(!servicing.continuous)servicing.allowance=Math.max(0,servicing.allowance-order.progress);
            }
            case CRAFT -> servicing.collected+=order.machineOutput;
            case WITHDRAW -> servicing.withdrawn+=order.progress;
            default -> {}
        }
        servicing=null;order=null;
    }
    public boolean finished(BotPlayer b,Order completed,boolean failed,String message){
        if(completed!=order || servicing==null)return false;
        var watch=servicing;
        reconcile();
        if(completed.machineOutput>0)b.record.journal.learn("machine/"+watch.item,
            "Create collected "+completed.machineOutput+" near "+completed.pos.toShortString()+" in "+watch.dimension+
            (watch.input==null?"":" with supply "+watch.ingredient+" at "+watch.input.toShortString()));
        b.brain.accept(Order.stay(b.blockPosition()));
        if(completed.type==Order.Type.DEPOSIT){
            try{
                if(!watch.dimension.equals(b.level().dimension().location().toString()))throw new IllegalStateException();
                watch.last=watch.value(new Primitives(b));
                watch.at=b.level().getGameTime();
                watch.trend.sample(watch.at,watch.last);
                watch.unavailable=false;
            }catch(RuntimeException unavailable){
                watch.trend.reset();watch.unavailable=true;
                report(b,"Reading unavailable: "+watch.label());
            }
        }
        if(failed || completed.progress==0 && (completed.type!=Order.Type.CRAFT || b.getInventory().countItem(Primitives.item(watch.item))==0)){
            watch.retryAt=b.level().getGameTime()+1200;
            report(b,"Maintenance delayed for a minute. "+message);
        }else {
            if(completed.type!=Order.Type.DEPOSIT)watch.at=0;
            report(b,"Maintenance step finished. "+message+watch.upkeep());
        }
        return true;
    }
    private boolean reserved(BotPlayer b,Watch w){
        for(var r:BotManager.get().botsOf(b.record.owner)){
            var other=r.watches.servicing;
            if(other!=null && other.dimension.equals(w.dimension) && other.pos.equals(w.pos) && other.item.equals(w.item))
                return true;
            if(r.dimension!=null && r.dimension.location().toString().equals(w.dimension))
                for(var o=r.order;o!=null;o=o.resume)if(o.type==Order.Type.DEPOSIT && w.pos.equals(o.pos) &&
                    (o.blocks==null || w.item.equals(o.blocks)))return true;
        }
        return false;
    }
    private void maintain(BotPlayer b,Watch w,long n,long now){
        if(!w.maintain || suspended || (!w.continuous && w.allowance<=0) || servicing!=null || now<w.retryAt ||
            b.record.order.type!=Order.Type.STAY || !b.brain.availableForTeam() || b.record.assignment.busy() ||
            !b.record.trainingPlan.isEmpty() || b.brain.fighting() || reserved(b,w))return;
        int need=(int)Math.min(w.limit-n,w.continuous?2304:w.allowance);
        int have=b.getInventory().countItem(Primitives.item(w.item));
        if(have>0)order=Order.deposit(w.pos,w.item,Math.min(need,have),null);
        else if(w.make){
            int missing=w.input==null?0:w.units-b.getInventory().countItem(Primitives.item(w.ingredient));
            if(missing>0){
                var take=Order.withdraw(w.input,w.ingredient,missing,null);
                boolean ready=false;
                try{
                    var view=new Primitives(b).machine(w.input);
                    var contents=view.getAsJsonObject("contents");
                    ready=contents!=null && !view.get("partial").getAsBoolean() && contents.has(w.ingredient) &&
                        contents.get(w.ingredient).getAsLong()>=missing && StockClaims.conflict(b,take)==null;
                }catch(RuntimeException unavailable){ /* wait until the next local sample */ }
                if(!ready){
                    if(!w.waitingInput)report(b,"Waiting for "+missing+" "+w.ingredient+" at "+w.input.toShortString());
                    w.waitingInput=true;
                    return;
                }
                order=take;
            }else order=Order.craft(w.item,w.input==null?need:Math.min(w.batch,need),b.blockPosition(),
                dev.autisnautics.npc.config.NpcConfig.CRAFT_SEARCH_RADIUS.get(),null);
        }else return;
        w.waitingInput=false;
        servicing=w;
        b.brain.accept(order);
    }
    public boolean active(){return !watches.isEmpty();}
    private static String coordinates(JsonObject row){
        return Program.integer(row,"x",-30000000,30000000)+" "+Program.integer(row,"y",-2048,2048)+" "+
            Program.integer(row,"z",-30000000,30000000);
    }
    private static String itemId(JsonObject row){
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(Primitives.item(row.get("item").getAsString())).toString();
    }
    public void propose(BotPlayer b,JsonObject spec){
        try{
            String limit=spec.has("continuous") && spec.get("continuous").getAsBoolean()?"continuous":
                Integer.toString(Program.integer(spec,"limit",1,2304));
            String rule="maintain contents "+coordinates(spec)+" "+Program.integer(spec,"count",1,2304)+" "+itemId(spec)+" "+limit;
            if(spec.has("input")){
                var input=spec.getAsJsonObject("input");
                rule+=" craft from "+coordinates(input)+" "+itemId(input)+" "+Program.integer(input,"count",1,2304)+
                    " "+Program.integer(spec,"batch",1,2304);
            }else if(spec.has("craft") && spec.get("craft").getAsBoolean())rule+=" craft";
            String approved=rule;
            b.brain.behavior.review.request(b,rule+" (ongoing while idle, may consume supplies)",()->{
                report(b,command(b,approved));
                if(b.record.order.type!=Order.Type.STAY)report(b,"Tell me to stay when ready for maintenance.");
            });
        }catch(RuntimeException invalid){report(b,"Specify the output location, minimum, item, delivery limit or continuous, and any input batch.");}
    }
    public String command(BotPlayer b,String text){
        var tokens=text.strip().toLowerCase(Locale.ROOT).split("\\s+");
        if(tokens[0].equals("watches"))return summary();
        if(text.equalsIgnoreCase("clear watches")){stop(b);watches.clear();suspended=false;return "Monitoring stopped.";}
        if(text.equalsIgnoreCase("pause maintenance")){stop(b);return "Maintenance paused.";}
        if(text.equalsIgnoreCase("resume maintenance")){suspended=false;return "Maintenance resumed.";}
        boolean maintain=tokens[0].equals("maintain");
        if(maintain && tokens.length>1 && !tokens[1].equals("contents"))return null;
        if(maintain && tokens.length<2)return "Specify contents, coordinates, minimum, item and delivery limit.";
        if(maintain && (tokens.length<8 || !tokens[1].equals("contents") ||
            tokens.length>8 && (!tokens[8].equals("craft") || tokens.length!=9 &&
                (tokens.length!=16 || !tokens[9].equals("from")))))
            return "Use maintain contents X Y Z minimum item_id delivery_limit|continuous [craft [from X Y Z input_item input_count output_count]].";
        if(!maintain && !tokens[0].equals("watch"))return null;
        if(watches.size()>=8)return "Already watching eight conditions.";
        try{
            Watch w=new Watch();
            w.source=tokens[1];w.dimension=b.level().dimension().location().toString();
            w.item="";w.pos=b.blockPosition();w.limit=1;
            if(!w.source.equals("threats")){
                if(!Set.of("energy","rpm","fluid","contents").contains(w.source))throw new IllegalArgumentException();
                w.pos=new BlockPos(Integer.parseInt(tokens[2]),Integer.parseInt(tokens[3]),Integer.parseInt(tokens[4]));
                w.limit=Integer.parseInt(tokens[5]);
                if(w.limit<1)throw new IllegalArgumentException();
                if(w.source.equals("contents")){
                    w.item=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(Primitives.item(tokens[6])).toString();
                }
            }
            if(maintain){
                w.maintain=true;w.make=tokens.length>=9;w.continuous=tokens[7].equals("continuous");
                w.allowance=w.continuous?0:Integer.parseInt(tokens[7]);
                if(!w.continuous && (w.allowance<1 || w.allowance>2304))throw new IllegalArgumentException();
                if(tokens.length==16){
                    w.input=new BlockPos(Integer.parseInt(tokens[10]),Integer.parseInt(tokens[11]),Integer.parseInt(tokens[12]));
                    w.ingredient=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(Primitives.item(tokens[13])).toString();
                    w.units=Integer.parseInt(tokens[14]);w.batch=Integer.parseInt(tokens[15]);
                    if(w.units<1 || w.units>2304 || w.batch<1 || w.batch>2304 || w.input.equals(w.pos) || w.item.equals(w.ingredient))
                        throw new IllegalArgumentException();
                    var view=new Primitives(b).machine(w.input);
                    if(!view.has("contents") || view.get("partial").getAsBoolean())return "Need an accessible input inventory.";
                }
                if(watches.stream().anyMatch(o->o.maintain && o.dimension.equals(w.dimension) && o.pos.equals(w.pos) &&
                    o.item.equals(w.item) && (o.continuous || o.allowance>0)))return "Already maintaining this supply.";
            }
            w.last=w.value(new Primitives(b));w.at=b.level().getGameTime();
            if(w.source.equals("contents"))w.trend.sample(w.at,w.last);
            watches.add(w);return "Watching "+w.label()+" | now "+w.last+w.upkeep()+(maintain && suspended?" (paused)":"");
        }catch(RuntimeException invalid){return "Check access and syntax. Use watch energy|rpm|fluid X Y Z minimum, watch contents X Y Z minimum item_id or watch threats.";}
    }
    public String summary(){
        if(watches.isEmpty())return "No watches.";
        return (suspended?"Maintenance paused. ":"")+String.join(" | ",watches.stream().map(w->w.label()+w.upkeep()+" "+(w.unavailable?"unavailable":w.last<0?"awaiting reading":"reading "+w.last+w.trend.rate())).toList());
    }
    private void report(BotPlayer b,String text){
        b.record.journal.event(text);
        BotManager.get().tell(b.record,Component.literal(text));
    }
    public void tick(BotPlayer b){
        if(!active())return;
        if(servicing!=null){
            var root=b.record.order;
            while(root.resume!=null)root=root.resume;
            if(root!=order)reconcile();
        }
        var api=new Primitives(b);
        for(var w:watches){
            long now=b.level().getGameTime();
            if(now>=w.at && now-w.at<100)continue;
            long dt=now-w.at;w.at=now;
            try {
                if(!w.source.equals("threats") && !w.dimension.equals(b.level().dimension().location().toString()))
                    throw new IllegalStateException();
                long n=w.value(api);
                if(w.source.equals("contents"))w.trend.sample(now,n);
                boolean threats=w.source.equals("threats");
                boolean low=threats?n>0:n<w.limit;
                boolean declining=!threats && !w.unavailable && dt>0 && dt<=200 && n<w.last &&
                    n>=w.limit && (double)(n-w.limit)*dt/(w.last-n)<1200;
                if((low || declining) && !w.alerted)
                    report(b,(declining?"May fall below minimum within a minute: ":"Alert: ")+w.label()+" | now "+n);
                if(low || declining){
                    w.healthy=0;w.alerted=true;
                }else if(w.alerted && ++w.healthy>=2){
                    w.alerted=false;
                    report(b,"Recovered: "+w.label()+" | now "+n);
                }
                if(low)maintain(b,w,n,now);
                else w.waitingInput=false;
                w.unavailable=false;w.last=n;
            }catch(RuntimeException unavailable){
                if(!w.unavailable)report(b,"Reading unavailable: "+w.label());
                w.healthy=0;w.trend.reset();
                w.unavailable=true;
            }
        }
    }
    public ListTag save(){
        var list=new ListTag();
        for(var w:watches){
            var t=new CompoundTag();
            t.putString("source",w.source);t.putString("dimension",w.dimension);t.putString("item",w.item);
            t.putBoolean("maintain",w.maintain);t.putBoolean("make",w.make);t.putInt("allowance",w.allowance);
            t.putBoolean("continuous",w.continuous);
            t.putLong("collected",w.collected);t.putLong("delivered",w.delivered);t.putLong("withdrawn",w.withdrawn);
            if(w.input!=null){
                t.putLong("input",w.input.asLong());t.putString("ingredient",w.ingredient);
                t.putInt("units",w.units);t.putInt("batch",w.batch);
            }
            t.putBoolean("servicing",w==servicing);t.putBoolean("suspended",suspended);
            t.putLong("retry",w.retryAt);
            t.putLong("pos",w.pos.asLong());t.putInt("limit",w.limit);list.add(t);
        }
        return list;
    }
    public void load(ListTag list,Order current){
        for(int i=0;i<Math.min(8,list.size());i++){
            var t=list.getCompound(i);var w=new Watch();
            w.source=t.getString("source");w.dimension=t.getString("dimension");w.item=t.getString("item");
            w.maintain=t.getBoolean("maintain");w.make=t.getBoolean("make");w.allowance=t.getInt("allowance");
            suspended=t.getBoolean("suspended");w.retryAt=t.getLong("retry");
            w.continuous=t.getBoolean("continuous");
            w.collected=t.getLong("collected");w.delivered=t.getLong("delivered");w.withdrawn=t.getLong("withdrawn");
            if(t.contains("input")){
                w.input=BlockPos.of(t.getLong("input"));w.ingredient=t.getString("ingredient");
                w.units=t.getInt("units");w.batch=t.getInt("batch");
            }
            if(t.getBoolean("servicing")){
                var root=current;while(root.resume!=null)root=root.resume;
                if(((root.type==Order.Type.CRAFT || root.type==Order.Type.DEPOSIT) && w.item.equals(root.blocks)) ||
                    (root.type==Order.Type.WITHDRAW && w.input!=null && w.input.equals(root.pos) && w.ingredient.equals(root.blocks))){
                    servicing=w;order=root;
                }
            }
            w.pos=BlockPos.of(t.getLong("pos"));w.limit=t.getInt("limit");watches.add(w);
        }
    }
}
