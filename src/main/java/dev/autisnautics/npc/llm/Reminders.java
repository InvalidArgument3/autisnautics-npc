package dev.autisnautics.npc.llm;

import dev.autisnautics.npc.bot.*;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;

/** Independent of the worker's pending request, so adding a timer cannot replace an order. */
public final class Reminders {
    private record Entry(UUID owner,Wake wake,String message,boolean waitForChange){}
    private final List<Entry> entries=new ArrayList<>();
    private static final Pattern LIGHT=Pattern.compile(
        "(?i)^remind me (?:at|when it is) (day|night|daytime|nighttime|sunrise|sunset)\\b[ ,:]*(?:to )?(.*)$");
    private static final Pattern DONE=Pattern.compile(
        "(?i)^remind me when (?:you(?: are|['’]re)? (?:finish|done)|(?:this|the task) (?:is )?(?:finishes|done|complete))[, :]*(?:to )?(.*)$");
    private static final Pattern TIMER=Pattern.compile(
        "(?i)^(?:remind me in|(?:set (?:a )?)?timer(?: for)?) +(\\d+) *(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)\\b[ ,:]*(?:to )?(.*)$");
    private void tell(BotPlayer b,String message){ BotManager.get().tell(b.record,Component.literal(message)); }
    public void add(BotPlayer b,Wake wake,String message){
        if(entries.size()>=16){tell(b,"Reminder list full. Use cancel reminders.");return;}
        String text=message.isBlank()?"Timer finished.":message.substring(0,Math.min(200,message.length()));
        boolean next=(wake.event().equals("day") || wake.event().equals("night")) && wake.ready(b);
        entries.add(new Entry(b.record.owner,wake,text,next));
        tell(b,"Reminder set ("+wake.description()+") "+text);
    }
    public boolean command(BotPlayer b,String input){
        String s=input.strip();
        if(s.equalsIgnoreCase("cancel reminders")){
            b.record.currentWork().clearNote(); entries.clear();tell(b,"Reminders cleared.");return true;
        }
        if(s.equalsIgnoreCase("reminders")){
            String scheduled=b.record.currentWork().scheduled();
            if(!scheduled.isBlank())tell(b,scheduled);
            else if(entries.isEmpty())tell(b,"No reminders.");
            for(var e:entries) if(e.owner.equals(b.record.owner))tell(b,e.wake.description()+" | "+e.message);
            return true;
        }
        var done=DONE.matcher(s);
        if(done.matches()){
            var work=b.record.currentWork();
            if(!work.active())tell(b,"I need an active task for a completion reminder.");
            else {
                work.onCompletion(done.group(1).isBlank()?"Your task is complete.":done.group(1));
                tell(b,"I'll remind you when this task is complete.");
            }
            return true;
        }
        var light=LIGHT.matcher(s);
        if(light.matches()){
            boolean day=light.group(1).matches("(?i)day|daytime|sunrise");
            String event=day?"day":"night";
            var wake=new Wake(event,0,"",0);
            add(b,wake,light.group(2));return true;
        }
        var m=TIMER.matcher(s);
        if(!m.matches()) return false;
        try {
            int scale=switch(Character.toLowerCase(m.group(2).charAt(0))){case 'h'->3600;case 'm'->60;default->1;};
            add(b,Wake.timer(Math.multiplyExact(Long.parseLong(m.group(1)),scale)),m.group(3));
        } catch(ArithmeticException | IllegalArgumentException invalid){tell(b,"Use a timer between one second and one year.");}
        return true;
    }
    public boolean pending(){return !entries.isEmpty();}
    public void tick(BotPlayer b){
        var it=entries.listIterator();
        while(it.hasNext()){
            var e=it.next();
            if(!e.owner.equals(b.record.owner)){it.remove();continue;}
            if(e.waitForChange){
                if(!e.wake.ready(b))it.set(new Entry(e.owner,e.wake,e.message,false));
                continue;
            }
            if(e.wake.ready(b)){tell(b,"Reminder: "+e.message);it.remove();}
        }
    }
    public ListTag save(){
        var list=new ListTag();
        for(var e:entries){
            var t=e.wake.save(); t.putUUID("owner",e.owner); t.putString("message",e.message);t.putBoolean("waitForChange",e.waitForChange);list.add(t);
        }
        return list;
    }
    public void load(ListTag list){
        for(int i=0;i<Math.min(16,list.size());i++){
            var t=list.getCompound(i);
            if(t.hasUUID("owner"))entries.add(new Entry(t.getUUID("owner"),Wake.load(t),t.getString("message"),t.getBoolean("waitForChange")));
        }
    }
}
