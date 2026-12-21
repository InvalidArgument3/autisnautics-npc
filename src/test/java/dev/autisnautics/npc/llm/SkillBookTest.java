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
}
