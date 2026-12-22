package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.SortOpenPayload;
import dev.autisnautics.npc.network.SortRulePayload;
import dev.autisnautics.npc.sort.SortContainers;
import dev.autisnautics.npc.sort.SortFilter.Role;
import dev.autisnautics.npc.sort.SortRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Container sorting against real chests with a real bot. Every test has its own owner, so their settings cannot mix,
 * and counts what is in the chests, on the bots and on the floor before and after.
 */
@PrefixGameTestTemplate(false)
public final class SortTests {
    private static int counter;

    /** One test's containers, bots and owner. */
    private static final class World {
        final GameTestHelper h;
        final UUID owner;
        final List<BlockPos> chests = new ArrayList<>();
        final List<BotPlayer> bots = new ArrayList<>();
        Map<String, Integer> before;

        World(GameTestHelper h) {
            this(h, UUID.randomUUID());
        }

        World(GameTestHelper h, UUID owner) {
            this.h = h;
            this.owner = owner;
            for (int x = 0; x < 24; x++)
                for (int z = 0; z < 24; z++) h.setBlock(x, 0, z, Blocks.STONE);
        }

        BlockPos chest(int x, int z) {
            BlockPos at = new BlockPos(x, 1, z);
            h.setBlock(at, Blocks.CHEST);
            chests.add(at);
            return at;
        }

        /** A double chest along x; returns both halves, the first being the one settings are kept under. */
        BlockPos[] doubleChest(int x, int z) {
            var chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
            BlockPos a = new BlockPos(x, 1, z), b = new BlockPos(x + 1, 1, z);
            h.setBlock(a, chest.setValue(ChestBlock.TYPE, ChestType.LEFT));
            h.setBlock(b, chest.setValue(ChestBlock.TYPE, ChestType.RIGHT));
            chests.add(a); // one handler covers both halves
            var halves = SortContainers.halves(h.getLevel(), h.absolutePos(a));
            h.assertTrue(halves.size() == 2, "not a double chest");
            return halves.getFirst().equals(h.absolutePos(a)) ? new BlockPos[]{a, b} : new BlockPos[]{b, a};
        }

        void rule(BlockPos at, Role role, String... rules) {
            SortRegistry.get(h.getLevel()).put(dimension(), h.absolutePos(at), owner, role, List.of(rules), true);
        }

        String dimension() {
            return h.getLevel().dimension().location().toString();
        }

        ChestBlockEntity be(BlockPos at) {
            return (ChestBlockEntity) h.getLevel().getBlockEntity(h.absolutePos(at));
        }

        IItemHandler handler(BlockPos at) {
            return h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, h.absolutePos(at), null);
        }

        void fill(BlockPos at, ItemStack... stacks) {
            IItemHandler handler = handler(at);
            int slot = 0;
            for (ItemStack stack : stacks) {
                while (!handler.getStackInSlot(slot).isEmpty()) slot++;
                handler.insertItem(slot, stack, false);
            }
        }

        int in(BlockPos at, Item item) {
            IItemHandler handler = handler(at);
            int n = 0;
            for (int i = 0; handler != null && i < handler.getSlots(); i++)
                if (handler.getStackInSlot(i).is(item)) n += handler.getStackInSlot(i).getCount();
            return n;
        }

        BotPlayer bot(int x, int z) {
            Vec3 at = h.absoluteVec(new Vec3(x + 0.5, 1, z + 0.5));
            var record = BotManager.get().hire(owner, "sorttest", "S" + (++counter) + "_" + System.nanoTime() % 10000,
                h.getLevel(), at, null, true);
            h.assertTrue(record.entity != null, "no bot");
            bots.add(record.entity);
            return record.entity;
        }

        void start(BotPlayer bot) {
            h.assertTrue(BotManager.get().sort(bot.record), "no inbox to start from");
        }

        /** Items by kind and components: chests, bots and the floor. */
        Map<String, Integer> census() {
            Map<String, Integer> out = new TreeMap<>();
            for (BlockPos at : chests) {
                IItemHandler handler = handler(at);
                for (int i = 0; handler != null && i < handler.getSlots(); i++) add(out, handler.getStackInSlot(i));
            }
            for (BotPlayer bot : bots) {
                BotPlayer now = bot.record.entity;
                if (now == null || !now.isAlive()) continue;
                var inv = now.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) add(out, inv.getItem(i));
            }
            var area = new AABB(h.absoluteVec(Vec3.ZERO), h.absoluteVec(new Vec3(24, 12, 24)));
            for (ItemEntity item : h.getLevel().getEntitiesOfClass(ItemEntity.class, area)) add(out, item.getItem());
            return out;
        }

        private static void add(Map<String, Integer> out, ItemStack stack) {
            if (stack.isEmpty()) return;
            out.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()) + " " + stack.getComponentsPatch(), stack.getCount(), Integer::sum);
        }

        void conserved() {
            var now = census();
            h.assertTrue(now.equals(before), "items changed: " + before + " -> " + now);
        }

        void end() {
            for (BotPlayer bot : bots)
                if (BotManager.get().byId(bot.record.id) == bot.record) BotManager.get().dismiss(bot.record);
            var reg = SortRegistry.get(h.getLevel());
            for (var e : reg.forOwner(owner, dimension())) reg.remove(dimension(), BlockPos.of(e.posLong()));
        }
    }

    private static boolean sorting(BotPlayer bot) {
        return bot.record.order.type == Order.Type.SORT;
    }

    private static int carried(BotPlayer bot, Item item) {
        return NpcGameTests.count(bot.record.entity, item);
    }

    private static ItemStack of(Item item, int n) {
        return new ItemStack(item, n);
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void sortsAMixedInbox(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), gems = w.chest(20, 3), logs = w.chest(20, 9), ores = w.chest(20, 15),
            gold = w.chest(20, 20), smart = w.chest(12, 20), overflow = w.chest(3, 20);
        w.rule(inbox, Role.INBOX);
        w.rule(gems, Role.FILTERED, "diamond", "minecraft:emerald"); // exact, with and without a namespace
        w.rule(logs, Role.FILTERED, "#logs", "!birch_log");          // tag with a negation
        w.rule(ores, Role.FILTERED, "*_ore");                        // wildcard
        w.rule(gold, Role.FILTERED, "gold_ore");                     // exact beats the wildcard listed before it
        w.rule(smart, Role.FILTERED);                                // only what it already holds
        w.rule(overflow, Role.OVERFLOW, "!rotten_flesh");
        w.fill(smart, of(Items.DIRT, 1));
        w.fill(inbox, of(Items.DIAMOND, 5), of(Items.EMERALD, 3), of(Items.OAK_LOG, 64), of(Items.BIRCH_LOG, 7),
            of(Items.IRON_ORE, 4), of(Items.GOLD_ORE, 2), of(Items.DIRT, 9), of(Items.COBBLESTONE, 20),
            of(Items.APPLE, 6), of(Items.STICK, 11), of(Items.WHEAT_SEEDS, 13), of(Items.ROTTEN_FLESH, 3));
        BotPlayer bot = w.bot(8, 8);
        // its own things, one of them the same kind as something it will carry
        bot.getInventory().add(of(Items.COBBLESTONE, 5));
        bot.getInventory().add(of(Items.IRON_PICKAXE, 1));
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            h.assertTrue(w.in(gems, Items.DIAMOND) == 5 && w.in(gems, Items.EMERALD) == 3, "gems");
            h.assertTrue(w.in(logs, Items.OAK_LOG) == 64 && w.in(logs, Items.BIRCH_LOG) == 0, "logs");
            h.assertTrue(w.in(ores, Items.IRON_ORE) == 4 && w.in(ores, Items.GOLD_ORE) == 0, "ores");
            h.assertTrue(w.in(gold, Items.GOLD_ORE) == 2, "gold");
            h.assertTrue(w.in(smart, Items.DIRT) == 10, "smart " + w.in(smart, Items.DIRT));
            h.assertTrue(w.in(overflow, Items.BIRCH_LOG) == 7 && w.in(overflow, Items.COBBLESTONE) == 20
                && w.in(overflow, Items.APPLE) == 6 && w.in(overflow, Items.STICK) == 11
                && w.in(overflow, Items.WHEAT_SEEDS) == 13, "overflow");
            h.assertTrue(w.in(inbox, Items.ROTTEN_FLESH) == 3, "excluded item left the inbox");
            h.assertTrue(carried(bot, Items.COBBLESTONE) == 5 && carried(bot, Items.IRON_PICKAXE) == 1,
                "its own things were sorted away");
            w.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void fillsWhatFitsAndCarriesOn(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), stone = w.chest(20, 3), overflow = w.chest(20, 20), full = w.chest(3, 20);
        w.rule(inbox, Role.INBOX);
        w.rule(stone, Role.FILTERED, "cobblestone");
        w.rule(full, Role.FILTERED, "diamond");
        w.rule(overflow, Role.OVERFLOW, "!diamond");
        for (int i = 0; i < 26; i++) w.fill(stone, of(Items.BARRIER, 64));
        w.fill(stone, of(Items.COBBLESTONE, 60)); // room for 4
        for (int i = 0; i < 27; i++) w.fill(full, of(Items.BARRIER, 64));
        w.fill(inbox, of(Items.DIAMOND, 8), of(Items.COBBLESTONE, 64), of(Items.COBBLESTONE, 64), of(Items.APPLE, 2));
        BotPlayer bot = w.bot(8, 8);
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            h.assertTrue(w.in(stone, Items.COBBLESTONE) == 64, "partial insert " + w.in(stone, Items.COBBLESTONE));
            h.assertTrue(w.in(overflow, Items.COBBLESTONE) == 124, "rest " + w.in(overflow, Items.COBBLESTONE));
            h.assertTrue(w.in(overflow, Items.APPLE) == 2, "a full chest held up the other items");
            h.assertTrue(w.in(inbox, Items.DIAMOND) == 8, "diamonds had nowhere to go");
            w.end();
        });
    }

    /** One slot left, two kinds that both want it: the loser goes back to the inbox. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void takesBackWhatNoLongerFits(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), overflow = w.chest(20, 3);
        w.rule(inbox, Role.INBOX);
        w.rule(overflow, Role.OVERFLOW);
        for (int i = 0; i < 26; i++) w.fill(overflow, of(Items.BARRIER, 64));
        w.fill(inbox, of(Items.APPLE, 2), of(Items.STICK, 3));
        BotPlayer bot = w.bot(8, 8);
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            h.assertTrue(w.in(overflow, Items.APPLE) == 2 && w.in(inbox, Items.STICK) == 3, "wrong split");
            h.assertTrue(carried(bot, Items.STICK) == 0, "kept the sticks");
            w.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void leavesItemsWithNoDestination(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), gems = w.chest(20, 3);
        w.rule(inbox, Role.INBOX);
        w.rule(gems, Role.FILTERED, "diamond");
        for (int i = 0; i < 27; i++) w.fill(inbox, of(Items.STICK, 1 + i % 3)); // past the first page of slots
        BotPlayer bot = w.bot(8, 8);
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            h.assertTrue(w.in(gems, Items.STICK) == 0, "moved without a rule");
            w.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void keepsItemComponents(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), overflow = w.chest(20, 3);
        w.rule(inbox, Role.INBOX);
        w.rule(overflow, Role.OVERFLOW);
        var enchantments = h.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        ItemStack sword = of(Items.DIAMOND_SWORD, 1);
        sword.enchant(enchantments.getOrThrow(Enchantments.SHARPNESS), 3);
        sword.setDamageValue(100);
        ItemStack named = of(Items.STONE, 12);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Keepsake"));
        ItemStack worn = of(Items.IRON_CHESTPLATE, 1);
        worn.setDamageValue(7);
        w.fill(inbox, sword.copy(), named.copy(), of(Items.STONE, 5), worn.copy());
        BotPlayer bot = w.bot(8, 8);
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            for (ItemStack wanted : List.of(sword, named, worn)) {
                IItemHandler handler = w.handler(overflow);
                boolean found = false;
                for (int i = 0; i < handler.getSlots(); i++) found |= ItemStack.matches(handler.getStackInSlot(i), wanted);
                h.assertTrue(found, "lost or changed " + wanted);
            }
            h.assertTrue(w.in(inbox, Items.STONE) == 0 && w.in(overflow, Items.STONE) == 17, "stone");
            w.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "sort_a")
    public static void settingsAndCargoSurviveSaving(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), logs = w.chest(8, 3);
        w.rule(inbox, Role.INBOX);
        w.rule(logs, Role.FILTERED, "#logs", "!birch_log", "diamond");
        var registries = h.getLevel().registryAccess();
        SortRegistry copy = SortRegistry.load(SortRegistry.get(h.getLevel()).save(new CompoundTag(), registries), registries);
        h.assertTrue(copy.get(w.dimension(), h.absolutePos(inbox)).role() == Role.INBOX, "inbox lost");
        var loaded = copy.get(w.dimension(), h.absolutePos(logs));
        h.assertTrue(loaded.role() == Role.FILTERED && loaded.smartMatch() && loaded.rules().size() == 3
            && loaded.rules().get(2).pattern().equals("minecraft:diamond"), "rules lost: " + loaded);

        Order order = Order.sort(h.absolutePos(inbox), Order.stay(h.absolutePos(logs)));
        ItemStack named = of(Items.APPLE, 1);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Keepsake"));
        order.cargo.add(new Order.Cargo(named, 200, h.absolutePos(inbox)));
        order.progress = 7;
        Order again = Order.load(order.save());
        h.assertTrue(again.type == Order.Type.SORT && again.progress == 7 && again.resume.type == Order.Type.STAY, "order lost");
        h.assertTrue(again.cargo.size() == 1 && again.cargo.getFirst().count() == 200
            && ItemStack.isSameItemSameComponents(again.cargo.getFirst().item(), named)
            && again.cargo.getFirst().from().equals(h.absolutePos(inbox)), "cargo lost");
        w.end();
        h.succeed();
    }

    /** A new order, sleep and wake, dismissal and death, each while it has items in hand. */
    private static void interrupted(GameTestHelper h, java.util.function.BiConsumer<World, BotPlayer> interruption,
                                    java.util.function.BiConsumer<World, BotPlayer> after) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), overflow = w.chest(20, 20);
        w.rule(inbox, Role.INBOX);
        w.rule(overflow, Role.OVERFLOW);
        w.fill(inbox, of(Items.APPLE, 10), of(Items.STICK, 11), of(Items.COBBLESTONE, 12));
        BotPlayer bot = w.bot(5, 5);
        bot.getInventory().add(of(Items.EMERALD, 2));
        w.before = w.census();
        w.start(bot);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(carried(bot, Items.APPLE) == 10 && carried(bot, Items.COBBLESTONE) == 12, "not carrying yet"))
            .thenExecute(() -> {
                w.conserved();
                interruption.accept(w, bot);
                w.conserved();
            })
            .thenExecuteAfter(60, () -> w.conserved())
            .thenWaitUntil(() -> after.accept(w, bot))
            .thenExecute(() -> {
                w.conserved();
                w.end();
            })
            .thenSucceed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 800, batch = "sort_a")
    public static void anotherOrderKeepsTheCargoOnTheBot(GameTestHelper h) {
        interrupted(h, (w, bot) -> BotManager.get().issueOrder(bot.record, Order.stay(bot.blockPosition())), (w, bot) -> {
            h.assertTrue(carried(bot, Items.APPLE) == 10 && w.in(new BlockPos(20, 1, 20), Items.APPLE) == 0, "moved after the order changed");
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 1600, batch = "sort_a")
    public static void sleepingAndWakingFinishesTheJob(GameTestHelper h) {
        interrupted(h, (w, bot) -> {
            // the order as it would come back from disk
            bot.record.order = Order.load(bot.record.order.save());
            BotManager.get().sleep(bot.record);
            h.assertTrue(bot.record.entity == null, "did not sleep");
            BotManager.get().wake(bot.record, null, null); // its inventory can only be counted once it is back
        },(w, bot) -> {
            h.assertTrue(bot.record.entity != null && bot.record.order.type != Order.Type.SORT, "still sorting");
            BlockPos overflow = new BlockPos(20, 1, 20);
            h.assertTrue(w.in(overflow, Items.APPLE) == 10 && w.in(overflow, Items.STICK) == 11
                && w.in(overflow, Items.COBBLESTONE) == 12, "not all delivered");
            h.assertTrue(carried(bot, Items.EMERALD) == 2, "own things moved");
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 800, batch = "sort_a")
    public static void dismissalDropsTheCargo(GameTestHelper h) {
        interrupted(h, (w, bot) -> BotManager.get().dismiss(bot.record), (w, bot) -> {});
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 800, batch = "sort_death")
    public static void deathDropsTheCargo(GameTestHelper h) {
        interrupted(h, (w, bot) -> bot.kill(), (w, bot) -> {});
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void doesNotEatOrBuildWithCargo(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), overflow = w.chest(20, 20);
        w.rule(inbox, Role.INBOX);
        w.rule(overflow, Role.OVERFLOW);
        w.fill(inbox, of(Items.BREAD, 16), of(Items.DIRT, 30));
        BotPlayer bot = w.bot(5, 5);
        bot.getFoodData().setFoodLevel(8);
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            h.assertTrue(w.in(overflow, Items.BREAD) == 16, "ate the cargo");
            w.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void brokenDestinationAndInbox(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), gone = w.chest(20, 20), overflow = w.chest(20, 3);
        w.rule(inbox, Role.INBOX);
        w.rule(gone, Role.FILTERED, "apple");
        w.rule(overflow, Role.OVERFLOW, "!stick");
        w.rule(w.chest(3, 20), Role.FILTERED, "stick");
        w.fill(inbox, of(Items.APPLE, 10), of(Items.STICK, 11));
        BotPlayer bot = w.bot(5, 5);
        w.before = w.census();
        w.start(bot);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(carried(bot, Items.APPLE) == 10 && carried(bot, Items.STICK) == 11, "not carrying yet"))
            .thenExecute(() -> {
                h.setBlock(gone, Blocks.AIR);
                h.setBlock(inbox, Blocks.AIR);
            })
            .thenWaitUntil(() -> h.assertTrue(!sorting(bot), "still sorting"))
            .thenExecute(() -> {
                w.conserved();
                h.assertTrue(w.in(overflow, Items.APPLE) == 10 && w.in(new BlockPos(3, 1, 20), Items.STICK) == 11, "did not carry on");
                h.assertTrue(SortRegistry.get(h.getLevel()).get(w.dimension(), h.absolutePos(gone)) == null, "settings outlived the chest");
                w.end();
            })
            .thenSucceed();
    }

    /** Nowhere else to go and the inbox is gone too: it stays with the bot and the job ends. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 1600, batch = "sort_a")
    public static void keepsWhatItCannotPutBack(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), gone = w.chest(20, 20);
        w.rule(inbox, Role.INBOX);
        w.rule(gone, Role.FILTERED, "apple");
        w.fill(inbox, of(Items.APPLE, 10));
        BotPlayer bot = w.bot(5, 5);
        w.before = w.census();
        w.start(bot);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(carried(bot, Items.APPLE) == 10, "not carrying yet"))
            .thenExecute(() -> {
                h.setBlock(gone, Blocks.AIR);
                h.setBlock(inbox, Blocks.AIR);
            })
            .thenWaitUntil(() -> h.assertTrue(!sorting(bot), "still sorting"))
            .thenExecute(() -> {
                w.conserved();
                h.assertTrue(carried(bot, Items.APPLE) == 10, "apples left the bot");
                w.end();
            })
            .thenSucceed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void skipsUnloadedContainers(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), overflow = w.chest(20, 3);
        w.rule(inbox, Role.INBOX);
        w.rule(overflow, Role.OVERFLOW);
        BlockPos far = h.absolutePos(new BlockPos(3, 1, 3)).offset(100_000, 0, 0);
        var reg = SortRegistry.get(h.getLevel());
        reg.put(w.dimension(), far, w.owner, Role.FILTERED, List.of("apple"), true);
        reg.put(w.dimension(), far.south(), w.owner, Role.INBOX, List.of(), true);
        w.fill(inbox, of(Items.APPLE, 10));
        BotPlayer bot = w.bot(5, 5);
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            h.assertTrue(w.in(overflow, Items.APPLE) == 10, "stopped at the unloaded one");
            h.assertTrue(!h.getLevel().isLoaded(far), "loaded a chunk for it");
            h.assertTrue(reg.get(w.dimension(), far) != null, "forgot an unloaded container");
            w.end();
        });
    }

    /** A claim the owner may not use, laid before the job and again while the items are on their way. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_claim")
    public static void leavesClaimedContainersAlone(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), claimed = w.chest(20, 20), later = w.chest(20, 3), overflow = w.chest(3, 20),
            theirs = w.chest(12, 12);
        w.rule(inbox, Role.INBOX);
        w.rule(claimed, Role.FILTERED, "apple");
        w.rule(later, Role.FILTERED, "stick");
        w.rule(overflow, Role.OVERFLOW);
        w.rule(theirs, Role.INBOX);
        w.fill(inbox, of(Items.APPLE, 10), of(Items.STICK, 11));
        w.fill(theirs, of(Items.DIAMOND, 4));
        List<BlockPos> denied = new ArrayList<>(List.of(h.absolutePos(claimed), h.absolutePos(theirs)));
        Protection.install(new Protection.Rules() {
            public boolean fullAccess(BotPlayer b, int cx, int cz) { return false; }
            public boolean canBreak(BotPlayer b, BlockPos p) { return true; }
            public boolean canPlace(BotPlayer b, BlockPos p) { return true; }
            public boolean canUse(BotPlayer b, BlockPos p) { return !denied.contains(p); }
            public boolean canAttack(BotPlayer b, Entity t) { return true; }
        });
        BotPlayer bot = w.bot(5, 5);
        w.before = w.census();
        w.start(bot);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(carried(bot, Items.STICK) == 11, "not carrying yet"))
            .thenExecute(() -> denied.add(h.absolutePos(later)))
            .thenWaitUntil(() -> h.assertTrue(!sorting(bot), "still sorting"))
            .thenExecute(() -> {
                Protection.install(null);
                w.conserved();
                h.assertTrue(w.in(claimed, Items.APPLE) == 0 && w.in(later, Items.STICK) == 0, "put something in a claimed chest");
                h.assertTrue(w.in(theirs, Items.DIAMOND) == 4, "took from a claimed chest");
                h.assertTrue(w.in(overflow, Items.APPLE) == 10 && w.in(overflow, Items.STICK) == 11, "no fallback");
                w.end();
            })
            .thenSucceed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void doubleChestsAreOneContainer(GameTestHelper h) {
        World w = new World(h);
        BlockPos[] inbox = w.doubleChest(3, 3), dest = w.doubleChest(18, 18);
        w.rule(inbox[0], Role.INBOX);
        w.rule(inbox[1], Role.OVERFLOW); // conflicting leftovers on the other half: it must not sort into itself
        w.rule(dest[1], Role.FILTERED, "apple"); // settings on the second half only still count
        for (int i = 0; i < 40; i++) w.fill(inbox[0], of(Items.BARRIER, 1));
        w.fill(inbox[0], of(Items.APPLE, 9), of(Items.STICK, 3)); // past slot 27
        BotPlayer bot = w.bot(8, 8);
        w.before = w.census();
        w.start(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(bot), "still sorting");
            w.conserved();
            h.assertTrue(w.in(dest[0], Items.APPLE) == 9, "apples " + w.in(dest[0], Items.APPLE));
            h.assertTrue(w.in(inbox[0], Items.STICK) == 3, "moved sticks into itself or away");
            w.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2400, batch = "sort_a")
    public static void severalBotsShareOneInbox(GameTestHelper h) {
        World w = new World(h);
        BlockPos inbox = w.chest(3, 3), stone = w.chest(20, 3), overflow = w.chest(20, 20);
        w.rule(inbox, Role.INBOX);
        w.rule(stone, Role.FILTERED, "cobblestone");
        w.rule(overflow, Role.OVERFLOW);
        for (int i = 0; i < 20; i++) w.fill(inbox, of(i % 2 == 0 ? Items.COBBLESTONE : Items.STICK, 64));
        BotPlayer a = w.bot(5, 5), b = w.bot(6, 3), c = w.bot(3, 6);
        w.before = w.census();
        w.start(a);
        w.start(b);
        w.start(c);
        h.onEachTick(() -> {
            if (h.getTick() % 5 == 0 && a.record.order.type == Order.Type.SORT) w.conserved();
        });
        h.succeedWhen(() -> {
            h.assertTrue(!sorting(a) && !sorting(b) && !sorting(c), "still sorting");
            w.conserved();
            h.assertTrue(w.in(stone, Items.COBBLESTONE) == 640 && w.in(overflow, Items.STICK) == 640, "not all delivered");
            w.end();
        });
    }

    /** Nothing a client sends is believed: reach, the block itself, ownership and claims are checked on the server. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 200, batch = "sort_server")
    public static void serverChecksSettingsRequests(GameTestHelper h) {
        ServerPlayer player = NpcGameTests.owner(h, 4, 1, 4, false);
        World w = new World(h, player.getUUID());
        BlockPos near = w.chest(4, 6), far = w.chest(20, 20), other = w.chest(6, 4), claimed = w.chest(2, 4);
        BlockPos plain = new BlockPos(4, 1, 2);
        h.setBlock(plain, Blocks.STONE);
        var reg = SortRegistry.get(h.getLevel());
        reg.put(w.dimension(), h.absolutePos(other), UUID.randomUUID(), Role.INBOX, List.of(), true);
        java.util.function.BiFunction<BlockPos, String, Boolean> save = (at, dimension) -> SortRulePayload.handle(
            new SortRulePayload(dimension, h.absolutePos(at).asLong(), "INBOX", true, List.of("apple")), player);

        h.assertTrue(!save.apply(far, w.dimension()), "accepted out of reach");
        h.assertTrue(!save.apply(plain, w.dimension()), "accepted a block that holds nothing");
        h.assertTrue(!save.apply(other, w.dimension()), "accepted somebody else's container");
        h.assertTrue(!save.apply(near, "minecraft:the_nether"), "accepted another dimension");
        h.assertTrue(!SortRulePayload.handle(new SortRulePayload(w.dimension(), h.absolutePos(near).offset(100_000, 0, 0).asLong(),
            "INBOX", true, List.of()), player), "accepted an unloaded position");
        Protection.install(new Protection.Rules() {
            public boolean fullAccess(BotPlayer b, int cx, int cz) { return false; }
            public boolean canBreak(BotPlayer b, BlockPos p) { return true; }
            public boolean canPlace(BotPlayer b, BlockPos p) { return true; }
            public boolean canUse(BotPlayer b, BlockPos p) { return true; }
            public boolean canUse(ServerPlayer who, BlockPos p) { return !p.equals(h.absolutePos(claimed)); }
            public boolean canAttack(BotPlayer b, Entity t) { return true; }
        });
        h.assertTrue(!save.apply(claimed, w.dimension()), "accepted a claimed container");
        Protection.install(null);
        for (BlockPos at : List.of(far, plain, claimed))
            h.assertTrue(reg.get(w.dimension(), h.absolutePos(at)) == null, "a refused request was stored at " + at);

        h.assertTrue(save.apply(near, w.dimension()), "refused a legitimate request");
        var open = SortOpenPayload.of(player, h.absolutePos(near));
        h.assertTrue(open.role().equals("INBOX") && open.rules().equals(List.of("apple")), "editor would open blank: " + open);

        // the same rules apply to the command
        var commands = h.getLevel().getServer().getCommands();
        BlockPos at = h.absolutePos(far);
        commands.performPrefixedCommand(player.createCommandSourceStack(),
            "npc sort role inbox " + at.getX() + " " + at.getY() + " " + at.getZ());
        h.assertTrue(reg.get(w.dimension(), at) == null, "the command reached across the room");

        reg.remove(w.dimension(), h.absolutePos(other));
        w.end();
        h.getLevel().getServer().getPlayerList().remove(player);
        h.succeed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 200, batch = "sort_staff")
    public static void staffSetsUpContainersAndStartsTheJob(GameTestHelper h) {
        ServerPlayer player = NpcGameTests.owner(h, 4, 1, 4, false);
        World w = new World(h, player.getUUID());
        BlockPos inbox = w.chest(4, 6);
        BlockPos plain = new BlockPos(4, 1, 2);
        h.setBlock(plain, Blocks.STONE);
        BotPlayer bot = w.bot(6, 4);
        ItemStack staff = new ItemStack(NpcMod.COMMAND_STAFF.get());
        CommandStaffItem.setMode(staff, CommandStaffItem.Mode.SORT);
        player.setItemInHand(InteractionHand.MAIN_HAND, staff);
        java.util.function.Consumer<BlockPos> click = at -> staff.getItem().useOn(new net.minecraft.world.item.context.UseOnContext(
            player, InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(
                Vec3.atCenterOf(h.absolutePos(at)), Direction.UP, h.absolutePos(at), false)));

        click.accept(plain);
        h.assertTrue(!sorting(bot), "started with no inbox set up");
        w.rule(inbox, Role.INBOX);
        click.accept(inbox);
        h.assertTrue(!sorting(bot), "clicking a container starts nothing");
        click.accept(plain);
        h.assertTrue(sorting(bot), "a click elsewhere did not start the job");

        BotManager.get().issueOrder(bot.record, Order.follow());
        player.setXRot(-90); // at the sky
        staff.getItem().use(h.getLevel(), player, InteractionHand.MAIN_HAND);
        h.assertTrue(sorting(bot), "clicking air did not start the job");

        BotManager.get().issueOrder(bot.record, Order.follow());
        h.getLevel().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(), "npc sort");
        h.assertTrue(sorting(bot), "/npc sort did not start the job");
        w.end();
        h.getLevel().getServer().getPlayerList().remove(player);
        h.succeed();
    }
}
