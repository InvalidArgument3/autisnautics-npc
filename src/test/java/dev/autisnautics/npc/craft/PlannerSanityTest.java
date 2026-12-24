package dev.autisnautics.npc.craft;

import dev.autisnautics.npc.craft.RecipeBook.Station;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless recipe sanity suite covering common items across realistic station,
 * distance, and failure scenarios. Prints a summary line per scenario so
 * before-vs-after comparisons can be captured directly from test output.
 */
class PlannerSanityTest {
    private static final List<String> LOGS = List.of("oak_log", "birch_log");
    private static final List<String> PLANKS = List.of("oak_planks", "birch_planks");
    private static final List<String> WOOD_UP = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe");

    private static List<List<String>> slots(Object... what) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < what.length; i += 2) {
            @SuppressWarnings("unchecked") List<String> o = what[i] instanceof String s ? List.of(s) : (List<String>) what[i];
            out.addAll(Collections.nCopies((Integer) what[i + 1], o));
        }
        return out;
    }

    private static RecipeBook commonBook() {
        RecipeBook.Builder b = new RecipeBook.Builder();
        for (String w : new String[]{"oak", "birch"}) {
            b.recipe(w + "_planks", Station.HAND, w + "_planks", 4, 0, slots(w + "_log", 1));
        }
        b.recipe("stick", Station.HAND, "stick", 4, 0, slots(PLANKS, 2));
        b.recipe("minecraft:crafting_table", Station.HAND, "minecraft:crafting_table", 1, 0, slots(PLANKS, 4));
        b.recipe("furnace", Station.TABLE, "minecraft:furnace", 1, 0, slots("cobblestone", 8));
        b.recipe("torch", Station.HAND, "torch", 4, 0, slots(List.of("coal", "charcoal"), 1, "stick", 1));
        b.recipe("bread", Station.TABLE, "bread", 1, 0, slots("wheat", 3));
        b.recipe("smelt_iron", Station.FURNACE, "iron_ingot", 1, 200, slots("raw_iron", 1));
        b.recipe("blast_iron", Station.BLAST_FURNACE, "iron_ingot", 1, 100, slots("raw_iron", 1));
        b.recipe("smelt_glass", Station.FURNACE, "glass", 1, 200, slots("sand", 1));
        b.recipe("charcoal", Station.FURNACE, "charcoal", 1, 200, slots(LOGS, 1));
        b.recipe("utilitarian:utility/charcoal_from_campfire", Station.STOVE, "charcoal", 1, 200, slots(LOGS, 1));
        b.recipe("wooden_pickaxe", Station.TABLE, "wooden_pickaxe", 1, 0, slots(PLANKS, 3, "stick", 2));
        b.recipe("stone_pickaxe", Station.TABLE, "stone_pickaxe", 1, 0, slots("cobblestone", 3, "stick", 2));
        for (String p : PLANKS) b.fuel(p, 300);
        for (String l : LOGS) b.fuel(l, 300);
        b.fuel("charcoal", 1600).fuel("coal", 1600);
        b.drop("oak_log", "oak_log", 1).drop("birch_log", "birch_log", 1)
                .drop("stone", "cobblestone", 1).drop("sand", "sand", 1)
                .drop("iron_ore", "raw_iron", 1).drop("coal_ore", "coal", 1);
        return b.build();
    }

    private static Plan run(RecipeBook book, String goal, int count,
                            Map<String, Integer> stock, Set<String> held,
                            Set<Station> near, Map<Station, Double> distances,
                            Set<String> banned, List<Planner.Source> sources, List<int[]> tools) {
        Int2IntOpenHashMap s = new Int2IntOpenHashMap();
        stock.forEach((k, v) -> s.put(book.id(k), v.intValue()));
        IntOpenHashSet h = new IntOpenHashSet();
        held.forEach(t -> h.add(book.id(t)));
        return Planner.plan(new Planner.Request(book, new int[]{book.id(goal)}, count, s, h, sources, tools, near, distances, banned, 5_000_000));
    }

    private static String summarize(String scenario, Plan p) {
        String last = p.steps().isEmpty() ? "NONE" : switch (p.steps().getLast()) {
            case Plan.Craft c -> c.station() + ":" + c.recipe();
            case Plan.Smelt sm -> sm.station() + ":" + sm.recipe() + "(fuel=" + sm.fuel() + "x" + sm.fuelCount() + ")";
            case Plan.Gather g -> "GATHER:" + g.item() + "x" + g.count();
            case Plan.Farm f -> "FARM:" + f.item() + "x" + f.count();
            case Plan.Supply sup -> "SUPPLY:" + sup.item() + "x" + sup.count();
        };
        String line = String.format("SANITY | %-42s | status=%-7s | pick=%-52s | steps=%d | est=%.2fs | micros=%d",
                scenario, p.status(), last, p.steps().size(), p.estimatedSeconds(), p.micros());
        System.out.println(line);
        return line;
    }

    @Test
    void sanityScenariosReport() {
        RecipeBook book = commonBook();
        List<int[]> noTools = List.of();
        List<Planner.Source> noSources = List.of();

        // 1. Charcoal with nearby furnace vs distant stove
        Plan s1 = run(book, "charcoal", 4,
                Map.of("oak_log", 8, "coal", 2), Set.of(),
                Set.of(Station.FURNACE, Station.STOVE),
                Map.of(Station.FURNACE, 3.0, Station.STOVE, 150.0),
                Set.of(), noSources, noTools);
        summarize("charcoal_near_furnace_far_stove", s1);
        assertTrue(s1.ok());
        assertInstanceOf(Plan.Smelt.class, s1.steps().getLast());
        assertEquals(Station.FURNACE, ((Plan.Smelt) s1.steps().getLast()).station());

        // 2. Charcoal with nearby stove and no fuel
        Plan s2 = run(book, "charcoal", 2,
                Map.of("oak_log", 4), Set.of(),
                Set.of(Station.FURNACE, Station.STOVE),
                Map.of(Station.STOVE, 2.0, Station.FURNACE, 100.0),
                Set.of(), noSources, noTools);
        summarize("charcoal_near_stove_no_fuel", s2);
        assertTrue(s2.ok());
        assertInstanceOf(Plan.Craft.class, s2.steps().getLast());
        assertEquals(Station.STOVE, ((Plan.Craft) s2.steps().getLast()).station());

        // 3. Unreachable nearest furnace fallback (banned smelt recipe -> stove)
        Plan s3 = run(book, "charcoal", 2,
                Map.of("oak_log", 4, "coal", 2), Set.of(),
                Set.of(Station.FURNACE, Station.STOVE),
                Map.of(Station.FURNACE, 2.0, Station.STOVE, 20.0),
                Set.of("charcoal"), noSources, noTools);
        summarize("charcoal_unreachable_furnace_fallback", s3);
        assertTrue(s3.ok());
        assertEquals(Station.STOVE, ((Plan.Craft) s3.steps().getLast()).station());

        // 4. Iron ingot with both furnace (near) and blast furnace (near)
        Plan s4 = run(book, "iron_ingot", 4,
                Map.of("raw_iron", 4, "coal", 2), Set.of(),
                Set.of(Station.FURNACE, Station.BLAST_FURNACE),
                Map.of(Station.FURNACE, 3.0, Station.BLAST_FURNACE, 4.0),
                Set.of(), noSources, noTools);
        summarize("iron_ingot_furnace_vs_blast", s4);
        assertTrue(s4.ok());

        // 5. Glass
        Plan s5 = run(book, "glass", 4,
                Map.of("sand", 4, "coal", 1), Set.of(),
                Set.of(Station.FURNACE),
                Map.of(Station.FURNACE, 3.0),
                Set.of(), noSources, noTools);
        summarize("glass_smelt", s5);
        assertTrue(s5.ok());
        assertEquals(Station.FURNACE, ((Plan.Smelt) s5.steps().getLast()).station());

        // 6. Planks
        Plan s6 = run(book, "oak_planks", 8,
                Map.of("oak_log", 2), Set.of(),
                Set.of(), Map.of(), Set.of(), noSources, noTools);
        summarize("oak_planks", s6);
        assertTrue(s6.ok());
        assertEquals(Station.HAND, ((Plan.Craft) s6.steps().getLast()).station());

        // 7. Torches
        Plan s7 = run(book, "torch", 8,
                Map.of("coal", 2, "oak_planks", 2), Set.of(),
                Set.of(), Map.of(), Set.of(), noSources, noTools);
        summarize("torches", s7);
        assertTrue(s7.ok());
        assertEquals(Station.HAND, ((Plan.Craft) s7.steps().getLast()).station());

        // 8. Furnace
        Plan s8 = run(book, "minecraft:furnace", 1,
                Map.of("cobblestone", 8), Set.of(),
                Set.of(Station.TABLE), Map.of(Station.TABLE, 2.0),
                Set.of(), noSources, noTools);
        summarize("furnace_craft", s8);
        assertTrue(s8.ok());
        assertEquals(Station.TABLE, ((Plan.Craft) s8.steps().getLast()).station());

        // 9. Bread
        Plan s9 = run(book, "bread", 2,
                Map.of("wheat", 6), Set.of(),
                Set.of(Station.TABLE), Map.of(Station.TABLE, 2.0),
                Set.of(), noSources, noTools);
        summarize("bread_craft", s9);
        assertTrue(s9.ok());
        assertEquals(Station.TABLE, ((Plan.Craft) s9.steps().getLast()).station());

        // 10. Sticks
        Plan s10 = run(book, "stick", 8,
                Map.of("oak_log", 1), Set.of(),
                Set.of(), Map.of(), Set.of(), noSources, noTools);
        summarize("sticks_from_log", s10);
        assertTrue(s10.ok());
        assertEquals(Station.HAND, ((Plan.Craft) s10.steps().getLast()).station());
    }

    @Test
    void closedLoopPenaltyCacheRedirectsPlannerAndExpires() {
        long[] clock = {0L};
        PenaltyCache cache = new PenaltyCache(() -> clock[0]);
        RecipeBook book = commonBook();

        // Initially prefers nearby furnace over distant stove
        Plan initial = runWithPenalties(book, "charcoal", 2,
                Map.of("oak_log", 4, "coal", 2),
                Set.of(Station.FURNACE, Station.STOVE),
                Map.of(Station.FURNACE, 2.0, Station.STOVE, 45.0),
                cache.activeStationPenalties());
        assertTrue(initial.ok());
        assertEquals(Station.FURNACE, ((Plan.Smelt) initial.steps().getLast()).station());

        // Execution reports furnace unreachable for 30s -> replan picks stove
        cache.markUnreachable(Station.FURNACE, 30_000L);
        Plan fallback = runWithPenalties(book, "charcoal", 2,
                Map.of("oak_log", 4, "coal", 2),
                Set.of(Station.FURNACE, Station.STOVE),
                Map.of(Station.FURNACE, 2.0, Station.STOVE, 45.0),
                cache.activeStationPenalties());
        assertTrue(fallback.ok());
        assertEquals(Station.STOVE, ((Plan.Craft) fallback.steps().getLast()).station());

        // After TTL expires, furnace is eligible again
        clock[0] = 31_000L;
        Plan recovered = runWithPenalties(book, "charcoal", 2,
                Map.of("oak_log", 4, "coal", 2),
                Set.of(Station.FURNACE, Station.STOVE),
                Map.of(Station.FURNACE, 2.0, Station.STOVE, 45.0),
                cache.activeStationPenalties());
        assertTrue(recovered.ok());
        assertEquals(Station.FURNACE, ((Plan.Smelt) recovered.steps().getLast()).station());
    }

    private static Plan runWithPenalties(RecipeBook book, String goal, int count,
                                         Map<String, Integer> stock,
                                         Set<Station> near, Map<Station, Double> distances,
                                         Map<Station, Double> penalties) {
        Int2IntOpenHashMap s = new Int2IntOpenHashMap();
        stock.forEach((k, v) -> s.put(book.id(k), v.intValue()));
        return Planner.plan(new Planner.Request(book, new int[]{book.id(goal)}, count, s, new IntOpenHashSet(),
                List.of(), List.of(), near, distances, penalties, Set.of(), 5_000_000));
    }
}
