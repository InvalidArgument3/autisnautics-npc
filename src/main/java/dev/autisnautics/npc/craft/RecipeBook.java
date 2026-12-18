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
        BLAST_FURNACE("minecraft:blast_furnace", 2), SMOKER("minecraft:smoker", 2), COOKING_POT("farmersdelight:cooking_pot", 0),
        CUTTING_BOARD("farmersdelight:cutting_board", 0), PRESS("create:depot", 0), MILL("create:millstone", 0),
        STONECUTTER("minecraft:stonecutter", 0), SMITHING("minecraft:smithing_table", 0);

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

    /**
     * Any recipe the game has, including ones bots cannot work and ones whose ingredients could not be resolved to
     * plain items. {@code station} is null when the planner cannot carry the recipe out.
     */
    public record RecipeInfo(String id, String type, @Nullable Station station, int output, int count, int[] sets, int[] counts) {}

    /** Breaking {@code block} (an id, or "id[prop=value]") gives this many of the item on average. */
    public record Drop(String block, int item, double perBlock) {}

    final String[] items;
    private final Map<String, Integer> ids;
    final int[][] sets;
    final Recipe[] recipes;
    final RecipeInfo[] infos;
    final int[][] infoOf;       // item -> all recipes that make it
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
        infos = b.infos.toArray(new RecipeInfo[0]);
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
        IntArrayList[] io = new IntArrayList[items.length];
        for (int i = 0; i < infos.length; i++) {
            int o = infos[i].output();
            (io[o] == null ? io[o] = new IntArrayList(2) : io[o]).add(i);
        }
        infoOf = freeze(io);
        machines = new HashMap<>();
        b.machines.forEach((k, v) -> machines.computeIfAbsent(k, x -> new LinkedHashSet<>(2)).addAll(v));
        for (RecipeInfo info : infos) {
            if (info.station() != null) continue;
            String key = workableType(info.type()) ? info.id() : info.type();
            machines.computeIfAbsent(info.output(), x -> new LinkedHashSet<>(2)).add(key);
        }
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

    private static boolean workableType(String type) {
        return type.equals("minecraft:crafting") || type.equals("minecraft:smelting")
            || type.equals("minecraft:blasting") || type.equals("minecraft:smoking");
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

    public int infoCount() {
        return infos.length;
    }

    /** Every recipe that makes the item, workable or not, with its resolved plain ingredient options. */
    public List<RecipeInfo> allRecipes(int item) {
        RecipeInfo[] out = new RecipeInfo[infoOf[item].length];
        for (int i = 0; i < out.length; i++) out[i] = infos[infoOf[item][i]];
        return List.of(out);
    }

    /** The item ids accepted by an ingredient set of a recipe. */
    public List<String> options(int set) {
        return Arrays.stream(sets[set]).mapToObj(i -> items[i]).toList();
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
        private final List<RecipeInfo> infos = new ArrayList<>();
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
            return add(id, defaultType(station), station, output, count, cookTicks, slots, false);
        }

        /**
         * Records any recipe, including modded machine types and recipes whose ingredients could not be fully resolved
         * to plain items. A supported recipe becomes usable by the planner; all are kept for inspection.
         */
        public Builder recipeInfo(String id, String type, @Nullable Station station, String output, int count, int cookTicks, List<List<String>> slots) {
            return add(id, type, station, output, count, cookTicks, slots, true);
        }

        private Builder add(String id, String type, @Nullable Station station, String output, int count, int cookTicks,
                            List<List<String>> slots, boolean keepIncomplete) {
            Map<Integer, Integer> need = new java.util.LinkedHashMap<>();
            boolean complete = station != null && count > 0 && !slots.isEmpty();
            for (List<String> options : slots) {
                int[] a = options.stream().mapToInt(this::item).sorted().distinct().toArray();
                if (a.length == 0) {
                    complete = false;
                    if (!keepIncomplete) return this; // nothing fits: cannot be made
                    continue;
                }
                Integer set = setIds.computeIfAbsent(new IntArrayList(a), k -> {
                    sets.add(a);
                    return sets.size() - 1;
                });
                need.merge(set, 1, Integer::sum);
            }
            // Cutting recipes have a single input and a separate reusable tool.
            if (need.isEmpty() || station == Station.CUTTING_BOARD && need.size() != 2) complete = false;
            if (!complete && !keepIncomplete) return this;
            int out = item(output);
            int[] ss = need.keySet().stream().mapToInt(i -> i).toArray();
            int[] cc = need.values().stream().mapToInt(i -> i).toArray();
            if (complete) recipes.add(new Recipe(id, station, out, count, ss, cc, cookTicks));
            infos.add(new RecipeInfo(id, type, complete ? station : null, out, count, ss, cc));
            return this;
        }

        private static String defaultType(Station station) {
            return switch (station) {
                case HAND, TABLE -> "minecraft:crafting";
                case FURNACE -> "minecraft:smelting";
                case BLAST_FURNACE -> "minecraft:blasting";
                case SMOKER -> "minecraft:smoking";
                case STONECUTTER -> "minecraft:stonecutting";
                case SMITHING -> "minecraft:smithing";
                case MILL -> "create:milling";
                case PRESS -> "create:pressing";
                case CUTTING_BOARD -> "farmersdelight:cutting";
                case COOKING_POT -> "farmersdelight:cooking";
            };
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
