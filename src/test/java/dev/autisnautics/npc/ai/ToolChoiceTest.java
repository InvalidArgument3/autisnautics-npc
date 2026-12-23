package dev.autisnautics.npc.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolChoiceTest {
    private static final ToolChoice HAND = new ToolChoice(1, 1 / 15f, false, false, false, false, 0, 0);

    private static ToolChoice tool(float speed, float progress, boolean enchanted, int maxDamage, int used) {
        return new ToolChoice(speed, progress, true, false, enchanted, false, maxDamage, used);
    }

    private static void prefers(ToolChoice wanted, ToolChoice other) {
        assertTrue(wanted.betterThan(other));
        assertFalse(other.betterThan(wanted));
    }

    @Test
    void dirtIsForTheShovelThenTheHandThenTheAxe() {
        var silkAxe = tool(1, 1 / 15f, true, 1561, 0);
        var plainAxe = tool(1, 1 / 15f, false, 250, 0);
        var silkShovel = tool(8, 8 / 15f, true, 1561, 0);
        var shovel = tool(2, 2 / 15f, false, 59, 0);
        prefers(shovel, silkShovel);
        prefers(silkShovel, HAND); // still the right tool
        prefers(HAND, plainAxe);
        prefers(plainAxe, silkAxe);
    }

    @Test
    void plainAndCheapAndWornComeFirst() {
        var wood = tool(2, 0.04f, false, 59, 0);
        var diamond = tool(8, 0.18f, false, 1561, 0);
        prefers(wood, diamond);
        prefers(diamond, tool(4, 0.09f, true, 131, 0));
        prefers(tool(2, 0.04f, false, 59, 58), wood);
        assertFalse(wood.betterThan(wood), "equals must not swap");
    }

    @Test
    void tooSlowLosesToFaster() {
        prefers(tool(8, 1 / 190f, true, 1561, 0), tool(2, 1 / 750f, false, 59, 0));
        prefers(tool(9, 1 / 400f, true, 2031, 0), tool(8, 1 / 450f, false, 1561, 0));
    }

    @Test
    void leavesAreForShearsNotSwords() {
        var shears = new ToolChoice(15, 1, true, false, false, true, 238, 0);
        var hoe = tool(2, 0.3f, false, 59, 0);
        var sword = new ToolChoice(1.5f, 0.25f, true, true, false, false, 59, 0);
        prefers(shears, hoe);
        prefers(hoe, sword);
        prefers(HAND, sword);
    }
}
