package dev.autisnautics.npc.llm;

import java.util.regex.Pattern;

/** Only player-authored, explicitly addressed messages can cross into the NPC order path. */
public record Address(String name,String message) {
    private static final String NAME="([a-zA-Z0-9_]{3,16})";
    private static final Pattern AT=Pattern.compile("^!?@"+NAME+"[,:]?\\s+(.+)$");
    private static final Pattern RELAY=Pattern.compile(
        "^(?:please\\s+)?(?:(?:can|could|would|will)\\s+you\\s+)?(?:please\\s+)?"+
        "(?:(?:ask|tell|have|get|instruct|order|message|contact|command|direct)|(?:talk|speak|send a message)\\s+to)\\s+"+
        "@?"+NAME+"(?:['’]s\\s+(?:llm|ai))?[,:]?\\s+(?:to\\s+)?(.+)$",Pattern.CASE_INSENSITIVE);
    public static Address parse(String input,boolean direct){
        var match=AT.matcher(input.strip());
        if(!match.matches()){
            if(!direct)return null;
            match=RELAY.matcher(input.strip());
            if(!match.matches())return null;
        }
        String text=match.group(2).strip();
        return text.isEmpty()?null:new Address(match.group(1),text);
    }
    public String command(){return "npc ask "+name+" "+message;}
}
