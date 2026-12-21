package dev.autisnautics.npc.llm;

import com.google.gson.*;
import java.util.*;

/** Bounded personal experience. Shared solutions are copies, scoped to the same owner. */
public final class SkillBook {
    private final Map<String,JsonObject> stable=new LinkedHashMap<>(), previous=new LinkedHashMap<>(), trials=new LinkedHashMap<>();
    private boolean auto, live;
    final Map<String,Tactics> tactics=new TreeMap<>();
    public void teach(SkillBook recruit){
        tactics.forEach((activity,t)->{
            if(t.improved()) recruit.tactics.putIfAbsent(activity,t.seed());
        });
    }
    public String tactics(String key) {
        if(key.isEmpty()) return "Activities "+tactics.keySet();
        var t=tactics.get(key.toUpperCase(Locale.ROOT));
        return t==null?"No observations yet.":t.save().toString();
    }
    private final Map<String,JsonObject> pending=new LinkedHashMap<>();
    boolean live() { return live; }
    public void live(boolean enabled) {
        live=enabled;
        if(!enabled) pending.clear();
    }
    JsonObject pending(String name) {
        var entry=pending.get(name);
        if(entry==null || !live) return null;
        var current=get(name);
        if(!Objects.equals(entry.get("base"),current==null?null:current.get("plan"))) {
            pending.remove(name);
            return null;
        }
        return entry;
    }
    void stage(JsonObject plan,String dimension,Set<String> required,UUID owner) {
        String name=plan.get("skill").getAsString();
        var entry=new JsonObject();
        entry.add("plan",plan.deepCopy());
        if(get(name)!=null) entry.add("base",get(name).get("plan").deepCopy());
        entry.addProperty("owner",owner.toString());
        entry.addProperty("dimension",dimension);
        entry.addProperty("wins",0);
        entry.addProperty("average",0);
        if(!required.isEmpty()) entry.addProperty("require",String.join(",",new TreeSet<>(required)));
        put(pending,name,entry);
    }
    boolean discard(String name) { return pending.remove(name)!=null; }

    // Compare only real jobs. An isolated benchmark is not a live baseline.
    String measure(String name,JsonObject entry,JsonObject event,boolean ok,double cost) {
        boolean candidate=entry==pending(name);
        event.addProperty("skill",name);
        event.addProperty("success",ok);
        event.addProperty("cost",cost);
        event.addProperty("liveTrial",candidate);
        events.add(event);
        if(events.size()>24) events.removeFirst();
        if(!ok) {
            if(candidate) discard(name);
            else if(!rollback(name)) entry.addProperty("liveFailure",true);
            return "Live job failed. Last available verified skill retained.";
        }
        entry.remove("liveFailure");
        String wins=candidate?"wins":"liveWins", average=candidate?"average":"liveAverage";
        int n=entry.has(wins)?entry.get(wins).getAsInt()+1:1;
        double mean=entry.has(average)?entry.get(average).getAsDouble():0;
        mean+=(cost-mean)/n;
        entry.addProperty(wins,n);
        entry.addProperty(average,mean);
        if(!candidate) return "Live result recorded.";
        if(n<2) return "One live success. Run "+name+" again when needed.";
        discard(name);
        var current=get(name);
        if(current!=null) {
            if(current.has("liveAverage") ? mean>=current.get("liveAverage").getAsDouble() : !current.has("liveFailure"))
                return "Kept "+name+". No measured live improvement.";
            put(previous,name,current);
        }
        entry.remove("base");
        entry.remove("owner");
        entry.addProperty("version",current==null?1:current.has("version")?current.get("version").getAsInt()+1:2);
        entry.addProperty("liveWins",n);
        entry.addProperty("liveAverage",mean);
        trials.remove(name);
        put(stable,name,entry);
        return "Promoted "+name+" after two live jobs. Mean cost "+mean;
    }
    private long nextRepair;
    boolean reserveRepair(long now) {
        if((!auto && !live) || now<nextRepair) return false;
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

    void importVerified(String key,JsonObject skill) {
        var copy=skill.deepCopy();
        for(String field:List.of("liveWins","liveAverage","liveFailure")) copy.remove(field);
        put(stable,key,copy);
    }
    public JsonObject get(String name) { return stable.get(name); }
    public String list() { return "Verified "+stable.keySet()+", trials "+trials.keySet()+", live pending "+pending.keySet(); }
    public String last() { return events.isEmpty()?"No trials yet.":events.getLast().toString(); }

    public boolean rollback(String name) {
        discard(name);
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
        tactics.forEach((key,t)->tag.put("tactics/"+key,t.save().toString()));
        tag.put("live",Boolean.toString(live));
        tag.put("auto",Boolean.toString(auto));
        for(var entry:Map.of("pending",pending,"stable",stable,"previous",previous,"trials",trials,"facts",facts).entrySet())
            entry.getValue().forEach((k,v)->tag.put(entry.getKey()+"/"+k,gson.toJson(v)));
        state.forEach((k,v)->tag.put("state/"+k,v.toString()));
        tag.put("events",gson.toJson(events));
        return tag;
    }

    public void load(String path,String data) {
        var value=JsonParser.parseString(data);
        if(path.equals("nextRepair")) { nextRepair=value.getAsLong(); return; }
        if(path.equals("live")) { live=value.getAsBoolean(); return; }
        if(path.equals("auto")) { auto=value.getAsBoolean(); return; }
        if(path.equals("events")) {
            for(var e:value.getAsJsonArray()) events.add(e.getAsJsonObject());
            return;
        }
        String[] parts=path.split("/",2);
        if(parts.length!=2) return;
        switch(parts[0]) {
            case "tactics" -> tactics.put(parts[1],Tactics.load(value.getAsJsonObject()));
            case "state" -> put(state,parts[1],value.getAsInt());
            case "facts" -> remember(parts[1],value.getAsString());
            case "pending" -> put(pending,parts[1],value.getAsJsonObject());
            case "stable" -> put(stable,parts[1],value.getAsJsonObject());
            case "previous" -> put(previous,parts[1],value.getAsJsonObject());
            case "trials" -> put(trials,parts[1],value.getAsJsonObject());
        }
    }
}
