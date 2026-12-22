package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AddressTest {
    @Test void packMentionsAndCommands(){
        assertEquals("npc ask Mara gather 16 andesite",Address.parse("@Mara gather 16 andesite",false).command());
        assertEquals("npc ask mara hello",Address.parse("!@mara, hello",false).command());
        assertNull(Address.parse("have Mara gather stone",false));
    }
    @Test void explicitHandoffs(){
        assertEquals("npc ask Mara start gathering material for a create base",
            Address.parse("have Mara start gathering material for a create base",true).command());
        assertEquals("npc ask mara gather materials or talk to its llm to get it to do so?",
            Address.parse("can you ask mara to gather materials or talk to its llm to get it to do so?",true).command());
        for(var input:new String[]{"ask Mara's LLM to gather stone","Tell Mara’s AI to gather stone","Please talk to Mara and gather stone","ask @Mara gather stone"}){
            var a=Address.parse(input,true);
            assertEquals("Mara",a.name());
            assertTrue(a.message().endsWith("gather stone"));
        }
    }
    @Test void adviceIsNotAnOrder(){
        for(var text:new String[]{"How could Mara make gears?", "Don't ask Mara to mine", "can you tell me about Mara?", "ask Mara", "@Mara", "what if I ask Mara to follow?", "/npc dismiss Mara"})
            assertNull(Address.parse(text,true),text);
    }
}
