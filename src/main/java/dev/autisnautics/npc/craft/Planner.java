package dev.autisnautics.npc.craft;

import dev.autisnautics.npc.craft.RecipeBook.Recipe;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Works out how to make an item from what a bot has, can dig up nearby, craft and smelt. Pure computation on a
 * {@link Request}; runs on a worker thread.
 * <p>
 * First it finds the cheapest way to get each item, spreading out from what is at hand: an item is settled once, and
 * a recipe counts only when all its ingredients are settled (Knuth's generalisation of Dijkstra's algorithm). Recipe
 * cycles (ingot, block, ingot) can therefore never be followed, a tag is settled by its cheapest option, and the work
 * is bounded by the size of the recipe book whatever is asked for. Then it walks back from the goal with real
 * amounts. When something at hand turns out not to be enough, it is ruled out as a source and the search is
 * repeated, a bounded number of times.
 */
public final class Planner {
    private static final int MAX_ROUNDS = 24, MAX_STEPS = 400, MAX_DEPTH = 100;
    static final double WALK_SPEED = 4.3;
    private static final double MISSING = 1.0e6, IN_STOCK = 0.001;

    /**
     * A way to dig up an item.
     *
     * @param supply how many can be had in all
     * @param cost   effort for one
     * @param tools  index into {@link Request#toolSets} of the tools that work, -1 for bare hands
     */
    public record Source(int item, List<String> blocks, int supply, double cost, int tools, boolean storage) {
        public Source(int item, List<String> blocks, int supply, double cost, int tools) {
            this(item, blocks, supply, cost, tools, false);
        }
    }

    /**
     * @param goal             make any of these items
     * @param stock            plain items at hand that may be used up
     * @param tools            usable tools at hand
     * @param near             stations standing nearby
     * @param stationDistances straight-line distance in blocks to the nearest known station of each kind
     * @param stationPenalties temporary per-station penalties in estimated wall-clock seconds ({@link Double#POSITIVE_INFINITY} skips the station)
     * @param banned           recipes that were tried and did not work
     */
    public record Request(RecipeBook book, int[] goal, int count, Int2IntMap stock, IntSet tools, List<Source> sources,
                          List<int[]> toolSets, Set<Station> near, Map<Station, Double> stationDistances,
                          Map<Station, Double> stationPenalties, Set<String> banned, long maxMicros,
                          Map<Integer, List<Integer>> toolLife) {
        public Request(RecipeBook book, int[] goal, int count, Int2IntMap stock, IntSet tools, List<Source> sources,
                       List<int[]> toolSets, Set<Station> near, Map<Station, Double> stationDistances,
                       Map<Station, Double> stationPenalties, Set<String> banned, long maxMicros) {
            this(book, goal, count, stock, tools, sources, toolSets, near, stationDistances, stationPenalties, banned, maxMicros, Map.of());
        }

        public Request(RecipeBook book, int[] goal, int count, Int2IntMap stock, IntSet tools, List<Source> sources,
                       List<int[]> toolSets, Set<Station> near, Map<Station, Double> stationDistances,
                       Set<String> banned, long maxMicros) {
            this(book, goal, count, stock, tools, sources, toolSets, near, stationDistances, Map.of(), banned, maxMicros);
        }
        public Request(RecipeBook book, int[] goal, int count, Int2IntMap stock, IntSet tools, List<Source> sources,
                       List<int[]> toolSets, Set<Station> near, Set<String> banned, long maxMicros) {
            this(book, goal, count, stock, tools, sources, toolSets, near, Map.of(), Map.of(), banned, maxMicros);
        }
    }

    private enum Assume { NOTHING, LEAVES, ANYTHING, PREPARE }
    private enum Way { NONE, STOCK, MINE, RECIPE, MISSING }

    private final Request q;
    private final RecipeBook book;
    private final long start = System.nanoTime();

    // sets: the book's ingredient lists, then one per station, the fuels, and the request's tool sets
    private final int stationBase, fuelSet, toolBase, setTotal;
    private final int[][] extraSets;
    private final Int2ObjectLists extraOf = new Int2ObjectLists();

    private final IntSet noStock = new IntOpenHashSet(); // has run out in an earlier round
    private final IntSet noMine = new IntOpenHashSet();

    // per round
    private double[] cost, setCost;
    private Way[] way;
    private int[] via, setBest, left, craftDepth;
    private boolean[] settled;

    private final Set<String> nativeOres;

    private Planner(Request q, Set<String> nativeOres) {
        this.nativeOres = nativeOres;
        this.q = q;
        this.book = q.book;
        stationBase = book.sets.length;
        fuelSet = stationBase + Station.values().length;
        toolBase = fuelSet + 1;
        setTotal = toolBase + q.toolSets.size();
        extraSets = new int[setTotal - stationBase][];
        for (Station s : Station.values()) {
            // Loose machines cannot supply their own power or heat.
            int i = s.item == null || s.installedOnly() ? -1 : book.id(s.item);
            extraSets[s.ordinal()] = i < 0 ? new int[0] : new int[]{i};
            if(s==Station.POLISH && book.id("create:red_sand_paper")>=0)
                extraSets[s.ordinal()]=java.util.stream.IntStream.of(i,book.id("create:red_sand_paper")).filter(v->v>=0).toArray();
        }
        IntArrayList fuels = new IntArrayList();
        for (int i = 0; i < book.fuel.length; i++) if (book.fuel[i] > 0) fuels.add(i);
        extraSets[fuelSet - stationBase] = fuels.toIntArray();
        for (int i = 0; i < q.toolSets.size(); i++) extraSets[toolBase - stationBase + i] = q.toolSets.get(i);
        for (int s = 0; s < extraSets.length; s++) for (int i : extraSets[s]) extraOf.add(i, stationBase + s);
        for (int g : q.goal) noStock.add(g); // asked for more of it, not for the ones it has
    }

    public static Plan plan(Request q) {
        return plan(q,Set.of());
    }

    static Plan plan(Request q, Set<String> nativeOres) {
        return new Planner(q,nativeOres).run();
    }

    /** A second pass for blocked orders. Never execute the speculative steps of a MISSING plan. */
    static Plan withPreparation(Request q, Set<String> nativeOres) {
        Planner planner = new Planner(q,nativeOres);
        Plan normal = planner.run();
        if (normal.status()!=Plan.Status.MISSING || q.goal.length!=1) return normal;
        if (!normal.missing().isEmpty() && normal.missing().stream().allMatch(m->m.why()==Plan.Why.NOT_NEARBY)
                && q.book.allRecipes(q.goal[0]).stream().anyMatch(r->!planner.unavailable(r))) return normal;
        return planner.prepare(normal);
    }

    private boolean preparing;

    private boolean unavailable(RecipeBook.RecipeInfo r) {
        Station s=r.station();
        return s==null || q.banned.contains(r.id())
            || s.installedOnly() && !q.near.contains(s);
    }

    private Plan prepare(Plan normal) {
        preparing=true;
        int goal=q.goal[0];
        noMine.clear();
        noStock.clear();
        noStock.add(goal);
        for (int round=0;round<MAX_ROUNDS;round++) {
            if (search(Assume.PREPARE)==-2) return normal;
            Build b=new Build(round==MAX_ROUNDS-1);
            b.make(goal,q.count,0);
            if (b.tooBig) return normal;
            if (b.again) continue;
            if (b.missing.isEmpty() || b.blocked.isEmpty())
                return normal;
            if (b.steps.isEmpty() && b.materials.isEmpty()) return normal;
            var materials=b.materials.entrySet().stream().map(e->new Plan.Material(book.items[e.getKey()],e.getValue())).toList();
            return new Plan(Plan.Status.PREPARING,book.items[goal],b.steps(),b.missing(),
                (System.nanoTime()-start)/1000,materials);
        }
        return normal;
    }

    private Plan run() {
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int goal = search(Assume.NOTHING);
            if (goal == -2) return tooComplex();
            if (goal < 0) break;
            Build b = new Build(false);
            b.make(goal, q.count, 0);
            if (b.tooBig) return tooComplex();
            if (!b.again) return result(Plan.Status.OK, goal, b.steps(), List.of());
        }
        // cannot be done: what is the least that would have to be added? First things that have to be found, then anything
        for (Assume assume : new Assume[]{Assume.LEAVES, Assume.ANYTHING}) {
            noMine.clear();
            noStock.clear();
            for (int g : q.goal) noStock.add(g);
            for (int round = 0; round < MAX_ROUNDS; round++) {
                int goal = search(assume);
                if (goal == -2) return tooComplex();
                if (goal < 0) break;
                Build b = new Build(round == MAX_ROUNDS - 1);
                b.make(goal, q.count, 0);
                if (b.tooBig) return tooComplex();
                if (b.again) continue;
                return result(b.missing.isEmpty() ? Plan.Status.OK : Plan.Status.MISSING, goal, b.steps(), b.missing());
            }
        }
        int g = q.goal.length == 0 ? -1 : q.goal[0];
        return result(Plan.Status.MISSING, g, List.of(), g < 0 ? List.of() : List.of(missing(g, q.count)));
    }

    private Plan tooComplex() {
        return result(Plan.Status.TOO_COMPLEX, q.goal[0], List.of(), List.of());
    }

    private Plan result(Plan.Status s, int goal, List<Plan.Step> steps, List<Plan.Missing> missing) {
        double est = goal >= 0 && cost != null && goal < cost.length && Double.isFinite(cost[goal]) && cost[goal] < MISSING
                ? cost[goal] * Math.max(1, q.count) : 0.0;
        return new Plan(s, goal < 0 ? "" : book.items[goal], steps, missing, (System.nanoTime() - start) / 1000, List.of(), est);
    }

    // ------------------------------------------------------------------ cheapest way to each item

    private record Entry(double cost, int item) implements Comparable<Entry> {
        @Override
        public int compareTo(Entry o) {
            int c = Double.compare(cost, o.cost);
            return c != 0 ? c : Integer.compare(item, o.item);
        }
    }

    /** Settles items until one of the goals is. Returns it, -1 if none can be, -2 if out of time. */
    private int search(Assume assume) {
        int n = book.items.length;
        cost = new double[n];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        way = new Way[n];
        Arrays.fill(way, Way.NONE);
        via = new int[n];
        craftDepth = new int[n];
        settled = new boolean[n];
        setBest = new int[setTotal];
        Arrays.fill(setBest, -1);
        setCost = new double[setTotal];
        left = new int[book.recipes.length];
        PriorityQueue<Entry> queue = new PriorityQueue<>();

        IntArrayList done = new IntArrayList();
        for (int r = 0; r < left.length; r++) {
            Station st = book.recipes[r].station();
            left[r] = book.recipes[r].sets().length + (st == Station.HAND ? 0 : 1) + (st.smelts() ? 1 : 0);
            if (st == Station.CUTTING_BOARD && hasBoardTool(book.recipes[r], q.tools)) left[r]--;
            if (!q.banned.isEmpty() && q.banned.contains(book.recipes[r].id())) left[r] = Integer.MAX_VALUE;
            if (!q.stationPenalties.isEmpty() && Double.isInfinite(stationPenalty(st))) left[r] = Integer.MAX_VALUE;
        }
        for (Station st : q.near) done.add(stationBase + st.ordinal());
        for (int i = 0; i < q.toolSets.size(); i++) {
            for (int t : q.toolSets.get(i)) if (q.tools.contains(t)) { done.add(toolBase + i); break; }
        }
        q.toolLife.forEach((item, life) -> {
            if (!life.isEmpty() && !noStock.contains(item.intValue())) offer(queue, item, IN_STOCK, Way.STOCK, 0);
        });
        for (Int2IntMap.Entry e : q.stock.int2IntEntrySet()) {
            if (e.getIntValue() > 0 && !noStock.contains(e.getIntKey())) offer(queue, e.getIntKey(), IN_STOCK, Way.STOCK, 0);
        }
        for (int i = 0; i < q.sources.size(); i++) if (q.sources.get(i).tools < 0) offerSource(queue, i);
        if (assume != Assume.NOTHING) {
            IntSet asked = new IntOpenHashSet(q.goal); // "you lack the thing itself" explains nothing
            for (int i = 0; i < n; i++) {
                if (assume==Assume.PREPARE) {
                    // Prefer expanding a supported parent over an unrelated machine alternative.
                    if (leaf(i) || book.allRecipes(i).stream().allMatch(Planner.this::unavailable))
                        offer(queue,i,missingCost(i),Way.MISSING,0);
                    else if (!book.machines(i).isEmpty())
                        offer(queue,i,1000*MISSING,Way.MISSING,0);
                } else if (!asked.contains(i) && (assume == Assume.ANYTHING || leaf(i))) offer(queue, i, missingCost(i), Way.MISSING, 0);
            }
        }
        for (int s : done) settleSet(queue, s, -1, 0);

        IntSet goals = new IntOpenHashSet(q.goal);
        int polled = 0;
        while (!queue.isEmpty()) {
            Entry e = queue.poll();
            if (settled[e.item]) continue;
            settled[e.item] = true;
            if (assume!=Assume.PREPARE && goals.contains(e.item)) return e.item;
            if ((++polled & 255) == 0 && (System.nanoTime() - start) / 1000 > q.maxMicros) return -2;
            for (int s : book.setsOf[e.item]) if (setBest[s] < 0) settleSet(queue, s, e.item, cost[e.item]);
            for (int s : extraOf.get(e.item)) if (setBest[s] < 0) settleSet(queue, s, e.item, cost[e.item]);
        }
        // No alternative recipe or source. Count the portions we can gather before reporting a shortage.
        if (assume == Assume.ANYTHING) {
            for (int i : noMine) {
                Source src = q.sources.get(i);
                if (goals.contains(src.item) && (src.tools < 0 || setBest[toolBase + src.tools] >= 0)) {
                    way[src.item] = Way.MISSING;
                    return src.item;
                }
            }
        }
        return -1;
    }

    /** Of the things to be told they lack, people would rather hear one that can be had somehow. */
    private double missingCost(int i) {
        // A pack can replace raw metal drops with smeltable ore blocks.
        // Prefer a local stone type only after stock and nearby sources have failed.
        // Deepslate kinds cost a little more, or whichever was registered first would be looked for.
        if (nativeOres.contains(book.items[i]) && !craftedNormally(i)) return (book.items[i].contains("deepslate") ? 0.95 : 0.9) * MISSING;
        if (!craftedNormally(i)) return MISSING;
        if (!book.machines(i).isEmpty()) return 1.2 * MISSING;
        return !book.dropsOf(i).isEmpty() ? 12 * MISSING // only found as itself: perhaps a natural block, perhaps the storage block of an unknown metal
            : book.made[i] ? 2 * MISSING : 20 * MISSING;
    }

    /** Something that can only be assumed: it has no recipe, or is meant to be dug up. */
    private boolean leaf(int i) {
        return !book.made[i] || !book.dropsOf(i).isEmpty() && !craftedNormally(i);
    }

    /** Blocks drop themselves, but a chest is crafted, not dug up. Ores and the like are found under another block. */
    private boolean craftedNormally(int i) {
        for (RecipeBook.Drop d : book.dropsOf(i)) if (!d.block().equals(book.items[i]) || nativeOres.contains(book.items[i])) return false;
        return true;
    }

    private void offer(PriorityQueue<Entry> queue, int item, double c, Way w, int v) {
        offer(queue, item, c, w, v, 0);
    }

    private void offer(PriorityQueue<Entry> queue, int item, double c, Way w, int v, int depth) {
        if (settled[item] || c > cost[item]) return;
        if (c == cost[item]) {
            if (w != Way.RECIPE || way[item] != Way.RECIPE) return;
            Recipe candidate = book.recipes[v], current = book.recipes[via[item]];
            int cmp = Integer.compare(depth, craftDepth[item]);
            int n = requested(item);
            if (cmp == 0) cmp = Integer.compare(surplus(n, candidate.count()), surplus(n, current.count()));
            if (cmp == 0) cmp = candidate.id().compareTo(current.id());
            if (cmp >= 0) return;
        }
        craftDepth[item] = depth;
        cost[item] = c;
        way[item] = w;
        via[item] = v;
        queue.add(new Entry(c, item));
    }

    private void offerSource(PriorityQueue<Entry> queue, int i) {
        Source s = q.sources.get(i);
        if (noMine.contains(i)) return;
        offer(queue, s.item, s.cost + (s.tools < 0 ? 0 : 0.25 * setCost[toolBase + s.tools]), Way.MINE, i);
    }

    /** @param best the option that settled it, -1 if it is simply there */
    private void settleSet(PriorityQueue<Entry> queue, int set, int best, double c) {
        setBest[set] = best < 0 ? Integer.MAX_VALUE : best;
        setCost[set] = c;
        if (set < stationBase) {
            for (int r : book.recipesUsing[set]) {
                Recipe rec = book.recipes[r];
                if (rec.station() == Station.CUTTING_BOARD && rec.sets()[1] == set && hasBoardTool(rec, q.tools)) continue;
                ingredientReady(queue, r);
            }
        } else if (set >= toolBase) {
            for (int i = 0; i < q.sources.size(); i++) if (q.sources.get(i).tools == set - toolBase) offerSource(queue, i);
        } else { // a station or fuel: few of these, so just look through the recipes
            for (int r = 0; r < book.recipes.length; r++) {
                Station st = book.recipes[r].station();
                if (set == fuelSet ? st.smelts() : st.ordinal() == set - stationBase && st != Station.HAND) ingredientReady(queue, r);
            }
        }
    }

    private boolean hasBoardTool(Recipe recipe, IntSet tools) {
        for (int option : book.sets[recipe.sets()[1]]) if (tools.contains(option)) return true;
        return false;
    }

    private static boolean contains(int[] options, int item) {
        for (int option : options) if (option == item) return true;
        return false;
    }

    // Unified station cost model in estimated wall-clock seconds.
    // All stations (vanilla, Farmer's Delight, Create, etc.) use the same equation.
    private static double stationCost(@Nullable Station station) {
        return StationProfile.of(station).setupSeconds();
    }

    private double stationTravelCost(@Nullable Station station) {
        if (station == null || station == Station.HAND || q.stationDistances.isEmpty()) return 0;
        Double distance = q.stationDistances.get(station);
        return distance == null ? 0 : distance / WALK_SPEED;
    }

    private double stationPenalty(@Nullable Station station) {
        if (station == null || q.stationPenalties.isEmpty()) return 0;
        Double penalty = q.stationPenalties.get(station);
        return penalty == null || penalty <= 0 ? 0 : penalty;
    }

    private int requested(int item) {
        return q.goal.length == 1 && q.goal[0] == item ? q.count : 1;
    }

    private static int surplus(int n, int batch) {
        return Math.floorMod(-n, batch);
    }

    private void ingredientReady(PriorityQueue<Entry> queue, int r) {
        if (left[r] == Integer.MAX_VALUE || --left[r] > 0) return;
        Recipe rec = book.recipes[r];
        StationProfile profile = StationProfile.of(rec.station());
        double c = profile.processSeconds(rec.cookTicks());
        int depth = 1;
        for (int i = 0; i < rec.sets().length; i++) {
            int set = rec.sets()[i], input = setBest[set];
            double price = setCost[set] * rec.counts()[i];
            var result = book.returns.getOrDefault(rec.id(), Map.of()).get(input);
            if (result != null && result.item() == input && q.goal.length == 1 && q.goal[0] == rec.output()) {
                int batches = Math.ceilDiv(q.count, rec.count());
                price *= (double) Math.ceilDiv(batches, result.uses()) / batches;
            }
            c += price;
            if (input >= 0 && input < craftDepth.length) depth = Math.max(depth, 1 + craftDepth[input]);
        }
        if (rec.station() != Station.HAND) c += 0.25 * setCost[stationBase + rec.station().ordinal()];
        if (rec.station().smelts()) {
            int fuelItem = setBest[fuelSet];
            double fuelValue = fuelItem >= 0 && fuelItem < book.fuel.length ? book.fuel[fuelItem] : 0;
            double fuelUnits = fuelValue > 0 ? (double) (rec.cookTicks() * profile.burnRate()) / fuelValue : 0;
            c += fuelUnits * setCost[fuelSet];
        }
        // Only the final demand is known here. Price whole batches for it and
        // retain per-unit estimates for shared ingredients in the search graph.
        int n = requested(rec.output());
        double unit = q.goal.length == 1 && q.goal[0] == rec.output()
                ? c * Math.ceilDiv(n, rec.count()) / n : c / rec.count();
        double distance = rec.station() == null || rec.station() == Station.HAND ? 0 : q.stationDistances.getOrDefault(rec.station(), 0.0);
        double overhead = profile.overheadSeconds(distance, WALK_SPEED, stationPenalty(rec.station()));
        offer(queue, rec.output(), unit + overhead, Way.RECIPE, r, depth);
    }

    // ------------------------------------------------------------------ real amounts

    private final class Build {
        final boolean last;
        final Int2IntOpenHashMap stock = new Int2IntOpenHashMap(q.stock);
        final Map<Integer, List<Integer>> life = new LinkedHashMap<>();
        final int[] supply = new int[q.sources.size()];
        final IntSet held = new IntOpenHashSet(q.tools);
        final EnumSet<Station> stations = q.near.isEmpty() ? EnumSet.noneOf(Station.class) : EnumSet.copyOf(q.near);
        final IntSet making = new IntOpenHashSet();
        final List<Object> steps = new ArrayList<>();          // Plan.Step, or an index into gathers
        final Map<Integer, int[]> gathers = new LinkedHashMap<>(); // source -> {amount}
        final Map<Integer, Integer> missing = new LinkedHashMap<>();
        final Map<Integer,String> blocked = new LinkedHashMap<>();
        final Map<Integer,Integer> materials = new LinkedHashMap<>();
        int failures, visited;
        boolean again, tooBig;

        Build(boolean last) {
            this.last = last;
            q.toolLife.forEach((item, values) -> life.put(item, new ArrayList<>(values)));
            for (int i = 0; i < supply.length; i++) supply[i] = q.sources.get(i).supply;
        }

        boolean stop() {
            return again || tooBig;
        }

        /** Get n of the item: from stock first, then whichever way is cheapest. */
        void need(int item, int n, int depth) {
            int have = Math.min(stock.get(item), n);
            if (have > 0) {
                stock.addTo(item, -have);
                n -= have;
            }
            if (n > 0) make(item, n, depth);
        }

        void make(int item, int n, int depth) {
            if (stop()) return;
            for (int i = 0; i < supply.length && n > 0 && !noMine.isEmpty(); i++) { // the little there is of it
                if (q.sources.get(i).item == item && noMine.contains(i) && supply[i] > 0) {
                    int take = Math.min(n, supply[i]);
                    if (!gather(i, take, depth)) return;
                    n -= take;
                }
            }
            if (n == 0) return;
            if (depth > MAX_DEPTH || steps.size() > MAX_STEPS || preparing && ++visited>MAX_STEPS*4) {
                tooBig = true;
                return;
            }
            switch (way[item]) {
                case STOCK -> { // was counted on, but there is not enough of it
                    if (last || !noStock.add(item)) lack(item, n);
                    else again = true;
                }
                case MINE -> {
                    int s = via[item];
                    if (supply[s] < n) {
                        if (last || !noMine.add(s)) lack(item, n);
                        else again = true;
                        return;
                    }
                    gather(s, n, depth);
                }
                case RECIPE -> {
                    if (!making.add(item)) { // only through something in stock: rule that out
                        if (last || !noStock.add(item)) lack(item, n);
                        else again = true;
                        return;
                    }
                    recipe(trimBatch(book.recipes[via[item]], n), n, depth);
                    making.remove(item);
                }
                default -> {
                    lack(item,n);
                    if (preparing && making.add(item)) {
                        expand(item,n,depth);
                        making.remove(item);
                    }
                }
            }
        }

        // Per-unit pricing favors large batches even when the last one wastes material.
        // Compare only presses using the very same selected input, with no extra setup.
        Recipe trimBatch(Recipe original, int n) {
            if (!q.near.contains(Station.PRESS) || original.sets().length != 1
                    || original.station() != Station.TABLE && original.station() != Station.HAND
                    || n % original.count() == 0) return original;
            int input = setBest[original.sets()[0]];
            if (input < 0) return original;
            long used = Math.ceilDiv((long)n, original.count()) * original.counts()[0];
            for (int set : book.setsOf[input]) {
                if (setBest[set] != input) continue;
                for (int index : book.recipesUsing[set]) {
                    Recipe alt = book.recipes[index];
                    if (alt.station() == Station.PRESS && alt.output() == original.output()
                            && alt.sets().length == 1 && !q.banned.contains(alt.id())
                            && Math.ceilDiv((long)n, alt.count()) * alt.counts()[0] < used) return alt;
                }
            }
            return original;
        }

        // Follow one recipe, never the union of several alternatives. Reserve stock
        // across all branches and keep the machine output unavailable to parents.
        void expand(int item,int n,int depth) {
            if (!craftedNormally(item)) return;
            RecipeBook.RecipeInfo best=null;
            double score=Double.POSITIVE_INFINITY;
            for (var r:book.allRecipes(item)) {
                if (!unavailable(r) || r.count()<=0 || r.sets().length==0) continue;
                double price=0;
                for (int i=0;i<r.sets().length;i++) {
                    int set=r.sets()[i], choice=setBest[set];
                    if (choice<0 || making.contains(choice)) { price=Double.POSITIVE_INFINITY; break; }
                    price+=setCost[set]*r.counts()[i];
                }
                price*=Math.ceilDiv(n,r.count());
                price+=stationCost(r.station());
                if (price<score || best!=null && price==score && r.id().compareTo(best.id())<0) {
                    score=price;
                    best=r;
                }
            }
            if (best==null) return;
            String machine = best.type();
            if (best.station() == Station.DEPLOYER) machine = "create:deployer";
            if (best.station() == Station.DEPLOY_PRESS) machine = "create:deployer+press";
            blocked.put(item,machine);
            for (int i=0;i<best.sets().length && !stop();i++) {
                long total=Math.ceilDiv((long)n,best.count())*best.counts()[i];
                if (total>1_000_000) { tooBig=true; return; }
                needSet(best.sets()[i],(int)total,depth,true);
            }
        }

        void lack(int item, int n) {
            failures++;
            missing.merge(item, n, Integer::sum);
        }

        boolean gather(int s, int n, int depth) {
            Source src = q.sources.get(s);
            int before=failures;
            if (src.tools >= 0) tool(src.tools, depth);
            if (stop() || preparing && failures!=before) return false;
            supply[s] -= n;
            int[] g = gathers.get(s);
            if (g == null) {
                gathers.put(s, new int[]{n});
                steps.add(s);
            } else {
                g[0] += n; // while it is there anyway
            }
            return true;
        }

        void tool(int set, int depth) {
            for (int t : q.toolSets.get(set)) if (held.contains(t)) return;
            int best = setBest[toolBase + set];
            if (best < 0 || best == Integer.MAX_VALUE) return;
            int before=failures;
            need(best, 1, depth + 1);
            if (!preparing || before==failures) held.add(best);
        }

        void station(Station st, int depth) {
            if (st == Station.HAND || stations.contains(st)) return;
            int item = st==Station.POLISH ? setBest[stationBase+st.ordinal()] : book.id(st.item);
            int before=failures;
            if (!held.contains(item)) need(item, 1, depth + 1);
            if (preparing && before!=failures) return;
            held.add(item);
            stations.add(st);
        }

        void recipe(Recipe r, int n, int depth) {
            int before=failures;
            int times = (n + r.count() - 1) / r.count();
            station(r.station(), depth);
            var returns = book.returns.getOrDefault(r.id(), Map.of());
            Map<Integer, List<Integer>> survivors = new LinkedHashMap<>();
            Map<Integer, Integer> containers = new LinkedHashMap<>();
            if (r.station() == Station.CUTTING_BOARD) {
                needSet(r.sets()[0], times, depth);
                if (!hasBoardTool(r, held)) {
                    int tool = setBest[r.sets()[1]];
                    need(tool, 1, depth + 1);
                    held.add(tool);
                }
            } else {
                for (int i = 0; i < r.sets().length && !stop(); i++) {
                    int set = r.sets()[i], input = setBest[set];
                    var result = returns.get(input);
                    if (result == null) {
                        needSet(set, r.counts()[i] * times, depth);
                    } else if (result.item() != input) {
                        int amount = r.counts()[i] * times;
                        need(input, amount, depth + 1);
                        containers.merge(result.item(), amount, Integer::sum);
                    } else {
                        // Slots in the same grid cannot share a tool.
                        for (int j = 0; j < r.counts()[i] && !stop(); j++)
                            reuse(input, result, times, depth, survivors);
                    }
                }
            }
            if (stop() || preparing && failures!=before) return;
            String out = book.items[r.output()];
            if (r.station().smelts()) {
                int ticks = r.cookTicks() * r.station().burnRate * times;
                int f = fuel(ticks);
                if (f < 0) f = setBest[fuelSet];
                int count = Math.max(1, (ticks + book.fuel[f] - 1) / book.fuel[f]);
                need(f, count, depth + 1);
                if (stop() || preparing && failures!=before) return;
                steps.add(new Plan.Smelt(r.id(), r.station(), times, out, times * r.count(), book.items[f], count));
            } else {
                int attempts=r.station()==Station.CHANCE_WASH ? times*r.counts()[0] : times;
                steps.add(new Plan.Craft(r.id(), r.station(), attempts, out, times * r.count()));
            }
            containers.forEach((item, amount) -> stock.addTo(item, amount));
            survivors.forEach((item, values) -> life.computeIfAbsent(item, k -> new ArrayList<>()).addAll(values));
            stock.addTo(r.output(), times * r.count() - n);
        }

        void reuse(int item, RecipeBook.Remainder result, int times, int depth,
                   Map<Integer, List<Integer>> survivors) {
            var carried = life.get(item);
            int wear = result.wear();
            while (times > 0 && carried != null && !carried.isEmpty()) {
                int remaining = carried.removeFirst();
                if (wear == 0 || remaining == Integer.MAX_VALUE || (long) times * wear < remaining) {
                    int after = remaining == Integer.MAX_VALUE ? remaining : remaining - times * wear;
                    survivors.computeIfAbsent(item, k -> new ArrayList<>()).add(after);
                    return;
                }
                times -= Math.ceilDiv(remaining, wear);
            }
            if (times <= 0) return;
            int uses = result.uses();
            int count = Math.ceilDiv(times, uses);
            need(item, count, depth + 1);
            int after = result.durability() - (times - (count - 1) * uses) * wear;
            if (wear == 0 || after > 0)
                survivors.computeIfAbsent(item, k -> new ArrayList<>()).add(after);
        }

        /**
         * A kind that was the cheapest but runs short is still used up before going further for another:
         * a few nearby modded logs count towards "any log" although they cannot cover all of it.
         * Returns how many are still wanted.
         */
        int nearbyFirst(int[] options, int n, int depth) {
            for (int s : noMine.toIntArray()) {
                if (n <= 0 || stop()) break;
                Source src = q.sources.get(s);
                if (supply[s] <= 0) continue;
                if (contains(options, src.item)) {
                    int take = Math.min(n, supply[s]);
                    need(src.item, take, depth + 1);
                    n -= take;
                    continue;
                }
                Recipe use = byHand(src.item, options); // as planks are one step from logs
                if (use == null || making.contains(use.output())) continue;
                int times = Math.min(supply[s] / use.counts()[0], Math.ceilDiv(n, use.count()));
                if (times == 0) continue;
                int take = Math.min(n, times * use.count());
                recipe(use, take, depth + 1);
                n -= take;
            }
            return n;
        }

        /** A one-ingredient hand recipe that turns the item into one of the options. */
        Recipe byHand(int item, int[] options) {
            for (int set : book.setsOf[item]) for (int r : book.recipesUsing[set]) {
                Recipe recipe = book.recipes[r];
                if (recipe.sets().length == 1 && recipe.station() == Station.HAND && !q.banned.contains(recipe.id())
                        && contains(options, recipe.output())) return recipe;
            }
            return null;
        }

        /** The fuel with least wasted burn ticks of which enough is at hand, -1 if none. */
        int fuel(int ticks) {
            int best = -1;
            long bestWaste = Long.MAX_VALUE;
            for (Int2IntMap.Entry e : stock.int2IntEntrySet()) {
                int f = book.fuel[e.getIntKey()];
                if (f <= 0 || (long) f * e.getIntValue() < ticks) continue;
                long used = ((long) ticks + f - 1) / f;
                long waste = used * f - ticks;
                if (best < 0 || waste < bestWaste || waste == bestWaste && f < book.fuel[best]
                        || waste == bestWaste && f == book.fuel[best] && e.getIntKey() < best) {
                    best = e.getIntKey();
                    bestWaste = waste;
                }
            }
            return best;
        }

        void needSet(int set, int n, int depth) {
            needSet(set,n,depth,false);
        }

        void needSet(int set,int n,int depth,boolean record) {
            int[] options = book.sets[set];
            for (int i = 0; i < options.length && n > 0; i++) {
                int have = Math.min(stock.get(options[i]), n);
                if (have > 0) {
                    if (record) materials.merge(options[i],have,Integer::sum);
                    stock.addTo(options[i], -have);
                    n -= have;
                }
            }
            if (n > 0 && !record) n = nearbyFirst(options, n, depth);
            if (n > 0 && !stop()) {
                if (record) materials.merge(setBest[set],n,Integer::sum);
                need(setBest[set], n, depth + 1);
            }
        }

        List<Plan.Step> steps() {
            List<Plan.Step> out = new ArrayList<>(steps.size());
            for (Object o : steps) {
                if (o instanceof Plan.Step s) {
                    out.add(s);
                } else {
                    Source src = q.sources.get((Integer) o);
                    int count = gathers.get(o)[0];
                    if (src.storage) out.add(new Plan.Supply(book.items[src.item], count));
                    else if (src.blocks.isEmpty()) out.add(new Plan.Farm(book.items[src.item], count));
                    else out.add(new Plan.Gather(book.items[src.item], count, src.blocks));
                }
            }
            return Collections.unmodifiableList(out);
        }

        List<Plan.Missing> missing() {
            List<Plan.Missing> out = new ArrayList<>();
            missing.forEach((i,n) -> out.add(blocked.containsKey(i)
                ? new Plan.Missing(book.items[i],n,Plan.Why.MACHINE,List.of(blocked.get(i)))
                : Planner.this.missing(i,n)));
            return Collections.unmodifiableList(out);
        }
    }

    private Plan.Missing missing(int item, int n) {
        List<String> blocks = book.dropsOf(item).stream().map(d -> RecipeBook.blockId(d.block())).distinct().toList();
        // not "obsidian, from an ender chest", unless there is nothing better to say
        if (blocks.contains(book.items[item])) blocks = List.of(book.items[item]);
        List<String> natural = blocks.stream().filter(b -> book.id(b) < 0 || !book.made[book.id(b)]).toList();
        blocks = (natural.isEmpty() ? blocks : natural).stream().limit(4).toList();
        boolean self = blocks.size() == 1 && blocks.get(0).equals(book.items[item]);
        // A supported recipe beats a machine one in the explanation: the build already reported the missing materials.
        Set<String> machines = book.made[item] ? Set.of() : book.machines(item);
        // A machine recipe (e.g. Create milling) does not make natural vanilla terrain machine-only.
        if (!machines.isEmpty() && !nativeOres.contains(book.items[item]) && (blocks.isEmpty() || self && !book.items[item].startsWith("minecraft:"))) {
            return new Plan.Missing(book.items[item], n, Plan.Why.MACHINE, machines.stream().sorted().toList());
        }
        if (!blocks.isEmpty()) return new Plan.Missing(book.items[item], n, Plan.Why.NOT_NEARBY, blocks);
        return new Plan.Missing(book.items[item], n, Plan.Why.UNKNOWN, List.of());
    }

    /** item -> the few extra sets it is in */
    private static final class Int2ObjectLists {
        private static final int[] NONE = new int[0];
        private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<IntArrayList> map = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

        void add(int k, int v) {
            map.computeIfAbsent(k, x -> new IntArrayList(2)).add(v);
        }

        int[] get(int k) {
            IntArrayList l = map.get(k);
            return l == null ? NONE : l.toIntArray();
        }
    }
}
