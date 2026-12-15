package dev.autisnautics.npc.craft;

import com.google.gson.JsonParser;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PlannerTest {
    private static final List<String> LOGS = List.of("oak_log", "birch_log"), PLANKS = List.of("oak_planks", "birch_planks");
    private static final String TABLE = "minecraft:crafting_table", FURNACE = "minecraft:furnace";
    private static final List<String> WOOD_UP = List.of("wooden_pickaxe", "stone_pickaxe", "iron_pickaxe", "diamond_pickaxe");
    private static final List<String> STONE_UP = WOOD_UP.subList(1, 4), IRON_UP = WOOD_UP.subList(2, 4);

    private static List<List<String>> slots(Object... what) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < what.length; i += 2) {
            @SuppressWarnings("unchecked") List<String> o = what[i] instanceof String s ? List.of(s) : (List<String>) what[i];
            out.addAll(Collections.nCopies((Integer) what[i + 1], o));
        }
        return out;
    }

    /** A small version of the vanilla tree, with the ingot - block - nugget cycles in it. */
    private static RecipeBook.Builder vanilla() {
        RecipeBook.Builder b = new RecipeBook.Builder();
        for (String w : new String[]{"oak", "birch"}) b.recipe(w + "_planks", Station.HAND, w + "_planks", 4, 0, slots(w + "_log", 1));
        b.recipe("stick", Station.HAND, "stick", 4, 0, slots(PLANKS, 2));
        b.recipe("table", Station.HAND, TABLE, 1, 0, slots(PLANKS, 4));
        b.recipe("furnace", Station.TABLE, FURNACE, 1, 0, slots("cobblestone", 8));
        b.recipe("wooden_pickaxe", Station.TABLE, "wooden_pickaxe", 1, 0, slots(PLANKS, 3, "stick", 2));
        b.recipe("stone_pickaxe", Station.TABLE, "stone_pickaxe", 1, 0, slots("cobblestone", 3, "stick", 2));
        b.recipe("iron_pickaxe", Station.TABLE, "iron_pickaxe", 1, 0, slots("iron_ingot", 3, "stick", 2));
        b.recipe("diamond_pickaxe", Station.TABLE, "diamond_pickaxe", 1, 0, slots("diamond", 3, "stick", 2));
        b.recipe("iron_block", Station.TABLE, "iron_block", 1, 0, slots("iron_ingot", 9));
        b.recipe("iron_from_block", Station.HAND, "iron_ingot", 9, 0, slots("iron_block", 1));
        b.recipe("iron_from_nuggets", Station.TABLE, "iron_ingot", 1, 0, slots("iron_nugget", 9));
        b.recipe("nuggets", Station.HAND, "iron_nugget", 9, 0, slots("iron_ingot", 1));
        b.recipe("smelt_iron", Station.FURNACE, "iron_ingot", 1, 200, slots("raw_iron", 1));
        b.recipe("diamond_block", Station.TABLE, "diamond_block", 1, 0, slots("diamond", 9));
        b.recipe("diamonds", Station.HAND, "diamond", 9, 0, slots("diamond_block", 1));
        b.recipe("charcoal", Station.FURNACE, "charcoal", 1, 200, slots(LOGS, 1));
        b.machine("precision_mechanism", "create:sequenced_assembly");
        b.recipe("clockwork", Station.TABLE, "clockwork", 1, 0, slots("precision_mechanism", 1, "iron_ingot", 2));
        for (String p : PLANKS) b.fuel(p, 300);
        for (String l : LOGS) b.fuel(l, 300);
        b.fuel("charcoal", 1600).fuel("coal", 1600);
        b.drop("iron_ore", "raw_iron", 1).drop("deepslate_iron_ore", "raw_iron", 1).drop("diamond_ore", "diamond", 1).drop("coal_ore", "coal", 1)
            .drop("stone", "cobblestone", 1).drop("cobblestone", "cobblestone", 1).drop("oak_log", "oak_log", 1).drop("birch_log", "birch_log", 1)
            .drop("crafting_table", TABLE, 1);
        return b;
    }

    private static final class World {
        final RecipeBook book;
        final Map<String, Integer> stock = new HashMap<>();
        final List<Planner.Source> sources = new ArrayList<>();
        final List<int[]> tools = new ArrayList<>();
        final Set<String> held = new java.util.HashSet<>(), banned = new java.util.HashSet<>();
        final Set<Station> near = new java.util.HashSet<>();

        World(RecipeBook book) {
            this.book = book;
        }

        World has(String item, int n) {
            stock.put(item, n);
            return this;
        }

        World ore(String item, int supply, double cost, List<String> needs, String... blocks) {
            int t = -1;
            if (needs != null) {
                tools.add(needs.stream().mapToInt(book::id).toArray());
                t = tools.size() - 1;
            }
            sources.add(new Planner.Source(book.id(item), List.of(blocks), supply, cost, t));
            return this;
        }

        World forest() {
            return ore("oak_log", 60, 6, null, "oak_log").ore("cobblestone", 100000, 6, WOOD_UP, "stone");
        }

        Plan plan(String goal, int n) {
            Int2IntOpenHashMap s = new Int2IntOpenHashMap();
            stock.forEach((k, v) -> s.put(book.id(k), v.intValue()));
            IntOpenHashSet h = new IntOpenHashSet();
            held.forEach(t -> h.add(book.id(t)));
            return Planner.plan(new Planner.Request(book, new int[]{book.id(goal)}, n, s, h, sources, tools, near, banned, 5_000_000));
        }
    }

    /** Runs a plan in an imaginary inventory and checks that nothing is ever used that is not there. */
    private static Map<String, Integer> carryOut(World w, Plan p) {
        Map<String, Integer> inv = new HashMap<>(w.stock);
        Set<String> tools = new java.util.HashSet<>(w.held);
        for (Plan.Step s : p.steps()) {
            switch (s) {
                case Plan.Gather g -> {
                    Planner.Source src = w.sources.stream().filter(x -> w.book.item(x.item()).equals(g.item()) && x.blocks().equals(g.blocks())).findFirst().orElseThrow();
                    if (src.tools() >= 0) {
                        boolean ok = false;
                        for (int t : w.tools.get(src.tools())) ok |= inv.getOrDefault(w.book.item(t), 0) > 0 || tools.contains(w.book.item(t));
                        assertTrue(ok, "no tool for " + g);
                    }
                    inv.merge(g.item(), g.count(), Integer::sum);
                }
                case Plan.Craft c -> use(w, inv, c.recipe(), c.station(), c.times());
                case Plan.Smelt m -> {
                    // the bot burns something else if a recipe took the planks meant for this
                    String fuel = inv.getOrDefault(m.fuel(), 0) >= m.fuelCount() ? m.fuel() : java.util.stream.Stream.concat(PLANKS.stream(), LOGS.stream())
                        .filter(f -> inv.getOrDefault(f, 0) >= m.fuelCount()).findFirst().orElse(m.fuel());
                    assertTrue(inv.merge(fuel, -m.fuelCount(), Integer::sum) >= 0, "no fuel for " + m);
                    use(w, inv, m.recipe(), m.station(), m.times());
                }
            }
        }
        return inv;
    }

    private static void use(World w, Map<String, Integer> inv, String id, Station st, int times) {
        RecipeBook.Recipe r = java.util.Arrays.stream(w.book.recipes).filter(x -> x.id().equals(id)).findFirst().orElseThrow();
        assertTrue(st == Station.HAND || w.near.contains(st) || inv.getOrDefault(st.item, 0) > 0, "no " + st + " for " + id);
        for (int i = 0; i < r.sets().length; i++) {
            int need = r.counts()[i] * times;
            for (int o : w.book.sets[r.sets()[i]]) {
                int take = Math.min(need, Math.max(0, inv.getOrDefault(w.book.item(o), 0)));
                inv.merge(w.book.item(o), -take, Integer::sum);
                need -= take;
            }
            assertEquals(0, need, "short of ingredients for " + id + ": " + inv);
        }
        inv.merge(w.book.item(r.output()), r.count() * times, Integer::sum);
    }

    @Test
    void ironPickaxeFromNothing() {
        World w = new World(vanilla().build()).forest().ore("raw_iron", 30, 12, STONE_UP, "iron_ore", "deepslate_iron_ore");
        Plan p = w.plan("iron_pickaxe", 1);
        assertTrue(p.ok(), p.toString());
        assertEquals(1, carryOut(w, p).get("iron_pickaxe"));
        assertEquals(1, p.steps().stream().filter(s -> s instanceof Plan.Gather g && g.item().equals("oak_log")).count(), "one trip for wood: " + p.steps());
    }

    @Test
    void diamondPickaxeGoesThroughEveryTier() {
        World w = new World(vanilla().build()).forest().ore("raw_iron", 30, 12, STONE_UP, "iron_ore").ore("diamond", 5, 30, IRON_UP, "diamond_ore");
        Plan p = w.plan("diamond_pickaxe", 1);
        assertTrue(p.ok(), p.toString());
        Map<String, Integer> inv = carryOut(w, p);
        assertEquals(1, inv.get("diamond_pickaxe"));
        assertEquals(1, inv.get("iron_pickaxe"));
    }

    @Test
    void usesWhatItHasFirst() {
        World w = new World(vanilla().build()).forest().has("iron_ingot", 3).has("stick", 2).has(TABLE, 1);
        Plan p = w.plan("iron_pickaxe", 1);
        assertTrue(p.ok());
        assertEquals(1, p.steps().size(), p.steps().toString());
    }

    @Test
    void mixesStockAndGathering() {
        World w = new World(vanilla().build()).forest().ore("raw_iron", 30, 12, STONE_UP, "iron_ore").has("iron_ingot", 2).has("birch_planks", 3);
        w.held.add("stone_pickaxe");
        Plan p = w.plan("iron_pickaxe", 1);
        assertTrue(p.ok(), p.toString());
        carryOut(w, p);
        assertTrue(p.steps().stream().anyMatch(s -> s instanceof Plan.Gather g && g.item().equals("raw_iron") && g.count() == 1), p.steps().toString());
    }

    @Test
    void doesNotGoRoundInCircles() {
        // one ingot, four wanted, no ore: nuggets and blocks must not conjure up more
        World w = new World(vanilla().build()).forest().has("iron_ingot", 1);
        Plan p = w.plan("iron_pickaxe", 1);
        assertEquals(Plan.Status.MISSING, p.status());
        assertEquals(1, p.missing().size(), p.missing().toString());
        assertEquals("raw_iron", p.missing().get(0).item());
        assertEquals(2, p.missing().get(0).count());
        assertEquals(Plan.Why.NOT_NEARBY, p.missing().get(0).why());
        assertTrue(p.missing().get(0).from().contains("iron_ore"));
    }

    @Test
    void askingForMoreOfWhatItHasMakesMore() {
        World w = new World(vanilla().build()).forest().has("stick", 10);
        Plan p = w.plan("stick", 4);
        assertTrue(p.ok());
        assertEquals(14, carryOut(w, p).get("stick"));
    }

    @Test
    void saysHowManyAreMissingWhenThereIsTooLittleOre() {
        World w = new World(vanilla().build()).forest().ore("diamond", 2, 30, IRON_UP, "diamond_ore").has("iron_pickaxe", 1);
        w.held.add("iron_pickaxe");
        Plan p = w.plan("diamond_pickaxe", 1);
        assertEquals(Plan.Status.MISSING, p.status());
        assertEquals("diamond", p.missing().get(0).item());
        assertEquals(1, p.missing().get(0).count(), p.missing().toString());
    }

    @Test
    void namesTheMachineItCannotWork() {
        World w = new World(vanilla().build()).forest().has("iron_ingot", 2);
        Plan p = w.plan("clockwork", 1);
        assertEquals(Plan.Status.MISSING, p.status());
        assertEquals(List.of(new Plan.Missing("precision_mechanism", 1, Plan.Why.MACHINE, List.of("create:sequenced_assembly"))), p.missing());
    }

    @Test
    void explainsWithPartsThatExist() {
        // a craftable block that drops itself, of which every part is out of reach; one tag has a dead-end option first
        RecipeBook book = vanilla().machine("brass_sheet", "create:pressing")
            .recipe("controller", Station.TABLE, "controller", 1, 0, slots(List.of("dead_end_plate", "brass_sheet"), 4, "precision_mechanism", 1))
            .drop("controller", "controller", 1).build();
        Plan p = new World(book).has(TABLE, 1).plan("controller", 1);
        assertEquals(Plan.Status.MISSING, p.status());
        assertEquals(Set.of("brass_sheet", "precision_mechanism"), p.missing().stream().map(Plan.Missing::item).collect(java.util.stream.Collectors.toSet()));
        assertTrue(p.missing().stream().allMatch(m -> m.why() == Plan.Why.MACHINE), p.missing().toString());
    }

    @Test
    void bannedRecipeIsNotUsed() {
        World w = new World(vanilla().build()).forest().has("iron_block", 1).has("iron_nugget", 27).has("stick", 2).has(TABLE, 1);
        w.banned.add("iron_from_block");
        Plan p = w.plan("iron_pickaxe", 1);
        assertTrue(p.ok(), p.toString());
        assertTrue(p.steps().stream().noneMatch(s -> s instanceof Plan.Craft c && c.recipe().equals("iron_from_block")));
        carryOut(w, p);
    }

    @Test
    void usesAStationThatStandsThere() {
        World w = new World(vanilla().build()).has("iron_ingot", 3).has("stick", 2);
        w.near.add(Station.TABLE);
        Plan p = w.plan("iron_pickaxe", 1);
        assertTrue(p.ok());
        assertEquals(1, p.steps().size());
    }

    @Test
    void hugeRecipeSetStaysFast() {
        // 100,000 recipes over 30,000 items, full of cycles, with tags of 500 options, on top of the vanilla tree
        RecipeBook.Builder b = vanilla();
        Random r = new Random(5);
        List<List<String>> tags = new ArrayList<>();
        for (int t = 0; t < 300; t++) {
            List<String> tag = new ArrayList<>();
            for (int i = 0; i < 500; i++) tag.add("x" + r.nextInt(30000));
            tags.add(tag);
        }
        for (int i = 0; i < 100_000; i++) {
            List<List<String>> in = new ArrayList<>();
            for (int s = 1 + r.nextInt(9); s > 0; s--) in.add(r.nextInt(4) == 0 ? tags.get(r.nextInt(300)) : List.of("x" + r.nextInt(30000)));
            if (i % 50 == 0) in.add(List.of("iron_ingot"));
            b.recipe("r" + i, r.nextBoolean() ? Station.TABLE : Station.HAND, "x" + r.nextInt(30000), 1 + r.nextInt(3), 0, in);
        }
        b.recipe("end", Station.TABLE, "end", 1, 0, slots("x1", 4, "x2", 4, "iron_ingot", 1));
        World w = new World(b.build()).forest().ore("raw_iron", 5000, 12, STONE_UP, "iron_ore");
        for (int i = 0; i < 40; i++) w.has("x" + (100 + i), 64);
        for (int i = 0; i < 3000; i++) w.ore("x" + (2000 + i), 2000, 5 + i % 50, i % 3 == 0 ? IRON_UP : null, "ore" + i);
        long t0 = System.nanoTime();
        Plan p = w.plan("end", 1);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("huge set: " + p.status() + ", " + p.steps().size() + " steps, " + p.missing().size() + " missing, " + ms + " ms");
        assertTrue(ms < 6000, ms + " ms");
        if (p.ok()) carryOut(w, p);
    }

    @Test
    void readsLootTables() {
        LootReader ore = LootReader.read(JsonParser.parseString("""
            {"pools":[{"rolls":1.0,"entries":[{"type":"minecraft:alternatives","children":[
              {"type":"minecraft:item","conditions":[{"condition":"minecraft:match_tool","predicate":{}}],"name":"iron_ore"},
              {"type":"minecraft:item","functions":[{"function":"minecraft:apply_bonus"}],"name":"raw_iron"}]}]}]}"""));
        assertEquals(Map.of("", Map.of("raw_iron", 1.0)), ore.byState);
        LootReader gravel = LootReader.read(JsonParser.parseString("""
            {"pools":[{"rolls":1.0,"entries":[{"type":"alternatives","children":[
              {"type":"alternatives","conditions":[{"condition":"survives_explosion"}],"children":[
                {"type":"item","conditions":[{"condition":"table_bonus","chances":[0.1,0.2]}],"name":"flint"},
                {"type":"item","name":"gravel"}]}]}]}]}"""));
        assertEquals(0.1, gravel.byState.get("").get("flint"), 1e-9);
        LootReader wheat = LootReader.read(JsonParser.parseString("""
            {"pools":[{"rolls":1.0,"entries":[{"type":"alternatives","children":[
              {"type":"item","conditions":[{"condition":"block_state_property","block":"wheat","properties":{"age":"7"}}],"name":"wheat"},
              {"type":"item","name":"seeds"}]}]}]}"""));
        assertEquals(1.0, wheat.byState.get("age=7").get("wheat"));
        LootReader redstone = LootReader.read(JsonParser.parseString("""
            {"pools":[{"rolls":1.0,"entries":[{"type":"item","functions":[{"function":"set_count","count":{"type":"uniform","min":4.0,"max":5.0},"add":false}],"name":"redstone"}]}]}"""));
        assertEquals(4.5, redstone.byState.get("").get("redstone"));
    }
}
