package dev.autisnautics.npc.craft;

import dev.autisnautics.npc.craft.RecipeBook.Station;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RemainderTest {
    private Plan plates(int count, int ingots, int fresh, List<Integer> life, int wear, boolean storage) {
        var book = new RecipeBook.Builder()
                .recipe("hammer", Station.HAND, "hammer", 1, 0, List.of(List.of("stick")))
                .recipe("plate", Station.HAND, "plate", 1, 0, List.of(List.of("hammer"), List.of("iron")))
                .remainder("plate", "hammer", "hammer", 10, wear).build();
        int hammer = book.id("hammer");
        var stock = new Int2IntOpenHashMap();
        stock.put(hammer, fresh);
        stock.put(book.id("iron"), ingots);
        stock.put(book.id("stick"), 100);
        return Planner.plan(new Planner.Request(book, new int[]{book.id("plate")}, count, stock,
                new IntOpenHashSet(), storage ? List.of(new Planner.Source(hammer, List.of(), 10, .01, -1, true)) : List.of(),
                List.of(), Set.of(), Map.of(), Map.of(), Set.of(), 5000000, Map.of(hammer, life)));
    }

    @Test void oneHammerForTenPlates() {
        assertEquals(List.of(new Plan.Craft("hammer", Station.HAND, 1, "hammer", 1),
                new Plan.Craft("plate", Station.HAND, 10, "plate", 10)), plates(10,10,0,List.of(),1,false).steps());
    }

    @Test void lastUseThenReplacement() {
        assertEquals(new Plan.Craft("hammer", Station.HAND, 1, "hammer", 1),
                plates(11,11,0,List.of(1),1,false).steps().getFirst());
    }

    @Test void carriedAndUnbreakable() {
        assertEquals(1, plates(9,9,1,List.of(),1,false).steps().size());
        assertEquals(1, plates(20,20,0,List.of(Integer.MAX_VALUE),1,false).steps().size());
        assertEquals(1, plates(20,20,1,List.of(),0,false).steps().size());
    }

    @Test void storageBeforeCrafting() {
        assertEquals(new Plan.Supply("hammer", 1), plates(8,8,0,List.of(),1,true).steps().getFirst());
    }

    @Test void ironStillConsumed() {
        var plan = plates(8,7,1,List.of(),1,false);
        assertEquals(Plan.Status.MISSING, plan.status());
        assertEquals("iron", plan.missing().getFirst().item());
        assertEquals(1, plan.missing().getFirst().count());
    }

    @Test void returnedBucketAvailableToNextStep() {
        var book = new RecipeBook.Builder().recipe("food", Station.HAND, "food", 1, 0, List.of(List.of("milk")))
                .remainder("food", "milk", "bucket", 0, 0)
                .recipe("packed", Station.HAND, "packed", 1, 0, List.of(List.of("food"), List.of("bucket"))).build();
        var stock = new Int2IntOpenHashMap();
        stock.put(book.id("milk"), 2);
        var plan = Planner.plan(new Planner.Request(book, new int[]{book.id("packed")}, 2, stock,
                new IntOpenHashSet(), List.of(), List.of(), Set.of(), Set.of(), 5000000));
        assertEquals(Plan.Status.OK, plan.status());
        assertEquals(2, plan.steps().size());
    }

    @Test void emptyBucketCannotReplaceMilk() {
        var book = new RecipeBook.Builder().recipe("food", Station.HAND, "food", 1, 0, List.of(List.of("milk")))
                .remainder("food", "milk", "bucket", 0, 0).build();
        var stock = new Int2IntOpenHashMap();
        stock.put(book.id("milk"), 1);
        var plan = Planner.plan(new Planner.Request(book, new int[]{book.id("food")}, 2, stock,
                new IntOpenHashSet(), List.of(), List.of(), Set.of(), Set.of(), 5000000));
        assertEquals(Plan.Status.MISSING, plan.status());
        assertEquals("milk", plan.missing().getFirst().item());
    }
}
