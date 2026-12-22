package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JobQueueTest {
    @Test void urgentCannotBypassDependencies(){
        var q=new JobQueue();
        q.command("queue collect ore");
        q.command("queue urgent after #1 smelt ore");
        q.command("queue urgent collect fuel");
        assertEquals("collect fuel",q.next().text());
        var mining=q.next();
        assertEquals("collect ore",mining.text());
        assertNull(q.next());
        var saved=new JobQueue();
        saved.restore(q.snapshot(),mining.id());
        assertNull(saved.next());
        saved.completed(mining.id());
        assertEquals("smelt ore",saved.next().text());
        assertNull(saved.next());
        assertEquals("Unknown prerequisite.",saved.command("queue after #999 make tools"));
    }
}
