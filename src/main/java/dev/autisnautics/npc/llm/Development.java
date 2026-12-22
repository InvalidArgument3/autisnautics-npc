package dev.autisnautics.npc.llm;

import com.google.gson.*;
import dev.autisnautics.npc.bot.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** One owner-scoped experiment. Only immutable JSON crosses the server thread boundary. */
final class Development {
    private final BotPlayer bot;
    private String status="No development run.", name, instruction, dimension;
    private UUID owner;
    private JsonObject goal, candidate, incumbent;
    private int attempts;
    private TrialScene scene;
    private Set<String> required=Set.of();
    private CompletableFuture<JsonObject> future;
    private boolean testing, extension, live;
    private static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    Development(BotPlayer bot) { this.bot=bot; }
    boolean active() { return future!=null; }
    String status() { return status; }
    void liveResult(String result) { status=result; }
    void cancel() {
        if(active()) {
            future.cancel(false);
            future=null;
            status="Development cancelled. Late results discarded.";
        }
    }
    private void report(String text) {
        status=text;
        bot.brain.say(Component.literal(text));
    }
    private String world() { return bot.level().dimension().location().toString(); }

    String start(ServerPlayer player,String key,String text,boolean improve,boolean extension) {
        return start(player,key,text,improve,extension,null);
    }
    String start(ServerPlayer player,String key,String text,boolean improve,boolean extension,JsonObject field){
        live=bot.record.skills.live();
        if(bot.record.personal && !live) return "Enable live learning for personal development.";
        if(live && extension) return "Disable live learning before using an isolated extension.";
        if((!extension && LlmService.forBot(bot)==null) || (!live && LlmService.bridgeKey().isEmpty())) return "Start the local development service first.";
        try {
            this.extension=extension;
            name=key;
            owner=player.getUUID();
            dimension=world();
            incumbent=bot.record.skills.get(name);
            if(improve) {
                if(incumbent==null || !dimension.equals(incumbent.get("dimension").getAsString())) return "No verified local version.";
                if(live && !incumbent.has("liveAverage") && !incumbent.has("liveFailure")) return "Run this skill in live mode to establish a baseline first.";
                goal=incumbent.getAsJsonObject("plan").getAsJsonObject("goal").deepCopy();
                instruction=SkillBook.options(incumbent)+text;
            } else if(field!=null) {
                if(incumbent!=null)return "Use improve for an existing skill.";
                goal=field.deepCopy();
                instruction=text;
            } else {
                if(incumbent!=null) return "Use improve for an existing skill.";
                String[] args=text.split(" +",3);
                goal=new JsonObject();
                Primitives.item(args[0]);
                goal.addProperty("item",args[0]);
                goal.addProperty("count",Integer.parseInt(args[1]));
                Program.integer(goal,"count",1,2304);
                instruction=args.length==3?args[2]:"Use available inventory.";
            }
            if(goal.has("source") && !live)return "Enable live learning for world outcomes.";
            required=Set.of();
            scene=TrialScene.BENCH;
            while(instruction.startsWith("require=") || instruction.startsWith("scene=")) {
                String[] option=instruction.split(" +",2);
                instruction=option.length==2?option[1]:"";
                if(option[0].startsWith("scene=")) {
                    try { scene=TrialScene.parse(option[0].substring(6)); }
                    catch(IllegalArgumentException invalid) { return "Choose scene=bench, workshop or quarry."; }
                } else {
                    String list=option[0].substring(8);
                    if(!list.matches("[a-z_]{1,20}(,[a-z_]{1,20}){0,7}")) return "Invalid required actions.";
                    required=Set.of(list.split(","));
                }
            }
            if(instruction.length()>600) return "Use a shorter instruction.";
            attempts=0;
            candidate=null;
            if(extension) {
                if(!instruction.matches("[A-Z][a-zA-Z0-9]{0,47}")) return "Choose an installed extension.";
                var input=new JsonObject();
                var context=new JsonObject();
                context.add("goal",goal);
                context.addProperty("skill",name);
                context.add("stock",new Gson().toJsonTree(stock()));
                context.addProperty("info",new Primitives(bot).describe(goal.get("item").getAsString()));
                input.addProperty("extension",instruction);
                input.add("context",context);
                testing=false;
                future=submit("extension",input);
                status="Compiling isolated extension "+instruction;
            } else propose("");
            return status;
        } catch(RuntimeException invalid) {
            cancel();
            return "Use develop NAME ITEM COUNT instructions";
        }
    }
    private Map<String,Integer> stock() {
        var out=new TreeMap<String,Integer>();
        for(var s:bot.getInventory().items) if(!s.isEmpty() && s.getComponentsPatch().isEmpty())
            out.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(),s.getCount(),Integer::sum);
        return out;
    }
    private void propose(String feedback) {
        if(extension) { report("Extension rejected. "+feedback); return; }
        if(attempts>=(live?1:3) || LlmService.forBot(bot)==null) { report("Development stopped. "+feedback); return; }
        attempts++;
        testing=false;
        String prompt="Develop a reusable program, return action plan ONLY. Required skill "+name+
            (goal.has("source")?" and exact world change goal ":" and exact additional inventory goal ")+goal+". "+
            (live?"Use the actual nearby blocks and recent job outcomes. Relative offsets only. Prefer a direct craft or gather for the goal. When needed use prerequisite production, goto, equip, place, use, fishing or storage and machine transfers. Those trials require owner review. No attacks or persistent writes. Cap goal production at the requested count. ":
            "An isolated arena has your plain inventory, crafting table at 2,0,0, barrel at 2,0,1, furnace at 2,0,2. Use relative offsets only. "+scene.description)+
            " Execute these actions in both trials: "+required+". "+(incumbent==null?"":"Lower the measured cost. ")+
            "Owner instruction: "+instruction+" Existing version: "+incumbent+" Previous candidate: "+candidate+
            " Trial feedback: "+feedback;
        var request=new Request(bot.record.id,owner,bot.record.name,
            (goal.has("source")?new Primitives(bot).fieldContext(goal):new Primitives(bot).describe(goal.get("item").getAsString()))+" "+bot.record.skills.context(),
            bot.getX(),bot.getY(),bot.getZ(),bot.getHealth(),stock(),List.of(),List.of(prompt),List.of(),null,true);
        future=LlmService.forBot(bot).ask(request).orTimeout(100,TimeUnit.SECONDS);
        status=live?"Designing "+name+" for the next live job":"Designing "+name+" attempt "+attempts+"/3";
    }
    private void collect(JsonArray steps,JsonObject functions,Set<String> found) {
        for(var e:steps) {
            var s=e.getAsJsonObject();
            String kind=s.get("action").getAsString();
            found.add(kind);
            switch(kind) {
                case "call" -> collect(functions.getAsJsonArray(s.get("name").getAsString()),functions,found);
                case "repeat" -> collect(s.getAsJsonArray("steps"),functions,found);
                case "parallel" -> { for(var list:s.getAsJsonArray("lanes")) collect(list.getAsJsonArray(),functions,found); }
                case "if" -> {
                    collect(s.getAsJsonArray("then"),functions,found);
                    if(s.has("else")) collect(s.getAsJsonArray("else"),functions,found);
                }
            }
        }
    }
    private void test(JsonObject spec,ServerPlayer player) {
        if(!name.equals(spec.get("skill").getAsString()) || !goal.equals(spec.get("goal")) ||
            spec.equals(candidate) || (incumbent!=null && spec.equals(incumbent.get("plan"))))
            throw new IllegalArgumentException("Change the implementation and preserve goal and name.");
        // The experiment and the live world have different origins.
        Behavior.compile(spec,player,new Primitives(bot),bot.record.skills);
        new Program(spec,bot.record.skills.state(),step->{
            if(step.has("x") || step.has("y") || step.has("z")) throw new IllegalArgumentException("Use relative offsets only");
        });
        var found=new HashSet<String>();
        collect(spec.getAsJsonArray("steps"),spec.getAsJsonObject("functions"),found);
        if(!found.containsAll(required)) throw new IllegalArgumentException("Include all required actions "+required);
        if(live) {
            boolean review=Program.needsReview(spec,incumbent);
            bot.record.skills.stage(spec,dimension,required,owner);
            if(review)report("Field experiment staged. Ask to run "+name+" for a preview and one-run approval.");
            else report("Live candidate ready. Inspect with show "+name+" or use run "+name+" for a real job.");
            return;
        }
        candidate=spec.deepCopy();
        var input=new JsonObject();
        input.add("plan",candidate);
        input.addProperty("scene",scene.id());
        input.add("required",new Gson().toJsonTree(required));
        input.add("stock",new Gson().toJsonTree(stock()));
        input.add("state",new Gson().toJsonTree(bot.record.skills.state()));
        testing=true;
        future=submit("trial",input);
        report("Testing "+name+" twice in the isolated "+scene.id()+".");
    }
    private CompletableFuture<JsonObject> submit(String path,JsonObject input) {
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:19128/"+path))
            .timeout(Duration.ofMinutes(16)).header("Authorization","Bearer "+LlmService.bridgeKey())
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(input.toString())).build();
        return HTTP.sendAsync(request,HttpResponse.BodyHandlers.ofString()).thenApply(reply->{
            if(reply.statusCode()!=200 || reply.body().length()>8192) throw new IllegalStateException("Trial unavailable");
            return JsonParser.parseString(reply.body()).getAsJsonObject();
        });
    }
    void tick() {
        if(!active()) return;
        var player=BotManager.get().onlineOwner(bot.record);
        if(player==null || !player.getUUID().equals(owner) || !bot.record.owner.equals(owner) ||
            !bot.record.llmMode || !dimension.equals(world()) || incumbent!=bot.record.skills.get(name)) {
            cancel(); return;
        }
        if(!future.isDone()) return;
        var done=future;
        future=null;
        try {
            var result=done.join();
            if(!testing) { test(result,player); return; }
            if(!result.get("passed").getAsBoolean()) { propose(result.get("report").getAsString()); return; }
            var costs=result.getAsJsonArray("costs");
            if(costs.size()!=2) throw new IllegalStateException();
            double a=costs.get(0).getAsDouble(), b=costs.get(1).getAsDouble();
            if(!Double.isFinite(a+b) || a<0 || b<0) throw new IllegalStateException();
            Behavior.compile(candidate,player,new Primitives(bot),bot.record.skills);
            var book=bot.record.skills;
            book.isolated(candidate,dimension,attempts,scene,required,a,b);
            if(book.get(name)!=null && candidate.equals(book.get(name).get("plan"))) {
                report("Promoted "+name+" after two trials. Mean cost "+((a+b)/2)+". Ready to run.");
            } else propose("Mean cost "+((a+b)/2)+" did not beat the current version.");
        } catch(CompletionException | CancellationException unavailable) {
            report("Development unavailable. Check the model and trial service. No version installed.");
        } catch(RuntimeException invalid) {
            if(testing) report("Invalid trial result. No version installed.");
            else {
                try { propose("Invalid program: "+invalid.getMessage()); }
                catch(RuntimeException e) { report("Cannot request a revision."); }
            }
        }
    }
}
