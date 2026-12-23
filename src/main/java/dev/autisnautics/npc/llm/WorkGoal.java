package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.*;

/** One owner-directed job per worker. Only Minecraft observations can finish it. */
public final class WorkGoal {
    private static final Logger LOG = LoggerFactory.getLogger(WorkGoal.class);
    private String guidance="", task="", state="", dimension="", history="";
    private UUID owner;
    private boolean continuous, executing;
    private int turns, failures, cooldown, elapsed;
    private BlockPos destination;
    private final Map<String,Integer> stock=new TreeMap<>();
    private Request pending;
    private Wake wake;
    private Order delivery;
    private boolean chat;
    private Milestones milestones;
    private Construction construction;
    private WasherDesign washer;
    private boolean pourFailed;

    private boolean commission(BotPlayer b){
        if(washer==null || pourFailed || !construction.complete(b) || !washer.needsWater(b) ||
            b.getInventory().countItem(Items.WATER_BUCKET)==0)return false;
        if(!washer.stand.equals(b.blockPosition())){
            b.brain.accept(Order.goTo(washer.stand));
            executing=true;elapsed=0;
            note("Moving to the washer service step");
            return true;
        }
        b.brain.behavior.review.request(b,"Use a water bucket inside the completed channel at "+washer.water.toShortString(),()->{
            try{
                washer.pour(b);
                result(b,true,"Channel filled. Verify the live fan stream.");
            }catch(RuntimeException invalid){
                pourFailed=true;
                result(b,false,"Unable to fill washer: "+invalid.getMessage());
            }
        });
        return true;
    }

    private void build(BotPlayer b){
        try{
            var requested=construction.orders(b);
            if(requested.isEmpty())return;
            String preview=Construction.preview(requested);
            b.brain.behavior.review.request(b,preview,()->{
                var checked=construction.orders(b);
                if(!checked.keySet().equals(requested.keySet()) || !preview.equals(Construction.preview(checked))){
                    say(b,"The site or crew changed. I will check the work again.");
                    return;
                }
                construction.attempted=true;
                checked.forEach((worker,order)->{
                    if(worker==b){
                        b.brain.accept(order);
                        executing=true;elapsed=0;
                    }else Assignment.build(b,worker,order);
                });
                note("Dispatched "+checked.size()+" builders");
            });
        }catch(RuntimeException unavailable){
            construction.attempted=true;
            result(b,false,"Cannot start build: "+unavailable.getMessage());
        }
    }
    private boolean inStep;
    boolean paused(){return state.equals("Paused");}
    boolean chat(){return chat;}
    boolean canResume(BotPlayer b){return paused() && b.record.owner.equals(owner) && dimension.equals(world(b));}
    public String materials(BotPlayer b){
        var lines=new ArrayList<String>();
        for(var entry:stock.entrySet()){
            int have=count(b,entry.getKey());
            lines.add(entry.getKey()+" have "+have+", target "+entry.getValue()+", short "+Math.max(0,entry.getValue()-have));
        }
        if(washer!=null && washer.needsWater(b))lines.add("Need 1 water bucket for the wash channel");
        if(construction!=null)lines.add(construction.materials(b));
        if(delivery!=null)lines.add("To deliver "+(delivery.count-delivery.progress)+" "+delivery.blocks);
        if(milestones!=null)lines.add(milestones.materials(id->count(b,id)));
        return (lines.isEmpty()?"No material targets yet.":String.join(" | ",lines))+StockClaims.summary(b);
    }
    void reservationConflict(BotPlayer b,String reason){
        if(!active())return;
        if(milestones!=null)milestones.block();
        result(b,false,reason);
    }
    private void setSteps(BotPlayer b,JsonObject answer){
        if(!answer.has("milestones") || answer.get("milestones").isJsonNull())return;
        var next=Milestones.parse(answer.getAsJsonArray("milestones"));
        var dropped=next.dropInvalidItems(WorkGoal::isInstalledItem);
        if(!dropped.isEmpty()){
            LOG.warn("[autisnautics_npc] {} dropped milestones with unknown items: {}", b.record.name, dropped);
        }
        if(next.isEmpty()){
            milestones=null;
            return;
        }
        milestones=next;
        say(b,"Steps: "+next.status());
    }
    private void interrupt(BotPlayer b){
        if(executing && delivery!=null){
            var o=b.record.order;
            while(o.resume!=null)o=o.resume;
            creditDelivery(o);
        }
        if(inStep && milestones!=null)milestones.block();
        inStep=false;
    }
    private void creditDelivery(Order order){
        if(order.type==Order.Type.DEPOSIT && delivery!=null && delivery.pos.equals(order.pos) && delivery.blocks.equals(order.blocks))
            delivery.progress+=order.progress;
    }
    private boolean dispatchStep(BotPlayer b,ServerPlayer owner){
        try{
            var spec=milestones.next(id->count(b,id));
            if(spec==null)return false;
            var parsed=OrderReader.read(spec,b,owner);
            if(parsed.error()!=null)throw new IllegalArgumentException(parsed.error());
            note("Starting "+spec.get("id").getAsString());
            b.brain.behavior.review.dispatch(b,parsed.order(),()->{
                b.brain.accept(parsed.order());
                executing=inStep=true;
                elapsed=0;
            });
        }catch(RuntimeException invalid){
            milestones.block();
            result(b,false,"Revise remaining steps: "+invalid.getMessage());
        }
        return true;
    }
    private boolean helperChanged;
    public void helperResult(String report){
        if(pending!=null)helperChanged=true;
        note(report);
        if(wake!=null && wake.event().equals("stock"))wake=null;
        cooldown=0;
    }
    private final JobQueue jobs=new JobQueue();
    private int running;
    private void advanceQueue(BotPlayer b,JobQueue.Job job){
        milestones=null;construction=null;washer=null;pourFailed=false;inStep=false;
        task=job.text();running=job.id();
        stock.clear();destination=null;delivery=null;wake=null;
        guidance=question=plan=history=observation="";
        turns=failures=outages=elapsed=0;
        cooldown=100;state="Active";
        say(b,"Starting #"+running+" "+task);
    }
    private String question="",plan="";
    private int outages;
    private String observation="";
    public boolean steer(BotPlayer b,String text){
        if(!active())return false;
        String line=text.strip();
        if(line.matches("(?i)^(?:goal|continuous|pause goal|cancel goal|resume goal)(?:[: ].*)?$"))return false;
        if(line.equalsIgnoreCase("progress") || line.equalsIgnoreCase("what are you doing?")){
            say(b,status());return true;
        }
        String[] args=line.toLowerCase(Locale.ROOT).split(" +");
        if(args[0].equals("redirect")){
            if(args.length!=5 || !(args[1].equals("delivery")?delivery!=null:args[1].equals("destination") && destination!=null)){
                say(b,"Use redirect delivery X Y Z or redirect destination X Y Z for an existing target.");return true;
            }
            var coordinates=new JsonObject();coordinates.addProperty("action","goto");
            try{
                for(int i=0;i<3;i++)coordinates.addProperty("xyz".substring(i,i+1),Integer.parseInt(args[2+i]));
            }catch(NumberFormatException invalid){say(b,"Use whole block coordinates.");return true;}
            var read=OrderReader.read(coordinates,b,BotManager.get().onlineOwner(b.record));
            if(read.error()!=null){say(b,read.error());return true;}
            var pos=read.order().pos;
            hold(b);
            if(args[1].equals("delivery")){
                var replacement=Order.deposit(pos,delivery.blocks,delivery.count,null);
                replacement.progress=delivery.progress;
                delivery=replacement;
            }else destination=pos;
        }else if(args[0].equals("substitute")){
            try{
                if(args.length!=4)throw new IllegalArgumentException();
                String old=ResourceLocation.parse(args[1]).toString(),replacement=ResourceLocation.parse(args[2]).toString();
                int total=Integer.parseInt(args[3]);
                if(!stock.containsKey(old) || stock.containsKey(replacement) || total<1 || total>2304)throw new IllegalArgumentException();
                count(b,replacement);
                stock.remove(old);stock.put(replacement,total);
            }catch(RuntimeException invalid){say(b,"Use substitute OLD_ITEM NEW_ITEM NEW_TOTAL for an existing inventory target.");return true;}
        }else if(question.isBlank() && !line.matches("(?i)^(?:actually[, ]|instead[, ]|also |use |avoid |don't |do not |steer |answer ).+"))return false;
        if(!question.isBlank())note("Question: "+question);
        question="";
        guidance=(guidance+" "+line).strip();
        guidance=guidance.substring(Math.max(0,guidance.length()-1200));
        b.record.journal.event("Updated instructions for "+task+": "+line);
        if(milestones!=null)milestones.block();
        Assignment.release(b.record);
        hold(b); wake=null; cooldown=failures=0;
        say(b,"Continuing "+task+" with your update.");return true;
    }
    private void revisePlan(BotPlayer b,JsonObject answer){
        if(!answer.has("planText") || !answer.get("planText").isJsonPrimitive())return;
        String update=answer.get("planText").getAsString().strip();
        if(update.isEmpty() || update.length()>400 || update.equals(plan))return;
        plan=update; b.record.journal.event("Plan for "+task+": "+plan);
        say(b,"Plan: "+plan);
    }
    private String completionNote="",followUp="";
    private static final java.util.regex.Pattern AFTER=java.util.regex.Pattern.compile(
        "(?i)^(?:when|after) (?:you(?: are|['’]re)? (?:finish|done)|this (?:finishes|is done))[, :]+(?:then )?(.+)$");
    public boolean queue(BotPlayer b,String input){
        String normalized=input.strip().toLowerCase(Locale.ROOT);
        if(normalized.startsWith("queue ") && (!active() || continuous)){
            say(b,"Start a finite job first.");return true;
        }
        String response=jobs.command(input);
        if(response!=null){say(b,response);return true;}
        var m=AFTER.matcher(input.strip());
        if(!m.matches())return false;
        if(!active() || continuous){say(b,"I need a finite task for a follow-up.");return true;}
        followUp=m.group(1).strip();
        say(b,"After this task: "+followUp);
        return true;
    }
    public String scheduled(){
        return (completionNote.isBlank()?"":"On completion: "+completionNote)
            +(followUp.isBlank()?"":" Next task: "+followUp);
    }
    public void onCompletion(String text){completionNote=text.substring(0,Math.min(text.length(),200));}
    public void clearNote(){completionNote="";followUp="";}


    public void startChat(BotPlayer b,ServerPlayer player,String text,JsonObject spec){
        if(b.record.team!=null || !b.record.trainingPlan.isEmpty()){
            say(b,"Finish team work or training first."); return;
        }
        b.record.work.pause(b.record);
        chat=true; task=text; owner=player.getUUID(); dimension=world(b);
        try {
            define(b,player,spec);
        } catch(RuntimeException bad){
            String reason = bad.getMessage() == null || bad.getMessage().isBlank() ? bad.getClass().getSimpleName() : bad.getClass().getSimpleName()+": "+bad.getMessage();
            LOG.warn("[autisnautics_npc] {} objective rejected for '{}': reason={} raw={}", b.record.name, text, reason, spec);
            say(b,spec.has("washer")?"Washer design unavailable. "+ObjectiveTargets.rejectionWhisper(bad):ObjectiveTargets.rejectionWhisper(bad));return;
        }
        hold(b); state="Active";turns=1;cooldown=100;
    }

    public boolean active(){return state.equals("Active");}
    private boolean defined(){return continuous || construction!=null || delivery!=null || destination!=null || !stock.isEmpty();}
    public String status(){
        if(task.isEmpty()) return "No goal. Use goal <task> or continuous <task>.";
        return state+" | "+task+" | turn "+turns+" | "+targets()+" | "+(wake==null?"":"waiting for "+wake.description()+" | ")+" | "+plan+" | "+question+" | "+history+(milestones==null?"":" | "+milestones.status());
    }
    private String targets(){
        return continuous?"continuous":!defined()?"interpreting goal":
            "inventory totals "+stock+(destination==null?"":" at "+destination.toShortString())
            +(washer==null?"":" | "+washer.description())
            +(construction==null?"":" | "+construction.status())
            +(delivery==null?"":" | deposit remaining "+(delivery.count-delivery.progress)+" "+delivery.blocks+" at "+delivery.pos.toShortString());
    }
    private void say(BotPlayer b,String s){b.brain.say(Component.literal(s));}
    private void hold(BotPlayer b){
        interrupt(b);
        pending=null;
        executing=false;
        elapsed=0;
        b.brain.behavior.cancel();
        b.brain.accept(Order.stay(b.blockPosition()));
    }
    static final int MAX_FAILURES = 3;

    static boolean shouldPauseAfterFailure(int failures) {
        return failures >= MAX_FAILURES;
    }

    static int retryCooldownTicks(int failures) {
        return 100 << Math.min(failures, MAX_FAILURES);
    }

    public void pause(BotRecord r){
        pending=null; executing=false; cooldown=0; failures=0; outages=0; wake=null; question="";
        if(!active()) return;
        state="Paused";
        Assignment.release(r);
        if(r.entity!=null) hold(r.entity);
        else {r.order=Order.stay(r.lastPos);}
    }
    public boolean command(BotPlayer b,String input){
        String s=input.strip().replaceFirst("(?i)^/?(?:set +)?goal(?:[: ]+|$)","goal ").strip();
        String key=s.toLowerCase(Locale.ROOT);
        if(key.equals("goal") || key.equals("goal status")) {say(b,status());return true;}
        if(key.equals("goal pause") || key.equals("pause goal") || key.equals("goal cancel") ||
           key.equals("cancel goal") || key.equals("goal stop") || (active() && key.equals("stop"))){
            pause(b.record);
            if(key.contains("cancel") && !task.isEmpty()) state="Cancelled";
            say(b,status()); return true;
        }
        if(key.startsWith("goal steer ")){
            if(!active()){say(b,"Resume or set a goal first.");return true;}
            Assignment.release(b.record);
            wake=null; question="";
            if(milestones!=null)milestones.block();
            guidance=s.substring("goal steer ".length()).strip();
            hold(b);
            cooldown=failures=0;
            say(b,"Keeping the goal. New instructions: "+guidance);
            return true;
        }
        boolean resume=key.equals("goal resume") || key.equals("resume goal");
        boolean repeat=key.startsWith("continuous ");
        if(!resume && !repeat && !key.startsWith("goal ")) return false;
        if(b.record.team!=null || !b.record.trainingPlan.isEmpty()){say(b,"Finish team work or training first.");return true;}
        if(resume){
            if(!canResume(b)){
                say(b,"No paused goal here.");return true;
            }
        } else {
            if(active()){interrupt(b);Assignment.release(b.record);}
            milestones=null;construction=null;washer=null;pourFailed=false;inStep=false;
            task=s.substring(s.indexOf(' ')+1).strip();
            continuous=repeat; guidance=question=plan=""; outages=0;clearNote();
            jobs.clear();running=0;observation="";
            stock.clear(); wake=null; delivery=null; destination=null; turns=0; history="";
            owner=b.record.owner; dimension=world(b);
        }
        hold(b);
        state="Active"; cooldown=failures=0;
        say(b,status());return true;
    }
    private String world(BotPlayer b){return b.level().dimension().location().toString();}
    private static boolean isInstalledItem(String id){
        var loc=ResourceLocation.tryParse(id);
        return loc!=null && BuiltInRegistries.ITEM.containsKey(loc) && BuiltInRegistries.ITEM.get(loc)!=Items.AIR;
    }
    private int count(BotPlayer b,String id){
        var loc=ResourceLocation.tryParse(id);
        var item=loc==null?null:BuiltInRegistries.ITEM.getOptional(loc).orElse(null);
        if(item==null || item==Items.AIR) throw new IllegalArgumentException("Unknown item: "+id);
        return b.getInventory().countItem(item);
    }
    private boolean achieved(BotPlayer b){
        return !continuous && defined() && (construction==null || construction.complete(b)) && (washer==null || washer.running(b)) && (delivery==null || delivery.progress>=delivery.count) && (destination==null || destination.equals(b.blockPosition()))
            && stock.entrySet().stream().allMatch(e->count(b,e.getKey())>=e.getValue());
    }
    private void note(String message){
        String line=message.substring(0,Math.min(180,message.length()));
        history=history.isEmpty()?line:history+" / "+line;
        history=history.substring(Math.max(0,history.length()-600));
    }
    private void result(BotPlayer b,boolean success,String message){
        note(message);
        failures=success?0:Math.min(MAX_FAILURES,failures+1);
        if(!success && shouldPauseAfterFailure(failures)){
            pause(b.record);
            say(b,"I couldn't finish "+task+". "+message);
            return;
        }
        cooldown=retryCooldownTicks(failures);
        if(failures==1) say(b,"Retry in "+cooldown/20+"s. "+message);
    }
    public void tick(BotPlayer b,ServerPlayer player){
        if(!active()) return;
        var r=b.record;
        if(!r.llmMode || !r.owner.equals(owner) || !world(b).equals(dimension) || r.team!=null){
            pause(r);return;
        }
        if(player==null || !question.isBlank()) return;
        if(pending!=null || executing){
            if((elapsed+=20)>(executing?12000:2400) || (pending!=null && b.brain.behavior.idle())){
                hold(b); result(b,false,"Turn interrupted or timed out");
            }
            return;
        }
        if(!b.brain.behavior.idle()) return;
        if((milestones!=null && !milestones.validItems(WorkGoal::isInstalledItem)) || stock.keySet().stream().anyMatch(id->!isInstalledItem(id))){
            pause(r); say(b,"Goal paused. A target item is no longer installed.");return;
        }
        if(construction!=null && Assignment.building(r))return;
        if(achieved(b)){
            if(delivery!=null)b.record.journal.learn("delivery/"+delivery.blocks,
                "Delivered "+delivery.progress+" in "+dimension+". Last destination "+delivery.pos.toShortString()+".");
            if(construction!=null)b.record.journal.learn("build/"+Integer.toUnsignedString(construction.save().hashCode()),
                "Verified "+construction.status()+" in "+dimension);
            b.record.journal.event("Completed "+task+" | "+targets());
            Assignment.release(r);
            state="Complete"; say(b,(chat?"Done. ":"Goal complete. ")+task+" | "+targets());
            if(!completionNote.isBlank())say(b,"Reminder: "+completionNote);
            jobs.completed(running);
            var job=jobs.next();
            if(job!=null){
                completionNote="";
                advanceQueue(b,job);
                return;
            }
            String next=followUp;
            clearNote();
            if(!next.isBlank())BotManager.get().ask(b,player,next);
            return;
        }
        if(wake!=null){
            if(!wake.ready(b))return;
            note("Woke up: "+wake.event()+" condition met. Continue now.");
            wake=null; cooldown=0;
        }
        if((cooldown-=20)>0) return;
        if(milestones!=null && dispatchStep(b,player))return;
        if(construction!=null && !construction.attempted && !construction.complete(b)){
            build(b);return;
        }
        if(commission(b))return;
        turns++; elapsed=0;
        boolean routine=defined() && failures==0 && outages==0 && !plan.isBlank() && !history.isBlank()
            && guidance.isBlank() && observation.isBlank();
        String context="WORK LOOP | "+(routine?"routine | ":"")+targets()+" | turn "+turns+" | observation "+observation+" | current plan "+plan+" | recent results "+history;
        if(milestones!=null)context+=" | steps "+milestones.status()+" | materials "+materials(b);
        if(washer!=null)context+=" | Washer "+(washer.running(b)?"running, washing at depot":washer.needsWater(b)?
            "needs water bucket in inventory and access to service step":"not running, inspect drive and air flow");
        context+=" | helpers "+Assignment.roster(b);
        String prompt=guidance.isEmpty()?task:task+" | Owner guidance for this goal: "+guidance;
        helperChanged=false;
        pending=BotManager.get().workRequest(b,player,context,prompt);
    }
    private void define(BotPlayer b,ServerPlayer player,JsonObject answer){
        Map<String,Integer> totals=ObjectiveTargets.parse(answer, id->count(b,id));
        BlockPos pos=null;
        if((answer.has("x") && !answer.get("x").isJsonNull()) || (answer.has("y") && !answer.get("y").isJsonNull()) || (answer.has("z") && !answer.get("z").isJsonNull())){
            var move=answer.deepCopy(); move.addProperty("action","goto");
            var read=OrderReader.read(move,b,player);
            if(read.error()!=null) throw new IllegalArgumentException("Invalid destination: "+read.error());
            pos=read.order().pos;
        }
        Order transfer=null;
        if(answer.has("delivery") && !answer.get("delivery").isJsonNull()){
            var deposit=answer.getAsJsonObject("delivery").deepCopy();
            deposit.addProperty("action","deposit");
            var read=OrderReader.read(deposit,b,player);
            if(read.error()!=null) throw new IllegalArgumentException("Invalid delivery: "+read.error());
            transfer=read.order();
            if(transfer==null || transfer.blocks==null || transfer.count<=0) throw new IllegalArgumentException("Delivery missing item or positive count");
        }
        var blueprint=answer.has("blueprint") && !answer.get("blueprint").isJsonNull()?new Construction(answer.getAsJsonArray("blueprint")):null;
        WasherDesign design=null;
        if(answer.has("washer") && !answer.get("washer").isJsonNull() && answer.get("washer").getAsBoolean()){
            if(blueprint!=null)throw new IllegalArgumentException("Choose washer or blueprint");
            design=WasherDesign.find(b);
            blueprint=design.construction();
        }
        if(totals.isEmpty() && pos==null && transfer==null && blueprint==null) throw new IllegalArgumentException("No valid target, destination, delivery, or blueprint");
        setSteps(b,answer);
        wake=answer.has("wake") && !answer.get("wake").isJsonNull()?Wake.parse(b,answer.getAsJsonObject("wake")):null;
        revisePlan(b,answer);
        construction=blueprint;washer=design;pourFailed=false;
        delivery=transfer;
        destination=pos; stock.putAll(totals);
        say(b,(chat?"Working on ":"Goal set. ")+targets()+(wake==null?"":" after "+wake.description()));
    }
    public boolean receive(BotPlayer b,ServerPlayer player,LlmService.Result reply){
        if(reply.request()!=pending) return false;
        pending=null; elapsed=0;
        if(helperChanged){helperChanged=false;return true;}
        if(!active() || player==null || !world(b).equals(dimension)) return true;
        try {
            var answer=reply.answer();
            if(answer==null){
                Throwable err=reply.error();
                Throwable cause=err instanceof java.util.concurrent.CompletionException && err.getCause()!=null ? err.getCause() : err;
                outages=Math.min(6,outages+1);cooldown=100<<outages;
                LOG.warn("[autisnautics_npc] {} work-goal model failed (outage #{}, turn {}, retry in {}s): {}",
                    b.record.name, outages, turns, cooldown / 20, cause == null ? "null answer" : cause.toString());
                if(outages==1)say(b,"Model unavailable. I will retry automatically.");
                return true;
            }
            outages=0;
            if(defined())revisePlan(b,answer);
            String action=answer.get("action").getAsString();
            if(action.equals("say")){
                var read=OrderReader.read(answer,b,player);
                if(read.error()==null && !read.order().blocks.isBlank()){
                    question=read.order().blocks;
                    say(b,question+" Reply to me to continue.");
                    return true;
                }
            }
            if(construction!=null && action.equals("build")){
                if(!construction.complete(b)){build(b);return true;}
                if(washer!=null){
                    pourFailed=false;
                    if(commission(b))return true;
                }
                result(b,false,"All requested blocks already match. Inspect operation.");
                return true;
            }
            if(defined() && action.equals("replan") && answer.has("milestones")){
                setSteps(b,answer);cooldown=0;return true;
            }
            if(defined() && action.equals("delegate")){
                Runnable delegate=()->{
                    Assignment.start(b,answer);
                    result(b,true,"Assigned "+answer);
                    say(b,"Asked "+answer.get("worker").getAsString()+" to deliver "+answer.get("item").getAsString());
                };
                if((b.record.reviewAbove>=0 && Program.integer(answer,"count",1,2304)>b.record.reviewAbove) || b.record.reviewActions.contains("delegate"))
                    b.brain.behavior.review.request(b,answer.toString(),delegate);
                else delegate.run();
                return true;
            }
            if(action.equals("inspect")){
                var value=new Primitives(b).observe(answer);
                if(observation.equals(value)){result(b,false,"No change. Try another action or wait.");return true;}
                observation=value;
                b.record.journal.event(value);
                result(b,true,"Inspected "+answer.get("source"));return true;
            }
            if(defined() && action.equals("wait")){
                wake=Wake.parse(b,answer.getAsJsonObject("wake"));
                say(b,"Waiting for "+wake.description()+".");return true;
            }
            if(!defined() && action.equals("objective")){
                define(b,player,answer); cooldown=100; failures=0;return true;
            }
            if(!defined() || !Set.of("goto","come","gather","craft","deposit","withdraw").contains(action)){
                result(b,false,defined()?"Choose one finite work action":"Need objective with targets or coordinates");return true;
            }
            var read=OrderReader.read(answer,b,player);
            if(read.error()!=null){result(b,false,read.error());return true;}
            var order=read.order();
            if(order.type!=Order.Type.GOTO && order.count<=0){result(b,false,"Specify positive count");return true;}
            if(order.type==Order.Type.DEPOSIT && delivery!=null &&
                (!delivery.pos.equals(order.pos) || !delivery.blocks.equals(order.blocks) || order.count>delivery.count-delivery.progress)){
                result(b,false,"Deposit only the remaining requested items at the agreed location");return true;
            }
            observation="";
            note(answer.toString());
            b.brain.behavior.review.dispatch(b,order,()->{
                b.brain.accept(order);
                executing=true;
            });
        } catch(RuntimeException invalid){
            LOG.warn("[autisnautics_npc] {} invalid work response: {}", b.record.name, invalid.getMessage());
            result(b,false,"Invalid work response: "+invalid.getMessage());
        }
        return true;
    }
    public boolean finished(BotPlayer b,Order order,boolean failed,String report){
        if(!active() || !executing || order.resume!=null) return false;
        creditDelivery(order);
        if(washer!=null && failed && order.type==Order.Type.GOTO && washer.stand.equals(order.pos))pourFailed=true;
        if(order.type==Order.Type.CRAFT && order.machineOutput>0)b.record.journal.learn("machine/"+order.blocks,
            "Collected "+order.machineOutput+" from Create handlers near "+order.pos.toShortString()+" in "+dimension);
        executing=false;
        if(inStep && milestones!=null){
            if(!milestones.confirm(id->count(b,id))){
                failed=true;
                report="Milestone stock not reached. Revise remaining steps. "+report;
            }else{
                failed=false;
                say(b,"Progress: "+milestones.status());
            }
        }
        inStep=false;
        hold(b);
        b.record.journal.event(task+" | "+order.type+" | "+(failed?"Failed ":"Finished ")+report);
        result(b,!failed,(failed?"Failed ":"Finished ")+report);
        return true;
    }
    public CompoundTag save(){
        var t=new CompoundTag();
        if(owner==null) return t;
        t.putUUID("owner",owner); t.putString("dimension",dimension);
        if(washer!=null)t.put("washer",washer.save());
        if(construction!=null){
            t.putString("blueprint",construction.save());
            t.putBoolean("attempted",construction.attempted);
        }
        if(milestones!=null)t.putString("milestones",milestones.save());
        t.putBoolean("inStep",inStep);
        t.putInt("running",running);
        var queue=new net.minecraft.nbt.ListTag();
        for(var job:jobs.snapshot()){
            var entry=new CompoundTag();
            entry.putInt("id",job.id());entry.putInt("after",job.after());
            entry.putBoolean("urgent",job.urgent());entry.putString("task",job.text());
            queue.add(entry);
        }
        t.put("queue",queue);
        t.putString("question",question);t.putString("plan",plan);t.putBoolean("chat",chat);
        t.putInt("cooldown",cooldown);t.putInt("outages",outages);t.putInt("failures",failures);
        t.putString("followUp",followUp);
        t.putString("completionNote",completionNote);
        t.putString("guidance",guidance);
        t.putString("task",task); t.putString("state",state); t.putString("history",history);
        t.putBoolean("continuous",continuous); t.putBoolean("executing",executing); t.putInt("turns",turns);
        if(wake!=null)t.put("wake",wake.save());
        if(delivery!=null)t.put("delivery",delivery.save());
        if(destination!=null)t.putLong("destination",destination.asLong());
        var items=new CompoundTag();stock.forEach(items::putInt);t.put("stock",items);
        return t;
    }
    public void load(CompoundTag t){
        if(!t.hasUUID("owner"))return;
        owner=t.getUUID("owner");dimension=t.getString("dimension");
        if(t.contains("blueprint")){
            try{
                construction=new Construction(com.google.gson.JsonParser.parseString(t.getString("blueprint")).getAsJsonArray());
                construction.attempted=t.getBoolean("attempted");
                if(t.contains("washer"))washer=WasherDesign.load(t.getCompound("washer"));
            }catch(RuntimeException invalid){
                state="Invalid blueprint";return;
            }
        }
        if(t.contains("milestones"))milestones=Milestones.load(t.getString("milestones"));
        inStep=t.getBoolean("inStep");
        running=t.getInt("running");
        var entries=new ArrayList<JobQueue.Job>();
        for(var row:t.getList("queue",10)){
            var entry=(CompoundTag)row;
            entries.add(new JobQueue.Job(entry.getInt("id"),entry.getInt("after"),entry.getBoolean("urgent"),entry.getString("task")));
        }
        jobs.restore(entries,running);
        question=t.getString("question");plan=t.getString("plan");chat=t.getBoolean("chat");
        cooldown=t.getInt("cooldown");outages=t.getInt("outages");failures=t.getInt("failures");
        followUp=t.getString("followUp");
        completionNote=t.getString("completionNote");
        guidance=t.getString("guidance");
        task=t.getString("task");state=t.getString("state");history=t.getString("history");
        continuous=t.getBoolean("continuous");executing=t.getBoolean("executing");turns=t.getInt("turns");
        if(t.contains("wake"))wake=Wake.load(t.getCompound("wake"));
        if(t.contains("delivery"))delivery=Order.load(t.getCompound("delivery"));
        if(t.contains("destination"))destination=BlockPos.of(t.getLong("destination"));
        var items=t.getCompound("stock");
        for(String key:items.getAllKeys())stock.put(key,items.getInt(key));
    }
}
