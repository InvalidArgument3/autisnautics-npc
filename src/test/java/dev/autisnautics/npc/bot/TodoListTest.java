package dev.autisnautics.npc.bot;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TodoListTest {
    @Test
    void addValidateAndEditSteps() {
        TodoList list = new TodoList();
        assertNull(list.add(TodoList.Action.GATHER, "#minecraft:logs", 16, 32, 0, 0, 0, "wood"));
        assertNull(list.add(TodoList.Action.CRAFT, "minecraft:charcoal_block", 4, 32, 0, 0, 0, ""));
        assertNull(list.add(TodoList.Action.GOTO, "", 0, 32, 10, 64, -5, "base"));
        assertNull(list.add(TodoList.Action.WITHDRAW, "minecraft:oak_log", 8, 32, 1, 2, 3, ""));
        assertNull(list.add(TodoList.Action.DEPOSIT, "minecraft:charcoal", 0, 32, 4, 5, 6, "all"));
        assertEquals(5, list.size());

        // Validation rejects malformed input
        assertNotNull(list.add(TodoList.Action.GATHER, "", 16, 32, 0, 0, 0, ""));
        assertNotNull(list.add(TodoList.Action.CRAFT, "not_an_id", 4, 32, 0, 0, 0, ""));
        assertNotNull(list.add(TodoList.Action.CRAFT, "minecraft:coal", 0, 32, 0, 0, 0, ""));
        assertNotNull(list.add(TodoList.Action.WITHDRAW, "minecraft:coal", 10, 32, 40_000_000, 0, 0, ""));

        // Edit updates step and resets status to PENDING
        list.setStatus(0, TodoList.Status.DONE, "");
        assertNull(list.edit(0, TodoList.Action.GATHER, "minecraft:oak_log", 32, 48, 0, 0, 0, "logs"));
        assertEquals("minecraft:oak_log", list.get(0).target);
        assertEquals(32, list.get(0).count);
        assertEquals(48, list.get(0).radius);
        assertEquals(TodoList.Status.PENDING, list.get(0).status);
    }

    @Test
    void reorderRemoveAndProgression() {
        TodoList list = new TodoList();
        list.add(TodoList.Action.GATHER, "minecraft:oak_log", 8, 32, 0, 0, 0, "");
        list.add(TodoList.Action.CRAFT, "minecraft:oak_planks", 32, 32, 0, 0, 0, "");
        list.add(TodoList.Action.GOTO, "", 0, 32, 5, 64, 5, "");

        assertTrue(list.moveUp(1));
        assertEquals(TodoList.Action.CRAFT, list.get(0).action);
        assertFalse(list.moveUp(0));
        assertTrue(list.moveDown(0));
        assertEquals(TodoList.Action.GATHER, list.get(0).action);
        assertFalse(list.moveDown(2));

        assertEquals(list.get(0), list.activeOrNext());
        list.setStatus(0, TodoList.Status.DONE, "");
        assertEquals(list.get(1), list.activeOrNext());
        list.setStatus(1, TodoList.Status.SKIPPED, "");
        assertEquals(list.get(2), list.activeOrNext());
        list.setStatus(2, TodoList.Status.DONE, "");
        assertNull(list.activeOrNext());

        assertTrue(list.remove(1));
        assertEquals(2, list.size());
        list.reset();
        assertEquals(TodoList.Status.PENDING, list.get(0).status);
        list.clear();
        assertTrue(list.isEmpty());
    }

    @Test
    void summaryReflectsStateAndSteps() {
        TodoList list = new TodoList();
        assertEquals("", list.summary());
        list.add(TodoList.Action.GATHER, "#minecraft:logs", 16, 24, 0, 0, 0, "chop");
        list.add(TodoList.Action.CRAFT, "minecraft:stick", 8, 32, 0, 0, 0, "");
        list.setStatus(0, TodoList.Status.DONE, "");
        list.running = true;
        String summary = list.summary();
        assertTrue(summary.startsWith("ACTIVE TODO (2):"));
        assertTrue(summary.contains("1. [x] gather #minecraft:logs x16 r24 (chop)"));
        assertTrue(summary.contains("2. [ ] craft minecraft:stick x8"));
    }

    @Test
    void startAndStopManageBlockedAndActiveStates() {
        TodoList list = new TodoList();
        list.add(TodoList.Action.CRAFT, "minecraft:torch", 16, 32, 0, 0, 0, "");
        list.setStatus(0, TodoList.Status.BLOCKED, "missing coal");
        list.start();
        assertTrue(list.running);
        assertEquals(TodoList.Status.PENDING, list.get(0).status);
        assertEquals("", list.get(0).statusNote);

        list.setStatus(0, TodoList.Status.ACTIVE, "");
        list.stop();
        assertFalse(list.running);
        assertEquals(TodoList.Status.PENDING, list.get(0).status);
    }
}
