package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.bot.TodoList;
import dev.autisnautics.npc.bot.TodoNbt;
import dev.autisnautics.npc.bot.TodoRunner;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Which tool a bot digs with, how far it wears tools down, and that a restart changes neither its job nor that choice. */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class ToolTests {
    private ToolTests() {}

    private static ItemStack silk(GameTestHelper h, Item item) {
        var stack = new ItemStack(item);
        stack.enchant(h.getLevel().registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.SILK_TOUCH), 1);
        return stack;
    }

    private static void floor(GameTestHelper h) {
        for (int x = 0; x < 24; x++) for (int z = 0; z < 24; z++) h.setBlock(x, 0, z, Blocks.STONE);
    }

    /** An idle bot carrying exactly these, the first one in its hand. */
    private static BotPlayer holding(GameTestHelper h, ItemStack... carried) {
        BotPlayer bot = NpcGameTests.spawn(h, 3, 1, 3);
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var inv = bot.getInventory();
        inv.clearContent();
        inv.selected = 0;
        for (int i = 0; i < carried.length; i++) inv.setItem(i, carried[i]);
        return bot;
    }

    private static void digsWith(GameTestHelper h, BotPlayer bot, Block block, ItemStack wanted) {
        BlockPos pos = h.absolutePos(new BlockPos(4, 1, 3));
        h.getLevel().setBlockAndUpdate(pos, block.defaultBlockState());
        bot.brain.miner.tick(bot, pos);
        var held = bot.getMainHandItem();
        boolean right = ItemStack.isSameItem(wanted, held) && wanted.isEnchanted() == held.isEnchanted();
        bot.brain.miner.reset(bot);
        h.assertTrue(right, block + " dug with " + held + " instead of " + wanted);
    }

    @GameTest(template = "arena", batch = "npc_tool_choice")
    public static void picksPlainToolOfTheRightType(GameTestHelper h) {
        floor(h);
        var axe = silk(h, Items.DIAMOND_AXE);
        var shovel = new ItemStack(Items.IRON_SHOVEL);
        var pick = new ItemStack(Items.IRON_PICKAXE);
        var shears = new ItemStack(Items.SHEARS);
        var bot = holding(h, axe, silk(h, Items.DIAMOND_SHOVEL), silk(h, Items.DIAMOND_PICKAXE),
            new ItemStack(Items.WOODEN_SWORD), shovel, pick, shears, new ItemStack(Items.DIAMOND_PICKAXE));
        for (Block b : new Block[] {Blocks.DIRT, Blocks.SAND, Blocks.GRAVEL}) digsWith(h, bot, b, shovel);
        digsWith(h, bot, Blocks.STONE, pick);
        digsWith(h, bot, Blocks.OAK_LOG, axe); // the only axe there is
        digsWith(h, bot, Blocks.WHITE_WOOL, shears);
        digsWith(h, bot, Blocks.OBSIDIAN, new ItemStack(Items.DIAMOND_PICKAXE));
        NpcGameTests.done(bot);
        // without a shovel, dirt is for the bare hand
        bot = holding(h, silk(h, Items.DIAMOND_AXE), new ItemStack(Items.IRON_PICKAXE));
        digsWith(h, bot, Blocks.DIRT, ItemStack.EMPTY);
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_tool_break", timeoutTicks = 400)
    public static void breaksToolsUnlessToldNotTo(GameTestHelper h) {
        floor(h);
        var last = new ItemStack(Items.IRON_PICKAXE);
        last.setDamageValue(last.getMaxDamage() - 1);
        var bot = holding(h, last);
        var stone = Blocks.STONE.defaultBlockState();
        BlockPos pos = h.absolutePos(new BlockPos(4, 1, 3));
        h.getLevel().setBlockAndUpdate(pos, stone);
        var server = h.getLevel().getServer();
        String command = "npc breaktools " + bot.record.name + " ";
        h.assertTrue(!bot.record.preserveTools && InventoryHelper.canHarvest(bot, stone), "tools are spared by default");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command + "false");
        h.assertTrue(BotRecord.load(bot.record.save()).preserveTools, "choice not saved");
        h.assertTrue(!InventoryHelper.canHarvest(bot, stone) && !bot.brain.miner.tick(bot, pos) && bot.brain.miner.failed(),
            "used a tool it should spare");
        bot.brain.miner.reset(bot);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command + "true");
        h.assertTrue(!BotRecord.load(bot.record.save()).preserveTools, "second choice not saved");
        h.succeedWhen(() -> {
            bot.brain.miner.tick(bot, pos);
            h.assertTrue(h.getLevel().getBlockState(pos).isAir(), "stone still there");
            h.assertTrue(bot.getInventory().countItem(Items.IRON_PICKAXE) == 0, "pickaxe not used up");
            NpcGameTests.done(bot);
        });
    }

    // A log out of reach makes the bot fetch dirt to climb on. The axe is still in its hand after a restart.
    @GameTest(template = "arena", batch = "npc_tool_restart", timeoutTicks = 2400)
    public static void logsAfterRestartSpareTheAxe(GameTestHelper h) {
        floor(h);
        for (int x = 8; x <= 10; x++) for (int z = 8; z <= 10; z++) h.setBlock(x, 1, z, Blocks.DIRT);
        h.setBlock(14, 8, 4, Blocks.OAK_LOG);
        var bot = holding(h, silk(h, Items.DIAMOND_AXE), new ItemStack(Items.IRON_SHOVEL));
        BotRecord record = bot.record;
        bot.brain.accept(Order.gather("#minecraft:logs", bot.blockPosition(), 20, 1));
        h.runAfterDelay(5, () -> {
            BotManager.get().sleep(record);
            record.order = Order.load(record.order.save());
            var again = BotManager.get().wake(record, null, null);
            h.assertTrue(again != bot && again.getMainHandItem().is(Items.DIAMOND_AXE), "axe not in hand after the restart");
            h.assertTrue(record.order.type == Order.Type.GATHER && "#minecraft:logs".equals(record.order.blocks), "different job");
        });
        h.succeedWhen(() -> {
            var now = record.entity;
            h.assertTrue(now != null && now != bot, "not restarted yet");
            var items = now.getInventory().items;
            // the drop may fall out of reach of the scaffold, so look at the block
            h.assertTrue(h.getBlockState(new BlockPos(14, 8, 4)).isAir(), "log still there " + now.brain.debugAction());
            h.assertTrue(items.stream().anyMatch(s -> s.is(Items.IRON_SHOVEL) && s.getDamageValue() > 0), "dirt not dug with the shovel");
            h.assertTrue(items.stream().anyMatch(s -> s.is(Items.DIAMOND_AXE) && s.getDamageValue() == 1), "axe used on more than the log");
            NpcGameTests.done(now);
        });
    }

    @GameTest(template = "arena", batch = "npc_todo_restart")
    public static void todoKeepsItsStepAcrossRestart(GameTestHelper h) {
        floor(h);
        var bot = holding(h);
        var todo = bot.record.todo;
        todo.add(TodoList.Action.GATHER, "minecraft:dirt", 8, 16, 0, 0, 0, "");
        todo.add(TodoList.Action.GATHER, "minecraft:oak_log", 8, 16, 0, 0, 0, "");
        todo.start();
        todo.setStatus(1, TodoList.Status.ACTIVE, "");
        var order = Order.gather("minecraft:oak_log", bot.blockPosition(), 16, 8);
        order.progress = 3;
        bot.brain.accept(order);
        TodoNbt.load(todo, TodoNbt.save(todo));
        for (int i = 0; i < 20; i++) TodoRunner.tick(bot, 1);
        h.assertTrue(bot.record.order == order && "minecraft:oak_log".equals(todo.activeOrNext().target),
            "switched to " + bot.record.order.save());
        // an order that is not this step's is replaced
        bot.brain.accept(Order.gather("minecraft:sand", bot.blockPosition(), 16, 8));
        TodoNbt.load(todo, TodoNbt.save(todo));
        for (int i = 0; i < 20; i++) TodoRunner.tick(bot, 1);
        h.assertTrue("minecraft:oak_log".equals(bot.record.order.blocks), "kept a stale order");
        NpcGameTests.done(bot);
        h.succeed();
    }
}
