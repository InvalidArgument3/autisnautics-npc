package dev.autisnautics.npc.llm;

import java.util.*;
import java.util.regex.Pattern;

/** A dependency must reference an earlier job. No cycles, no implicit success on failure. */
public final class JobQueue {
    public record Job(int id,int after,boolean urgent,String text){}
    private static final Pattern ADD=Pattern.compile("(?i)^queue +(urgent +)?(?:after +#?([0-9]{1,8}) +)?(.+)$");
    private final List<Job> jobs=new ArrayList<>();
    private int sequence;
    public String command(String input){
        var s=input.strip();
        if(s.equalsIgnoreCase("queue"))return jobs.isEmpty()?"No queued jobs.":jobs.toString();
        if(s.equalsIgnoreCase("clear queue")){jobs.clear();return "Cleared queued jobs.";}
        var match=ADD.matcher(s);
        if(!match.matches())return null;
        if(jobs.size()>=24 || s.length()>512)return "Queue limit reached or instruction too long.";
        int dependency=match.group(2)==null?0:Integer.parseInt(match.group(2));
        if(dependency!=0 && jobs.stream().noneMatch(j->j.id==dependency))return "Unknown prerequisite.";
        var job=new Job(++sequence,dependency,match.group(1)!=null,match.group(3));
        jobs.add(job);
        return "Queued #"+job.id+" "+job.text;
    }
    public Job next(){
        var job=jobs.stream().filter(j->j.after==0)
            .min(Comparator.comparing(Job::urgent).reversed().thenComparingInt(Job::id)).orElse(null);
        if(job!=null)jobs.remove(job);
        return job;
    }
    public void completed(int id){
        if(id!=0)jobs.replaceAll(j->j.after==id?new Job(j.id,0,j.urgent,j.text):j);
    }
    public void clear(){jobs.clear();sequence=0;}
    public List<Job> snapshot(){return List.copyOf(jobs);}
    public void restore(List<Job> entries,int running){
        clear();sequence=running;
        for(Job job:entries){
            if(jobs.size()>=24)break;
            sequence=Math.max(sequence,job.id);jobs.add(job);
        }
    }
}
