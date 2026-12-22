package dev.autisnautics.npc.llm;

import com.google.gson.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/** A bounded interpreter. Lanes overlap timers and observations, never physical orders. */
public final class Program {
    public static final String GUIDE = """
        Advanced plan language: up to 96 expanded instructions, depth 6. Each step has action.
        set/add {var,value} use integers; sense {var,source} reads stock with item, health, threats,
        harness, fuel, recipe with item, or slots,fluid,energy,rpm,contents,block with dx,dy,dz (contents needs item, block needs block ID).
        if {var,op,value,then,else} uses eq,ne,gt,ge,lt,le and step arrays; else optional.
        repeat {times,steps} 1-8. call {name} invokes a steps array in top-level functions.
        parallel {lanes} runs 2-4 step arrays with overlapping wait {ticks} (1-200) and serialized orders.
        load/store {var} persist named integer state on success. check {var,op,value} fails if false.
        Optional top-level on_failure and on_damage are one-shot recovery step arrays.
        Physical steps: goto, gather, withdraw, deposit, craft, attack {entity_type}, equip {item},
        use/place {item,dx,dy,dz} on the top face, fish {dx,dy,dz,count}, me_craft {dx,dy,dz,item,count},
        empty_bucket/fill_bucket {dx,dy,dz,item,count}. Coordinates dx,dy,dz are offsets from the start.
        For movement use goto, whose navigation controls climbing, grappling and flight. Never use code.
        """;

    private static final class Lane {
        final Deque<JsonObject> queue = new ArrayDeque<>();
        int wake;
        Lane(JsonArray steps) { prepend(steps); }
        void prepend(JsonArray steps) {
            for(int i=steps.size()-1;i>=0;i--) queue.addFirst(steps.get(i).getAsJsonObject());
        }
    }
    private final JsonObject spec;
    private final JsonObject functions;
    private final Lane main;
    private final Map<String,Integer> vars = new HashMap<>();
    private final Map<String,Integer> writes = new HashMap<>();
    private final Set<String> fired = new HashSet<>();
    private final Map<String,Integer> saved;
    private List<Lane> lanes;
    private boolean stores;
    boolean stores() { return stores; }
    private int budget=96;
    private int executed;
    public int executed() { return executed; }
    public Map<String,Integer> writes() { return Map.copyOf(writes); }

    public Program(JsonObject spec, Map<String,Integer> saved, Consumer<JsonObject> validate) {
        this.spec=spec;
        this.saved=Map.copyOf(saved);
        functions=spec.has("functions")?spec.getAsJsonObject("functions"):new JsonObject();
        if(functions.size()>8) throw new IllegalArgumentException("Too many functions");
        for(String name:functions.keySet()) {
            checkName(name);
            verify(functions.getAsJsonArray(name),1,false,validate);
        }
        var steps=spec.getAsJsonArray("steps");
        verify(steps,0,false,validate);
        for(String key:List.of("on_failure","on_damage"))
            if(spec.has(key)) verify(spec.getAsJsonArray(key),0,false,validate);
        main=new Lane(steps);
    }

    static int integer(JsonObject s,String key,int min,int max) {
        var n=s.getAsJsonPrimitive(key);
        if(n==null || !n.isNumber()) throw new IllegalArgumentException("Expected integer "+key);
        int value=n.getAsBigDecimal().intValueExact();
        if(value<min || value>max) throw new IllegalArgumentException("Out of range "+key);
        return value;
    }
    static String checkName(String name) {
        if(!name.matches("[a-z][a-z0-9_]{0,31}")) throw new IllegalArgumentException("Bad variable or function");
        return name;
    }
    private void verify(JsonArray list,int depth,boolean forked,Consumer<JsonObject> validate) {
        if(depth>6 || list==null || list.isEmpty()) throw new IllegalArgumentException("Empty or recursive program");
        for(var entry:list) {
            if(--budget<0) throw new IllegalArgumentException("Program too large");
            var s=entry.getAsJsonObject();
            String action=s.get("action").getAsString();
            if(Set.of("set","add","sense","load","store","if","check").contains(action))
                checkName(s.get("var").getAsString());
            switch(action) {
                case "set","add" -> integer(s,"value",-1000000,1000000);
                case "load" -> {}
                case "store" -> stores=true;
                case "check","if" -> {
                    test(s,0);
                    if(action.equals("if")) {
                        verify(s.getAsJsonArray("then"),depth+1,forked,validate);
                        if(s.has("else")) verify(s.getAsJsonArray("else"),depth+1,forked,validate);
                    }
                }
                case "wait" -> integer(s,"ticks",1,200);
                case "repeat" -> {
                    int n=integer(s,"times",1,8);
                    for(int i=0;i<n;i++) verify(s.getAsJsonArray("steps"),depth+1,forked,validate);
                }
                case "call" -> verify(functions.getAsJsonArray(checkName(s.get("name").getAsString())),depth+1,forked,validate);
                case "parallel" -> {
                    var children=s.getAsJsonArray("lanes");
                    if(forked || children.size()<2 || children.size()>4) throw new IllegalArgumentException("Invalid lanes");
                    for(var child:children) verify(child.getAsJsonArray(),depth+1,true,validate);
                }
                default -> validate.accept(s);
            }
        }
    }

    private boolean test(JsonObject s,int value) {
        int n=integer(s,"value",-1000000,1000000);
        return switch(s.get("op").getAsString()) {
            case "eq" -> value==n;
            case "ne" -> value!=n;
            case "lt" -> value<n;
            case "le" -> value<=n;
            case "gt" -> value>n;
            case "ge" -> value>=n;
            default -> throw new IllegalArgumentException("Invalid comparison");
        };
    }
    public boolean event(String key) {
        if(!spec.has(key) || !fired.add(key)) return false;
        lanes=null;
        main.queue.clear();
        main.wake=0;
        main.prepend(spec.getAsJsonArray(key));
        return true;
    }
    public boolean done() { return lanes==null && main.queue.isEmpty(); }

    /** Null means all remaining lanes are sleeping or the program has ended. */
    private final Set<String> actions=new LinkedHashSet<>();
    void dispatched(JsonObject step) { actions.add(step.get("action").getAsString()); }
    Set<String> actions() { return Set.copyOf(actions); }

    public JsonObject next(int now,ToIntFunction<JsonObject> read) {
        while(true) {
            Lane lane=main;
            if(lanes!=null) {
                lanes.removeIf(l->l.queue.isEmpty() && l.wake<=now);
                if(lanes.isEmpty()) { lanes=null; continue; }
                lane=lanes.stream().filter(l->l.wake<=now).findFirst().orElse(null);
                if(lane==null) return null;
            }
            if(lane.wake>now || lane.queue.isEmpty()) return null;
            if(++executed>96) throw new IllegalStateException("Instruction limit");
            var s=lane.queue.removeFirst();
            String key=s.has("var")?s.get("var").getAsString():"";
            int value=vars.getOrDefault(key,0);
            switch(s.get("action").getAsString()) {
                case "set" -> vars.put(key,s.get("value").getAsInt());
                case "add" -> vars.put(key,Math.addExact(value,s.get("value").getAsInt()));
                case "load" -> vars.put(key,writes.getOrDefault(key,saved.getOrDefault(key,0)));
                case "store" -> writes.put(key,value);
                case "sense" -> vars.put(key,read.applyAsInt(s));
                case "check" -> { if(!test(s,value)) throw new IllegalStateException("Check failed: "+key+"="+value); }
                case "if" -> {
                    var branch=s.getAsJsonArray(test(s,value)?"then":"else");
                    if(branch!=null) lane.prepend(branch);
                }
                case "call" -> lane.prepend(functions.getAsJsonArray(s.get("name").getAsString()));
                case "repeat" -> {
                    for(int i=0;i<s.get("times").getAsInt();i++) lane.prepend(s.getAsJsonArray("steps"));
                }
                case "parallel" -> {
                    lanes=new ArrayList<>();
                    for(var steps:s.getAsJsonArray("lanes")) lanes.add(new Lane(steps.getAsJsonArray()));
                }
                case "wait" -> lane.wake=now+s.get("ticks").getAsInt();
                default -> { return s; }
            }
            dispatched(s);
        }
    }
    public boolean finished(int now) { return done() && main.wake<=now; }

    /** Broader field experiments require an owner review of the exact body before each run. */
    static boolean needsReview(JsonObject spec,JsonObject incumbent){
        try {validateLive(spec,incumbent);return false;}
        catch(IllegalArgumentException needsReview){
            var target=spec.getAsJsonObject("goal");
            if(incumbent!=null && !target.equals(incumbent.getAsJsonObject("plan").get("goal")))
                throw new IllegalArgumentException("Changed goal");
            if(target.has("source"))FieldGoal.validate(target);
            int limit=integer(target,"count",1,2304);
            var checked=new Program(spec,Map.of(),step->{
                var action=step.get("action").getAsString();
                if(step.has("x") || step.has("y") || step.has("z"))throw new IllegalArgumentException("Relative positions only");
                switch(action){
                    case "sense","goto","equip","place","use" -> {}
                    case "craft","gather","fish","withdraw","deposit","me_craft","empty_bucket","fill_bucket" -> {
                        boolean product=!target.has("source") && (target.get("item").equals(step.get("item")) || target.get("item").equals(step.get("block")));
                        integer(step,"count",1,product?limit:2304);
                    }
                    default -> throw new IllegalArgumentException("Unsupported live experiment action "+action);
                }
            });
            if(checked.stores())throw new IllegalArgumentException("No persistent writes");
            return true;
        }
    }

    static void validateLive(JsonObject spec,JsonObject incumbent) {
        var goal=spec.getAsJsonObject("goal");
        if(goal.has("source"))throw new IllegalArgumentException("Review field goals");
        var allowed=new HashSet<String>();
        if(incumbent!=null)
            new Program(incumbent.getAsJsonObject("plan"),Map.of(),step->allowed.add(step.get("action").getAsString()));
        if(incumbent!=null && !goal.equals(incumbent.getAsJsonObject("plan").get("goal")))
            throw new IllegalArgumentException("Changed goal");
        var checked=new Program(spec,Map.of(),step->{
            String action=step.get("action").getAsString();
            if(action.equals("sense")) return; // Read-only sensors are checked by Primitives at compile time.
            if(!Set.of("craft","gather").contains(action) || (incumbent!=null && !allowed.contains(action))
                || !goal.get("item").equals(step.get(action.equals("craft")?"item":"block"))
                || step.has("x") || step.has("y") || step.has("z"))
                throw new IllegalArgumentException("Only goal production is available in live learning");
            Program.integer(step,"count",1,goal.get("count").getAsInt());
        });
        if(checked.stores()) throw new IllegalArgumentException("No persistent writes");
    }
}
