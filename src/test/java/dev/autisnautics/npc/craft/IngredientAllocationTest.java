package dev.autisnautics.npc.craft;

import java.util.List;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IngredientAllocationTest {
    @Test void narrowRequirementCanReassignEarlierSlots() {
        List<Predicate<String>> recipe = List.of(s -> !s.equals("c"), s -> !s.equals("a"), "a"::equals);
        assertArrayEquals(new int[]{1,2,0}, IngredientAllocation.match(recipe, List.of("a","b","c"), s -> 1));
    }

    @Test void repeatedIngredientsRequireDistinctUnits() {
        List<Predicate<String>> recipe = List.of(s -> true, "oak"::equals, "oak"::equals);
        assertNull(IngredientAllocation.match(recipe, List.of("oak"), s -> 2));
        assertArrayEquals(new int[]{0,0,0}, IngredientAllocation.match(recipe, List.of("oak"), s -> 3));
    }
}
