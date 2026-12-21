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
    private JsonObject plan;
    private String dimension, original;
    private int index, revisions, required, initial, fuel, started;
    private float health, damage;
    private boolean repairing;
    private UUID owner;
    public Behavior(BotPlayer bot) { this.bot=bot; }

    public void cancel() {
        pending=null; root=null; plan=null; repairing=false; revisions=0;
    }
    public void changed(Order order) {
        if(root==null) { pending=null; return; }
        for(Order o=order;o!=null;o=o.resume) if(o==root) return;
        cancel();
    }
    public boolean idle() { return pending==null && plan==null; }
    public void sent(Request req) { pending=req; }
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
    private String validate(JsonObject spec,ServerPlayer player) {
        if(!"plan".equals(spec.get("action").getAsString())) return "Expected plan.";
        if(spec.toString().length()>6000 || !spec.get("skill").getAsString().matches("[a-z0-9_]{1,40}")) return "Invalid skill name or size.";
        var goal=spec.getAsJsonObject("goal");
        stock(goal); amount(goal);
        var steps=spec.getAsJsonArray("steps");
        if(steps.isEmpty() || steps.size()>12) return "Expected 1–12 steps.";
        for(var e:steps) {
            var s=e.getAsJsonObject();
            var kind=s.get("action").getAsString();
            if(!Set.of("goto","gather","withdraw","deposit","craft").contains(kind)) return "Forbidden behavior step.";
            if(!kind.equals("goto")) amount(s);
            if(s.has("unless_have")) {
                var condition=s.getAsJsonObject("unless_have");
                stock(condition); amount(condition);
            }
            if(kind.equals("withdraw") || kind.equals("deposit")) stock(s);
            var check=OrderReader.read(s,bot,player);
            if(check.error()!=null) return check.error();
        }
        return null;
    }
    public void proposed(JsonObject spec,ServerPlayer player,String goalText) {
        try {
            String error=validate(spec,player);
            if(error!=null) { rejected(error); return; }
            if(repairing) {
                if(!plan.get("goal").equals(spec.get("goal")) || !plan.get("skill").equals(spec.get("skill"))
                    || plan.get("steps").equals(spec.get("steps"))) {
                    rejected("Revision must change steps and preserve goal and skill."); return;
                }
            } else {
                cancel();
                original=goalText;
                dimension=world();
                owner=player.getUUID();
                initial=stock(spec.getAsJsonObject("goal"));
                required=initial+amount(spec.getAsJsonObject("goal"));
            }
            repairing=false;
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
        var steps=plan.getAsJsonArray("steps");
        while(index<steps.size()) {
            var step=steps.get(index++).getAsJsonObject();
            if(step.has("unless_have")) {
                var condition=step.getAsJsonObject("unless_have");
                if(stock(condition)>=amount(condition)) continue;
            }
            // Recipe outputs come in batches. Never schedule a second production batch for a met target.
            if("craft".equals(step.get("action").getAsString()) && step.get("item").equals(plan.getAsJsonObject("goal").get("item"))) {
                int left=required-stock(step);
                if(left<=0) continue;
                step=step.deepCopy();
                step.addProperty("count",Math.min(left,amount(step)));
            }
            var result=OrderReader.read(step,bot,player);
            if(result.error()!=null) { end(false,result.error()); return; }
            root=result.order();
            bot.brain.accept(root);
            return;
        }
        boolean achieved=stock(plan.getAsJsonObject("goal"))>=required;
        end(achieved,achieved?"Target reached":"Inventory target unmet");
    }
    public boolean finished(Order order,boolean failed,String report) {
        if(root==null || order!=root) return false;
        var player=BotManager.get().onlineOwner(bot.record);
        if(!allowed(player)) { stop(); return true; }
        if(failed || (order.type==Order.Type.WITHDRAW || order.type==Order.Type.DEPOSIT || order.type==Order.Type.GATHER)
            && order.progress<order.count) end(false,report);
        else advance(player);
        return true;
    }
    private boolean allowed(ServerPlayer player) {
        return player!=null && player.getUUID().equals(owner) && bot.record.llmMode && world().equals(dimension);
    }
    public void tick() {
        if(plan==null) return;
        if(!allowed(BotManager.get().onlineOwner(bot.record))) { stop(); return; }
        damage+=Math.max(0,health-bot.getHealth()); health=bot.getHealth();
        if(bot.tickCount-started>12000) {
            if(repairing) stop(); else end(false,"Timed out");
        }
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
        int net=stock(plan.getAsJsonObject("goal"))-initial;
        event.addProperty("requested",required-initial);
        event.addProperty("netGain",net);
        event.addProperty("surplus",Math.max(0,net-(required-initial)));
        event.addProperty("ticks",ticks);
        event.addProperty("damage",damage);
        event.addProperty("coalDelta",spent);
        event.addProperty("at",world()+" "+bot.blockPosition().toShortString());
        event.addProperty("report",why.substring(0,Math.min(why.length(),180)));
        bot.record.skills.record(plan,event,ok,ticks+damage*100+spent*20);
        root=null;
        bot.brain.accept(Order.stay(bot.blockPosition()));
        say(event.toString());
        if(!ok && revisions++<2 && LlmService.active()) {
            repairing=true; started=bot.tickCount;
            var player=BotManager.get().onlineOwner(bot.record);
            if(allowed(player) && BotManager.get().ask(bot,player,"Revise this behavior. Keep skill and goal. Original request: "
                +original+"; failed plan "+plan+"; outcome "+event+"; still required "+(required-stock(plan.getAsJsonObject("goal"))))
                ==BotManager.AskResult.ASKED) return;
        }
        cancel();
    }
    public String command(ServerPlayer player,String text) {
        if(!bot.record.owner.equals(player.getUUID())) return "Not your bot.";
        String[] args=text.trim().split(" +",3);
        var book=bot.record.skills;
        if(args[0].equals("stop")) { stop(); return "Behavior stopped."; }
        if(args[0].equals("list")) return book.list();
        if(args[0].equals("last")) return book.last();
        if(args.length<2) return "Use list, last, run, rollback, share, remember or stop.";
        String key=args[1];
        if(!key.matches("[a-z0-9_]{1,40}")) return "Invalid name.";
        if(args[0].equals("remember") && args.length==3) { book.remember(key,args[2]); return "Saved note."; }
        if(args[0].equals("rollback")) return book.rollback(key)?"Restored previous behavior.":"No previous version.";
        if(!bot.record.llmMode) return "Enable LLM mode first.";
        if(args[0].equals("share") && args.length==3) {
            var other=BotManager.get().byName(args[2]);
            if(other==null || !other.owner.equals(bot.record.owner) || other==bot.record) return "Choose another bot you own.";
            if(book.get(key)==null || other.skills.get(key)!=null) return "Missing verified behavior or name already in use.";
            other.skills.importVerified(key,book.get(key));
            return "Shared "+key;
        }
        if(args[0].equals("run") && book.get(key)!=null) {
            var saved=book.get(key);
            if(!world().equals(saved.get("dimension").getAsString())) return "Wrong dimension.";
            stop();
            proposed(saved.getAsJsonObject("plan"),player,"Run "+key);
            return "Checked "+key;
        }
        return "Unknown command or unverified behavior.";
    }
}
