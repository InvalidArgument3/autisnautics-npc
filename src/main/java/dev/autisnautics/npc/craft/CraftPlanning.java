package dev.autisnautics.npc.craft;

import com.google.gson.JsonElement;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.JsonOps;
import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.registries.datamaps.builtin.NeoForgeDataMaps;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Turns the game's recipes and loot tables into a {@link RecipeBook} and answers planning questions, all on one
 * low-priority thread. The server thread only hands over finished data: the recipe list, counts of the blocks around
 * the bot and of the items it carries. Nothing here looks at a level or an entity.
 */
public final class CraftPlanning {
    private static final Logger LOG = LogUtils.getLogger();

    /**
     * What a bot knows when it asks. Ids and counts only, except for block states, which are constants of the game.
     *
     * @param goal   an item id, or "@block" for any tool that can harvest the block
     * @param avoid  blocks that were looked for and could not be had
     */
    public record Question(String goal, int count, Map<String, Integer> stock, Set<String> tools, Reference2IntOpenHashMap<BlockState> around,
                           Set<Station> near, Set<String> bannedRecipes, Set<String> avoid, Set<String> supplies, Set<BlockState> handHarvest, String dimension, long maxMicros) {}

    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NPC craft planner");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    @Nullable private Collection<RecipeHolder<?>> builtFrom;
    @Nullable private CompletableFuture<Known> known;

    /** A book plus what was worked out about blocks and tools; only used on the planner thread once built. */
    private static final class Known {
        final RecipeBook book;
        final Set<String> overworldOres = new java.util.HashSet<>(), netherOres = new java.util.HashSet<>();
        final List<Item> tools = new ArrayList<>();
        final Map<Block, int[]> harvest = new HashMap<>();
        final long millis;

        Known(RecipeBook book, long millis) {
            this.book = book;
            this.millis = millis;
        }
    }

    public void stop() {
        thread.shutdownNow();
    }

    // ------------------------------------------------------------------ asking (server thread)

    /** Starts building the book if that was not done yet, or again after the datapacks were reloaded. */
    public void prepare(MinecraftServer server) {
        book(server);
    }

    private CompletableFuture<Known> book(MinecraftServer server) {
        Collection<RecipeHolder<?>> now = server.getRecipeManager().getRecipes();
        if (known == null || stale(now)) {
            builtFrom = now;
            List<RecipeHolder<?>> recipes = List.copyOf(now);
            RegistryAccess registries = server.registryAccess();
            HolderLookup.Provider loot = server.reloadableRegistries().get();
            known = CompletableFuture.supplyAsync(() -> build(recipes, registries, loot), thread);
        }
        return known;
    }

    /** A reload makes new recipe objects, even for the same recipes. */
    private boolean stale(Collection<RecipeHolder<?>> now) {
        if (builtFrom == now) return false;
        if (builtFrom == null || builtFrom.size() != now.size()) return true;
        return !now.isEmpty() && builtFrom.iterator().next() != now.iterator().next();
    }

    public CompletableFuture<Plan> ask(MinecraftServer server, Question q) {
        return book(server).thenApplyAsync(k -> answer(k, q), thread);
    }

    /** "n recipes, ..." for logs and /npc debugging. */
    public CompletableFuture<String> stats(MinecraftServer server) {
        return book(server).thenApply(k -> String.format("%d workable recipes (%d known in all), %d items, %d ingredient lists, built in %d ms",
            k.book.recipeCount(), k.book.infoCount(), k.book.itemCount(), k.book.setCount(), k.millis));
    }

    // ------------------------------------------------------------------ building the book (planner thread)

    private static Known build(List<RecipeHolder<?>> recipes, RegistryAccess registries, HolderLookup.Provider loot) {
        long t0 = System.nanoTime();
        RecipeBook.Builder b = new RecipeBook.Builder();
        int failed = 0;
        for (RecipeHolder<?> h : recipes) {
            try {
                addRecipe(b, h, registries);
            } catch (Exception | LinkageError e) {
                failed++;
            }
        }
        for (Item i : BuiltInRegistries.ITEM) {
            var fuel = i.builtInRegistryHolder().getData(NeoForgeDataMaps.FURNACE_FUELS);
            if (fuel != null && fuel.burnTime() > 0 && goodFuel(i)) b.fuel(id(i), fuel.burnTime());
        }
        var tables = loot.lookupOrThrow(Registries.LOOT_TABLE);
        RegistryOps<JsonElement> ops = registries.createSerializationContext(JsonOps.INSTANCE);
        for (Block block : BuiltInRegistries.BLOCK) {
            try {
                var table = tables.get(block.getLootTable());
                if (table.isEmpty() || table.get().value() == LootTable.EMPTY) continue;
                JsonElement json = LootTable.DIRECT_CODEC.encodeStart(ops, table.get().value()).result().orElse(null);
                if (json == null) continue;
                String id = BuiltInRegistries.BLOCK.getKey(block).toString();
                LootReader.read(json).byState.forEach((state, drops) ->
                    drops.forEach((item, n) -> b.drop(state.isEmpty() ? id : id + "[" + state + "]", item, n)));
            } catch (Exception | LinkageError e) {
                failed++;
            }
        }
        RecipeBook book = b.build();
        Known k = new Known(book, (System.nanoTime() - t0) / 1_000_000);
        for (Block block : BuiltInRegistries.BLOCK) {
            var state = block.defaultBlockState();
            if (state.is(net.neoforged.neoforge.common.Tags.Blocks.ORES_IN_GROUND_STONE)
                    || state.is(net.neoforged.neoforge.common.Tags.Blocks.ORES_IN_GROUND_DEEPSLATE))
                k.overworldOres.add(blockId(block));
            if (state.is(net.neoforged.neoforge.common.Tags.Blocks.ORES_IN_GROUND_NETHERRACK))
                k.netherOres.add(blockId(block));
        }
        for (int i = 0; i < book.itemCount(); i++) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(book.item(i)));
            if (item.components().has(DataComponents.TOOL)) k.tools.add(item);
        }
        LOG.info("[autisnautics_npc] recipe book: {} workable recipes ({} known in all) for {} items, {} ingredient lists, {} tools, {} unreadable, {} ms on the planner thread",
            book.recipeCount(), book.infoCount(), book.itemCount(), book.setCount(), k.tools.size(), failed, k.millis);
        return k;
    }

    private static boolean goodFuel(Item i) {
        var h = i.builtInRegistryHolder();
        return h.is(ItemTags.COALS) || h.is(ItemTags.LOGS_THAT_BURN) || h.is(ItemTags.PLANKS) || i == Items.COAL_BLOCK || i == Items.DRIED_KELP_BLOCK;
    }

    private static void addRecipe(RecipeBook.Builder b, RecipeHolder<?> h, RegistryAccess registries) {
        Recipe<?> r = h.value();
        RecipeType<?> type = r.getType();
        ItemStack out = r.getResultItem(registries);
        if (out == null || out.isEmpty()) return;
        String id = h.id().toString();
        String item = id(out.getItem());
        ResourceLocation typeKey = BuiltInRegistries.RECIPE_TYPE.getKey(type);
        String typeId = typeKey == null ? "unknown" : typeKey.toString();
        Station st = null;
        int ticks = 0;
        boolean special = false;
        if (r instanceof CraftingRecipe c && type == RecipeType.CRAFTING) {
            if (c.getIngredients().isEmpty()) special = true; // dyeing, fireworks: what comes out depends on what goes in
            else st = fitsHand(c) ? Station.HAND : Station.TABLE; // a plain grid, or anything else listing one ingredient per slot
        } else if (r instanceof AbstractCookingRecipe c && (type == RecipeType.SMELTING || type == RecipeType.BLASTING || type == RecipeType.SMOKING)) {
            st = type == RecipeType.SMELTING ? Station.FURNACE : type == RecipeType.BLASTING ? Station.BLAST_FURNACE : Station.SMOKER;
            ticks = c.getCookingTime();
        }
        List<List<String>> slots = new ArrayList<>();
        try {
            if (type == RecipeType.STONECUTTING && r instanceof net.minecraft.world.item.crafting.StonecutterRecipe)
                st = Station.STONECUTTER;
            if (type == RecipeType.SMITHING && r instanceof dev.autisnautics.npc.mixin.SmithingInputs)
                st = Station.SMITHING;
            for (Ingredient in : typeId.equals("create:sequenced_assembly") ? assemblyInputs(r) : inputs(r)) {
                if (in.isEmpty()) continue;
                slots.add(plainOptions(in));
            }
            if (st == Station.SMITHING && slots.size() != 3 || st == Station.STONECUTTER && slots.size() != 1)
                special = true;
            if ((typeId.equals("create:pressing") || typeId.equals("create:milling")) && slots.size() == 1 && out.getComponentsPatch().isEmpty()) {
                var results = (List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                if (!results.isEmpty() && (float)results.getFirst().getClass().getMethod("getChance").invoke(results.getFirst()) == 1f) {
                    if (typeId.equals("create:milling")) st = Station.MILL;
                    else if (results.size() == 1) st = Station.PRESS;
                }
            }
            if (typeId.equals("farmersdelight:cutting") && slots.size() == 1) {
                var results = (List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                Object first = results.getFirst();
                if ((float)first.getClass().getMethod("chance").invoke(first) >= 1f) {
                    slots.add(plainOptions(boardTool(r)));
                    st = Station.CUTTING_BOARD;
                }
            }
            if (typeId.equals("farmersdelight:cooking") && !slots.isEmpty() && slots.size() <= 6) {
                ItemStack serving = servingContainer(r);
                if (!serving.isEmpty()) {
                    for (int i = 0; i < out.getCount(); i++) slots.add(List.of(id(serving.getItem())));
                }
                st = Station.COOKING_POT;
            }
        } catch (Exception | LinkageError e) {
            special = true;
        }
        // Every recipe is recorded with its full data, even machine types bots cannot work or recipes with ingredients
        // that do not resolve to plain items. Only complete supported ones become planner recipes.
        b.recipeInfo(id, typeId, special ? null : st, item, out.getCount(), ticks, slots);
    }

    /** Item ids this ingredient accepts that are plain items (no extra data), tag entries included. */
    private static List<String> plainOptions(Ingredient in) {
        java.util.LinkedHashSet<String> options = new java.util.LinkedHashSet<>();
        try {
            for (ItemStack s : in.getItems()) {
                if (s.isEmpty() || s.is(Items.BARRIER) || !s.getComponentsPatch().isEmpty()) continue;
                options.add(id(s.getItem()));
            }
        } catch (Exception | LinkageError ignored) { // a custom ingredient that cannot list its items
        }
        return new ArrayList<>(options);
    }

    // Create exposes the base and the operations separately. The base is used
    // once, while the deployers' additional inputs repeat on each loop.
    private static List<Ingredient> assemblyInputs(Recipe<?> recipe) throws ReflectiveOperationException {
        var result=new ArrayList<Ingredient>();
        result.add((Ingredient)recipe.getClass().getMethod("getIngredient").invoke(recipe));
        int loops=(int)recipe.getClass().getMethod("getLoops").invoke(recipe);
        var sequence=(List<?>)recipe.getClass().getMethod("getSequence").invoke(recipe);
        var additions=new ArrayList<Ingredient>();
        for (Object step:sequence) {
            Object op=step.getClass().getMethod("getAsAssemblyRecipe").invoke(step);
            op.getClass().getMethod("addAssemblyIngredients",List.class).invoke(op,additions);
        }
        if (loops<=0 || loops>1024 || (long)loops*additions.size()>4096) return List.of();
        for (int i=0;i<loops;i++) result.addAll(additions);
        return result;
    }

    public static List<Ingredient> inputs(Recipe<?> recipe) {
        if (recipe instanceof dev.autisnautics.npc.mixin.SmithingInputs smith)
            return List.of(smith.npc$template(), smith.npc$base(), smith.npc$addition());
        return recipe.getIngredients();
    }

    public static Ingredient boardTool(Recipe<?> recipe) {
        try {
            return (Ingredient)recipe.getClass().getMethod("getTool").invoke(recipe);
        } catch (ReflectiveOperationException e) {
            return Ingredient.EMPTY;
        }
    }

    public static ItemStack servingContainer(Recipe<?> recipe) {
        try {
            return (ItemStack)recipe.getClass().getMethod("getOutputContainer").invoke(recipe);
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("Unsupported cooking pot recipe", e);
        }
    }

    private static boolean fitsHand(CraftingRecipe c) {
        if (c instanceof ShapedRecipe s) return s.getWidth() <= 2 && s.getHeight() <= 2;
        return c.canCraftInDimensions(2, 2);
    }

    private static String id(Item i) {
        return BuiltInRegistries.ITEM.getKey(i).toString();
    }

    // ------------------------------------------------------------------ answering (planner thread)

    private static Plan answer(Known k, Question q) {
        long t0 = System.nanoTime();
        RecipeBook book = k.book;
        int[] goal;
        if (q.goal.startsWith("@")) {
            Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(q.goal.substring(1)));
            goal = harvest(k, block.defaultBlockState());
        } else {
            int g = book.id(q.goal);
            goal = g < 0 ? new int[0] : new int[]{g};
        }
        if (goal.length == 0) {
            return new Plan(Plan.Status.MISSING, q.goal, List.of(), List.of(new Plan.Missing(q.goal, q.count, Plan.Why.UNKNOWN, List.of())), 0);
        }
        Int2IntMap stock = new Int2IntOpenHashMap();
        q.stock.forEach((i, n) -> {
            int id = book.id(i);
            if (id >= 0) stock.put(id, n.intValue());
        });
        IntSet tools = new IntOpenHashSet();
        for (String t : q.tools) if (book.id(t) >= 0) tools.add(book.id(t));
        List<int[]> toolSets = new ArrayList<>();
        List<Planner.Source> sources = sources(k, q, toolSets);
        Set<Station> near = EnumSet.noneOf(Station.class);
        near.addAll(q.near);
        for (BlockState s : q.around.keySet()) {
            Station st = station(s);
            if (st != null && !q.avoid.contains(blockId(s.getBlock()))) near.add(st);
        }
        var request = new Planner.Request(book, goal, q.count, stock, tools, sources, toolSets, near, q.bannedRecipes, q.maxMicros);
        Set<String> nativeOres = switch (q.dimension) {
                case "minecraft:overworld" -> k.overworldOres;
                case "minecraft:the_nether" -> k.netherOres;
                default -> Set.of();
            };
        Plan p = q.goal.startsWith("@") ? Planner.plan(request,nativeOres) : Planner.withPreparation(request,nativeOres);
        return new Plan(p.status(), p.goal(), p.steps(), p.missing(), (System.nanoTime() - t0) / 1000,p.materials());
    }

    private static String blockId(Block b) {
        return BuiltInRegistries.BLOCK.getKey(b).toString();
    }

    /** The station a block is, if bots can work it. */
    @Nullable
    public static Station station(BlockState s) {
        Block b = s.getBlock();
        if (b instanceof CraftingTableBlock && b == net.minecraft.world.level.block.Blocks.CRAFTING_TABLE) return Station.TABLE;
        if (b == net.minecraft.world.level.block.Blocks.STONECUTTER) return Station.STONECUTTER;
        if (b == net.minecraft.world.level.block.Blocks.SMITHING_TABLE) return Station.SMITHING;
        if (blockId(b).equals(Station.MILL.item)) return Station.MILL;
        if (blockId(b).equals(Station.PRESS.item)) return Station.PRESS;
        if (blockId(b).equals(Station.CUTTING_BOARD.item)) return Station.CUTTING_BOARD;
        if (blockId(b).equals(Station.COOKING_POT.item)) return Station.COOKING_POT;
        if (!(b instanceof AbstractFurnaceBlock)) return null;
        if (b == net.minecraft.world.level.block.Blocks.FURNACE) return Station.FURNACE;
        if (b == net.minecraft.world.level.block.Blocks.BLAST_FURNACE) return Station.BLAST_FURNACE;
        return b == net.minecraft.world.level.block.Blocks.SMOKER ? Station.SMOKER : null;
    }

    private static final Set<String> FIELD_BLOCKS = java.util.stream.Stream.concat(
        FieldCrop.MODDED.stream().flatMap(c -> c.forms().stream()), Orchard.PRODUCTS.values().stream().map(Orchard::plant))
        .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Set<String> FARM_PRODUCTS = java.util.stream.Stream.concat(
        FieldCrop.MODDED.stream().map(FieldCrop::product), java.util.stream.Stream.of("minecraft:wheat", "minecraft:wheat_seeds", "minecraft:carrot",
        "minecraft:potato", "minecraft:beetroot", "minecraft:sugar_cane", "minecraft:milk_bucket", "minecraft:egg")).collect(java.util.stream.Collectors.toUnmodifiableSet());

    private static List<Planner.Source> sources(Known k, Question q, List<int[]> toolSets) {
        record Key(int item, int tools) {}
        final class Sum {
            final Set<String> blocks = new java.util.LinkedHashSet<>();
            double supply, count, hardness;
        }
        Map<Key, Sum> sums = new HashMap<>();
        Map<IntArrayList, Integer> setIds = new HashMap<>();
        for (Reference2IntMap.Entry<BlockState> e : q.around.reference2IntEntrySet()) {
            BlockState s = e.getKey();
            String block = blockId(s.getBlock());
            // Let farm work preserve roots and replant instead of treating crops as ore.
            if (FIELD_BLOCKS.contains(block) || FARM_PRODUCTS.contains(block) || block.equals("minecraft:carrots") || block.equals("minecraft:potatoes")
                    || block.equals("minecraft:beetroots")) continue;
            if (q.avoid.contains(block) || !gatherable(k.book, s)) continue;
            int tools = -1;
            if (s.requiresCorrectToolForDrops() && !q.handHarvest.contains(s)) {
                int[] t = harvest(k, s);
                if (t.length == 0) continue;
                tools = setIds.computeIfAbsent(new IntArrayList(t), x -> {
                    toolSets.add(t);
                    return toolSets.size() - 1;
                });
            }
            for (RecipeBook.Drop d : k.book.dropsFrom(block)) {
                if (!matches(s, d.block())) continue;
                Sum sum = sums.computeIfAbsent(new Key(d.item(), tools), x -> new Sum());
                sum.blocks.add(d.block());
                sum.supply += e.getIntValue() * d.perBlock();
                sum.count += e.getIntValue();
                sum.hardness = Math.max(sum.hardness, Math.max(0, s.getBlock().defaultDestroyTime()));
            }
        }
        List<Planner.Source> out = new ArrayList<>();
        sums.forEach((key, s) -> {
            double per = s.supply / s.count;
            double cost = (4 + s.hardness + 32 / (1 + s.count / 8)) / per; // rare things take looking for
            if (s.supply >= 1) out.add(new Planner.Source(key.item, List.copyOf(s.blocks), (int) Math.min(1_000_000, s.supply), cost, key.tools));
        });
        // A rule grants permission to try storage, not a guarantee that it has stock.
        for (String product : q.supplies) {
            int id = k.book.id(product);
            if (id >= 0) out.add(new Planner.Source(id, List.of(), 2304, 0.01, -1, true));
        }
        // Empty block lists are renewable supplies, resolved on the server when the step runs.
        for (var entry : Orchard.PRODUCTS.entrySet()) {
            int id = k.book.id(entry.getKey());
            if (id >= 0 && BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse(entry.getValue().plant())))
                out.add(new Planner.Source(id, List.of(), 2304, 120, -1));
        }
        for (String product : FARM_PRODUCTS) {
            int id = k.book.id(product);
            // Milking is immediate with spare buckets. An additional egg can cost ten minutes.
            double cost = switch (product) {
                case "minecraft:egg" -> 1200;
                case "minecraft:milk_bucket" -> q.stock.getOrDefault("minecraft:bucket", 0) >= 3 ? 0.02 : 40;
                default -> 120;
            };
            if (id >= 0) out.add(new Planner.Source(id, List.of(), 2304, cost, -1));
        }
        out.sort((a, c) -> a.item() != c.item() ? Integer.compare(a.item(), c.item()) : Double.compare(a.cost(), c.cost()));
        return Collections.unmodifiableList(out);
    }

    /** "id[prop=value]" against a state of that block. */
    public static boolean matches(BlockState s, String spec) {
        int i = spec.indexOf('[');
        if (i < 0) return true;
        for (String kv : spec.substring(i + 1, spec.length() - 1).split(",")) {
            int eq = kv.indexOf('=');
            Property<?> p = eq < 0 ? null : s.getBlock().getStateDefinition().getProperty(kv.substring(0, eq));
            if (p == null || !name(s, p).equals(kv.substring(eq + 1))) return false;
        }
        return true;
    }

    private static <T extends Comparable<T>> String name(BlockState s, Property<T> p) {
        return p.getName(s.getValue(p));
    }

    /**
     * Blocks a bot may take for material. Ones that are normally crafted are somebody's building, not a resource, unless
     * a tag says otherwise.
     */
    private static boolean gatherable(RecipeBook book, BlockState s) {
        if (s.getBlock().defaultDestroyTime() < 0 || s.is(NpcTags.NOT_GATHERED) || s.is(NpcTags.NEVER_BREAK)) return false;
        if (s.is(NpcTags.GATHERED)) return true;
        if (s.getBlock() instanceof EntityBlock || !(s.getBlock().asItem() instanceof BlockItem bi)) return false;
        int i = book.id(id(bi));
        return i < 0 || !book.made(i) && book.machines(i).isEmpty();
    }

    /** Ids of the tools that get drops from the block. */
    private static int[] harvest(Known k, BlockState s) {
        return k.harvest.computeIfAbsent(s.getBlock(), b -> {
            IntArrayList l = new IntArrayList();
            for (Item t : k.tools) {
                try {
                    if (new ItemStack(t).isCorrectToolForDrops(s)) l.add(k.book.id(id(t)));
                } catch (Exception ignored) { // a tool that needs a world or a player to say
                }
            }
            return l.toIntArray();
        });
    }
}
