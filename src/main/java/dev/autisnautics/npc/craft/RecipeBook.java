package dev.autisnautics.npc.craft;

import it.unimi.dsi.fastutil.ints.IntArrayList;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything the {@link Planner} knows about making things, as plain numbers and ids: no game objects, never
 * changed once built, so it can be read from any thread (or sent to another machine).
 * <p>
 * Equal ingredient option lists are stored once. A pack has tens of thousands of recipes but only a few thousand
 * different "any planks"-like lists, so the planner handles each list once instead of once per recipe.
 */
public final class RecipeBook {
    /** Where a recipe is made. Only these are supported; all else is listed under {@link #machines}. */
    public enum Station {
        HAND(null, 0), TABLE("minecraft:crafting_table", 0), FURNACE("minecraft:furnace", 1),
        BLAST_FURNACE("minecraft:blast_furnace", 2), SMOKER("minecraft:smoker", 2);

        /** The item that is placed to get one. */
        @Nullable public final String item;
        /** Furnaces: how much faster than a plain furnace it burns its fuel. */
        public final int burnRate;

        Station(@Nullable String item, int burnRate) {
            this.item = item;
            this.burnRate = burnRate;
        }

        public boolean smelts() {
            return burnRate > 0;
        }
    }

    public record Recipe(String id, Station station, int output, int count, int[] sets, int[] counts, int cookTicks) {}

    /** Breaking {@code block} (an id, or "id[prop=value]") gives this many of the item on average. */
    public record Drop(String block, int item, double perBlock) {}

    final String[] items;
    private final Map<String, Integer> ids;
    final int[][] sets;
    final Recipe[] recipes;
    final int[][] setsOf;       // item -> the sets it is in
    final int[][] recipesUsing; // set -> recipes
    final int[] fuel;           // item -> burn ticks, 0 = not used as fuel
    final boolean[] made;       // item -> a supported recipe makes it
    private final Map<Integer, Set<String>> machines;
    private final Map<Integer, List<Drop>> dropsOf;
    private final Map<String, List<Drop>> dropsFrom;

    private RecipeBook(Builder b) {
        items = b.items.toArray(new String[0]);
        ids = Map.copyOf(b.ids);
        sets = b.sets.toArray(new int[0][]);
        recipes = b.recipes.toArray(new Recipe[0]);
        fuel = Arrays.copyOf(b.fuel.elements(), items.length);
        for (int i = b.fuel.size(); i < fuel.length; i++) fuel[i] = 0;
        made = new boolean[items.length];
        IntArrayList[] so = new IntArrayList[items.length];
        for (int s = 0; s < sets.length; s++) for (int i : sets[s]) (so[i] == null ? so[i] = new IntArrayList(2) : so[i]).add(s);
        setsOf = freeze(so);
        IntArrayList[] ru = new IntArrayList[sets.length];
        for (int r = 0; r < recipes.length; r++) {
            made[recipes[r].output] = true;
            for (int s : recipes[r].sets) (ru[s] == null ? ru[s] = new IntArrayList(2) : ru[s]).add(r);
        }
        recipesUsing = freeze(ru);
        machines = b.machines;
        dropsOf = new HashMap<>();
        dropsFrom = new HashMap<>();
        for (Drop d : b.drops) {
            dropsOf.computeIfAbsent(d.item, k -> new ArrayList<>(1)).add(d);
            dropsFrom.computeIfAbsent(blockId(d.block), k -> new ArrayList<>(1)).add(d);
        }
    }

    private static int[][] freeze(IntArrayList[] in) {
        int[][] out = new int[in.length][];
        for (int i = 0; i < in.length; i++) out[i] = in[i] == null ? new int[0] : in[i].toIntArray();
        return out;
    }

    /** "minecraft:wheat[age=7]" -> "minecraft:wheat" */
    public static String blockId(String spec) {
        int i = spec.indexOf('[');
        return i < 0 ? spec : spec.substring(0, i);
    }

    public int id(String item) {
        return ids.getOrDefault(item, -1);
    }

    public String item(int id) {
        return items[id];
    }

    public int itemCount() {
        return items.length;
    }

    public int recipeCount() {
        return recipes.length;
    }

    public int setCount() {
        return sets.length;
    }

    public boolean made(int item) {
        return made[item];
    }

    /** Recipe types that make the item but that bots cannot work, e.g. "create:mixing". */
    public Set<String> machines(int item) {
        return machines.getOrDefault(item, Set.of());
    }

    public List<Drop> dropsOf(int item) {
        return dropsOf.getOrDefault(item, List.of());
    }

    public List<Drop> dropsFrom(String blockId) {
        return dropsFrom.getOrDefault(blockId, List.of());
    }

    public static final class Builder {
        private final List<String> items = new ArrayList<>();
        private final Map<String, Integer> ids = new HashMap<>();
        private final List<int[]> sets = new ArrayList<>();
        private final Map<IntArrayList, Integer> setIds = new HashMap<>();
        private final List<Recipe> recipes = new ArrayList<>();
        private final IntArrayList fuel = new IntArrayList();
        private final Map<Integer, Set<String>> machines = new HashMap<>();
        private final List<Drop> drops = new ArrayList<>();

        public int item(String id) {
            return ids.computeIfAbsent(id, k -> {
                items.add(k);
                return items.size() - 1;
            });
        }

        /** @param slots one list of options per used grid slot */
        public Builder recipe(String id, Station station, String output, int count, int cookTicks, List<List<String>> slots) {
            Map<Integer, Integer> need = new java.util.LinkedHashMap<>();
            for (List<String> options : slots) {
                int[] a = options.stream().mapToInt(this::item).sorted().distinct().toArray();
                if (a.length == 0) return this; // nothing fits: cannot be made
                Integer set = setIds.computeIfAbsent(new IntArrayList(a), k -> {
                    sets.add(a);
                    return sets.size() - 1;
                });
                need.merge(set, 1, Integer::sum);
            }
            if (need.isEmpty() || count <= 0) return this;
            recipes.add(new Recipe(id, station, item(output), count, need.keySet().stream().mapToInt(i -> i).toArray(),
                need.values().stream().mapToInt(i -> i).toArray(), cookTicks));
            return this;
        }

        public Builder machine(String output, String type) {
            machines.computeIfAbsent(item(output), k -> new LinkedHashSet<>(2)).add(type);
            return this;
        }

        public Builder fuel(String id, int burnTicks) {
            int i = item(id);
            while (fuel.size() <= i) fuel.add(0);
            fuel.set(i, burnTicks);
            return this;
        }

        public Builder drop(String block, String item, double perBlock) {
            if (perBlock > 0) drops.add(new Drop(block, item(item), perBlock));
            return this;
        }

        public RecipeBook build() {
            return new RecipeBook(this);
        }
    }
}
