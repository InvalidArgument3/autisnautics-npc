package dev.autisnautics.npc.llm;

import com.google.gson.*;
import java.util.*;
import java.util.function.ToIntFunction;

/** Prerequisites are historical facts. A later craft may consume a completed input.
 * The job's final stock and destination are always checked separately. */
public final class Milestones {
    private record Step(String id, Set<String> needs, JsonObject order, String item, int total){}
    private final List<Step> steps=new ArrayList<>();
    private final Set<String> done=new LinkedHashSet<>();
    private boolean blocked;

    private static String optString(JsonObject spec, String key){
        JsonElement el=spec.get(key);
        return el!=null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()?el.getAsString():null;
    }
    private static String reqString(JsonObject spec, String key){
        String val=optString(spec,key);
        if(val==null || val.isBlank())throw new IllegalArgumentException("Missing milestone "+key);
        return val;
    }
    public static Milestones parse(JsonArray rows){
        if(rows==null || rows.isEmpty() || rows.size()>16 || rows.toString().length()>4800)throw new IllegalArgumentException("Invalid milestone count or size");
        var plan=new Milestones();
        var seen=new HashSet<String>();
        var dropped=new HashSet<String>();
        for(var row:rows){
            if(!row.isJsonObject())throw new IllegalArgumentException("Milestone must be an object");
            var spec=row.getAsJsonObject();
            String id=Program.checkName(reqString(spec,"id"));
            var needs=new LinkedHashSet<String>();
            if(spec.has("after") && !spec.get("after").isJsonNull())for(var dep:spec.getAsJsonArray("after")){
                String depId=dep.getAsString();
                if(!seen.contains(depId))throw new IllegalArgumentException("Prerequisite must precede "+id);
                if(!dropped.contains(depId))needs.add(depId);
            }
            if(!seen.add(id))throw new IllegalArgumentException("Duplicate milestone");
            String action=reqString(spec,"action");
            if(!Set.of("gather","craft","withdraw").contains(action)){
                dropped.add(id);
                continue;
            }
            String block=optString(spec,"block");
            if(action.equals("gather") && (block==null || block.isBlank()))throw new IllegalArgumentException("Missing source block");
            String item=optString(spec,"item");
            if(item!=null)item=item.strip().toLowerCase(Locale.ROOT);
            if(item==null || item.isEmpty()){
                if(action.equals("gather") && block!=null){
                    String b=block.strip().toLowerCase(Locale.ROOT);
                    item=b.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")?b:"";
                }else{
                    throw new IllegalArgumentException("Missing milestone item");
                }
            }else if(!item.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")){
                throw new IllegalArgumentException("Expected registry item: "+item);
            }
            if(action.equals("withdraw"))for(String key:List.of("x","y","z"))Program.integer(spec,key,-30000000,30000000);
            plan.steps.add(new Step(id,needs,spec.deepCopy(),item,Program.integer(spec,"count",1,2304)));
        }
        return plan;
    }
    boolean validItems(java.util.function.Predicate<String> installed){
        return steps.stream().allMatch(s->s.item.isEmpty() || installed.test(s.item));
    }
    boolean isEmpty(){
        return steps.isEmpty();
    }
    /** Drops steps whose item is not installed and prunes their ids from remaining dependencies. */
    List<String> dropInvalidItems(java.util.function.Predicate<String> installed){
        var dropped=new ArrayList<String>();
        var kept=new ArrayList<Step>();
        for(var s:steps){
            if(!s.item.isEmpty() && !installed.test(s.item)){
                dropped.add(s.id);
            }else{
                var needs=new LinkedHashSet<>(s.needs);
                needs.removeAll(dropped);
                kept.add(new Step(s.id,needs,s.order,s.item,s.total));
            }
        }
        if(!dropped.isEmpty()){
            steps.clear();
            steps.addAll(kept);
            done.removeAll(dropped);
        }
        return dropped;
    }
    private Step ready(){
        for(var step:steps)if(!done.contains(step.id) && done.containsAll(step.needs))return step;
        return null;
    }
    public JsonObject next(ToIntFunction<String> inventory){
        if(blocked)return null;
        for(Step s=ready();s!=null;s=ready()){
            int have=s.item.isEmpty()?0:inventory.applyAsInt(s.item);
            int left=s.total-have;
            if(left<=0){done.add(s.id);continue;}
            var order=s.order.deepCopy();
            order.addProperty("count",left);
            return order;
        }
        return null;
    }
    public boolean confirm(ToIntFunction<String> inventory){
        var step=ready();
        if(step==null)return true;
        if(!step.item.isEmpty() && inventory.applyAsInt(step.item)<step.total){blocked=true;return false;}
        done.add(step.id);return true;
    }
    public void block(){blocked=true;}
    public void retry(){blocked=false;}
    public String status(){
        var parts=new ArrayList<String>();
        for(var s:steps)parts.add(s.id+" "+(done.contains(s.id)?"done":s.total+" "+(s.item.isEmpty()?"items":s.item)+" after "+s.needs));
        return (blocked?"Needs revision. ":"")+String.join(" | ",parts);
    }
    public String materials(ToIntFunction<String> inventory){
        var parts=new ArrayList<String>();
        for(var s:steps)if(!done.contains(s.id)){
            if(s.item.isEmpty()){
                parts.add(s.id+" need "+s.total);
            }else{
                int have=inventory.applyAsInt(s.item);
                parts.add(s.id+" "+s.item+" have "+have+", need "+s.total+", short "+Math.max(0,s.total-have));
            }
        }
        return String.join(" | ",parts);
    }
    public String save(){
        var json=new JsonObject();var rows=new JsonArray();
        steps.forEach(s->rows.add(s.order));json.add("steps",rows);
        json.add("done",new Gson().toJsonTree(done));json.addProperty("blocked",blocked);
        return json.toString();
    }
    public static Milestones load(String text){
        var json=JsonParser.parseString(text).getAsJsonObject();
        var plan=parse(json.getAsJsonArray("steps"));
        for(var id:json.getAsJsonArray("done"))plan.done.add(id.getAsString());
        plan.blocked=json.get("blocked").getAsBoolean();
        return plan;
    }
}
