package dev.autisnautics.npc.llm;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SkillBookTest {
    @Test void teachOnlyImprovedStylesToNovices(){
        var teacher=new SkillBook();
        var student=new SkillBook();
        var t=new Tactics();
        teacher.tactics.put("MELEE",t);
        teacher.teach(student);
        assertTrue(student.tactics.isEmpty());
        for(int cost:new int[]{20,20,5,5})t.record(true,cost);
        teacher.teach(student);
        var learned=student.tactics.get("MELEE");
        assertEquals(Tactics.Style.QUICK,learned.active());
        assertEquals(0,learned.samples());
        learned.record(false,30);
        teacher.teach(student);
        assertEquals(1,student.tactics.get("MELEE").samples());
    }

    private static JsonObject plan(String id) {
        return JsonParser.parseString("""
            {"skill":"table","goal":{"item":"minecraft:crafting_table","count":1},"steps":["%s"]}
            """.formatted(id)).getAsJsonObject();
    }
    private void trial(SkillBook book,String id,boolean ok,int cost) {
        var ev=new JsonObject();
        ev.addProperty("at","minecraft:overworld 0 1 2");
        book.record(plan(id),ev,ok,cost);
    }
    @Test void promoteCompareAndRevert() {
        var book=new SkillBook();
        trial(book,"base",true,30);
        assertNull(book.get("table"));
        trial(book,"base",true,32);
        trial(book,"worse",true,40);
        trial(book,"worse",true,60);
        assertEquals(plan("base"),book.get("table").get("plan"));
        trial(book,"better",true,10);
        trial(book,"better",true,20);
        assertEquals(plan("better"),book.get("table").get("plan"));
        var fresh=new SkillBook();
        book.save().forEach(fresh::load);
        book=fresh;
        trial(book,"better",false,0);
        assertEquals(plan("base"),book.get("table").get("plan"));
    }
    @Test void independentCopy() {
        var book=new SkillBook();
        trial(book,"base",true,5);
        trial(book,"base",true,7);
        var copy=new SkillBook();
        copy.importVerified("table",book.get("table"));
        trial(copy,"base",false,0);
        assertNull(copy.get("table"));
        assertNotNull(book.get("table"));
    }
    @Test void isolatedPairCannotBorrowAPreviousWin() {
        var book=new SkillBook();
        trial(book,"base",true,20);
        trial(book,"base",true,20);
        trial(book,"next",true,1);
        var required=java.util.Set.of("sense","if");
        book.isolated(plan("next"),"minecraft:overworld",1,TrialScene.QUARRY,required,1,50);
        assertEquals(plan("base"),book.get("table").get("plan"));
        book.isolated(plan("next"),"minecraft:overworld",2,TrialScene.QUARRY,required,5,15);
        assertEquals(10,book.get("table").get("average").getAsDouble());
        assertEquals("scene=quarry require=if,sense ",SkillBook.options(book.get("table")));
    }

    @Test void repairCooldownSurvivesReload() {
        var book=new SkillBook();
        assertFalse(book.reserveRepair(1));
        book.auto(true);
        assertTrue(book.reserveRepair(1));
        var copy=new SkillBook();
        book.save().forEach(copy::load);
        assertFalse(copy.reserveRepair(600000));
        assertTrue(copy.reserveRepair(600001));
    }
    @Test void liveTrialSurvivesReloadAndRejectsSlowerPair() {
        var book=new SkillBook();
        book.live(true);
        trial(book,"old",true,100);
        trial(book,"old",true,100);
        book.measure("table",book.get("table"),new JsonObject(),true,10);
        book.stage(plan("new"),"minecraft:overworld",java.util.Set.of("craft"),java.util.UUID.randomUUID());
        book.measure("table",book.pending("table"),new JsonObject(),true,5);
        var loaded=new SkillBook();
        book.save().forEach(loaded::load);
        assertTrue(loaded.live());
        assertEquals(1,loaded.pending("table").get("wins").getAsInt());
        loaded.measure("table",loaded.pending("table"),new JsonObject(),true,19);
        assertNull(loaded.pending("table"));
        assertEquals(plan("old"),loaded.get("table").get("plan"));
    }

    @Test void liveFailuresAndDisablingDropPendingVersion() {
        var book=new SkillBook();
        book.live(true);
        trial(book,"old",true,50);
        trial(book,"old",true,50);
        book.stage(plan("new"),"minecraft:overworld",java.util.Set.of(),java.util.UUID.randomUUID());
        book.measure("table",book.pending("table"),new JsonObject(),false,1);
        assertNull(book.pending("table"));
        assertEquals(plan("old"),book.get("table").get("plan"));
        book.stage(plan("new"),"minecraft:overworld",java.util.Set.of(),java.util.UUID.randomUUID());
        book.live(false);
        book.live(true);
        assertNull(book.pending("table"));
    }

    @Test void livePlansCannotHideUnrelatedActions() {
        var spec=plan("old");
        spec.add("steps",JsonParser.parseString("""
            [{"action":"craft","item":"minecraft:crafting_table","count":1},
             {"action":"if","var":"x","op":"gt","value":5,"then":[{"action":"attack"}]}]
            """));
        assertThrows(IllegalArgumentException.class,()->Program.validateLive(spec,null));
        spec.getAsJsonArray("steps").remove(1);
        spec.getAsJsonArray("steps").add(com.google.gson.JsonParser.parseString("{'action':'sense','source':'recipe','item':'minecraft:crafting_table','var':'ready'}"));
        Program.validateLive(spec,null);
        spec.getAsJsonArray("steps").get(0).getAsJsonObject().addProperty("count",2);
        assertThrows(IllegalArgumentException.class,()->Program.validateLive(spec,null));
    }
}
