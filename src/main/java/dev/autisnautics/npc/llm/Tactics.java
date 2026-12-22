package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import java.util.*;

/** A paired comparison per activity. The caller freezes the choice for an episode. */
public final class Tactics {
    public enum Style {
        BALANCED, QUICK, CAUTIOUS;
        public int choose(int normal,int quick,int cautious) {
            return this==QUICK?quick:this==CAUTIOUS?cautious:normal;
        }
    }
    private Style best=Style.BALANCED, trial, queued;
    boolean request(Style style) {
        if(style==best || trial!=null) return false;
        queued=style;
        return true;
    }
    private int samples, round, wins, trials, changes;
    private double baseline, score;
    public Style active() { return trial==null?best:trial; }
    Tactics seed(){
        var copy=new Tactics();
        copy.best=best;
        return copy;
    }
    boolean improved(){return changes>0;}
    public int samples() { return samples; }
    public boolean testing() { return trial!=null; }

    boolean record(boolean success,double cost) {
        if(!Double.isFinite(cost) || cost<0) throw new IllegalArgumentException();
        samples++;
        if(trial==null) {
            baseline+=cost+(success?0:10000);
            if(++wins<2) return false;
            if(queued!=null) {
                trial=queued;
                queued=null;
                return false; // Owner already chose the challenger. Skip automatic coaching.
            }
            trial=Style.values()[(best.ordinal()+1+(round++ & 1))%3];
            return true;
        }
        score+=cost;
        if(success && ++trials<2) return false;
        if(success && score<baseline) {
            best=trial;
            changes++;
        }
        trial=null;
        wins=trials=0;
        baseline=score=0;
        return false;
    }

    void suggest(int generation,JsonObject answer) {
        if(samples!=generation || trial==null || !answer.keySet().equals(Set.of("action","style"))
            || !"plan".equals(answer.get("action").getAsString())) return;
        Style suggested=Style.valueOf(answer.get("style").getAsString());
        if(suggested!=best) trial=suggested;
    }

    JsonObject save() {
        var j=new JsonObject();
        j.addProperty("best",best.name());
        if(queued!=null) j.addProperty("queued",queued.name());
        if(trial!=null) j.addProperty("trial",trial.name());
        j.addProperty("samples",samples);
        j.addProperty("changes",changes);
        j.addProperty("round",round);
        j.addProperty("wins",wins);
        j.addProperty("trials",trials);
        j.addProperty("baseline",baseline);
        j.addProperty("score",score);
        return j;
    }
    static Tactics load(JsonObject j) {
        var t=new Tactics();
        t.best=Style.valueOf(j.get("best").getAsString());
        if(j.has("queued")) t.queued=Style.valueOf(j.get("queued").getAsString());
        if(j.has("trial")) t.trial=Style.valueOf(j.get("trial").getAsString());
        t.samples=j.get("samples").getAsInt();
        t.changes=j.get("changes").getAsInt();
        t.round=j.get("round").getAsInt();
        t.wins=j.get("wins").getAsInt();
        t.trials=j.get("trials").getAsInt();
        t.baseline=j.get("baseline").getAsDouble();
        t.score=j.get("score").getAsDouble();
        return t;
    }
}
