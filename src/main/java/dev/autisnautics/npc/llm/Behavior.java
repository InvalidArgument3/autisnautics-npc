package dev.autisnautics.npc.llm;

import com.google.gson.*;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import java.util.*;

/** Server-thread interpreter. No evaluation of model text, commands, or Java. */
public final class Behavior {
    private final BotPlayer bot;
    private Request pending;
    private Order root;
    private JsonObject plan, liveEntry;
    private int remainingOrders;
    private boolean trial,field;
    private JsonObject preview;
    private net.minecraft.core.BlockPos previewPos;
    private int previewTick;
    private String previewDimension;
    private UUID previewOwner;
    private Program program;
    private Primitives api;
    private boolean sleeping, internal, replay;
    private final Development development;
    public String inspect(JsonObject request){
        try{return new Primitives(bot).observe(request);}
        catch(RuntimeException invalid){return "Unable to inspect that target. Check the ID, range and permissions.";}
    }
    public String status() { return development.status(); }
    private String dimension, original;
    private int index, revisions, required, initial, fuel, started;
    private float health, damage;
    public final OrderReview review=new OrderReview();
    private boolean repairing;
    private UUID owner;
    public Behavior(BotPlayer bot) { this.bot=bot; development=new Development(bot); }

    public void cancel() {
        review.clear();
        development.cancel(); sleeping=false; program=null; api=null;
        preview=null; field=false; liveEntry=null; trial=false; replay=false; pending=null; root=null; plan=null; repairing=false; revisions=0;
    }
    public void changed(Order order) {
        review.clear();
        if(internal) return;
        development.cancel();
        if(root==null) { pending=null; if(plan!=null) cancel(); return; }
        for(Order o=order;o!=null;o=o.resume) if(o==root) return;
        cancel();
    }
    public boolean idle() { return !review.waiting() && pending==null && plan==null && !development.active(); }
    public void sent(Request req) { review.clear(); pending=req; }
    public boolean receive(Request req) {
        if(req!=pending) return false;
        pending=null;
        return bot.record.llmMode && bot.record.owner.equals(req.askerId());
    }
    private String world() { return bot.level().dimension().location().toString(); }
    private void say(String text) { bot.brain.say(Component.literal(text)); }
    private int coal() { return bot.getInventory().countItem(Items.COAL)+bot.getInventory().countItem(Items.CHARCOAL); }
    private static int amount(JsonObject step) {
        var n=step.get("count");
        if(n==null || !n.isJsonPrimitive() || !n.getAsJsonPrimitive().isNumber()
            || n.getAsDouble()!=n.getAsInt() || n.getAsInt()<1 || n.getAsInt()>2304) throw new IllegalArgumentException();
        return n.getAsInt();
    }
    private int stock(JsonObject obj) {
        var key=ResourceLocation.parse(obj.get("item").getAsString());
        var item=BuiltInRegistries.ITEM.getOptional(key).orElseThrow();
        if(item==Items.AIR) throw new IllegalArgumentException();
        return bot.getInventory().countItem(item);
    }
    static Program compile(JsonObject spec,ServerPlayer player,Primitives api,SkillBook book) {
        if(!"plan".equals(spec.get("action").getAsString()) || spec.toString().length()>6000 ||
            !spec.get("skill").getAsString().matches("[a-z0-9_]{1,40}"))
            throw new IllegalArgumentException("Invalid plan header");
        var goal=spec.getAsJsonObject("goal");
        if(goal.has("source")){
            FieldGoal.validate(goal);
            api.measure(goal);
        }else Primitives.item(goal.get("item").getAsString());
        amount(goal);
        return new Program(spec,book.state(),s->api.order(s,player,false));
    }
    private void hold() {
        internal=true;
        try { bot.brain.accept(Order.stay(bot.blockPosition())); }
        finally { internal=false; }
    }
    public void proposed(JsonObject spec,ServerPlayer player,String goalText) {
        int units=0;
        boolean needsReview=false;
        // Ordinary live messages remain limited to the original short order language.
        try {
            if(spec.getAsJsonObject("goal").has("source") || spec.has("functions") || spec.has("on_damage") || spec.has("on_failure") || spec.getAsJsonArray("steps").size()>12)
                throw new IllegalArgumentException();
            for(var step:spec.getAsJsonArray("steps")){
                var row=step.getAsJsonObject();
                String action=row.get("action").getAsString();
                if(!Set.of("goto","craft","gather","deposit","withdraw").contains(action))
                    throw new IllegalArgumentException();
                needsReview|=bot.record.reviewActions.contains(action);
                if(!action.equals("goto"))units+=Program.integer(row,"count",1,2304);
            }
        } catch(RuntimeException invalid) { rejected("Use skill develop for advanced behavior."); return; }
        if(needsReview || (bot.record.reviewAbove>=0 && units>bot.record.reviewAbove)){
            var copy=spec.deepCopy();
            review.request(bot,units+" total units: "+copy.get("steps"),()->runProgram(copy,player,goalText,false));
        }else runProgram(spec,player,goalText,false);
    }
    public void experiment(JsonObject spec,ServerPlayer player) {
        if(bot.serverLevel().getServer() instanceof net.minecraft.gametest.framework.GameTestServer)
            runProgram(spec,player,"sandbox",false);
    }
    private void runProgram(JsonObject spec,ServerPlayer player,String goalText,boolean verified) {
        try {
            if(!bot.record.owner.equals(player.getUUID()) || !bot.record.llmMode || bot.record.team!=null) {
                rejected("Not available for a behavior."); return;
            }
            var nextApi=new Primitives(bot);
            var next=compile(spec,player,nextApi,bot.record.skills);
            var target=spec.getAsJsonObject("goal");
            int before=target.has("source")?nextApi.measure(target):stock(target);
            if(target.has("source")){
                if(!verified || !bot.record.skills.live())throw new IllegalArgumentException();
                if(target.get("source").getAsString().equals("block") && before==1){
                    rejected("That block already matches. Choose a new trial site.");return;
                }
            }
            if(repairing) {
                if(!plan.get("goal").equals(spec.get("goal")) || !plan.get("skill").equals(spec.get("skill"))
                    || plan.equals(spec)) {
                    rejected("Revision must change steps and preserve goal and skill."); return;
                }
            } else {
                cancel();
                replay=verified;
                var book=bot.record.skills;
                if(verified && book.live()) {
                    String key=spec.get("skill").getAsString();
                    liveEntry=book.pending(key);
                    trial=liveEntry!=null;
                    if(!trial) liveEntry=book.get(key);
                    field=liveEntry!=null && liveEntry.has("field");
                    remainingOrders=amount(spec.getAsJsonObject("goal"));
                }
                original=goalText;
                dimension=world();
                owner=player.getUUID();
                initial=before;
                required=Math.addExact(initial,amount(target));
            }
            repairing=false;
            program=next;
            api=nextApi;
            root=null;
            sleeping=false;
            plan=spec.deepCopy();
            index=0; started=bot.tickCount; health=bot.getHealth(); damage=0; fuel=coal();
            say("Trying "+plan.get("skill").getAsString());
            advance(player);
        } catch(RuntimeException invalid) { rejected("Invalid behavior."); }
    }
    public boolean revising() { return repairing; }
    public void rejected(String why) {
        if(repairing) {
            var stable=bot.record.skills.get(plan.get("skill").getAsString());
            if(stable!=null) say("Keeping the last verified behavior.");
            cancel();
        }
        say(why);
    }
    private void advance(ServerPlayer player) {
        try { dispatch(player); }
        catch(RuntimeException e) { fail(String.valueOf(e.getMessage())); }
    }
    private void fail(String report) {
        if(program!=null && program.event("on_failure")) { root=null; sleeping=true; hold(); }
        else end(false,report);
    }
    private void dispatch(ServerPlayer player) {
        sleeping=false;
        root=null;
        var goal=plan.getAsJsonObject("goal");
        boolean worldTarget=goal.has("source");
        while(true) {
            var step=program.next(bot.tickCount,api::read);
            index=program.executed();
            if(step==null) {
                if(program.finished(bot.tickCount)) break;
                sleeping=true;
                hold();
                return;
            }
            if(step.has("unless_have")) {
                var condition=step.getAsJsonObject("unless_have");
                if(stock(condition)>=amount(condition)) continue;
            }
            // Recipe outputs come in batches. Never schedule a second production batch for a met target.
            if(!worldTarget && "craft".equals(step.get("action").getAsString()) && step.get("item").equals(plan.getAsJsonObject("goal").get("item"))) {
                int left=required-stock(step);
                if(left<=0) continue;
                step=step.deepCopy();
                step.addProperty("count",Math.min(left,amount(step)));
            }
            if(trial && !worldTarget) {
                if(stock(plan.getAsJsonObject("goal"))>=required) continue;
                if(!field || plan.getAsJsonObject("goal").get("item").equals(step.get("item")) ||
                    plan.getAsJsonObject("goal").get("item").equals(step.get("block")))remainingOrders-=amount(step);
                if(remainingOrders<0) throw new IllegalStateException("Live job quantity exceeded");
            }
            root=api.order(step,player,true);
            if(root!=null){
                String conflict=StockClaims.conflict(bot,root);
                if(conflict!=null)throw new IllegalStateException(conflict);
            }
            program.dispatched(step);
            if(root==null) { sleeping=true; hold(); return; }
            bot.brain.accept(root);
            return;
        }
        boolean achieved=worldTarget?FieldGoal.acted(program.actions()) && api.measure(goal)>=required:stock(goal)>=required;
        end(achieved,achieved?"Target reached":"Measured target unmet");
    }
    public boolean finished(Order order,boolean failed,String report) {
        if(bot.record.watches.finished(bot,order,failed,report))return true;
        if(bot.record.assignment.finish(bot,order,failed,report))return true;
        if(root==null || order!=root) return bot.record.currentWork().finished(bot,order,failed,report);
        var player=BotManager.get().onlineOwner(bot.record);
        if(!allowed(player)) { stop(); return true; }
        if(failed || (order.type==Order.Type.WITHDRAW || order.type==Order.Type.DEPOSIT || order.type==Order.Type.GATHER)
            && order.progress<order.count) fail(report);
        else advance(player);
        return true;
    }
    private boolean allowed(ServerPlayer player) {
        return player!=null && player.getUUID().equals(owner) && bot.record.llmMode && world().equals(dimension);
    }
    public void tick() {
        review.tick(bot);
        development.tick();
        if(plan==null) return;
        if(!allowed(BotManager.get().onlineOwner(bot.record))) { stop(); return; }
        float lost=Math.max(0,health-bot.getHealth());
        damage+=lost; health=bot.getHealth();
        if(!repairing && lost>0 && program.event("on_damage")) { root=null; sleeping=true; hold(); }
        if(bot.tickCount-started>12000) {
            if(repairing) stop(); else end(false,"Timed out");
        } else if(sleeping && !repairing) advance(BotManager.get().onlineOwner(bot.record));
    }
    public void stop() {
        boolean running=plan!=null;
        cancel();
        if(running) bot.brain.accept(Order.stay(bot.blockPosition()));
    }
    private void end(boolean ok,String why) {
        int ticks=bot.tickCount-started, spent=Math.max(0,fuel-coal());
        var event=new JsonObject();
        event.addProperty("step",index);
        event.add("actions",new Gson().toJsonTree(program.actions()));
        var goal=plan.getAsJsonObject("goal");
        int net;
        if(goal.has("source")){
            event.add("goal",goal.deepCopy());
            event.addProperty("before",initial);
            try{
                int after=api.measure(goal);
                event.addProperty("after",after);
                net=after-initial;
            }catch(RuntimeException unavailable){
                ok=false;why="Final world reading unavailable";net=0;
            }
        }else net=stock(goal)-initial;
        event.addProperty("requested",required-initial);
        event.addProperty("netGain",net);
        event.addProperty("surplus",Math.max(0,net-(required-initial)));
        event.addProperty("ticks",ticks);
        event.addProperty("damage",damage);
        event.addProperty("coalDelta",spent);
        event.addProperty("at",world()+" "+bot.blockPosition().toShortString());
        event.addProperty("report",why.substring(0,Math.min(why.length(),180)));
        var book=bot.record.skills;
        String name=plan.get("skill").getAsString();
        var incumbent=book.get(name);
        double cost=ticks+damage*100+spent*20;
        boolean degraded=incumbent!=null && cost>Math.max(40,incumbent.get("average").getAsDouble()*2);
        if(liveEntry!=null) {
            if(trial && liveEntry.has("require") && !program.actions().containsAll(
                List.of(liveEntry.get("require").getAsString().split(",")))) {
                ok=false;
                event.addProperty("report","Required action skipped");
            }
            if(ok && !trial) book.commit(program.writes());
            boolean slower=liveEntry.has("liveAverage") && cost>Math.max(40,2*liveEntry.get("liveAverage").getAsDouble());
            boolean propose=!trial && (!ok || slower || (liveEntry.has("liveWins")
                && liveEntry.get("liveWins").getAsInt()%2==1));
            String outcome=book.measure(name,liveEntry,event,ok,cost);
            bot.record.journal.learn("skill/"+name,(trial?"Candidate":"Verified run")+" "+(ok?"met ":"missed ")+goal+
                " via "+program.actions()+" in "+ticks+" ticks. "+outcome);
            var player=BotManager.get().onlineOwner(bot.record);
            hold();
            cancel();
            development.liveResult(outcome);
            say(outcome);
            var current=book.get(name);
            if(propose && current!=null && (current.has("liveAverage") || current.has("liveFailure")) && player!=null && LlmService.forBot(bot)!=null
                && book.reserveRepair(System.currentTimeMillis()))
                say(development.start(player,name,"Optimize from the latest real job in the recent outcomes.",true,false));
            return;
        }
        if(ok) book.commit(program.writes());
        book.record(plan,event,ok,cost);
        root=null; sleeping=false;
        hold();
        say(event.toString());
        if(replay && (!ok || degraded)) {
            // Never run a speculative replacement in the live world after a verified skill fails.
            String reason="Repair the failed or slow version "+plan+" based on "+event;
            var target=plan.getAsJsonObject("goal");
            String options=SkillBook.options(incumbent);
            String args=target.get("item").getAsString()+" "+amount(target)+" "+options+reason;
            var player=BotManager.get().onlineOwner(bot.record);
            cancel();
            if(book.auto() && player!=null && LlmService.forBot(bot)!=null) {
                if(!book.reserveRepair(System.currentTimeMillis())) {
                    say("Automatic repair cooling down. Use develop or improve to start manually.");
                    return;
                }
                boolean improve=book.get(name)!=null;
                String text=improve?reason:args;
                say(development.start(player,name,text.substring(0,Math.min(text.length(),600)),improve,false));
            }
            return;
        }
        if(!ok && revisions++<2 && LlmService.forBot(bot)!=null) {
            repairing=true; started=bot.tickCount;
            var player=BotManager.get().onlineOwner(bot.record);
            if(allowed(player) && BotManager.get().ask(bot,player,"Revise this behavior. Keep skill and goal. Original request: "
                +original+"; failed plan "+plan+"; outcome "+event+"; still required "+(required-stock(plan.getAsJsonObject("goal"))))
                ==BotManager.AskResult.ASKED) return;
        }
        cancel();
    }
    public String learningContext() {
        var book=bot.record.skills;
        return "Live learning="+book.live()+" "+book.list()+" "+development.status()+" "+bot.brain.practice.navigation();
    }

    // Only these structured actions may reach owner controls. Never dispatch arbitrary model text.
    public String learningAction(ServerPlayer player,JsonObject answer,String instruction) {
        if(!bot.record.owner.equals(player.getUUID()) || !bot.record.llmMode) return "Not available.";
        var book=bot.record.skills;
        String action=answer.get("action").getAsString();
        if(action.equals("status")) return learningContext();
        if(!Set.of("practice","develop","improve","show","discard","rollback").contains(action)) return null;
        try {
            String key=action.equals("practice")?"":answer.get("skill").getAsString();
            if(!key.isEmpty() && !key.matches("[a-z0-9_]{1,40}")) return "Invalid skill name.";
            if(!action.equals("practice") && key.isEmpty()) return "Missing skill name.";
            if(action.equals("show") || action.equals("discard") || action.equals("rollback"))
                return command(player,action+" "+key);
            if(!bot.brain.availableForTeam()) return "Finish the active task first.";
            if(action.equals("practice")) {
                var style=Tactics.Style.valueOf(answer.get("style").getAsString());
                var tactics=book.tactics.computeIfAbsent("NAVIGATION",k->new Tactics());
                if(!tactics.request(style)) return "Style already best or comparison underway. "+book.tactics("navigation");
                book.live(true);
                return "Live learning enabled. Comparing "+style+" after two baseline journeys. Give me travel orders to test it.";
            }
            if(book.pending(key)!=null) return "Run or discard the pending candidate first.";
            String goal="";
            JsonObject fieldGoal=null;
            if(action.equals("develop") && answer.has("goal")) {
                fieldGoal=answer.getAsJsonObject("goal");
                FieldGoal.validate(fieldGoal);
                new Primitives(bot).measure(fieldGoal);
            }else if(action.equals("develop")) {
                String item=answer.get("item").getAsString();
                if(!item.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) return "Invalid item.";
                Primitives.item(item);
                goal=item+" "+amount(answer)+" ";
            }
            var current=book.get(key);
            if(action.equals("improve") && current!=null && world().equals(current.get("dimension").getAsString())
                    && !current.has("liveAverage") && !current.has("liveFailure")) {
                book.live(true);
                return "Live learning enabled. Run "+key+" once with real supplies for a baseline, then ask me to improve it again.";
            }
            boolean wasLive=book.live();
            book.live(true);
            String result=development.start(player,key,goal+"Owner request: "+instruction,action.equals("improve"),false,fieldGoal);
            if(!wasLive && !development.active()) book.live(false);
            return development.active()?result+". Live learning enabled. Trial runs use real supplies.":result;
        } catch(RuntimeException invalid) {
            return "Invalid learning request. Specify a skill and goal or navigation style.";
        }
    }

    public String command(ServerPlayer player,String text) {
        if(!bot.record.owner.equals(player.getUUID())) return "Not your bot.";
        String[] args=text.trim().split(" +",3);
        var book=bot.record.skills;
        if(args[0].equals("stop")) { stop(); return "Behavior stopped."; }
        if(args[0].equals("status")) return book.live()?"Live learning on. "+book.list()+" "+development.status():development.status();
        if(args[0].equals("tactics") && args.length==2 && args[1].equals("reset")) {
            bot.brain.practice.reset();
            book.tactics.clear();
            return "Cleared learned tactics. Named skills preserved.";
        }
        if(args[0].equals("tactics")) return book.tactics(args.length>1?args[1]:"");
        if(args[0].equals("live")) {
            if(args.length!=2 || !Set.of("on","off").contains(args[1])) return "Use live on or live off.";
            if(!idle()) return "Stop the active task first.";
            bot.brain.practice.reset();
            book.live(args[1].equals("on"));
            return book.live()?"Live learning enabled. Runs use real resources.":"Live learning disabled. Candidates cleared.";
        }
        if(args[0].equals("inspect") && args.length>1) {
            try { return new Primitives(bot).describe(args[1]); }
            catch(RuntimeException e) { return "Unknown item or unavailable metadata."; }
        }
        if(args[0].equals("list")) return book.list();
        if(args[0].equals("last")) return book.last();
        if(args.length<2) return "Use list, last, run, rollback, share, remember or stop.";
        String key=args[1];
        if(!key.matches("[a-z0-9_]{1,40}")) return "Invalid name.";
        if(args[0].equals("remember") && args.length==3) { book.remember(key,args[2]); return "Saved note."; }
        if(args[0].equals("discard")) return idle() && book.discard(key)?"Discarded candidate.":"No idle candidate.";
        if(args[0].equals("rollback") && !idle()) return "Stop the active task first.";
        if(args[0].equals("rollback")) return book.rollback(key)?"Restored previous behavior.":"No previous version.";
        if(!bot.record.llmMode) return "Enable LLM mode first.";
        if(args[0].equals("auto") && Set.of("on","off").contains(key)) {
            book.auto(key.equals("on"));
            return "Automatic isolated repair "+key;
        }
        if(args[0].equals("show") && book.pending(key)!=null) return "Live trial "+book.pending(key);
        if(args[0].equals("show") && book.get(key)!=null) return book.get(key).toString();
        if(args[0].equals("develop") || args[0].equals("improve") || args[0].equals("extend")) {
            if(!idle() || !bot.brain.availableForTeam()) return "Finish the active task first.";
            return development.start(player,key,args.length==3?args[2]:"",args[0].equals("improve"),args[0].equals("extend"));
        }
        if(args[0].equals("share") && args.length==3) {
            var other=BotManager.get().byName(args[2]);
            if(other==null || !other.owner.equals(bot.record.owner) || other==bot.record) return "Choose another bot you own.";
            if(book.get(key)==null || other.skills.get(key)!=null) return "Missing verified behavior or name already in use.";
            other.skills.importVerified(key,book.get(key));
            return "Shared "+key;
        }
        if((args[0].equals("run") || args[0].equals("approve")) && (book.pending(key)!=null || book.get(key)!=null)) {
            if(book.live() && !idle()) return "Stop the active task first.";
            var saved=book.pending(key);
            if(saved!=null) {
                if(!player.getUUID().toString().equals(saved.get("owner").getAsString())) return "Wrong candidate owner.";
                try { if(Program.needsReview(saved.getAsJsonObject("plan"),book.get(key)))saved.addProperty("field",true); }
                catch(RuntimeException invalid) { book.discard(key); return "Invalid live candidate discarded."; }
            } else saved=book.get(key);
            if(!world().equals(saved.get("dimension").getAsString())) return "Wrong dimension.";
            if(saved.getAsJsonObject("plan").getAsJsonObject("goal").has("source")){
                if(!book.live())return "Enable live learning for world outcomes.";
                saved.addProperty("field",true);
            }
            if(saved.has("field") || bot.record.reviewActions.contains("skill")){
                if(!idle() || !bot.brain.availableForTeam())return "Finish the active task first.";
                var body=saved.getAsJsonObject("plan");
                if(!args[0].equals("approve")){
                    preview=body.deepCopy();previewPos=bot.blockPosition();previewTick=bot.tickCount;
                    previewOwner=player.getUUID();previewDimension=world();
                    return "Live world changes from "+previewPos.toShortString()+". Review "+body+" then reply approve skill "+key+" within 60 seconds for one run.";
                }
                if(!body.equals(preview) || !player.getUUID().equals(previewOwner) || !world().equals(previewDimension)
                    || !bot.blockPosition().equals(previewPos) || bot.tickCount-previewTick>1200)
                    return "Request a fresh run preview first.";
                preview=null;
            }else if(args[0].equals("approve"))return "No pending review.";
            stop();
            runProgram(saved.getAsJsonObject("plan"),player,"Run "+key,true);
            return "Checked "+key;
        }
        return "Unknown command or unverified behavior.";
    }
}
