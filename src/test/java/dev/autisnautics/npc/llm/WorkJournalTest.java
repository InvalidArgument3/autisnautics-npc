package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkJournalTest {
    @Test void compactsAndRecallsRelevantOlderEntries(){
        var journal=new WorkJournal();
        journal.owner("Store basalt at the quarry");
        for(int i=0;i<20;i++)journal.owner("make sticks "+i);
        journal.command("remember keep emeralds in the vault");
        journal.event("Finished delivery of 64 sand");
        var loaded=new WorkJournal();loaded.load(journal.save());
        assertTrue(loaded.context("basalt").contains("quarry"));
        assertTrue(loaded.context("vault").contains("emeralds"));
        assertTrue(loaded.command("history delivery").contains("64 sand"));
        var lines=loaded.owner("latest");
        assertEquals(6,lines.size());
        assertEquals("latest",lines.getLast());
        loaded.command("forget history");
        assertEquals("",loaded.context("basalt"));
    }
    @Test void boundsHistory(){
        var journal=new WorkJournal();
        for(int i=0;i<500;i++){
            journal.owner("a".repeat(2000)+i);
            journal.command("remember "+i+"b".repeat(500));
            journal.event(i+"c".repeat(500));
        }
        assertTrue(journal.context("").length()<3000);
        assertEquals(64,journal.save().get("facts").size());
    }
    @Test void measurementsOutliveExcerptsAndAreRevisable(){
        var journal=new WorkJournal();
        journal.learn("machine/iron","collected nine");
        for(int i=0;i<500;i++)journal.event("idle "+i);
        var restored=new WorkJournal();
        restored.load(journal.save());
        assertTrue(restored.context("iron").contains("collected nine"));
        restored.learn("machine/iron","collected four");
        assertFalse(restored.command("lessons iron").contains("nine"));
        assertTrue(restored.command("lessons").contains("four"));
        restored.command("forget lesson machine/iron");
        assertFalse(restored.context("iron").contains("collected"));
        for(int i=0;i<100;i++)restored.learn("skill/"+i,"x".repeat(500));
        assertEquals(64,restored.save().get("lessons").size());
        restored.command("forget history");
        assertEquals("",restored.context("iron"));
    }
}
