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
    @Test
    void preferSimpleInputsEvenInsideAnotherRecipe() {
        var b = vanilla().recipe("crusher", Station.CRUSHER, "grit", 64, 0, slots("ore", 1))
                .recipe("line", Station.HAND, "brick", 1, 0, slots("grit", 1))
                .recipe("plain", Station.TABLE, "brick", 1, 0, slots("clay", 4));
        var w = new World(b.build()).has("ore", 1).ore("clay", 4, 6, null, "clay");
        w.near.addAll(List.of(Station.TABLE, Station.CRUSHER));
        assertEquals("plain", ((Plan.Craft)w.prepare("brick", 1).steps().getLast()).recipe());
        w.has("grit", 1);
        assertEquals("line", ((Plan.Craft)w.prepare("brick", 1).steps().getLast()).recipe());
    }

    @Test
    void equalCostsPreferShallowerRecipeThenStableId() {
        var b = vanilla().recipe("part", Station.HAND, "part", 1, 0, slots("ore", 1))
                .recipe("a_deep", Station.HAND, "block", 1, 0, slots("part", 1))
                .recipe("z_direct", Station.HAND, "block", 1, 0, slots("sand", 1))
                .recipe("b_direct", Station.HAND, "block", 1, 0, slots("sand", 1));
        var w = new World(b.build()).has("ore", 1).ore("sand", 1, 0.2 + 0.001, null, "sand");
        assertEquals("b_direct", ((Plan.Craft)w.plan("block", 1).steps().getLast()).recipe());
    }

    @Test
    void blockedOrderPrefersCampfireOverCrusher() {
        var b = vanilla().recipe("crusher", Station.CRUSHER, "brick", 8, 0, slots("ore", 1))
                .recipe("fire", Station.STOVE, "brick", 1, 0, slots("clay", 1));
        var w = new World(b.build()).has("ore", 1).has("clay", 2);
        assertEquals(List.of("minecraft:campfire_cooking"), w.prepare("brick", 2).missing().getFirst().from());
    }

    @Test
    void charcoalPrefersNearbyFurnaceOverDistantStove() {
        var b = vanilla()
                .recipe("utilitarian:utility/charcoal_from_campfire", Station.STOVE, "charcoal", 1, 200, slots(LOGS, 1));
        var w = new World(b.build()).has("oak_log", 8).has("coal", 2);
        w.near.addAll(List.of(Station.FURNACE, Station.STOVE));
        w.stationDistances.put(Station.FURNACE, 3.0);
        w.stationDistances.put(Station.STOVE, 150.0);
        var p = w.plan("charcoal", 4);
        assertTrue(p.ok(), p.toString());
        assertInstanceOf(Plan.Smelt.class, p.steps().getLast(), p.toString());
        assertEquals("charcoal", ((Plan.Smelt) p.steps().getLast()).recipe(), p.toString());
        assertEquals(Station.FURNACE, ((Plan.Smelt) p.steps().getLast()).station(), p.toString());
    }

    @Test
    void charcoalPrefersNearbyStoveOverDistantFurnace() {
        var b = vanilla()
                .recipe("utilitarian:utility/charcoal_from_campfire", Station.STOVE, "charcoal", 1, 200, slots(LOGS, 1));
        var w = new World(b.build()).has("oak_log", 4);
        w.near.addAll(List.of(Station.FURNACE, Station.STOVE));
        w.stationDistances.put(Station.STOVE, 2.0);
        w.stationDistances.put(Station.FURNACE, 100.0);
        var p = w.plan("charcoal", 2);
        assertTrue(p.ok(), p.toString());
        assertInstanceOf(Plan.Craft.class, p.steps().getLast(), p.toString());
        assertEquals("utilitarian:utility/charcoal_from_campfire", ((Plan.Craft) p.steps().getLast()).recipe(), p.toString());
        assertEquals(Station.STOVE, ((Plan.Craft) p.steps().getLast()).station(), p.toString());
    }


    @Test
    void simpleBlocksBeatInstalledProductionLinesInEitherOrder() {
        for (Station simple : List.of(Station.HAND, Station.TABLE, Station.STONECUTTER, Station.FURNACE)) {
            for (Station machine : List.of(Station.CRUSHER, Station.MILL, Station.MIXER, Station.COMPACTOR,
                    Station.GRID, Station.DEPLOY_PRESS, Station.BLASTING)) {
                for (boolean first : List.of(true, false)) {
                    var b = vanilla();
                    if (first) b.recipe("machine", machine, "stone", 64, 0, slots("gravel", 1));
                    b.recipe("simple", simple, "stone", 1, 200, slots("cobblestone", 1));
                    if (!first) b.recipe("machine", machine, "stone", 64, 0, slots("gravel", 1));
                    var w = new World(b.build()).has("cobblestone", 1).has("gravel", 1).has("coal", 1);
                    w.near.addAll(List.of(machine, simple));
                    var p = w.prepare("stone", 1);
                    assertTrue(p.ok(), p.toString());
                    assertEquals("simple", p.steps().getLast() instanceof Plan.Craft c ? c.recipe()
                            : ((Plan.Smelt)p.steps().getLast()).recipe(), p.toString());
                }
            }
        }
    }

    @Test
    void crusherStillWorksWhenItIsTheOnlyRoute() {
        var b = vanilla().recipe("crush", Station.CRUSHER, "powder", 2, 0, slots("ore", 1));
        var w = new World(b.build()).has("ore", 1);
        assertEquals(List.of("create:crushing"), w.prepare("powder", 1).missing().getFirst().from());
        w.near.add(Station.CRUSHER);
        assertEquals(List.of(new Plan.Craft("crush", Station.CRUSHER, 1, "powder", 2)),
                w.prepare("powder", 1).steps());
    }

    @Test
    void chooseEnoughStockThenAvoidSurplus() {
        var b = vanilla().recipe("large", Station.HAND, "tiles", 8, 0, slots("clay", 1))
                .recipe("exact", Station.HAND, "tiles", 3, 0, slots("sand", 1));
        var w = new World(b.build()).has("clay", 1).has("sand", 1);
        assertEquals("exact", ((Plan.Craft)w.plan("tiles", 3).steps().getFirst()).recipe());
        assertEquals("large", ((Plan.Craft)w.plan("tiles", 8).steps().getFirst()).recipe());
        w.has("sand", 0).ore("sand", 10, 1, null, "sand");
        assertEquals("large", ((Plan.Craft)w.plan("tiles", 3).steps().getFirst()).recipe());
    }


    @Test
    void washingReservesInputsWithoutCountingAttemptsAsProduct() {
        var b=vanilla();
        b.recipe("wash",Station.CHANCE_WASH,"clay_ball",1,0,slots("sand",4));
        b.recipe("form",Station.HAND,"lump",1,0,slots("clay_ball",2));
        var w=new World(b.build()).has("sand",8);
        w.near.add(Station.CHANCE_WASH);
        var plan=w.prepare("lump",1);
        assertTrue(plan.ok(),plan.toString());
        assertEquals(List.of(new Plan.Craft("wash",Station.CHANCE_WASH,8,"clay_ball",2),
                new Plan.Craft("form",Station.HAND,1,"lump",1)),plan.steps());
        assertFalse(w.has("sand",7).prepare("lump",1).ok());
    }

    @Test
    void deployerNeedsInstalledEquipmentAndCountsWholeBatches() {
        var b = vanilla();
        b.recipeInfo("assemble","create:sequenced_assembly",Station.DEPLOYER,"mechanism",1,0,
            slots("sheet",1,"gear",5,"large",5,"nugget",5));
        b.recipe("controller",Station.HAND,"controller",1,0,slots("mechanism",1,"case",1));
        b.item("create:deployer");
        var w = new World(b.build()).has("create:deployer",1).has("sheet",2).has("gear",10)
            .has("large",10).has("nugget",10).has("case",2);
        var blocked = w.prepare("controller",2);
        assertEquals(Plan.Status.PREPARING, blocked.status());
        assertTrue(blocked.materials().contains(new Plan.Material("gear",10)));
        assertTrue(blocked.steps().isEmpty());
        w.near.add(Station.DEPLOYER);
        var plan = w.prepare("controller",2);
        assertTrue(plan.ok(),plan.toString());
        assertEquals(List.of(new Plan.Craft("assemble",Station.DEPLOYER,2,"mechanism",2),
            new Plan.Craft("controller",Station.HAND,2,"controller",2)),plan.steps());
        w.banned.add("assemble");
        assertEquals(Plan.Status.PREPARING,w.prepare("controller",2).status());
    }

    @Test
    void preparesIntermediateInputsAndIndependentSiblings() {
        var b=vanilla();
        b.recipeInfo("mix","create:mixing",null,"blend",2,0,slots("stick",3,"iron_ingot",1));
        b.recipe("mid",Station.HAND,"part",1,0,slots("blend",1,"cobblestone",1));
        b.recipe("end",Station.HAND,"device",1,0,slots("part",1,"birch_planks",1));
        var w=new World(b.build()).forest().has("wooden_pickaxe",1).has("iron_ingot",2)
                .has("birch_log",3).has("stick",2);
        w.held.add("wooden_pickaxe");
        var p=w.prepare("device",3);
        assertEquals(Plan.Status.PREPARING,p.status(),p.toString());
        assertTrue(p.materials().contains(new Plan.Material("stick",6)),p.toString());
        assertTrue(p.materials().contains(new Plan.Material("iron_ingot",2)));
        assertTrue(p.steps().stream().anyMatch(s -> s instanceof Plan.Gather g && g.item().equals("cobblestone") && g.count()==3));
        assertTrue(p.steps().stream().anyMatch(s -> s instanceof Plan.Craft c && c.item().equals("stick") && c.times()==1));
        assertTrue(p.steps().stream().noneMatch(s -> s instanceof Plan.Craft c && Set.of("device","part","blend").contains(c.item())));
    }

    @Test
    void unavailablePressPreparesOnlyWhatIsMissing() {
        var b=vanilla();
        b.recipeInfo("press","create:pressing",Station.PRESS,"plate",1,0,slots("oak_planks",3));
        var w=new World(b.build()).forest().has("oak_planks",2);
        var p=w.prepare("plate",2);
        assertEquals(Plan.Status.PREPARING,p.status());
        assertEquals(2,p.steps().size(),p.toString());
        assertEquals(1,((Plan.Gather)p.steps().getFirst()).count());
        assertEquals("oak_planks",((Plan.Craft)p.steps().getLast()).item());
        assertTrue(w.has("oak_planks",6).prepare("plate",2).steps().isEmpty());
    }

    @Test
    void machineCycleNeverProducesImaginaryParts() {
        var b=vanilla();
        b.recipeInfo("first","example:machine",null,"a",1,0,slots("b",1));
        b.recipeInfo("second","example:machine",null,"b",1,0,slots("a",1));
        var p=new World(b.build()).prepare("a",1);
        assertFalse(p.ok());
        assertTrue(p.steps().isEmpty());
    }

    @Test
    void pressOnlyWhenItSavesMaterialAndIsAvailable() {
        var b = vanilla();
        b.recipe("batch", Station.TABLE, "sheet", 3, 0, slots("iron_ingot", 3));
        b.recipe("single", Station.PRESS, "sheet", 1, 0, slots("iron_ingot", 1));
        b.item("create:depot");
        var w = new World(b.build()).has("iron_ingot", 6).has("create:depot", 1);
        w.near.add(Station.TABLE);
        assertEquals(Station.TABLE, ((Plan.Craft)w.plan("sheet", 2).steps().getFirst()).station());
        w.near.add(Station.PRESS);
        assertEquals(Station.PRESS, ((Plan.Craft)w.plan("sheet", 2).steps().getFirst()).station());
        assertEquals(Station.TABLE, ((Plan.Craft)w.plan("sheet", 3).steps().getFirst()).station());
        w.banned.add("single");
        assertEquals(Station.TABLE, ((Plan.Craft)w.plan("sheet", 2).steps().getFirst()).station());
    }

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

    // #14: a short supply of the nearest kind is used up before going further for another.
    @Test
    void aFewNearbyLogsCountTowardsAnyLog() {
        var near = new Plan.Gather("birch_log", 2, List.of("birch_log"));
        World w = new World(vanilla().build()).ore("birch_log", 2, 5, null, "birch_log").ore("oak_log", 60, 9, null, "oak_log");
        Plan sticks = w.plan("stick", 32); // 16 planks; the birch gives only eight
        assertTrue(sticks.ok(), sticks.toString());
        assertTrue(sticks.steps().contains(near), sticks.toString());
        assertTrue(sticks.steps().contains(new Plan.Gather("oak_log", 2, List.of("oak_log"))), sticks.toString());
        carryOut(w, sticks);

        w.has(FURNACE, 1).has("coal", 8);
        w.near.add(Station.FURNACE);
        Plan charcoal = w.plan("charcoal", 5); // the recipe takes the logs themselves
        assertTrue(charcoal.ok(), charcoal.toString());
        assertTrue(charcoal.steps().contains(near), charcoal.toString());
        assertTrue(charcoal.steps().contains(new Plan.Gather("oak_log", 3, List.of("oak_log"))), charcoal.toString());
        carryOut(w, charcoal);

        Plan exact = w.plan("oak_planks", 12); // one kind asked for stays that kind
        assertTrue(exact.ok(), exact.toString());
        assertTrue(exact.steps().stream().noneMatch(st -> st instanceof Plan.Gather g && g.item().equals("birch_log")), exact.toString());
    }

    private static final class World {
        final RecipeBook book;
        final Map<String, Integer> stock = new HashMap<>();
        final List<Planner.Source> sources = new ArrayList<>();
        final List<int[]> tools = new ArrayList<>();
        final Set<String> held = new java.util.HashSet<>(), banned = new java.util.HashSet<>();
        final Set<Station> near = new java.util.HashSet<>();
        final Map<Station, Double> stationDistances = new HashMap<>();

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

        Plan prepare(String goal,int n) {
            var s=new Int2IntOpenHashMap();
            stock.forEach((k,v)->s.put(book.id(k),v.intValue()));
            var h=new IntOpenHashSet();
            held.forEach(t->h.add(book.id(t)));
            return Planner.withPreparation(new Planner.Request(book,new int[]{book.id(goal)},n,s,h,sources,tools,near,stationDistances,banned,5_000_000),Set.of());
        }

        Plan plan(String goal, int n) {
            return plan(goal,n,Set.of());
        }

        Plan plan(String goal, int n, Set<String> ores) {
            Int2IntOpenHashMap s = new Int2IntOpenHashMap();
            stock.forEach((k, v) -> s.put(book.id(k), v.intValue()));
            IntOpenHashSet h = new IntOpenHashSet();
            held.forEach(t -> h.add(book.id(t)));
            return Planner.plan(new Planner.Request(book, new int[]{book.id(goal)}, n, s, h, sources, tools, near, stationDistances, banned, 5_000_000),ores);
        }
    }

    @Test
    void oneCraftedKnifeServesSeveralCuttingBatches() {
        var b = vanilla();
        b.recipe("knife", Station.HAND, "knife", 1, 0, slots("stick", 1, "flint", 1));
        b.recipe("cut", Station.CUTTING_BOARD, "leaf", 2, 0, slots("cabbage", 1, "knife", 1));
        var world = new World(b.build()).has("stick", 1).has("flint", 1).has("cabbage", 3);
        world.near.add(Station.CUTTING_BOARD);
        var plan = world.plan("leaf", 5);
        assertEquals(Plan.Status.OK, plan.status());
        assertEquals(2, plan.steps().size());
        assertEquals(1, ((Plan.Craft)plan.steps().getFirst()).times());
        assertEquals(3, ((Plan.Craft)plan.steps().getLast()).times());
    }

    @Test
    void wornKnifeIsReusableButCannotSupplyCraftingIngredients() {
        var b = vanilla();
        b.recipe("cut", Station.CUTTING_BOARD, "leaf", 2, 0, slots("cabbage", 1, "knife", 1));
        b.recipe("consume", Station.HAND, "scrap", 1, 0, slots("knife", 1));
        var world = new World(b.build()).has("cabbage", 2);
        world.near.add(Station.CUTTING_BOARD);
        world.held.add("knife");
        assertEquals(Plan.Status.OK, world.plan("leaf", 4).status());
        assertNotEquals(Plan.Status.OK, world.plan("scrap", 1).status());
    }

    /** Runs a plan in an imaginary inventory and checks that nothing is ever used that is not there. */
    private static Map<String, Integer> carryOut(World w, Plan p) {
        Map<String, Integer> inv = new HashMap<>(w.stock);
        Set<String> tools = new java.util.HashSet<>(w.held);
        for (Plan.Step s : p.steps()) {
            switch (s) {
                case Plan.Supply source -> inv.merge(source.item(), source.count(), Integer::sum);
                case Plan.Farm f -> inv.merge(f.item(), f.count(), Integer::sum);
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
    void harvestsOnlyMissingWheatForBread() {
        RecipeBook.Builder b = vanilla();
        b.recipe("bread", Station.TABLE, "bread", 1, 0, slots("wheat", 3));
        World w = new World(b.build()).has(TABLE, 1).has("wheat", 1).ore("wheat", 20, 120, null);
        Plan p = w.plan("bread", 1);
        assertTrue(p.ok());
        assertTrue(p.steps().contains(new Plan.Farm("wheat", 2)));
        assertEquals(1, carryOut(w,p).get("bread"));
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
    void storageSuppliesOnlyTheMissingIngredients() {
        World w = new World(vanilla().build()).has("iron_ingot", 2).has("stick", 2);
        w.near.add(Station.TABLE);
        w.sources.add(new Planner.Source(w.book.id("iron_ingot"), List.of(), 64, 0.01, -1, true));
        Plan p = w.plan("iron_pickaxe", 1);
        assertTrue(p.ok(), p.toString());
        assertEquals(new Plan.Supply("iron_ingot", 1), p.steps().getFirst());
        carryOut(w, p);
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

    // Modpack #382: with no ore in sight, a pack that smelts ore blocks must not send the NPC after deepslate.
    @Test
    void looksForStoneOreRatherThanDeepslate() {
        var b = vanilla().drop("deepslate_iron_ore","deepslate_iron_ore",1).drop("iron_ore","iron_ore",1);
        b.recipe("smelt",Station.FURNACE,"iron_ingot",1,200,slots(List.of("deepslate_iron_ore","iron_ore"),1));
        var w = new World(b.build()).has(FURNACE,1).has("coal",1);
        var ores = Set.of("iron_ore","deepslate_iron_ore");
        assertEquals("iron_ore",w.plan("iron_ingot",1,ores).missing().getFirst().item());
    }

    @Test
    void exploresForSmeltableLocalOreBeforeForeignRawMetal() {
        var b = vanilla().drop("pack:iron_ore","pack:iron_ore",1);
        b.recipe("pack:smelt",Station.FURNACE,"iron_ingot",1,200,slots("pack:iron_ore",1));
        var w = new World(b.build()).has(FURNACE,1).has("coal",1);
        var ores = Set.of("pack:iron_ore");
        assertEquals("pack:iron_ore",w.plan("iron_ingot",1,ores).missing().getFirst().item());
        assertEquals("raw_iron",w.plan("iron_ingot",1).missing().getFirst().item());
        assertTrue(w.has("raw_iron",1).plan("iron_ingot",1,ores).ok());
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
    void directGoalCombinesSourcesAndReportsOnlyTheShortfall() {
        World w = new World(vanilla().build()).ore("diamond", 2, 30, IRON_UP, "diamond_ore").has("iron_pickaxe", 1);
        w.held.add("iron_pickaxe");
        Plan shortfall = w.plan("diamond", 3);
        assertEquals(Plan.Status.MISSING, shortfall.status());
        assertEquals(1, shortfall.missing().get(0).count());
        w.ore("diamond", 2, 40, IRON_UP, "deepslate_diamond_ore");
        Plan combined = w.plan("diamond", 3);
        assertEquals(Plan.Status.OK, combined.status());
        assertEquals(3, combined.steps().stream().mapToInt(s -> ((Plan.Gather) s).count()).sum());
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
    void considersEveryRecipeNotJustTheFirst() {
        RecipeBook.Builder b = vanilla();
        b.recipeInfo("mod:press_widget", "create:pressing", null, "widget", 1, 0, slots("iron_ingot", 1));
        b.recipe("widget_from_planks", Station.HAND, "widget", 1, 0, slots(PLANKS, 1));
        World w = new World(b.build()).forest().has("iron_ingot", 5);
        Plan p = w.plan("widget", 1);
        assertTrue(p.ok(), p.toString());
        assertTrue(p.steps().stream().anyMatch(s -> s instanceof Plan.Craft c && c.recipe().equals("widget_from_planks")), p.steps().toString());
        carryOut(w, p);
    }

    @Test
    void triesAnotherRecipeWhenTheCheaperOneNeedsSomethingUnobtainable() {
        RecipeBook.Builder b = vanilla();
        b.recipeInfo("mod:press_gadget_gear", "create:pressing", null, "phantom_gear", 1, 0, slots("iron_ingot", 1));
        b.recipe("gadget_from_gear", Station.TABLE, "gadget", 1, 0, slots("phantom_gear", 1, "stick", 1));
        b.recipe("gadget_from_planks", Station.HAND, "gadget", 1, 0, slots(PLANKS, 3));
        World w = new World(b.build()).forest().has("iron_ingot", 5).has("stick", 5);
        Plan p = w.plan("gadget", 1);
        assertTrue(p.ok(), p.toString());
        assertTrue(p.steps().stream().noneMatch(s -> s instanceof Plan.Craft c && c.recipe().equals("gadget_from_gear")), p.steps().toString());
        assertTrue(p.steps().stream().anyMatch(s -> s instanceof Plan.Craft c && c.recipe().equals("gadget_from_planks")), p.steps().toString());
        carryOut(w, p);
    }

    @Test
    void triesAnotherRecipeWhenTheFirstRunsOutOfStock() {
        RecipeBook.Builder b = vanilla();
        b.recipe("gadget_from_gem", Station.HAND, "gadget", 1, 0, slots("rare_gem", 1));
        b.recipe("gadget_from_planks", Station.HAND, "gadget", 1, 0, slots(PLANKS, 3));
        World w = new World(b.build()).forest().has("rare_gem", 1);
        Plan p = w.plan("gadget", 2);
        assertTrue(p.ok(), p.toString());
        assertTrue(p.steps().stream().anyMatch(s -> s instanceof Plan.Craft c && c.recipe().equals("gadget_from_planks")), p.steps().toString());
        carryOut(w, p);
    }

    @Test
    void missingMachineListsEveryMachineRecipe() {
        RecipeBook book = vanilla().machine("machine_only", "create:crushing").machine("machine_only", "create_dragons_plus:ending").build();
        Plan p = new World(book).forest().plan("machine_only", 1);
        assertEquals(Plan.Status.MISSING, p.status());
        assertEquals(List.of(new Plan.Missing("machine_only", 1, Plan.Why.MACHINE, List.of("create:crushing", "create_dragons_plus:ending"))), p.missing());
    }

    @Test
    void missingCraftableItemReportsItsMissingMaterialNotMachineTypes() {
        RecipeBook.Builder b = vanilla();
        b.machine("orb", "create:crushing");
        b.recipe("orb_recipe", Station.TABLE, "orb", 1, 0, slots("unobtainable_gem", 1));
        World w = new World(b.build()).forest();
        Plan p = w.plan("orb", 1);
        assertEquals(Plan.Status.MISSING, p.status());
        assertEquals(List.of(new Plan.Missing("unobtainable_gem", 1, Plan.Why.UNKNOWN, List.of())), p.missing());
    }

    @Test
    void keepsFullDataForModdedRecipeTypes() {
        RecipeBook book = new RecipeBook.Builder()
            .recipeInfo("theurgy:incubation/blaze_rod", "theurgy:incubation", null, "blaze_rod", 1, 0, slots("blaze_powder", 4))
            .build();
        int blaze = book.id("blaze_rod");
        assertFalse(book.made(blaze));
        assertEquals(Set.of("theurgy:incubation"), book.machines(blaze));
        List<RecipeBook.RecipeInfo> all = book.allRecipes(blaze);
        assertEquals(1, all.size());
        RecipeBook.RecipeInfo info = all.get(0);
        assertEquals("theurgy:incubation/blaze_rod", info.id());
        assertEquals("theurgy:incubation", info.type());
        assertNull(info.station());
        assertEquals(blaze, info.output());
        assertEquals(1, info.count());
        assertEquals(1, info.sets().length);
        assertEquals(4, info.counts()[0]);
        assertEquals(List.of("blaze_powder"), book.options(info.sets()[0]));
        Plan p = new World(book).plan("blaze_rod", 1);
        assertEquals(Plan.Status.MISSING, p.status());
        assertEquals(List.of(new Plan.Missing("blaze_rod", 1, Plan.Why.MACHINE, List.of("theurgy:incubation"))), p.missing());
    }

    @Test
    void emptyToolPredicateWinsOverFallback() {
        LootReader ore = LootReader.read(JsonParser.parseString("""
            {"pools":[{"entries":[{"type":"alternatives","children":[
              {"type":"item","conditions":[{"condition":"match_tool","predicate":{}}],"name":"iron_ore"},
              {"type":"item","name":"crushed_raw_iron"}]}]}]}"""));
        assertEquals(Map.of("", Map.of("iron_ore", 1.0)), ore.byState);
    }

    @Test
    void readsLootTables() {
        LootReader ore = LootReader.read(JsonParser.parseString("""
            {"pools":[{"rolls":1.0,"entries":[{"type":"minecraft:alternatives","children":[
              {"type":"minecraft:item","conditions":[{"condition":"minecraft:match_tool","predicate":{"predicates":{"minecraft:enchantments":[{"enchantments":"minecraft:silk_touch","levels":{"min":1}}]}}}],"name":"iron_ore"},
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
