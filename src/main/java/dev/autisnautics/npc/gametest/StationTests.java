package dev.autisnautics.npc.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

/** Bots work at the stations that stand there, above all in a protected zone where they may not put down their own. */
@PrefixGameTestTemplate(false)
public final class StationTests {
    private static final int SIZE = 22;

    private record Base(GameTestHelper h, ServerPlayer owner, BotPlayer bot, List<Component> told) {
        int count(Item i) { return bot.getInventory().countItem(i); }

        boolean idle() { return bot.record.order.type == Order.Type.STAY; }

        void order(String verb, String item, int n) throws CommandSyntaxException {
            h.getLevel().getServer().getCommands().getDispatcher().execute(
                "npc " + verb + " " + bot.record.name + " " + item + " " + n, owner.createCommandSourceStack().withPermission(2));
        }

        /** Blocks of the kind in the arena, and none of it was put down by the bot at any time. */
        void untouched(Block b, int n) {
            h.assertTrue(bot.record.order.placed.isEmpty(), "put down a station");
            int found = 0;
            for (BlockPos p : BlockPos.betweenClosed(0, 1, 0, SIZE, 4, SIZE)) if (h.getBlockState(p).is(b)) found++;
            h.assertTrue(found == n, found + " " + b + " instead of " + n);
        }

        void end() { IssueTests.dismissAll(owner); }
    }

    private static Base base(GameTestHelper h, boolean zone) throws CommandSyntaxException {
        for (int x = 0; x <= SIZE; x++) for (int z = 0; z <= SIZE; z++) {
            h.setBlock(x, 0, z, Blocks.STONE_BRICKS);
            for (int y = 1; y <= 4; y++) h.setBlock(x, y, z, Blocks.AIR);
        }
        var told = new ArrayList<Component>();
        ServerPlayer owner = NpcGameTests.owner(h, 11, 1, 11, true, told);
        BotPlayer bot = BotManager.get().hire(owner.getUUID(), "Owner", "Station" + owner.getGameProfile().getName(), h.getLevel(),
            h.absoluteVec(new Vec3(5.5, 1, 11.5)), null, true).entity;
        bot.brain.accept(Order.stay(bot.blockPosition()));
        if (zone) {
            h.getLevel().getServer().getCommands().getDispatcher().execute("npc protect 40", owner.createCommandSourceStack());
            h.assertTrue(!Protection.canPlace(bot, bot.blockPosition()) && Protection.canUse(bot, bot.blockPosition()), "no zone");
        }
        return new Base(h, owner, bot, told);
    }

    private static Container furnace(GameTestHelper h, Block kind, int x, int z) {
        BlockPos at = new BlockPos(x, 1, z);
        h.setBlock(at, kind);
        return h.getBlockEntity(at);
    }

    /** The nearest furnace is in use; the one behind it is free. */
    private static void passesBusyFurnace(GameTestHelper h, String verb, boolean zone) throws CommandSyntaxException {
        Base b = base(h, zone);
        Container busy = furnace(h, Blocks.FURNACE, 8, 11);
        furnace(h, Blocks.FURNACE, 11, 9);
        busy.setItem(2, new ItemStack(Items.GLASS, 3));
        b.bot.getInventory().add(new ItemStack(Items.FURNACE));
        b.bot.getInventory().add(new ItemStack(Items.POTATO, 2));
        b.bot.getInventory().add(new ItemStack(Items.COAL, 2));
        b.order(verb, "minecraft:baked_potato", 2);
        h.onEachTick(() -> b.untouched(Blocks.FURNACE, 2));
        h.succeedWhen(() -> {
            h.assertTrue(b.count(Items.BAKED_POTATO) == 2 && b.idle(), "not baked: " + b.bot.brain.debugAction());
            h.assertTrue(b.count(Items.FURNACE) == 1 && busy.getItem(2).getCount() == 3, "took what is not its own");
            b.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_bake", timeoutTicks = 1600)
    public static void zoneBakePassesBusyFurnace(GameTestHelper h) throws CommandSyntaxException { passesBusyFurnace(h, "bake", true); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_craft", timeoutTicks = 1600)
    public static void zoneCraftPassesBusyFurnace(GameTestHelper h) throws CommandSyntaxException { passesBusyFurnace(h, "craft", true); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_open", timeoutTicks = 1600)
    public static void busyFurnaceOutsideZone(GameTestHelper h) throws CommandSyntaxException { passesBusyFurnace(h, "bake", false); }

    /** Fuel left in a furnace does not make it somebody's; it stays there. */
    private static void leftoverFuel(GameTestHelper h, Item left) throws CommandSyntaxException {
        Base b = base(h, true);
        Container f = furnace(h, Blocks.FURNACE, 8, 11);
        f.setItem(1, new ItemStack(left, 5));
        b.bot.getInventory().add(new ItemStack(Items.POTATO, 2));
        b.bot.getInventory().add(new ItemStack(Items.COAL, 2));
        b.order("bake", "minecraft:baked_potato", 2);
        h.succeedWhen(() -> {
            b.untouched(Blocks.FURNACE, 1);
            h.assertTrue(b.count(Items.BAKED_POTATO) == 2 && b.idle(), "not baked: " + b.bot.brain.debugAction());
            h.assertTrue(f.getItem(1).is(left) && f.getItem(1).getCount() >= 4 && (left == Items.COAL || b.count(left) == 0),
                "took the owner's fuel, left " + f.getItem(1));
            b.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_fuel", timeoutTicks = 1600)
    public static void zoneFurnaceWithSameFuel(GameTestHelper h) throws CommandSyntaxException { leftoverFuel(h, Items.COAL); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_fuel_other", timeoutTicks = 1600)
    public static void zoneFurnaceWithOtherFuel(GameTestHelper h) throws CommandSyntaxException { leftoverFuel(h, Items.CHARCOAL); }

    /** A carried table is no reason to overlook the one that stands ten blocks away. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_table", timeoutTicks = 1000)
    public static void zoneTableBeforeOwn(GameTestHelper h) throws CommandSyntaxException {
        Base b = base(h, true);
        h.setBlock(16, 1, 11, Blocks.CRAFTING_TABLE);
        b.bot.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
        b.bot.getInventory().add(new ItemStack(Items.OAK_PLANKS, 8));
        b.order("craft", "minecraft:chest", 1);
        h.onEachTick(() -> b.untouched(Blocks.CRAFTING_TABLE, 1));
        h.succeedWhen(() -> {
            h.assertTrue(b.count(Items.CHEST) == 1 && b.count(Items.CRAFTING_TABLE) == 1 && b.idle(), "no chest: " + b.bot.brain.debugAction());
            b.end();
        });
    }

    /** Nothing free and nowhere to put one: the owner is told, and nothing is used up or changed. */
    private static void saysSo(GameTestHelper h, boolean carried) throws CommandSyntaxException {
        Base b = base(h, true);
        Container busy = furnace(h, Blocks.FURNACE, 8, 11);
        busy.setItem(2, new ItemStack(Items.GLASS, 3));
        h.setBlock(8, 1, 13, Blocks.CRAFTING_TABLE);
        if (carried) b.bot.getInventory().add(new ItemStack(Items.FURNACE));
        else b.bot.getInventory().add(new ItemStack(Items.COBBLESTONE, 16)); // could make one, to no use
        b.bot.getInventory().add(new ItemStack(Items.POTATO, 2));
        b.bot.getInventory().add(new ItemStack(Items.COAL, 2));
        b.order("bake", "minecraft:baked_potato", 2);
        h.onEachTick(() -> b.untouched(Blocks.FURNACE, 1));
        h.succeedWhen(() -> {
            h.assertTrue(b.idle(), "still trying: " + b.bot.brain.debugAction());
            h.assertTrue(b.told.stream().anyMatch(m -> m.getString().contains("this area is protected")), "said " + b.told.stream().map(Component::getString).toList());
            h.assertTrue(b.count(Items.POTATO) == 2 && b.count(Items.FURNACE) == (carried ? 1 : 0)
                && b.count(Items.COBBLESTONE) == (carried ? 0 : 16) && busy.getItem(2).getCount() == 3, "used something up");
            b.end();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_none_own", timeoutTicks = 1000)
    public static void zoneSaysNoFreeFurnaceWithOwn(GameTestHelper h) throws CommandSyntaxException { saysSo(h, true); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_station_none", timeoutTicks = 1000)
    public static void zoneSaysNoFreeFurnace(GameTestHelper h) throws CommandSyntaxException { saysSo(h, false); }
}
