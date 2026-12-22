package dev.autisnautics.npc.llm;

import com.google.gson.JsonObject;
import java.util.Set;

/** All field readings use the same Primitives instance, anchored at the start of the run. */
final class FieldGoal {
    private FieldGoal(){}
    static void validate(JsonObject goal){
        String source=goal.get("source").getAsString();
        var keys=switch(source){
            case "contents" -> Set.of("source","item","count","dx","dy","dz");
            case "block" -> Set.of("source","block","count","dx","dy","dz");
            case "energy","fluid","rpm" -> Set.of("source","count","dx","dy","dz");
            default -> throw new IllegalArgumentException("Unknown field target");
        };
        if(!goal.keySet().equals(keys))throw new IllegalArgumentException("Use relative field coordinates");
        for(String axis: Set.of("dx","dy","dz"))Program.integer(goal,axis,-128,128);
        Program.integer(goal,"count",1,source.equals("block")?1:2304);
    }
    static boolean acted(Set<String> actions){
        return actions.stream().anyMatch(Set.of("place","use","gather","deposit","withdraw","me_craft",
            "empty_bucket","fill_bucket","craft","fish")::contains);
    }
}
