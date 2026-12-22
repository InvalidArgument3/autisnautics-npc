package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.RangedAttackMob;
import java.util.*;
import java.util.concurrent.*;
import static dev.autisnautics.npc.llm.Tactics.Style;

/** Server-thread observations. No generated order is ever executed by this controller. */
public final class Practice {
    private final BotPlayer bot;
    private Order order;
    private LivingEntity enemy;
    private String combat;
    private int workTicks, fightTicks, travelTicks, lastContact;
    private float health, workDamage, fightDamage, travelDamage;
    private int food, mealStart, mealFood, surfaceStart;
    private boolean moved;
    private boolean enabled;
    private UUID owner;
    private String dimension;
    private CompletableFuture<JsonObject> reply;
    private String requested;
    private int generation;
    private long route;
    private double distance;
    private String lastTrip="No completed route observed.";
    public String navigation() { return lastTrip+" Comparison "+book().tactics("navigation"); }

    public Practice(BotPlayer bot) { this.bot=bot; }
    private SkillBook book() { return bot.record.skills; }
    public boolean enabled() { return enabled; }
    public Style style(String key) {
        if(!enabled) return Style.BALANCED;
        var t=book().tactics.get(key);
        return t==null?Style.BALANCED:t.active();
    }
    public Style work() { return order==null?Style.BALANCED:style(order.type.name()); }
    public Style fighting() { return combat==null?work():style(combat); }
    public Style travel() { return style("NAVIGATION"); }
    public void eating() {
        if(enabled && mealStart==0) {
            mealStart=bot.tickCount;
            mealFood=bot.getFoodData().getFoodLevel();
        }
    }
    public void surfacing() {
        if(enabled && bot.isUnderWater() && surfaceStart==0) surfaceStart=bot.tickCount;
    }
    public void reset() {
        enabled=false;
        moved=false;
        mealStart=surfaceStart=0;
        order=null;
        enemy=null;
        combat=null;
        travelTicks=fightTicks=workTicks=0;
        travelDamage=fightDamage=workDamage=0;
        if(reply!=null) reply.cancel(false);
        reply=null;
    }

    public void tick(int elapsed) {
        if(!bot.record.llmMode || !book().live()) {
            if(enabled) reset();
            return;
        }
        String world=bot.level().dimension().location().toString();
        if(!enabled || !bot.record.owner.equals(owner) || !world.equals(dimension)) {
            reset();
            owner=bot.record.owner;
            dimension=world;
            enabled=true;
            health=bot.getHealth();
        }
        if(reply!=null && reply.isDone()) {
            try {
                if(BotManager.get().onlineOwner(bot.record)!=null && !busy(requested))
                    book().tactics.get(requested).suggest(generation,reply.join());
            } catch(RuntimeException ignored) { /* No valid advice. Keep the local challenger. */ }
            reply=null;
        }
        if(mealStart!=0 && !bot.isUsingItem()) {
            if(bot.getFoodData().getFoodLevel()>mealFood)
                record("FOOD",true,bot.tickCount-mealStart,0);
            mealStart=0;
        }
        if(surfaceStart!=0 && !bot.isUnderWater()) {
            record("AIR",true,bot.tickCount-surfaceStart,Math.max(0,health-bot.getHealth()));
            surfaceStart=0;
        }
        float lost=Math.max(0,health-bot.getHealth());
        health=bot.getHealth();
        if(enemy!=null) {
            fightDamage+=lost;
            if(!enemy.isAlive() || bot.tickCount-lastContact>40) {
                if(enemy.isDeadOrDying() && enemy.getLastHurtByMob()==bot) finishFight(true);
                else if(enemy.isAlive() && fightDamage>0) finishFight(false);
                else clearFight();
            } else {
                fightTicks+=elapsed;
                return;
            }
        } else {
            workDamage+=lost;
            if(travelTicks>0) travelDamage+=lost;
        }
        if(order!=bot.record.order) {
            order=bot.record.order;
            moved=false;
            workTicks=0;
            workDamage=0;
            food=bot.getFoodData().getFoodLevel();
        }
        if(order==null) return;
        workTicks+=elapsed;
        moved|=bot.brain.nav.busy();
        if(workTicks>=200 && switch(order.type) {
            case FOLLOW,GUARD,STAY,SIT -> true;
            default -> false;
        }) {
            double gap=0;
            if(order.type==Order.Type.FOLLOW) {
                var player=BotManager.get().onlineOwner(bot.record);
                if(player==null || player.level()!=bot.level()) { order=null; return; }
                gap=Math.max(0,bot.distanceTo(player)-4);
            } else if(order.pos!=null) gap=Math.max(0,Math.sqrt(bot.blockPosition().distSqr(order.pos))-3);
            // Idle windows without any response to measure do not spend model allowance.
            if(gap>0 || workDamage>0 || food!=bot.getFoodData().getFoodLevel() || moved)
                record(order.type.name(),gap<8,workTicks+gap*20,workDamage);
            order=null;
        }
    }

    public void finish(Order job,boolean failed) {
        if(!enabled || job!=order) return;
        if(job.type!=Order.Type.ATTACK) {
            double hunger=Math.max(0,food-bot.getFoodData().getFoodLevel())*10;
            boolean partial=switch(job.type) {
                case GATHER,DEPOSIT,WITHDRAW -> job.count>0 && job.progress<job.count;
                default -> false;
            };
            record(job.type.name(),!failed && !partial,(workTicks+hunger)/Math.max(1,job.progress),workDamage);
        }
        order=null;
    }
    public void engage(LivingEntity target) {
        if(!enabled) return;
        if(target!=enemy) {
            clearFight();
            enemy=target;
            combat=target instanceof Creeper?"CREEPER":target instanceof RangedAttackMob?"RANGED":"MELEE";
        }
        lastContact=bot.tickCount;
    }
    private void clearFight() { enemy=null; combat=null; fightTicks=0; fightDamage=0; }
    private void finishFight(boolean success) {
        record(combat,success,fightTicks,fightDamage);
        clearFight();
    }
    public void death() {
        if(enabled) {
            if(surfaceStart!=0) record("AIR",false,bot.tickCount-surfaceStart,0);
            if(enemy!=null) finishFight(false);
            else if(order!=null) finish(order,true);
            if(travelTicks>0) endRoute(false);
        }
        reset();
    }
    public void path(long key,double length) {
        if(!enabled || enemy!=null) return;
        if(travelTicks==0 || route!=key) {
            cancelRoute();
            route=key;
            distance=Math.max(1,length);
        }
        travelTicks++;
    }
    public void cancelRoute() { travelTicks=0; travelDamage=0; }
    public void endRoute(boolean success) {
        if(enabled && travelTicks>0 && distance>1 && enemy==null) {
            lastTrip="Last route "+travel()+" success="+success+" ticks="+travelTicks+" distance="+Math.round(distance)+" damage="+travelDamage;
            record("NAVIGATION",success,travelTicks/distance,travelDamage);
        }
        cancelRoute();
    }
    public void training(boolean won,int ticks) {
        if(enabled) record("TRAINING",won,ticks,0);
    }
    private boolean busy(String key) {
        return key.equals(combat) || (order!=null && order.type.name().equals(key))
            || (key.equals("NAVIGATION") && travelTicks>0)
            || (key.equals("TRAINING") && bot.brain.training.active());
    }
    private void record(String key,boolean success,double time,float damage) {
        var t=book().tactics.computeIfAbsent(key,k->new Tactics());
        if(!t.record(success,time+100*damage)) return;
        var client=LlmService.forBot(bot);
        if(key.equals("FOOD") || key.equals("AIR") || client==null || reply!=null || !bot.isAlive() || !bot.brain.behavior.idle()
            || BotManager.get().onlineOwner(bot.record)==null || !book().reserveRepair(System.currentTimeMillis())) return;
        requested=key;
        generation=t.samples();
        String data="Activity "+key+" comparison "+t.save()+" last success "+success+" time "+time+" damage "+damage;
        var req=new Request(bot.record.id,owner,bot.record.name,Request.COACH,
            bot.getX(),bot.getY(),bot.getZ(),health,Map.of(),List.of(),List.of(data),List.of(),null,true);
        try { reply=client.ask(req).orTimeout(90,TimeUnit.SECONDS); }
        catch(RuntimeException unavailable) { reply=null; }
    }
}
