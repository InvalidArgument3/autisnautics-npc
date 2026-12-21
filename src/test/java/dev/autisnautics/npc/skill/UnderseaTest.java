package dev.autisnautics.npc.skill;

import static dev.autisnautics.npc.skill.Undersea.*;
import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class UnderseaTest {
    private static final String JSON = """
        {"item":"minecraft:diamond","zone":"below_ocean","count":1,"airReserve":80}
        """;
    private final Order order = Undersea.parse(JSON).orElseThrow();

    @Test void schemaAndFailClosed() {
        assertEquals("auto",order.hint());
        assertTrue(Undersea.parse(null).isEmpty());
        for (String bad : List.of(JSON+"{}", JSON.replace("1","2"), JSON.replace("80","0"),
                JSON.replace("1","\"1\""), JSON.replace("diamond","coal"),
                JSON.replace("{","{\"count\":1,"), JSON.replace("{","{\"script\":\"go\",")))
            assertTrue(Undersea.parse(bad).isEmpty());
    }

    @Test void dispatchAndSwitch() {
        assertEquals(List.of(Role.SUPPLIER,Role.BUILDER,Role.MINER),dispatch(Route.SHAFT));
        assertEquals(Role.DIVER, dispatch(Route.DIVE).getLast());
        assertEquals(Route.SHAFT,choose(order,486,true,300).route());
        assertEquals(Route.DIVE,choose(order,485,true,300).route());
        var hint = Undersea.parse(JSON.replace("{","{\"hint\":\"dive\",")).orElseThrow();
        assertEquals(Route.DIVE,choose(hint,486,true,300).route());
        assertEquals(Route.SHAFT,choose(hint,486,false,300).route());
        assertFalse(choose(order,0,false,300).guard().safeToRun());
    }

    @Test void oxygen() {
        assertTrue(mustAbort(order,80));
        assertFalse(mustAbort(order,81));
        assertFalse(choose(order,0,true,140).guard().safeToRun());
    }

    @Test void cards() throws IOException {
        for (Route route : List.of(Route.DIRECT,Route.SHAFT,Route.DIVE))
            try (var stream = Undersea.class.getResourceAsStream("/undersea/"+route+".json")) {
                assertFalse(sequence(route,new String(stream.readAllBytes())).isEmpty());
            }
        assertThrows(IOException.class,()->sequence(Route.DIVE,"{\"sequence\":[\"MINE\"]}"));
    }
}
