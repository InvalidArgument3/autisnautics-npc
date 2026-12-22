package dev.autisnautics.npc.llm;

import dev.autisnautics.npc.bot.BotPlayer;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** Paused jobs are moved between slots, never copied into a second runnable job. */
public final class Projects {
    private final Map<String,WorkGoal> saved=new LinkedHashMap<>();
    public String command(BotPlayer b,String input){
        var parts=input.strip().split(" +",3);
        String verb=parts[0].toLowerCase(Locale.ROOT);
        if(verb.equals("projects"))return saved.isEmpty()?"No shelved projects.":String.join(", ",saved.keySet());
        if(!Set.of("shelve","restore","project").contains(verb))return null;
        if(parts.length!=2 || !parts[1].matches("[A-Za-z0-9_-]{1,32}"))return "Use shelve NAME, restore NAME or project NAME.";
        String name=parts[1].toLowerCase(Locale.ROOT);
        var record=b.record;
        if(verb.equals("shelve")){
            if(saved.containsKey(name) || saved.size()>=16)return "Choose a free project name or restore a saved project.";
            var job=record.currentWork();
            if(!job.active() && record.chatWork.paused())job=record.chatWork;
            if(!job.active() && !job.paused())return "No unfinished work.";
            job.pause(record);
            saved.put(name,job);
            if(job==record.chatWork)record.chatWork=new WorkGoal();
            else record.work=new WorkGoal();
            return "Shelved "+name+".";
        }
        var job=saved.get(name);
        if(job==null)return "Unknown project.";
        if(verb.equals("project"))return job.status();
        if(record.currentWork().active() || record.assignment.busy() || !b.brain.availableForTeam() ||
            !record.trainingPlan.isEmpty())return "Finish or shelve the active work first.";
        if((job.chat()?record.chatWork:record.work).paused())return "Shelve the paused job first.";
        if(!job.canResume(b))return "Return to the original dimension and owner to restore this project.";
        if(job.chat())record.chatWork=job;
        else record.work=job;
        saved.remove(name);
        job.command(b,"goal resume");
        return "Restored "+name+".";
    }
    public CompoundTag save(){
        var t=new CompoundTag();
        saved.forEach((name,job)->t.put(name,job.save()));return t;
    }
    public void load(CompoundTag t){
        for(String name:t.getAllKeys()){
            var job=new WorkGoal();job.load(t.getCompound(name));
            if(job.paused() && saved.size()<16)saved.put(name,job);
        }
    }
}
