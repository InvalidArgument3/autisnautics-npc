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
import java.util.EnumMap;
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
    public record Question(String goal, int count, Map<String, Integer> stock, Set<String> tools, Reference2IntOpenHashMap<BlockState> around, Reference2IntOpenHashMap<BlockState> nearestSquared,
                           Set<Station> near, Set<String> bannedRecipes, Set<String> avoid, Set<String> supplies, Set<BlockState> handHarvest, String dimension, long maxMicros, Map<String, List<Integer>> toolLife) {}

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

    /** Non-blocking read of the same modpack index used by the planner. */
    public String describeOutput(MinecraftServer server,String name) {
        var snapshot=book(server).getNow(null);
        if(snapshot==null)return "Recipe index still loading";
        var data=snapshot.book;
        int id=data.id(name);
        if(id<0)return "No indexed recipes for "+name;
        var out=new StringBuilder(name);
        for(var recipe:data.allRecipes(id).stream().sorted(java.util.Comparator.comparing(r->r.station()==null)).limit(4).toList()){
            out.append(" | ").append(recipe.id()).append(" yields ").append(recipe.count())
               .append(" via ").append(recipe.station()==null?"unsupported "+recipe.type():recipe.station());
            for(int i=0;i<recipe.sets().length && i<12 && out.length()<1100;i++){
                out.append(" ").append(recipe.counts()[i]).append("x").append(data.options(recipe.sets()[i]).stream().limit(3).toList());
            }
        }
        out.append(" | drops ").append(data.dropsOf(id).stream().limit(4).toList());
        return out.toString();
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
                addRecipe(b, h, registries,recipes);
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

    private static int washBudget(float chance,int count) {
        // Avoid rounding a nominal 2% roll up to 51 attempts due to float representation.
        return (int)Math.ceil(1f/(chance*count));
    }

    private static void addRecipe(RecipeBook.Builder b, RecipeHolder<?> h, RegistryAccess registries,List<RecipeHolder<?>> recipes) {
        Recipe<?> r = h.value();
        RecipeType<?> type = r.getType();
        var drink=KegDrink.find(r,recipes);
        ItemStack out = drink==null?r.getResultItem(registries):new ItemStack(drink.drink(),drink.portions());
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
        } else if (r instanceof AbstractCookingRecipe && type == RecipeType.CAMPFIRE_COOKING) {
            st = Station.STOVE;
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
            if (out.getComponentsPatch().isEmpty()) {
                if (typeId.equals("create:sequenced_assembly"))
                    st = deploymentStation(r, slots.size());
                if (typeId.equals("create:deploying") && slots.size() == 2 && consumesHeldItem(r)) {
                    var rolls = (List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                    if (rolls.size() == 1 && (float)rolls.getFirst().getClass().getMethod("getChance").invoke(rolls.getFirst()) == 1f)
                        st = Station.DEPLOYER;
                }
            }
            if (st == Station.SMITHING && slots.size() != 3 || st == Station.STONECUTTER && slots.size() != 1)
                special = true;
            if ((typeId.equals("create:mixing") || typeId.equals("create:compacting")) && slots.size() <= 9 && out.getComponentsPatch().isEmpty()
                    && (r.getClass().getMethod("getFluidIngredients").invoke(r) instanceof List<?> fluids)
                    && fluids.size()<=1 && (!slots.isEmpty() || typeId.equals("create:compacting") && fluids.size()==1)
                    && ((List<?>)r.getClass().getMethod("getFluidResults").invoke(r)).isEmpty()) {
                var results = (List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                if (results.size()==1 && (float)results.getFirst().getClass().getMethod("getChance").invoke(results.getFirst())==1f)
                    st = typeId.equals("create:mixing") ? Station.MIXER : Station.COMPACTOR;
            }
            if (typeId.equals("create:sandpaper_polishing") && slots.size()==1 && out.getComponentsPatch().isEmpty()) {
                var results=(List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                if(results.size()==1 && (float)results.getFirst().getClass().getMethod("getChance").invoke(results.getFirst())==1f)
                    st=Station.POLISH;
            }
            if (typeId.equals("create:mechanical_crafting") && r instanceof net.minecraft.world.item.crafting.ShapedRecipe
                    && !slots.isEmpty() && slots.size()<=25 && out.getComponentsPatch().isEmpty()) st=Station.GRID;
            if (typeId.equals("create:emptying") && slots.size()==1 && out.getComponentsPatch().isEmpty()
                    && ((List<?>)r.getClass().getMethod("getFluidResults").invoke(r)).size()==1) {
                var results=(List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                if(results.size()==1 && (float)results.getFirst().getClass().getMethod("getChance").invoke(results.getFirst())==1f)
                    st=Station.DRAIN;
            }
            if (typeId.equals("create:filling") && slots.size()==1 && out.getComponentsPatch().isEmpty()
                    && ((List<?>)r.getClass().getMethod("getFluidIngredients").invoke(r)).size()==1
                    && ((List<?>)r.getClass().getMethod("getFluidResults").invoke(r)).isEmpty()) {
                var results=(List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                if (results.size()==1 && (float)results.getFirst().getClass().getMethod("getChance").invoke(results.getFirst())==1f)
                    st=Station.SPOUT;
            }
            if ((typeId.equals("create:splashing") || typeId.equals("create:haunting") || typeId.equals("create:crushing") || typeId.equals("create:pressing") || typeId.equals("create:milling") || typeId.equals("create:cutting")) && slots.size() == 1 && out.getComponentsPatch().isEmpty()) {
                var results = (List<?>)r.getClass().getMethod("getRollableResults").invoke(r);
                float chance=results.isEmpty()?0:(float)results.getFirst().getClass().getMethod("getChance").invoke(results.getFirst());
                if(typeId.equals("create:splashing")) {
                    // Keep the actual recipe id for execution. A plan step's item selects its target roll.
                    var seen=new java.util.HashSet<String>();
                    seen.add(item);
                    for(int i=1;i<results.size();i++) {
                        Object roll=results.get(i);
                        var extra=(ItemStack)roll.getClass().getMethod("getStack").invoke(roll);
                        float rate=(float)roll.getClass().getMethod("getChance").invoke(roll);
                        if(extra.isEmpty() || !extra.getComponentsPatch().isEmpty() || !(rate>=1f/64 && rate<=1)) continue;
                        String target=id(extra.getItem());
                        if(slots.getFirst().contains(target) || !seen.add(target)) continue;
                        b.recipeInfo(id,typeId,Station.CHANCE_WASH,target,1,0,
                            java.util.Collections.nCopies(washBudget(rate,extra.getCount()),slots.getFirst()));
                    }
                }
                if (typeId.equals("create:splashing") && chance>=1f/64 && chance<1) {
                    // Budget the mean number of inputs per item. Create rolls each unit independently.
                    int budget=washBudget(chance,out.getCount());
                    slots=new ArrayList<>(java.util.Collections.nCopies(budget,slots.getFirst()));
                    st=Station.CHANCE_WASH;
                } else if (chance == 1f) {
                    if (typeId.equals("create:splashing")) st=Station.SPLASHING;
                    else if (typeId.equals("create:haunting")) st=Station.HAUNTING;
                    else if (typeId.equals("create:crushing")) st = Station.CRUSHER;
                    else if (typeId.equals("create:milling")) st = Station.MILL;
                    else if (results.size() == 1) st = typeId.equals("create:cutting") ? Station.SAW : Station.PRESS;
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
            if(typeId.equals("brewinandchewin:fermenting") && !slots.isEmpty() && slots.size()<=4
                    && ((java.util.Optional<?>)r.getClass().getMethod("getFluidIngredient").invoke(r)).isEmpty()
                    && ((com.mojang.datafixers.util.Either<?,?>)r.getClass().getMethod("getResult").invoke(r)).right().isPresent())
                st=Station.KEG;
            if(drink!=null && !slots.isEmpty() && slots.size()<=4) {
                st=Station.KEG;
                for(int i=0;i<drink.fills();i++) slots.add(List.of(id(drink.source())));
                for(int i=0;i<drink.extraCups();i++) slots.add(List.of(id(drink.cup())));
            }
            boolean monsterPot=typeId.equals("dungeonsdelight:monster_cooking");
            if ((monsterPot || typeId.equals("farmersdelight:cooking")) && !slots.isEmpty() && slots.size() <= 6) {
                ItemStack serving = servingContainer(r);
                if (!serving.isEmpty()) {
                    for (int i = 0; i < out.getCount(); i++) slots.add(List.of(id(serving.getItem())));
                }
                st = monsterPot ? Station.MONSTER_POT : Station.COOKING_POT;
            }
        } catch (Exception | LinkageError e) {
            special = true;
        }
        // Every recipe is recorded with its full data, even machine types bots cannot work or recipes with ingredients
        // that do not resolve to plain items. Only complete supported ones become planner recipes.
        if (!special && slots.size()==1 && out.getComponentsPatch().isEmpty()
                && (st==Station.SMOKER || st==Station.FURNACE || st==Station.BLAST_FURNACE)) {
            b.recipeInfo(id,typeId,st==Station.SMOKER?Station.SMOKING:Station.BLASTING,item,out.getCount(),0,slots);
        }
        b.recipeInfo(id, typeId, special ? null : st, item, st==Station.CHANCE_WASH?1:out.getCount(), ticks, slots);
        if (!special && r instanceof CraftingRecipe grid && (st == Station.HAND || st == Station.TABLE)) {
            var ingredients = grid.getIngredients();
            for (int i = 0; i < ingredients.size(); i++) {
                if (ingredients.get(i).isEmpty()) continue;
                for (var sample : ingredients.get(i).getItems()) {
                    if (sample.isEmpty() || !sample.getComponentsPatch().isEmpty()) continue;
                    var returned = remainder(grid, i, sample);
                    if (!returned.isEmpty()) b.remainder(id, id(sample.getItem()), id(returned.getItem()),
                            sample.getMaxDamage(), Math.max(0, returned.getDamageValue() - sample.getDamageValue()));
                }
            }
        }
    }

    /** Probe a complete grid, including holes, on copies because some recipes mutate their input. */
    public static ItemStack remainder(CraftingRecipe recipe, int slot, ItemStack actual) {
        try {
            var inputs = recipe.getIngredients();
            int width = gridWidth(recipe);
            int height = Math.ceilDiv(inputs.size(), width);
            List<ItemStack> grid = new ArrayList<>();
            for (int i = 0; i < width * height; i++) {
                if (i == slot) grid.add(actual.copyWithCount(1));
                else if (i >= inputs.size() || inputs.get(i).isEmpty()) grid.add(ItemStack.EMPTY);
                else grid.add(inputs.get(i).getItems()[0].copyWithCount(1));
            }
            var input = net.minecraft.world.item.crafting.CraftingInput.of(width, height, grid);
            return recipe.getRemainingItems(input).get(slot);
        } catch (RuntimeException | LinkageError unsupported) {
            return ItemStack.EMPTY;
        }
    }

    public static int gridWidth(CraftingRecipe recipe) {
        return recipe instanceof ShapedRecipe shaped ? shaped.getWidth()
                : Math.min(recipe.getIngredients().size(), fitsHand(recipe) ? 2 : 3);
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

    private static boolean consumesHeldItem(Object op) throws ReflectiveOperationException {
        return !(boolean)op.getClass().getMethod("shouldKeepHeldItem").invoke(op);
    }

    private static Station deploymentStation(Recipe<?> recipe, int count) throws ReflectiveOperationException {
        var sequence = (List<?>)recipe.getClass().getMethod("getSequence").invoke(recipe);
        int loops = (int)recipe.getClass().getMethod("getLoops").invoke(recipe);
        if (count < 2 || count > 129) return null;
        int deployments = 0;
        for (Object step : sequence) {
            var op = (Recipe<?>)step.getClass().getMethod("getAsAssemblyRecipe").invoke(step);
            var type = BuiltInRegistries.RECIPE_TYPE.getKey(op.getType());
            if (ResourceLocation.parse("create:deploying").equals(type) && consumesHeldItem(op)) {
                deployments++;
                continue;
            }
            // One final press can finish a deterministic sequence (e.g. tracks).
            if (ResourceLocation.parse("create:pressing").equals(type) && loops == 1
                    && deployments == sequence.size() - 1 && count == deployments + 1
                    && ((List<?>)recipe.getClass().getField("resultPool").get(recipe)).size() == 1)
                return Station.DEPLOY_PRESS;
            return null;
        }
        return count == 1L + (long)loops * deployments ? Station.DEPLOYER : null;
    }

    // Create exposes the base and the operations separately. The base is used
    // once, while the deployers' additional inputs repeat on each loop.
    public static List<Ingredient> assemblyInputs(Recipe<?> recipe) throws ReflectiveOperationException {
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
        Map<Station, Double> stationDistances = new EnumMap<>(Station.class);
        near.addAll(q.near);
        for (BlockState s : q.around.keySet()) {
            Station st = station(s);
            if (st != null && !q.avoid.contains(blockId(s.getBlock())) && !(st==Station.STOVE && q.avoid.contains(st.item))) {
                near.add(st);
                if (q.nearestSquared.containsKey(s)) {
                    double dist = Math.sqrt(Math.max(0, q.nearestSquared.getInt(s)));
                    stationDistances.merge(st, dist, Math::min);
                }
            }
        }
        if (near.contains(Station.PRESS) && q.around.keySet().stream().anyMatch(s -> blockId(s.getBlock()).equals("create:spout"))) {
            near.add(Station.SPOUT);
            if (stationDistances.containsKey(Station.PRESS)) stationDistances.putIfAbsent(Station.SPOUT, stationDistances.get(Station.PRESS));
        }

        if (near.contains(Station.MIXER)) {
            near.add(Station.COMPACTOR);
            if (stationDistances.containsKey(Station.MIXER)) stationDistances.putIfAbsent(Station.COMPACTOR, stationDistances.get(Station.MIXER));
        }
        if (near.contains(Station.DEPLOYER) && near.contains(Station.PRESS)
                && q.around.keySet().stream().anyMatch(s -> blockId(s.getBlock()).equals("create:mechanical_press"))) {
            near.add(Station.DEPLOY_PRESS);
            if (stationDistances.containsKey(Station.DEPLOYER) && stationDistances.containsKey(Station.PRESS)) {
                stationDistances.putIfAbsent(Station.DEPLOY_PRESS, Math.max(stationDistances.get(Station.DEPLOYER), stationDistances.get(Station.PRESS)));
            }
        }
        Map<Integer, List<Integer>> life = new java.util.HashMap<>();
        q.toolLife.forEach((name, values) -> {
            int index = book.id(name);
            if (index >= 0) life.put(index, values);
        });
        var request = new Planner.Request(book, goal, q.count, stock, tools, sources, toolSets, near,
                stationDistances, Map.of(), q.bannedRecipes, q.maxMicros, life);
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
        if (blockId(b).equals(Station.DEPLOYER.item)) return Station.DEPLOYER;
        if (blockId(b).equals(Station.MIXER.item)) return Station.MIXER;
        if (blockId(b).equals(Station.SAW.item)) return Station.SAW;
        if (blockId(b).equals(Station.DRAIN.item)) return Station.DRAIN;
        if (blockId(b).equals(Station.CRUSHER.item)) return Station.CRUSHER;
        if (blockId(b).equals(Station.MILL.item)) return Station.MILL;
        if (blockId(b).equals(Station.GRID.item)) return Station.GRID;
        if (blockId(b).equals(Station.PRESS.item)) return Station.PRESS;
        if (blockId(b).equals(Station.CUTTING_BOARD.item)) return Station.CUTTING_BOARD;
        if ((b==net.minecraft.world.level.block.Blocks.CAMPFIRE || b==net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE
                || blockId(b).equals(Station.STOVE.item) || blockId(b).equals("ends_delight:end_stove")
                || blockId(b).equals("dungeonsdelight:dungeon_stove")) && s.getOptionalValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT).orElse(false)) return Station.STOVE;
        if (blockId(b).equals(Station.KEG.item)) return Station.KEG;
        if (blockId(b).equals(Station.MONSTER_POT.item)) return Station.MONSTER_POT;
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
            int nearest=Integer.MAX_VALUE;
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
                sum.nearest=Math.min(sum.nearest,q.nearestSquared.getInt(s));
                sum.supply += e.getIntValue() * d.perBlock();
                sum.count += e.getIntValue();
                sum.hardness = Math.max(sum.hardness, Math.max(0, s.getBlock().defaultDestroyTime()));
            }
        }
        List<Planner.Source> out = new ArrayList<>();
        sums.forEach((key, s) -> {
            double per = s.supply / s.count;
            // Ingredient sets already encode recipe tags. Charge for travel before preferring plentiful variants.
            double cost = (4 + s.hardness + Math.sqrt(Math.max(0, s.nearest)) / Planner.WALK_SPEED + 2 / (1 + s.count / 8)) / per;
            if (s.supply >= 1) out.add(new Planner.Source(key.item, List.copyOf(s.blocks), (int) Math.min(1_000_000, s.supply), cost, key.tools));
        });
        // A rule grants permission to try storage, not a guarantee that it has stock.
        for (String product : q.supplies) {
            int id = k.book.id(product);
            if (id >= 0) out.add(new Planner.Source(id, List.of(), 2304, 0.01, -1, true));
        }
        int honey=k.book.id("minecraft:honey_bottle");
        if(honey>=0) {
            int ready=q.around.reference2IntEntrySet().stream()
                .filter(e->e.getKey().getBlock() instanceof net.minecraft.world.level.block.BeehiveBlock
                    && e.getKey().getOptionalValue(net.minecraft.world.level.block.BeehiveBlock.HONEY_LEVEL).orElse(0)==5)
                .mapToInt(e->e.getIntValue()).sum();
            if(ready>0) out.add(new Planner.Source(honey,List.of(),ready,0.1,-1));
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
