package dev.autisnautics.npc.llm;

import com.google.gson.*;
import java.util.*;

/** Bounded personal experience. Shared solutions are copies, scoped to the same owner. */
public final class SkillBook {
    private final Map<String,JsonObject> stable=new LinkedHashMap<>(), previous=new LinkedHashMap<>(), trials=new LinkedHashMap<>();
    private boolean auto;
    private long nextRepair;
    boolean reserveRepair(long now) {
        if(!auto || now<nextRepair) return false;
        nextRepair=now+600_000L;
        return true;
    }

    static String options(JsonObject entry) {
        if(entry==null) return "";
        String scene=entry.has("scene")?"scene="+entry.get("scene").getAsString()+" ":"";
        return scene+(entry.has("require")?"require="+entry.get("require").getAsString()+" ":"");
    }

    void isolated(JsonObject plan,String dimension,int attempt,TrialScene scene,Set<String> required,double a,double b) {
        String name=plan.get("skill").getAsString();
        trials.remove(name);
        for(double cost:new double[]{a,b}) {
            var event=new JsonObject();
            event.addProperty("at",dimension+" isolated");
            event.addProperty("attempt",attempt);
            event.addProperty("report",scene.id()+" sandbox trial passed");
            record(plan,event,true,cost);
        }
        var entry=get(name);
        if(entry!=null && plan.equals(entry.get("plan"))) {
            entry.addProperty("scene",scene.id());
            if(!required.isEmpty()) entry.addProperty("require",String.join(",",new TreeSet<>(required)));
        } else trials.remove(name);
    }
    boolean auto() { return auto; }
    void auto(boolean value) { auto=value; }
    private final Map<String,Integer> state=new LinkedHashMap<>();
    public Map<String,Integer> state() { return Map.copyOf(state); }
    void commit(Map<String,Integer> values) { values.forEach((k,v)->put(state,k,v)); }
    private final Deque<JsonObject> events=new ArrayDeque<>();
    private final Map<String,String> facts=new LinkedHashMap<>();

    private static <V> void put(Map<String,V> table,String key,V value) {
        table.remove(key);
        table.put(key,value);
        if(table.size()>24) table.remove(table.keySet().iterator().next());
    }

    public void remember(String key,String value) {
        put(facts,key,value.substring(0,Math.min(160,value.length())));
    }

    public String context() {
        Map<String,JsonElement> goals=new LinkedHashMap<>();
        stable.forEach((name,entry)->goals.put(name,entry.getAsJsonObject("plan").get("goal")));
        return "Verified skills "+goals+"; notes "+facts+"; recent outcomes "+events.stream().skip(Math.max(0,events.size()-3)).toList();
    }

    void importVerified(String key,JsonObject skill) { put(stable,key,skill.deepCopy()); }
    public JsonObject get(String name) { return stable.get(name); }
    public String list() { return "Verified "+stable.keySet()+", trials "+trials.keySet(); }
    public String last() { return events.isEmpty()?"No trials yet.":events.getLast().toString(); }

    public boolean rollback(String name) {
        trials.remove(name);
        JsonObject prior=previous.remove(name);
        if(prior==null) return false;
        put(stable,name,prior);
        return true;
    }

    public void record(JsonObject plan,JsonObject event,boolean success,double cost) {
        String name=plan.get("skill").getAsString();
        event.addProperty("skill",name);
        event.addProperty("success",success);
        event.addProperty("cost",cost);
        events.add(event);
        if(events.size()>24) events.removeFirst();
        var current=stable.get(name);
        if(!success) {
            trials.remove(name);
            if(current!=null && current.get("plan").equals(plan) && !rollback(name)) stable.remove(name);
            return;
        }
        boolean incumbent=current!=null && current.get("plan").equals(plan);
        var trial=incumbent?current:trials.get(name);
        if(trial==null || !trial.get("plan").equals(plan)) {
            trial=new JsonObject();
            trial.add("plan",plan.deepCopy());
            trial.addProperty("dimension",event.get("at").getAsString().split(" ")[0]);
            trial.addProperty("wins",0);
            trial.addProperty("average",0);
        }
        int wins=trial.get("wins").getAsInt()+1;
        double mean=trial.get("average").getAsDouble();
        trial.addProperty("average",mean+(cost-mean)/wins);
        trial.addProperty("wins",wins);
        if(incumbent) return;
        put(trials,name,trial);
        if(wins<2) return;
        if(current!=null) {
            if(!current.get("dimension").equals(trial.get("dimension")) || !current.getAsJsonObject("plan").get("goal").equals(plan.get("goal"))
                || current.get("average").getAsDouble()<=trial.get("average").getAsDouble()) return;
            put(previous,name,current);
        }
        int prior=current==null?0:current.has("version")?current.get("version").getAsInt():1;
        trial.addProperty("version",prior+1);
        put(stable,name,trial);
        trials.remove(name);
    }

    public Map<String,String> save() {
        var tag=new LinkedHashMap<String,String>();
        var gson=new Gson();
        tag.put("nextRepair",Long.toString(nextRepair));
        tag.put("auto",Boolean.toString(auto));
        for(var entry:Map.of("stable",stable,"previous",previous,"trials",trials,"facts",facts).entrySet())
            entry.getValue().forEach((k,v)->tag.put(entry.getKey()+"/"+k,gson.toJson(v)));
        state.forEach((k,v)->tag.put("state/"+k,v.toString()));
        tag.put("events",gson.toJson(events));
        return tag;
    }

    public void load(String path,String data) {
        var value=JsonParser.parseString(data);
        if(path.equals("nextRepair")) { nextRepair=value.getAsLong(); return; }
        if(path.equals("auto")) { auto=value.getAsBoolean(); return; }
        if(path.equals("events")) {
            for(var e:value.getAsJsonArray()) events.add(e.getAsJsonObject());
            return;
        }
        String[] parts=path.split("/",2);
        if(parts.length!=2) return;
        switch(parts[0]) {
            case "state" -> put(state,parts[1],value.getAsInt());
            case "facts" -> remember(parts[1],value.getAsString());
            case "stable" -> put(stable,parts[1],value.getAsJsonObject());
            case "previous" -> put(previous,parts[1],value.getAsJsonObject());
            case "trials" -> put(trials,parts[1],value.getAsJsonObject());
        }
    }
}
