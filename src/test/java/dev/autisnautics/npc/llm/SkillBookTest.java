package dev.autisnautics.npc.llm;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SkillBookTest {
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
}
