package dev.autisnautics.npc.ai;

import com.mojang.logging.LogUtils;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.craft.CraftPlanning;
import dev.autisnautics.npc.craft.Plan;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import dev.autisnautics.npc.craft.Survey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * Makes an item on request. Deciding and doing are apart: {@link CraftPlanning} turns a snapshot (what the bot has, what
 * blocks are around) into a {@link Plan} on its own thread, and this class carries the plan out step by step with a
 * player's means: mining, the crafting grid, a crafting table, a furnace. When a step does not work out, it rules the
 * cause out and asks for a new plan from what it has by then. That is also how an order goes on after a restart.
 */
public final class Crafter {
    private static final Logger LOG = LogUtils.getLogger();
    private enum Phase { SURVEY, PLAN, RUN, TIDY }

    private static final int MAX_REPLANS = 12;
    private static final int STATION_SEARCH = 24;

    private final BotPlayer bot;
    private final Navigator nav;
    private final BotBrain brain;
    private final Gatherer gatherer;
    private final BlockFinder stations;

    private Phase phase = Phase.SURVEY;
    @Nullable private Survey survey;
    @Nullable private CompletableFuture<Plan> asked;
    @Nullable private Plan plan;
    private int step, replans;
    private boolean announced;
    @Nullable private Component report; // said once everything is tidied up
    private final Set<String> bannedRecipes = new HashSet<>(), avoid = new HashSet<>();

    // the step at hand
    private int target = -1;       // gather: how many to have in the end
    private int made, wait, stalls;
    @Nullable private BlockPos station;
    private boolean searched, goingBack, wentBack;
    @Nullable private BlockPos land, back; // where it last stood on dry ground; where it goes back to
    private int loaded, smelted;   // smelt: in the furnace now, taken out so far
    private int smeltTicks;

    Crafter(BotPlayer bot, Navigator nav, Miner miner, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.brain = brain;
        this.gatherer = new Gatherer(bot, nav, miner, brain);
        this.stations = new BlockFinder(bot);
    }

    /** The workers have been replaced. */
    void rethink() {
        gatherer.rethink();
        stations.reset();
        survey = null;
    }

    void reset() {
        Clicks.close(bot);
        phase = Phase.SURVEY;
        if (survey != null) survey.cancel();
        survey = null;
        asked = null;
        plan = null;
        replans = 0;
        land = null;
        announced = false;
        report = null;
        bannedRecipes.clear();
        avoid.clear();
        beginStep();
    }

    private void beginStep() {
        target = -1;
        made = 0;
        wait = 0;
        stalls = 0;
        station = null;
        searched = false;
        goingBack = false;
        back = null;
        wentBack = false;
        loaded = 0;
        smelted = 0;
        smeltTicks = 0;
        gatherer.reset();
        stations.reset();
    }

    void tick(Order o) {
        if (bot.onGround() && !bot.isInWater()) land = Ships.nativeBlock(bot);
        switch (phase) {
            case SURVEY -> {
                if (o.count > 0 && o.progress >= o.count) {
                    conclude(o.blocks.startsWith("@") ? Component.translatable("autisnautics_npc.msg.got_tool", goalName(o))
                        : Component.translatable("autisnautics_npc.msg.crafted", o.progress, goalName(o)));
                    return;
                }
                if (survey == null) survey = new Survey(BotManager.get().thinking, bot.serverLevel(), o.pos, o.radius);
                if (!survey.step()) return;
                asked = BotManager.get().crafting.ask(bot.serverLevel().getServer(), question(o));
                survey = null;
                phase = Phase.PLAN;
            }
            case PLAN -> {
                if (!asked.isDone()) return;
                try {
                    plan = asked.join();
                } catch (RuntimeException e) {
                    LOG.error("[autisnautics_npc] planning {} failed", o.blocks, e);
                    conclude(Component.translatable("autisnautics_npc.msg.craft_failed", goalName(o)));
                    return;
                }
                asked = null;
                LOG.info("[autisnautics_npc] <{}> plan for {} x{}: {} in {} us {}", bot.record.name, o.blocks, o.count - o.progress, plan.status(), plan.micros(),
                    plan.ok() ? plan.steps() : plan.missing());
                if (!plan.ok()) {
                    conclude(plan.status() == Plan.Status.TOO_COMPLEX ? Component.translatable("autisnautics_npc.msg.craft_complex", goalName(o)) : explain(o, plan));
                    return;
                }
                if (!announced) announce(o, plan);
                announced = true;
                step = 0;
                beginStep();
                phase = Phase.RUN;
            }
            case RUN -> {
                if (step >= plan.steps().size()) {
                    phase = Phase.SURVEY; // counts as done there, or goes on if something was lost on the way
                    if (o.progress < o.count && ++replans > MAX_REPLANS) conclude(Component.translatable("autisnautics_npc.msg.craft_failed", goalName(o)));
                    return;
                }
                Plan.Step s = plan.steps().get(step);
                boolean done = switch (s) {
                    case Plan.Gather g -> gather(o, g);
                    case Plan.Craft c -> craft(o, c);
                    case Plan.Smelt m -> smelt(o, m);
                };
                if (done && phase == Phase.RUN && plan != null) {
                    step++;
                    beginStep();
                }
            }
            case TIDY -> {
                if (takeBack(o)) brain.finish(report);
            }
        }
    }

    // ------------------------------------------------------------------ asking

    private CraftPlanning.Question question(Order o) {
        Map<String, Integer> stock = new HashMap<>();
        Set<String> tools = new HashSet<>();
        Inventory inv = bot.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) count(inv.getItem(i), stock, tools);
        for (ItemStack s : Packs.contents(bot)) count(s, stock, tools);
        for (BlockPos p : o.placed) { // its own table and furnace, still standing somewhere
            BlockState st = bot.level().isLoaded(p) ? bot.level().getBlockState(p) : Blocks.AIR.defaultBlockState();
            if (CraftPlanning.station(st) != null) stock.merge(id(st.getBlock().asItem()), 1, Integer::sum);
        }
        return new CraftPlanning.Question(o.blocks, o.count - o.progress, stock, tools, survey.counts(), Set.of(),
            Set.copyOf(bannedRecipes), Set.copyOf(avoid), NpcConfig.CRAFT_MAX_PLAN_MILLIS.get() * 1000L);
    }

    private static void count(ItemStack s, Map<String, Integer> stock, Set<String> tools) {
        if (s.isEmpty()) return;
        // used up only if there is nothing special about it: not worn, named, enchanted or filled
        if (s.getComponentsPatch().isEmpty()) stock.merge(id(s.getItem()), s.getCount(), Integer::sum);
        if (s.get(DataComponents.TOOL) != null && !InventoryHelper.nearlyBroken(s)) tools.add(id(s.getItem()));
    }

    private static String id(Item i) {
        return BuiltInRegistries.ITEM.getKey(i).toString();
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
    }

    private static Component name(String id) {
        ResourceLocation rl = ResourceLocation.parse(id);
        return BuiltInRegistries.ITEM.containsKey(rl) ? item(id).getDescription() : BuiltInRegistries.BLOCK.get(rl).getName();
    }

    static Component goalName(Order o) {
        return o.blocks.startsWith("@") ? Component.translatable("autisnautics_npc.msg.tool_for", BuiltInRegistries.BLOCK.get(ResourceLocation.parse(o.blocks.substring(1))).getName())
            : name(o.blocks);
    }

    private static MutableComponent list(List<? extends Component> parts) {
        MutableComponent c = Component.empty();
        for (int i = 0; i < parts.size(); i++) c.append(i == 0 ? "" : ", ").append(parts.get(i));
        return c;
    }

    private void announce(Order o, Plan p) {
        Map<String, Integer> fetch = new java.util.LinkedHashMap<>();
        for (Plan.Step s : p.steps()) if (s instanceof Plan.Gather g) fetch.merge(g.item(), g.count(), Integer::sum);
        if (fetch.isEmpty()) return;
        List<Component> parts = fetch.entrySet().stream().<Component>map(e -> Component.literal(e.getValue() + " ").append(name(e.getKey()))).toList();
        brain.say(Component.translatable("autisnautics_npc.msg.craft_fetch", goalName(o), list(parts)));
    }

    private Component explain(Order o, Plan p) {
        List<Component> parts = p.missing().stream().<Component>map(m -> {
            MutableComponent what = Component.literal(m.count() + " ").append(m.item().startsWith("@") ? goalName(o) : name(m.item()));
            return switch (m.why()) {
                case NOT_NEARBY -> Component.translatable("autisnautics_npc.msg.missing_far", what, list(m.from().stream().map(Crafter::name).toList()), o.radius);
                case MACHINE -> Component.translatable("autisnautics_npc.msg.missing_machine", what, String.join(", ", m.from()));
                case UNKNOWN -> Component.translatable("autisnautics_npc.msg.missing_unknown", what);
            };
        }).toList();
        return Component.translatable("autisnautics_npc.msg.craft_missing", goalName(o), list(parts));
    }

    // ------------------------------------------------------------------ ending

    private void conclude(Component msg) {
        Clicks.close(bot);
        nav.stop();
        report = msg;
        phase = Phase.TIDY;
        beginStep();
    }

    private void replan(String why) {
        LOG.info("[autisnautics_npc] <{}> new plan: {}", bot.record.name, why);
        Clicks.close(bot);
        nav.stop();
        beginStep();
        phase = Phase.SURVEY;
        if (++replans > MAX_REPLANS) conclude(Component.translatable("autisnautics_npc.msg.craft_failed", goalName(bot.record.order)));
    }

    /** Picks up what the bot placed. True when there is nothing left to pick up. */
    private boolean takeBack(Order o) {
        while (!o.placed.isEmpty()) {
            BlockPos p = o.placed.get(0);
            BlockState st = bot.level().getBlockState(p);
            boolean leave = CraftPlanning.station(st) == null || !InventoryHelper.canHarvest(bot, st)
                || InventoryHelper.isFull(bot) && !Packs.stowExtra(bot);
            if (!leave) {
                Clicks.close(bot);
                Gatherer.Result r = gatherer.takeBack(p, st.getBlock());
                if (r == Gatherer.Result.RUNNING) return false;
                leave = r != Gatherer.Result.DONE;
                if (!leave) LOG.info("[autisnautics_npc] <{}> took back its {}", bot.record.name, id(st.getBlock().asItem()));
            } else if (gatherer.collecting()) {
                if (gatherer.takeBack(p, st.getBlock()) == Gatherer.Result.RUNNING) return false;
                leave = false;
            }
            if (leave && CraftPlanning.station(st) != null) brain.say(Component.translatable("autisnautics_npc.msg.left_station", st.getBlock().getName(), p.toShortString()));
            o.placed.remove(0);
            gatherer.reset();
        }
        return true;
    }

    // ------------------------------------------------------------------ gather

    private int have(Item i) {
        int n = 0;
        Inventory inv = bot.getInventory();
        for (int s = 0; s < inv.getContainerSize(); s++) if (inv.getItem(s).is(i)) n += inv.getItem(s).getCount();
        for (ItemStack s : Packs.contents(bot)) if (s.is(i)) n += s.getCount();
        return n;
    }

    private boolean gather(Order o, Plan.Gather g) {
        if (target < 0) {
            if (!takeBack(o)) return false; // going off: take the table and furnace along
            target = have(item(g.item())) + g.count();
            gatherer.reset();
        }
        Item want = item(g.item());
        Gatherer.Result r = gatherer.work(String.join(";", g.blocks()), o.pos, o.radius, BlockFinder.Mode.MATERIAL, () -> have(want) >= target);
        switch (r) {
            case DONE -> { return true; }
            case FULL -> conclude(Component.translatable("autisnautics_npc.msg.craft_full", goalName(o)));
            case NO_TOOL -> replan("needs another tool for " + g.blocks());
            case NONE -> {
                for (String b : g.blocks()) avoid.add(dev.autisnautics.npc.craft.RecipeBook.blockId(b));
                replan("cannot get to any more " + g.blocks());
            }
            default -> { }
        }
        return false;
    }

    // ------------------------------------------------------------------ stations

    private static Block block(Station s) {
        return switch (s) {
            case TABLE -> Blocks.CRAFTING_TABLE;
            case FURNACE -> Blocks.FURNACE;
            case BLAST_FURNACE -> Blocks.BLAST_FURNACE;
            case SMOKER -> Blocks.SMOKER;
            case HAND -> Blocks.AIR;
        };
    }

    /** Has the station's screen open, going to one or putting one down first. */
    private boolean atStation(Order o, Station s) {
        if (s == Station.HAND) {
            Clicks.close(bot);
            return true;
        }
        boolean open = s == Station.TABLE ? bot.containerMenu instanceof net.minecraft.world.inventory.CraftingMenu : bot.containerMenu instanceof AbstractFurnaceMenu;
        if (open) return true;
        Block b = block(s);
        if (station != null && !bot.level().getBlockState(station).is(b)) station = null;
        if (station == null) {
            for (BlockPos p : o.placed) if (bot.level().isLoaded(p) && bot.level().getBlockState(p).is(b)) station = p;
        }
        if (station == null && !searched) { // one that stands here already?
            boolean own = have(b.asItem()) > 0;
            if (!stations.running()) stations.start(st -> st.is(b), Ships.nativeBlock(bot), own ? 6 : Math.max(STATION_SEARCH, o.radius), BlockFinder.Mode.STATION);
            if (!stations.step()) return false;
            searched = true;
            BlockPos p = stations.result();
            if (p != null && Protection.canUse(bot, p) && (s == Station.TABLE || empty(p))) station = p;
        }
        if (goingBack) { // no room where it is (a shaft, under water): try where it was asked
            if (back == null) back = land != null && bot.level().isLoaded(o.pos) && !bot.level().getFluidState(o.pos).isEmpty() ? land : o.pos;
            Navigator.State st = nav.moveTo(Target.feet(Vec3.atBottomCenterOf(back), back == land ? 0.9 : 3), back.asLong());
            if (st == Navigator.State.ARRIVED || st == Navigator.State.FAILED) {
                goingBack = false;
                back = null;
                nav.stop();
                stalls = 0;
            } else {
                nav.tick();
            }
            return false;
        }
        if (station == null) {
            if (bot.isInWater() && !wentBack) {
                goingBack = wentBack = true;
                return false;
            }
            if ((bot.onGround() || bot.isInWater()) && --wait <= 0) { // afloat there is no place either, but it must not wait for ground
                wait = 10;
                station = putDown(o, b);
                if (station == null && ++stalls > 3) {
                    if (have(b.asItem()) == 0) {
                        avoid.add(BuiltInRegistries.BLOCK.getKey(b).toString()); // the one that was counted on is of no use
                        replan("no " + b.asItem() + " to use");
                    } else if (!wentBack) {
                        goingBack = wentBack = true;
                    } else {
                        conclude(Component.translatable("autisnautics_npc.msg.no_room", b.getName()));
                    }
                }
            }
            return false;
        }
        if (!bot.canInteractWithBlock(station, -0.5)) {
            Navigator.State st = nav.moveTo(Target.near(Vec3.atCenterOf(station), 3.5), station.asLong());
            if (st == Navigator.State.FAILED || st == Navigator.State.ARRIVED && !bot.canInteractWithBlock(station, 0.5)) {
                stations.blacklist.add(station.asLong());
                o.placed.remove(station);
                station = null;
                searched = false;
                nav.stop();
                if (++stalls > 4) {
                    avoid.add(BuiltInRegistries.BLOCK.getKey(b).toString());
                    replan("cannot get to a " + b.asItem());
                }
                return false;
            }
            nav.tick();
            return false;
        }
        nav.stop();
        if (--wait > 0) return false;
        wait = 5;
        if (Clicks.open(bot, station)) return false; // next tick, like a screen coming up
        if (++stalls > 4) {
            avoid.add(BuiltInRegistries.BLOCK.getKey(b).toString());
            replan("cannot open the " + b.asItem());
        }
        return false;
    }

    private boolean empty(BlockPos furnace) {
        return bot.level().getBlockEntity(furnace) instanceof Container c && c.isEmpty();
    }

    @Nullable
    private BlockPos putDown(Order o, Block b) {
        Item i = b.asItem();
        int slot = slotOf(s -> s.is(i));
        if (slot < 0 && Packs.fetch(bot, s -> s.is(i), 1) > 0) slot = slotOf(s -> s.is(i));
        if (slot < 0) return null;
        ServerLevel level = bot.serverLevel();
        BlockPos feet = Ships.nativeBlock(bot), best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(feet.offset(-3, -1, -3), feet.offset(3, 1, 3))) {
            double d = p.distSqr(feet);
            if (d < 1 || d >= bd || !level.getBlockState(p).canBeReplaced() || !level.getFluidState(p).isEmpty()
                || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)
                || !bot.canInteractWithBlock(p.below(), -0.5) || !Protection.canPlace(bot, p)) continue;
            if (Ships.at(level, feet) == null && !level.getEntities(null, new AABB(p)).isEmpty()) continue;
            bd = d;
            best = p.immutable();
        }
        if (best == null) return null;
        InventoryHelper.select(bot, slot);
        bot.setShiftKeyDown(true); // so that a chest below is not opened instead
        BlockPos on = level.getBlockState(best).isAir() ? best.below() : best;
        Clicks.use(bot, on, Direction.UP);
        bot.setShiftKeyDown(false);
        if (!level.getBlockState(best).is(b)) return null;
        o.placed.add(best);
        return best;
    }

    private int slotOf(Predicate<ItemStack> which) {
        Inventory inv = bot.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) if (!inv.getItem(i).isEmpty() && which.test(inv.getItem(i))) return i;
        return -1;
    }

    // ------------------------------------------------------------------ craft

    private boolean craft(Order o, Plan.Craft c) {
        if (made >= c.times()) {
            Clicks.close(bot);
            return true;
        }
        if (!atStation(o, c.station())) return false;
        if (--wait > 0) return false;
        // every change of the grid makes the game look through all recipes, so bots take turns
        if (!BotManager.get().craftTurn()) return false;
        wait = 4;
        RecipeHolder<?> h = bot.serverLevel().getRecipeManager().byKey(ResourceLocation.parse(c.recipe())).orElse(null);
        if (h == null) {
            replan("recipe " + c.recipe() + " is gone");
            return false;
        }
        fetch(h);
        RecipeBookMenu<?, ?> menu = (RecipeBookMenu<?, ?>) bot.containerMenu;
        Slot result = menu.getSlot(menu.getResultSlotIndex());
        bot.getRecipeBook().add(h); // a player looks it up
        menu.handlePlacement(false, h, bot);
        ItemStack out = result.getItem().copy();
        Item want = item(c.item());
        int before = have(want);
        if (out.is(want)) menu.clicked(result.index, 0, ClickType.QUICK_MOVE, bot);
        int got = have(want) - before;
        for (int i = 0; i < menu.getGridWidth() * menu.getGridHeight() + 1; i++) { // take back what is left in the grid
            Slot s = menu.getSlot(i);
            if (i != menu.getResultSlotIndex() && s.hasItem()) menu.clicked(s.index, 0, ClickType.QUICK_MOVE, bot);
        }
        if (got <= 0) {
            if (InventoryHelper.isFull(bot) && !Packs.stowExtra(bot)) {
                conclude(Component.translatable("autisnautics_npc.msg.craft_full", goalName(o)));
            } else if (++stalls > 2) {
                if (!out.is(want) && hasAll(h)) bannedRecipes.add(c.recipe()); // the grid makes something else of it
                replan("crafting " + c.recipe() + " gave " + out);
            }
            return false;
        }
        bot.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
        stalls = 0;
        made++;
        progress(o, want, got);
        return false;
    }

    /** Counts what was asked for as soon as it exists, so a restart does not make it twice. */
    private void progress(Order o, Item i, int n) {
        if (o.blocks.startsWith("@") ? step == plan.steps().size() - 1 : i == item(o.blocks)) o.progress += n;
    }

    private boolean hasAll(RecipeHolder<?> h) {
        for (Ingredient in : h.value().getIngredients()) if (!in.isEmpty() && slotOf(in) < 0) return false;
        return true;
    }

    /** Get ingredients out of the backpack that are not in the inventory. */
    private void fetch(RecipeHolder<?> h) {
        Map<Ingredient, Integer> need = new java.util.LinkedHashMap<>();
        for (Ingredient in : h.value().getIngredients()) if (!in.isEmpty()) need.merge(in, 1, Integer::sum);
        need.forEach((in, n) -> {
            int has = 0;
            Inventory inv = bot.getInventory();
            for (int i = 0; i < Inventory.INVENTORY_SIZE && has < n; i++) if (in.test(inv.getItem(i))) has += inv.getItem(i).getCount();
            if (has < n) Packs.fetch(bot, in, n - has);
        });
    }

    // ------------------------------------------------------------------ smelt

    private boolean smelt(Order o, Plan.Smelt m) {
        Item want = item(m.item());
        if (smelted >= m.times()) {
            Clicks.close(bot);
            return true;
        }
        if (loaded > 0) { // wait beside it with the screen closed
            if (station == null || !(bot.level().getBlockEntity(station) instanceof Container c)) {
                replan("the furnace is gone");
                return false;
            }
            smeltTicks++;
            if (smeltTicks % 20 != 0) return false;
            boolean ready = c.getItem(2).getCount() >= loaded * (m.made() / m.times()) || c.getItem(0).isEmpty();
            boolean stuck = smeltTicks > 260 * (loaded + 2);
            if (!ready && !stuck && !(c.getItem(1).isEmpty() && !lit())) return false;
        }
        if (!atStation(o, m.station())) return false;
        if (--wait > 0) return false;
        wait = 3;
        AbstractFurnaceMenu menu = (AbstractFurnaceMenu) bot.containerMenu;
        if (loaded > 0) {
            int before = have(want);
            Clicks.shift(bot, menu, menu.getSlot(2));
            int got = have(want) - before;
            progress(o, want, got);
            smelted += Math.max(got / Math.max(1, m.made() / m.times()), 0);
            for (int i = 0; i < 2; i++) Clicks.shift(bot, menu, menu.getSlot(i)); // what was not used
            Clicks.close(bot);
            loaded = 0;
            if (got == 0 && ++stalls > 2) replan("nothing came out of the furnace");
            return false;
        }
        if (menu.getSlot(0).hasItem() || menu.getSlot(2).hasItem()) { // somebody else's
            stations.blacklist.add(station.asLong());
            station = null;
            searched = true; // put down its own
            Clicks.close(bot);
            if (++stalls > 3) {
                avoid.add(BuiltInRegistries.BLOCK.getKey(block(m.station())).toString());
                replan("the furnace is in use");
            }
            return false;
        }
        RecipeHolder<?> h = bot.serverLevel().getRecipeManager().byKey(ResourceLocation.parse(m.recipe())).orElse(null);
        Ingredient in = h == null || h.value().getIngredients().isEmpty() ? Ingredient.EMPTY : h.value().getIngredients().get(0);
        Predicate<ItemStack> plain = s -> s.getComponentsPatch().isEmpty() && in.test(s);
        int todo = m.times() - smelted;
        if (slotOf(plain) < 0) Packs.fetch(bot, plain, todo);
        Item fuel = item(m.fuel());
        Slot from = Clicks.find(bot, menu, plain);
        if (from == null) {
            replan("nothing to smelt for " + m.recipe());
            return false;
        }
        int n = Math.min(todo, from.getItem().getCount());
        loaded = Clicks.move(bot, menu, from, menu.getSlot(0), n);
        int burn = (m.fuelCount() * loaded + m.times() - 1) / m.times();
        Item planned = fuel;
        if (slotOf(s -> s.is(planned)) < 0 && Packs.fetch(bot, s -> s.is(planned), burn) == 0) {
            int other = slotOf(Crafter::anyFuel); // the planned planks went into something else meanwhile
            if (other >= 0) fuel = bot.getInventory().getItem(other).getItem();
        }
        Item burning = fuel;
        for (int tries = 0; tries < 4 && burn > 0; tries++) {
            Slot f = Clicks.find(bot, menu, s -> s.is(burning));
            if (f == null) break;
            burn -= Clicks.move(bot, menu, f, menu.getSlot(1), burn);
        }
        smeltTicks = 0;
        Clicks.close(bot);
        return false;
    }

    private static boolean anyFuel(ItemStack s) {
        return s.is(net.minecraft.tags.ItemTags.COALS) || s.is(net.minecraft.tags.ItemTags.PLANKS) || s.is(net.minecraft.tags.ItemTags.LOGS_THAT_BURN);
    }

    private boolean lit() {
        BlockState s = bot.level().getBlockState(station);
        return s.hasProperty(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT) && s.getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT);
    }
}
