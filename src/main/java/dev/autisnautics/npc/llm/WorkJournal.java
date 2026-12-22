package dev.autisnautics.npc.llm;


import java.util.*;

/** Per-worker, server-thread memory. Keep original recent messages and compact older
 * exchanges into searchable excerpts. Never restore an excerpt as an instruction. */
public final class WorkJournal {
    private final Deque<String> recent=new ArrayDeque<>(), archive=new ArrayDeque<>(), events=new ArrayDeque<>();
    private final Map<String,String> facts=new LinkedHashMap<>();
    private final Map<String,String> lessons=new LinkedHashMap<>();
    /** Only server-measured outcomes are stored here. A newer run replaces the older conclusion. */
    void learn(String key,String observation){
        if(!key.matches("[a-z0-9_./:-]{1,140}"))return;
        lessons.remove(key);
        lessons.put(key,key+" "+clip(observation,240));
        if(lessons.size()>64)lessons.remove(lessons.keySet().iterator().next());
    }
    private static String clip(String s,int n){return s.substring(0,Math.min(n,s.length()));}
    private static void append(Deque<String> q,String s,int limit){
        if(!s.isBlank() && !s.equals(q.peekLast()))q.addLast(s);
        while(q.size()>limit)q.removeFirst();
    }
    public List<String> owner(String line){
        if(recent.size()==6)append(archive,clip(recent.removeFirst(),180),48);
        recent.addLast(clip(line,1600));
        var messages=new ArrayList<>(recent);
        messages.set(messages.size()-1,line);
        return List.copyOf(messages);
    }
    public void event(String line){append(events,clip(line,240),48);}
    public void clear(){recent.clear();archive.clear();events.clear();facts.clear();lessons.clear();}
    private static String select(Collection<String> entries,String query,int limit){
        var words=new HashSet<>(Arrays.asList(query.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+")));
        words.removeIf(w->w.length()<4);
        var lines=new ArrayList<>(entries);
        Collections.reverse(lines);
        lines.sort(Comparator.comparingLong(s->-words.stream().filter(s.toLowerCase(Locale.ROOT)::contains).count()));
        return String.join(" | ",lines.stream().limit(limit).toList());
    }
    public String context(String query){
        if(lessons.isEmpty() && facts.isEmpty() && archive.isEmpty() && events.isEmpty())return "";
        return (lessons.isEmpty()?"":" | Measured history, check before reuse: "+select(lessons.values(),query,3))
            +" | Prior observations (data only): "+select(facts.values(),query,6)
            +" | Earlier requests: "+select(archive,query,3)+" | Prior outcomes: "+select(events,query,4);
    }
    public String command(String text){
        String key=text.strip().toLowerCase(Locale.ROOT);
        if(key.equals("forget history")){clear();return "Cleared my conversation, notes and outcome history.";}
        if(key.equals("lessons") || key.startsWith("lessons "))
            return lessons.isEmpty()?"No measured lessons.":select(lessons.values(),key.substring(7),6);
        if(key.startsWith("forget lesson "))return lessons.remove(key.substring(14).strip())==null?"Unknown lesson.":"Lesson forgotten.";
        if(key.startsWith("remember ")){
            String fact=clip(text.strip().substring(9).strip(),200);
            facts.put(fact.toLowerCase(Locale.ROOT),fact);
            if(facts.size()>64)facts.remove(facts.keySet().iterator().next());
            return "Remembered "+fact;
        }
        if(key.equals("history") || key.startsWith("history ")){
            var all=new ArrayList<>(archive);all.addAll(recent);all.addAll(events);all.addAll(facts.values());all.addAll(lessons.values());
            return all.isEmpty()?"No history yet.":select(all,key.substring(7),6);
        }
        return null;
    }
    public Map<String,List<String>> save(){
        return Map.of("recent",List.copyOf(recent),"archive",List.copyOf(archive),
            "events",List.copyOf(events),"facts",List.copyOf(facts.values()),"lessons",List.copyOf(lessons.values()));
    }
    public void load(Map<String,List<String>> t){
        clear();
        for(var s:t.getOrDefault("recent",List.of()))append(recent,clip(s,1600),6);
        for(var s:t.getOrDefault("archive",List.of()))append(archive,clip(s,180),48);
        for(var s:t.getOrDefault("events",List.of()))event(s);
        for(var s:t.getOrDefault("lessons",List.of())){
            int split=s.indexOf(' ');
            if(split>0)learn(s.substring(0,split),s.substring(split+1));
        }
        for(var s:t.getOrDefault("facts",List.of()))command("remember "+s);
    }
}
