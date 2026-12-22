package dev.autisnautics.npc.llm;

import com.google.gson.JsonParser;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FieldGoalTest {
    @Test void requireMeasuredRelativeGoal(){
        var goal=JsonParser.parseString("{'source':'block','block':'minecraft:stone','count':1,'dx':1,'dy':0,'dz':0}").getAsJsonObject();
        FieldGoal.validate(goal);
        goal.addProperty("count",2);
        assertThrows(IllegalArgumentException.class,()->FieldGoal.validate(goal));
        goal.addProperty("count",1);
        goal.addProperty("x",5);
        assertThrows(IllegalArgumentException.class,()->FieldGoal.validate(goal));
        assertFalse(FieldGoal.acted(Set.of("wait","sense","goto")));
    }
    @Test void worldTargetsAlwaysNeedReview(){
        var plan=JsonParser.parseString("{'goal':{'source':'energy','dx':0,'dy':0,'dz':1,'count':5},'steps':[{'action':'use','item':'minecraft:stick','dx':0,'dy':0,'dz':1}]}").getAsJsonObject();
        assertTrue(Program.needsReview(plan,null));
        plan.getAsJsonObject("goal").addProperty("source","unknown");
        assertThrows(IllegalArgumentException.class,()->Program.needsReview(plan,null));
    }
}
