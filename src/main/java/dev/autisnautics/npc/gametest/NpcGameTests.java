package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

/**
 * In-world tests: a real bot (ServerPlayer in the player list) solves small courses. Each test is its own
 * batch so bots never see each other's mobs or blocks. Arena: 24x12x24 of air; tests build what they need.
 */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class NpcGameTests {
    private static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-00000000beef");
    private static int counter;

    /**
     * The test server ticks as fast as it can, so an answer that takes a worker a few milliseconds would come dozens of
     * ticks late. Give the workers about as much of a tick as they have on a real server.
     */
    static {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.ServerTickEvent.Post e) -> {
            BotManager m = BotManager.getOrNull();
            for (int i = 0; i < 40 && m != null && m.thinking.dispatcher.running() > 0 && m.thinking.dispatcher.inboxEmpty(); i++) {
                java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
            }
        });
    }

    private NpcGameTests() {}

    private static BotPlayer spawn(GameTestHelper h, int x, int y, int z) {
        String name = "T" + (++counter) + "_" + (System.nanoTime() % 10000);
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        BotRecord r = BotManager.get().hire(OWNER, "gametest", name, h.getLevel(), at, null, true);
        if (r.entity == null) throw new IllegalStateException("bot did not spawn");
        return r.entity;
    }

    private static void done(BotPlayer bot) {
        BotManager.get().dismiss(bot.record);
    }

    private static void fill(GameTestHelper h, int x0, int y0, int z0, int x1, int y1, int z1, Block b) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) h.setBlock(x, y, z, b);
    }

    /** Stone floor at y=0 over the given x range, z 0..6, fenced with barriers so the only way is forward. */
    private static void lane(GameTestHelper h, int x0, int x1, int y) {
        fill(h, x0, y, 0, x1, y, 6, Blocks.STONE);
        fill(h, x0, y + 1, 0, x1, y + 4, 0, Blocks.BARRIER);
        fill(h, x0, y + 1, 6, x1, y + 4, 6, Blocks.BARRIER);
    }

    private static boolean near(GameTestHelper h, BotPlayer bot, int x, int y, int z, double r) {
        Vec3 t = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        return bot.position().distanceToSqr(t) <= r * r;
    }

    private static int count(BotPlayer bot, net.minecraft.world.item.Item item) {
        int n = 0;
        for (int i = 0; i < bot.getInventory().getContainerSize(); i++) {
            ItemStack s = bot.getInventory().getItem(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_walk")
    public static void walksAndJumpsUpSteps(GameTestHelper h) {
        lane(h, 0, 20, 0);
        fill(h, 8, 1, 1, 20, 1, 5, Blocks.STONE);   // step up 1
        fill(h, 13, 2, 1, 20, 2, 5, Blocks.STONE);  // and another
        BotPlayer bot = spawn(h, 2, 1, 3);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(17, 3, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 17, 3, 3, 1.3), "bot at " + bot.blockPosition());
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_break")
    public static void breaksThroughWall(GameTestHelper h) {
        lane(h, 0, 20, 0);
        fill(h, 9, 1, 1, 9, 4, 5, Blocks.DIRT);
        fill(h, 9, 5, 0, 9, 6, 6, Blocks.BARRIER); // no climbing over
        BotPlayer bot = spawn(h, 2, 1, 3);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(15, 1, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 15, 1, 3, 1.3), "bot at " + bot.blockPosition());
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 800, batch = "npc_bridge")
    public static void bridgesAGap(GameTestHelper h) {
        // two platforms at y=6 with a 5-wide gap and a 6-deep drop between them
        fill(h, 0, 6, 1, 6, 6, 5, Blocks.STONE);
        fill(h, 12, 6, 1, 18, 6, 5, Blocks.STONE);
        fill(h, 0, 0, 0, 18, 0, 6, Blocks.BARRIER);
        BotPlayer bot = spawn(h, 2, 7, 3);
        bot.getInventory().add(new ItemStack(Items.COBBLESTONE, 16));
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(15, 7, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 15, 7, 3, 1.3), "bot at " + bot.blockPosition());
            h.assertTrue(count(bot, Items.COBBLESTONE) < 16, "should have placed blocks");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_pillar")
    public static void towersUp(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 12, Blocks.STONE);
        fill(h, 8, 1, 6, 8, 4, 6, Blocks.BEDROCK); // a column it cannot break
        BotPlayer bot = spawn(h, 3, 1, 6);
        bot.getInventory().add(new ItemStack(Items.DIRT, 16));
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(8, 5, 6))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 8, 5, 6, 1.0), "bot at " + bot.blockPosition());
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_ladder")
    public static void climbsLadder(GameTestHelper h) {
        lane(h, 0, 16, 0);
        fill(h, 8, 1, 1, 16, 5, 5, Blocks.BARRIER);
        for (int y = 1; y <= 5; y++) h.setBlock(new BlockPos(7, y, 3), Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST));
        BotPlayer bot = spawn(h, 2, 1, 3);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(11, 6, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 11, 6, 3, 1.3), "bot at " + bot.blockPosition());
            done(bot);
        });
    }

    /** A walled pool, 9 deep, with clay at the bottom; optionally a lid with one hole at the near end. */
    private static void pool(GameTestHelper h, boolean lid) {
        fill(h, 0, 0, 0, 20, 10, 6, Blocks.BEDROCK);
        fill(h, 4, 1, 1, 19, 10, 5, Blocks.WATER);
        fill(h, 4, 11, 1, 19, 11, 5, Blocks.AIR);
        if (lid) fill(h, 6, 10, 1, 19, 10, 5, Blocks.BEDROCK);
        h.setBlock(lid ? 18 : 10, 1, 3, Blocks.CLAY);
    }

    @GameTest(template = "arena", timeoutTicks = 800, batch = "npc_dive_passage")
    public static void swimsThroughALowPassage(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 6, 6, Blocks.BEDROCK);
        fill(h, 4, 1, 3, 12, 2, 3, Blocks.WATER); // two high, between two shafts
        fill(h, 4, 1, 3, 4, 6, 3, Blocks.WATER);
        fill(h, 12, 1, 3, 12, 6, 3, Blocks.WATER);
        BotPlayer bot = spawn(h, 2, 7, 3);
        fill(h, 8, 7, 0, 8, 11, 6, Blocks.BEDROCK); // not over land
        fill(h, 0, 7, 0, 16, 11, 0, Blocks.BARRIER);
        fill(h, 0, 7, 6, 16, 11, 6, Blocks.BARRIER);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(14, 7, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 14, 7, 3, 1.3), "bot at " + h.relativePos(bot.blockPosition()));
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 1200, batch = "npc_dive")
    public static void divesForWhatLiesAtTheBottom(GameTestHelper h) {
        pool(h, false);
        BotPlayer bot = spawn(h, 2, 11, 3);
        bot.getInventory().add(new ItemStack(Items.IRON_SHOVEL));
        bot.brain.accept(Order.gather("minecraft:clay", h.absolutePos(new BlockPos(10, 1, 3)), 12, 1));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.CLAY_BALL) > 0, "bot at " + h.relativePos(bot.blockPosition()) + " air " + bot.getAirSupply());
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 3000, batch = "npc_dive_lid")
    public static void turnsBackInTimeUnderARoof(GameTestHelper h) {
        pool(h, true);
        BotPlayer bot = spawn(h, 2, 11, 3);
        bot.brain.accept(Order.gather("minecraft:clay", h.absolutePos(new BlockPos(18, 1, 3)), 12, 1));
        float[] least = {20};
        h.onEachTick(() -> least[0] = Math.min(least[0], bot.getHealth()));
        h.succeedWhen(() -> { // gets it or gives up, but does not drown
            h.assertTrue(least[0] >= 20, "ran out of air: health " + least[0]);
            h.assertTrue(bot.record.order.type == Order.Type.FOLLOW && !bot.isUnderWater(), "bot at " + h.relativePos(bot.blockPosition()) + " air " + bot.getAirSupply());
            done(bot);
        });
    }

    private static BotPlayer craftsAfloat(GameTestHelper h) {
        pool(h, false);
        BotPlayer bot = spawn(h, 2, 11, 3);
        for (ItemStack s : List.of(new ItemStack(Items.CRAFTING_TABLE), new ItemStack(Items.OAK_PLANKS, 3), new ItemStack(Items.STICK, 2))) bot.getInventory().add(s);
        return bot;
    }

    private static void floatAway(GameTestHelper h, BotPlayer bot) {
        BlockPos p = h.absolutePos(new BlockPos(14, 10, 3));
        bot.teleportTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
    }

    private static Order craftAfloat(GameTestHelper h, BotPlayer bot) {
        return Order.craft("minecraft:wooden_pickaxe", 1, h.absolutePos(new BlockPos(12, 10, 3)), 12, Order.stay(bot.blockPosition()));
    }

    @GameTest(template = "arena", timeoutTicks = 1200, batch = "npc_craft_afloat")
    public static void swimsAshoreToCraft(GameTestHelper h) {
        BotPlayer bot = craftsAfloat(h);
        bot.brain.accept(craftAfloat(h, bot));
        h.runAfterDelay(1, () -> floatAway(h, bot));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.WOODEN_PICKAXE) == 1, "bot at " + h.relativePos(bot.blockPosition()));
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 1200, batch = "npc_craft_adrift")
    public static void craftsFromTheWaterWhenItCannotGetOut(GameTestHelper h) {
        BotPlayer bot = craftsAfloat(h);
        fill(h, 4, 11, 1, 4, 12, 5, Blocks.BARRIER); // no way ashore
        floatAway(h, bot);
        bot.brain.accept(craftAfloat(h, bot));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order.type == Order.Type.STAY && count(bot, Items.WOODEN_PICKAXE) == 1, "still at it"); // the table goes on the rim
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_swim")
    public static void swimsAcross(GameTestHelper h) {
        lane(h, 0, 20, 3);
        fill(h, 0, 0, 0, 20, 2, 6, Blocks.BARRIER);
        fill(h, 6, 1, 1, 14, 3, 5, Blocks.WATER);
        BotPlayer bot = spawn(h, 2, 4, 3);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(18, 4, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 18, 4, 3, 1.3), "bot at " + bot.blockPosition());
            done(bot);
        });
    }

    /** Out of a pool with walls that rise {@code high} blocks over the one the water comes up to. */
    private static void climbsOut(GameTestHelper h, int high, Block wall, int blocks) {
        fill(h, 0, 0, 0, 12, 4 + high, 6, wall);
        fill(h, 2, 1, 2, 6, 4 + high, 4, Blocks.AIR);
        fill(h, 2, 1, 2, 6, 4, 4, Blocks.WATER);
        BotPlayer bot = spawn(h, 3, 3, 3);
        if (blocks > 0) bot.getInventory().add(new ItemStack(Items.COBBLESTONE, blocks));
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(10, 5 + high, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(bot.isAlive(), "drowned");
            h.assertTrue(near(h, bot, 10, 5 + high, 3, 1.3), "bot at " + h.relativePos(bot.blockPosition()) + ", air " + bot.getAirSupply());
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_bank0")
    public static void climbsOutOntoALevelBank(GameTestHelper h) {
        climbsOut(h, 0, Blocks.STONE, 0);
    }

    @GameTest(template = "arena", timeoutTicks = 900, batch = "npc_bank1")
    public static void climbsOutOntoABankOneUp(GameTestHelper h) {
        climbsOut(h, 1, Blocks.DIRT, 0);
    }

    @GameTest(template = "arena", timeoutTicks = 1200, batch = "npc_bank2")
    public static void climbsOutOntoABankTwoUp(GameTestHelper h) {
        climbsOut(h, 2, Blocks.DIRT, 0);
    }

    @GameTest(template = "arena", timeoutTicks = 1200, batch = "npc_bank2b")
    public static void buildsItsWayOutWhereItCannotDig(GameTestHelper h) {
        climbsOut(h, 2, Blocks.BEDROCK, 8);
    }

    @GameTest(template = "arena", timeoutTicks = 800, batch = "npc_float")
    public static void staysAfloatWithNoWayOut(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 10, 6, Blocks.BEDROCK);
        fill(h, 2, 1, 2, 6, 10, 4, Blocks.AIR);
        fill(h, 2, 1, 2, 6, 6, 4, Blocks.WATER);
        BotPlayer bot = spawn(h, 3, 2, 3);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(10, 11, 3))));
        h.runAtTickTime(700, () -> {
            h.assertTrue(bot.isAlive() && bot.getHealth() >= bot.getMaxHealth(), "health " + bot.getHealth());
            h.assertTrue(bot.getAirSupply() > 200, "air " + bot.getAirSupply());
            done(bot);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_melee")
    public static void killsZombieWithSword(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.STONE);
        fill(h, 0, 1, 0, 16, 3, 0, Blocks.BARRIER);
        fill(h, 0, 1, 16, 16, 3, 16, Blocks.BARRIER);
        fill(h, 0, 1, 0, 0, 3, 16, Blocks.BARRIER);
        fill(h, 16, 1, 0, 16, 3, 16, Blocks.BARRIER);
        BotPlayer bot = spawn(h, 3, 1, 3);
        bot.getInventory().add(new ItemStack(Items.IRON_SWORD));
        Zombie z = h.spawn(EntityType.ZOMBIE, new BlockPos(12, 1, 12));
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET)); // no sunlight burning
        bot.brain.accept(Order.attack(z.getUUID(), Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(!z.isAlive(), "zombie alive with " + z.getHealth() + " hp");
            h.assertTrue(z.getLastHurtByMob() == bot, "killed by something else");
            h.assertTrue(bot.getMainHandItem().is(Items.IRON_SWORD), "should fight with the sword");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 900, batch = "npc_gather")
    public static void chopsLogsAndPicksThemUp(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.GRASS_BLOCK);
        fill(h, 10, 1, 8, 10, 4, 8, Blocks.OAK_LOG);
        fill(h, 5, 1, 12, 5, 2, 12, Blocks.BIRCH_LOG);
        BotPlayer bot = spawn(h, 3, 1, 3);
        bot.getInventory().add(new ItemStack(Items.IRON_AXE));
        bot.brain.accept(Order.gather("#minecraft:logs", h.absolutePos(new BlockPos(8, 1, 8)), 12, 6));
        h.succeedWhen(() -> {
            int logs = count(bot, Items.OAK_LOG) + count(bot, Items.BIRCH_LOG);
            h.assertTrue(logs >= 6, "has " + logs + " logs, order " + bot.record.order.type);
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 200, batch = "npc_persist")
    public static void inventoryAndOrderSurviveSleep(GameTestHelper h) {
        fill(h, 0, 0, 0, 8, 0, 8, Blocks.STONE);
        BotPlayer bot = spawn(h, 3, 1, 3);
        bot.getInventory().add(new ItemStack(Items.DIAMOND, 5));
        bot.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        BlockPos guard = h.absolutePos(new BlockPos(4, 1, 4));
        bot.brain.accept(Order.guard(guard, 7));
        BotRecord r = bot.record;
        BlockPos before = bot.blockPosition();
        BotManager.get().sleep(r);
        h.assertTrue(r.entity == null, "still awake after sleep");
        h.assertTrue(h.getLevel().getServer().getPlayerList().getPlayer(r.id) == null, "still in player list");
        BotPlayer again = BotManager.get().wake(r, null, null);
        h.assertTrue(again != bot, "should be a fresh entity");
        h.assertTrue(count(again, Items.DIAMOND) == 5, "diamonds: " + count(again, Items.DIAMOND));
        h.assertTrue(again.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "armor lost");
        h.assertTrue(again.blockPosition().equals(before), "moved: " + before + " -> " + again.blockPosition());
        h.assertTrue(r.order.type == Order.Type.GUARD && guard.equals(r.order.pos) && r.order.radius == 7, "order lost: " + r.order.save());
        // and the order survives the NBT round trip the registry file uses
        BotRecord copy = BotRecord.load(r.save());
        h.assertTrue(copy.order.type == Order.Type.GUARD && copy.owner.equals(OWNER), "record round trip");
        done(again);
        h.succeed();
    }

    // ------------------------------------------------------------------ doors, jumps, ways down

    /** A wall across the lane with a one-wide, two-high opening at z=3. */
    private static void wallWithOpening(GameTestHelper h, int x) {
        fill(h, x, 1, 1, x, 5, 5, Blocks.BARRIER);
        fill(h, x, 5, 0, x, 6, 6, Blocks.BARRIER);
        h.setBlock(x, 1, 3, Blocks.AIR);
        h.setBlock(x, 2, 3, Blocks.AIR);
    }

    private static void door(GameTestHelper h, int x, Direction facing) {
        BlockState d = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
        h.setBlock(new BlockPos(x, 1, 3), d.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
        h.setBlock(new BlockPos(x, 2, 3), d.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_door")
    public static void opensDoorsAndGatesAndShutsThem(GameTestHelper h) {
        lane(h, 0, 20, 0);
        wallWithOpening(h, 6);
        wallWithOpening(h, 12);
        door(h, 6, Direction.EAST);
        h.setBlock(new BlockPos(12, 1, 3), Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.EAST));
        BotPlayer bot = spawn(h, 2, 1, 3);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(17, 1, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 17, 1, 3, 1.3), "bot at " + h.relativePos(bot.blockPosition()));
            h.assertTrue(!h.getBlockState(new BlockPos(6, 1, 3)).getValue(DoorBlock.OPEN), "left the door open");
            h.assertTrue(!h.getBlockState(new BlockPos(12, 1, 3)).getValue(FenceGateBlock.OPEN), "left the gate open");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 300, batch = "npc_door_sideways")
    public static void closesADoorThatBlocksWhenOpen(GameTestHelper h) {
        lane(h, 0, 14, 0);
        wallWithOpening(h, 6);
        door(h, 6, Direction.NORTH); // set sideways: closed it leaves the way free, open it is across
        for (int y = 1; y <= 2; y++) h.setBlock(new BlockPos(6, y, 3), h.getBlockState(new BlockPos(6, y, 3)).setValue(DoorBlock.OPEN, true));
        BotPlayer bot = spawn(h, 2, 1, 3);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(11, 1, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 11, 1, 3, 1.3), "bot at " + h.relativePos(bot.blockPosition()));
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_parkour")
    public static void jumpsGaps(GameTestHelper h) {
        // gaps of 1, 2 and 3, then 2 with a step up; the pit is too deep to climb out of
        fill(h, 0, 0, 0, 23, 0, 6, Blocks.BARRIER);
        fill(h, 0, 1, 0, 23, 11, 0, Blocks.BARRIER);
        fill(h, 0, 1, 6, 23, 11, 6, Blocks.BARRIER);
        fill(h, 0, 5, 1, 4, 5, 5, Blocks.BEDROCK);
        fill(h, 6, 5, 1, 7, 5, 5, Blocks.BEDROCK);
        fill(h, 10, 5, 1, 11, 5, 5, Blocks.BEDROCK);
        fill(h, 15, 5, 1, 16, 5, 5, Blocks.BEDROCK);
        fill(h, 19, 6, 1, 22, 6, 5, Blocks.BEDROCK);
        BotPlayer bot = spawn(h, 2, 6, 3);
        float health = bot.getHealth();
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(21, 7, 3))));
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 21, 7, 3, 1.3), "bot at " + h.relativePos(bot.blockPosition()));
            h.assertTrue(bot.getHealth() >= health, "fell on the way");
            done(bot);
        });
    }

    private static ServerPlayer owner(GameTestHelper h, int x, int y, int z) {
        ServerPlayer p = h.makeMockServerPlayerInLevel();
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        p.teleportTo(at.x, at.y, at.z);
        p.setOnGround(true);
        return p;
    }

    private static BotPlayer spawnFor(GameTestHelper h, ServerPlayer owner, int x, int y, int z) {
        BotPlayer bot = spawn(h, x, y, z);
        BotRecord r = bot.record;
        BotManager.get().sleep(r);
        BotManager.get().registry.remove(r.id);
        BotRecord mine = BotManager.get().hire(owner.getUUID(), "owner", r.name + "b", h.getLevel(), h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5)), null, true);
        return mine.entity;
    }

    private static void done(BotPlayer bot, ServerPlayer owner) {
        done(bot);
        owner.server.getPlayerList().remove(owner);
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_follow_up")
    public static void followsTheOwnerUpALedge(GameTestHelper h) {
        fill(h, 0, 0, 0, 14, 0, 12, Blocks.STONE);
        fill(h, 5, 1, 4, 8, 4, 8, Blocks.BEDROCK);
        ServerPlayer owner = owner(h, 6, 5, 6); // 4 up, 3 across: "near" in a straight line
        BotPlayer bot = spawnFor(h, owner, 3, 1, 6);
        bot.getInventory().add(new ItemStack(Items.DIRT, 16));
        h.succeedWhen(() -> {
            h.assertTrue(bot.getY() > owner.getY() - 1.1 && bot.onGround(), "bot at " + h.relativePos(bot.blockPosition()));
            done(bot, owner);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_follow_down")
    public static void comesDownToTheOwnerInsteadOfBridging(GameTestHelper h) {
        fill(h, 0, 0, 0, 20, 0, 12, Blocks.STONE);
        fill(h, 6, 1, 6, 6, 6, 6, Blocks.DIRT); // the bot is on a pillar, as after towering up
        BotPlayer bot;
        ServerPlayer owner = owner(h, 9, 1, 6);
        bot = spawnFor(h, owner, 6, 7, 6);
        bot.getInventory().add(new ItemStack(Items.DIRT, 32));
        h.onEachTick(() -> { // (health says nothing here: a player who just joined takes no damage)
            if (bot.fallDistance > 3.2f) h.fail("fell " + bot.fallDistance + " blocks");
        });
        h.succeedWhen(() -> {
            h.assertTrue(near(h, bot, 9, 1, 6, 3.2) && bot.onGround(), "bot at " + h.relativePos(bot.blockPosition()));
            h.assertTrue(count(bot, Items.DIRT) >= 32, "built its way down");
            done(bot, owner);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 100, batch = "npc_hidden")
    public static void isHiddenFromTabListAndPlayerCount(GameTestHelper h) {
        fill(h, 0, 0, 0, 8, 0, 8, Blocks.STONE);
        MinecraftServer server = h.getLevel().getServer();
        int before = server.getPlayerCount();
        BotPlayer bot = spawn(h, 3, 1, 3);
        h.assertTrue(server.getPlayerList().getPlayer(bot.getUUID()) == bot, "must be a real player to the server");
        h.assertTrue(server.getPlayerCount() == before, "counted as a player");
        for (String n : server.getPlayerNames()) h.assertTrue(!n.equals(bot.getGameProfile().getName()), "in the player names");
        var packet = ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(bot));
        h.assertTrue(packet.entries().size() == 1, "clients need the entry to render it");
        h.assertTrue(!packet.entries().get(0).listed(), "listed in the tab list");
        done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 100, batch = "npc_death_keep")
    public static void keepsItemsOnDeathIfConfigured(GameTestHelper h) {
        fill(h, 0, 0, 0, 8, 0, 8, Blocks.STONE);
        for (boolean drop : new boolean[]{true, false}) {
            NpcConfig.DROP_ITEMS_ON_DEATH.set(drop);
            BotPlayer bot = spawn(h, 3, 1, 3);
            bot.getInventory().add(new ItemStack(Items.DIAMOND, 5));
            bot.hurt(bot.damageSources().genericKill(), 1000);
            h.assertTrue(bot.isDeadOrDying(), "should be dead");
            int kept = count(bot, Items.DIAMOND);
            done(bot);
            h.killAllEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class);
            h.assertTrue(kept == (drop ? 0 : 5), "dropItemsOnDeath=" + drop + " kept " + kept);
        }
        NpcConfig.DROP_ITEMS_ON_DEATH.set(true);
        h.succeed();
    }

    // ------------------------------------------------------------------ crafting, containers, food

    /** A tree, a stone outcrop and some iron ore in the arena, all reachable on foot. */
    private static void wilderness(GameTestHelper h, boolean ore) {
        fill(h, 0, 0, 0, 20, 0, 20, Blocks.GRASS_BLOCK);
        BlockState leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, 1);
        for (int[] t : new int[][]{{5, 12}, {10, 15}, {15, 13}}) {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = 4; y <= 6; y++) h.setBlock(new BlockPos(t[0] + x, y, t[1] + z), leaves);
            fill(h, t[0], 1, t[1], t[0], 5, t[1], Blocks.OAK_LOG);
        }
        fill(h, 14, 1, 3, 18, 2, 7, Blocks.STONE);
        if (ore) fill(h, 14, 1, 4, 17, 1, 5, Blocks.IRON_ORE); // under stone, but it shows on one side
    }

    private static Order craft(GameTestHelper h, String item, int n, Order resume) {
        return Order.craft("minecraft:" + item, n, h.absolutePos(new BlockPos(10, 1, 10)), 12, resume);
    }

    private static boolean stationLeft(GameTestHelper h) {
        for (int x = 0; x <= 20; x++) for (int y = 1; y <= 4; y++) for (int z = 0; z <= 20; z++) {
            if (dev.autisnautics.npc.craft.CraftPlanning.station(h.getBlockState(new BlockPos(x, y, z))) != null) return true;
        }
        return false;
    }

    @GameTest(template = "arena", timeoutTicks = 2400, batch = "npc_craft_chest")
    public static void craftsChestFromTrees(GameTestHelper h) {
        wilderness(h, false);
        fill(h, 2, 1, 2, 2, 2, 6, Blocks.OAK_LOG); // a log wall: not a tree, so not material
        BotPlayer bot = spawn(h, 8, 1, 8);
        bot.brain.accept(craft(h, "chest", 1, Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.CHEST) == 1, "no chest; " + bot.record.order.describe().getString());
            h.assertTrue(bot.record.order.type == Order.Type.STAY, "should go back to its post");
            h.assertTrue(count(bot, Items.CRAFTING_TABLE) == 1 && !stationLeft(h), "left its crafting table");
            for (int z = 2; z <= 6; z++) h.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(2, 1, z));
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 6000, batch = "npc_craft_iron")
    public static void ironPickaxeFromNothing(GameTestHelper h) {
        wilderness(h, true);
        BotPlayer bot = spawn(h, 8, 1, 8);
        bot.brain.accept(craft(h, "iron_pickaxe", 1, Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.IRON_PICKAXE) == 1, "no pickaxe; " + bot.record.order.describe().getString() + " at " + h.relativePos(bot.blockPosition()));
            h.assertTrue(bot.record.order.type == Order.Type.STAY, "not done");
            h.assertTrue(count(bot, Items.FURNACE) == 1 && count(bot, Items.CRAFTING_TABLE) == 1 && !stationLeft(h), "left a station");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_craft_missing")
    public static void stopsWhenSomethingIsMissing(GameTestHelper h) {
        wilderness(h, false);
        BotPlayer bot = spawn(h, 8, 1, 8);
        bot.getInventory().add(new ItemStack(Items.OAK_LOG, 4));
        bot.brain.accept(craft(h, "beacon", 1, Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order.type == Order.Type.STAY, "still at it");
            h.assertTrue(count(bot, Items.OAK_LOG) == 4, "started although it cannot be done");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 6000, batch = "npc_craft_restart")
    public static void craftOrderSurvivesRestart(GameTestHelper h) {
        wilderness(h, false);
        BotPlayer first = spawn(h, 8, 1, 8);
        first.getInventory().add(new ItemStack(Items.RAW_IRON, 4));
        BotRecord r = first.record;
        first.brain.accept(craft(h, "iron_ingot", 4, Order.stay(first.blockPosition())));
        boolean[] restarted = {false};
        h.succeedWhen(() -> {
            if (!restarted[0]) {
                h.assertTrue(!r.order.placed.isEmpty() && h.getLevel().getBlockState(r.order.placed.get(r.order.placed.size() - 1)).is(Blocks.FURNACE), "no furnace yet");
                BotManager.get().sleep(r);
                r.order = BotRecord.load(r.save()).order; // what a restart would read
                h.assertTrue(r.order.type == Order.Type.CRAFT && r.order.resume != null && !r.order.placed.isEmpty(), "order lost");
                BotManager.get().wake(r, null, null);
                restarted[0] = true;
            }
            BotPlayer bot = r.entity;
            h.assertTrue(count(bot, Items.IRON_INGOT) == 4, "ingots: " + count(bot, Items.IRON_INGOT) + ", " + r.order.describe().getString());
            h.assertTrue(r.order.type == Order.Type.STAY, "not done");
            h.assertTrue(!stationLeft(h), "left a station");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 4000, batch = "npc_gather_tool")
    public static void getsAToolForWhatItIsToldToMine(GameTestHelper h) {
        wilderness(h, true);
        fill(h, 15, 2, 4, 17, 2, 5, Blocks.AIR);
        BotPlayer bot = spawn(h, 8, 1, 8);
        bot.brain.accept(Order.gather("minecraft:iron_ore", h.absolutePos(new BlockPos(10, 1, 10)), 12, 3));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.RAW_IRON) >= 3, "raw iron: " + count(bot, Items.RAW_IRON) + ", " + bot.record.order.describe().getString());
            h.assertTrue(count(bot, Items.STONE_PICKAXE) == 1, "with what?");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 800, batch = "npc_chest")
    public static void depositsAndWithdraws(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.STONE);
        BlockPos chest = new BlockPos(12, 1, 8);
        h.setBlock(chest, Blocks.CHEST);
        BotPlayer bot = spawn(h, 3, 1, 8);
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        bot.getInventory().add(new ItemStack(Items.BREAD, 5));
        bot.getInventory().add(new ItemStack(Items.COBBLESTONE, 64));
        bot.getInventory().add(new ItemStack(Items.COBBLESTONE, 40));
        bot.getInventory().add(new ItemStack(Items.DIAMOND, 7));
        Order home = Order.stay(bot.blockPosition());
        bot.brain.accept(Order.deposit(h.absolutePos(chest), null, 0, home));
        net.minecraft.world.Container c = h.getBlockEntity(chest);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == Order.Type.STAY, "depositing"))
            .thenExecute(() -> {
                h.assertTrue(c.countItem(Items.COBBLESTONE) == 104 && c.countItem(Items.DIAMOND) == 7, "not all put away");
                h.assertTrue(count(bot, Items.IRON_PICKAXE) == 1 && count(bot, Items.BREAD) == 5, "should keep tools and food");
                bot.brain.accept(Order.withdraw(h.absolutePos(chest), "minecraft:cobblestone", 70, home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == Order.Type.STAY, "withdrawing"))
            .thenExecute(() -> {
                h.assertTrue(count(bot, Items.COBBLESTONE) == 70 && c.countItem(Items.COBBLESTONE) == 34, "took " + count(bot, Items.COBBLESTONE));
                done(bot);
            })
            .thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_eat")
    public static void eatsWhenHurtAndKeepsGoldenApples(GameTestHelper h) {
        fill(h, 0, 0, 0, 8, 0, 8, Blocks.STONE);
        BotPlayer bot = spawn(h, 3, 1, 3);
        bot.getInventory().add(new ItemStack(Items.GOLDEN_APPLE, 1));
        bot.getInventory().add(new ItemStack(Items.ROTTEN_FLESH, 5));
        bot.getInventory().add(new ItemStack(Items.BREAD, 3));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        bot.getFoodData().setFoodLevel(16);
        bot.setHealth(14);
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.BREAD) < 3, "has not eaten");
            h.assertTrue(bot.getHealth() >= 18, "health " + bot.getHealth());
            h.assertTrue(count(bot, Items.GOLDEN_APPLE) == 1 && count(bot, Items.ROTTEN_FLESH) == 5, "ate the wrong thing");
            done(bot);
        });
    }

    // ------------------------------------------------------------------ ore in and out of sight

    /** Iron in a block of stone, next to a hollow that nothing leads to. */
    private static void hiddenOre(GameTestHelper h, Block around) {
        fill(h, 0, 0, 0, 20, 0, 12, Blocks.STONE);
        fill(h, 12, 1, 2, 18, 5, 8, around);
        h.setBlock(new BlockPos(15, 2, 5), Blocks.IRON_ORE);
        h.setBlock(new BlockPos(15, 3, 5), Blocks.AIR);
    }

    @GameTest(template = "arena", timeoutTicks = 1200, batch = "npc_ore_unseen")
    public static void leavesOreAloneThatItCannotSee(GameTestHelper h) {
        hiddenOre(h, Blocks.STONE);
        BotPlayer bot = spawn(h, 4, 1, 5);
        bot.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
        bot.brain.accept(Order.gather("minecraft:iron_ore", h.absolutePos(new BlockPos(10, 1, 5)), 12, 1));
        boolean[] told = {false};
        h.succeedWhen(() -> {
            if (!told[0]) {
                h.assertTrue(bot.record.order.type == Order.Type.FOLLOW, "still looking");
                h.assertBlockPresent(Blocks.IRON_ORE, new BlockPos(15, 2, 5));
                told[0] = true;
                NpcConfig.MINE_UNSEEN_ORE.set(true); // and now it may know
                bot.brain.accept(Order.gather("minecraft:iron_ore", h.absolutePos(new BlockPos(10, 1, 5)), 12, 1));
            }
            h.assertBlockNotPresent(Blocks.IRON_ORE, new BlockPos(15, 2, 5));
            NpcConfig.MINE_UNSEEN_ORE.set(false);
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 3000, batch = "npc_ore_none")
    public static void givesUpMiningInTheEnd(GameTestHelper h) {
        hiddenOre(h, Blocks.BEDROCK);
        int length = NpcConfig.MINE_LENGTH.get();
        NpcConfig.MINE_LENGTH.set(24);
        BotPlayer bot = spawn(h, 4, 1, 5);
        for (ItemStack s : List.of(new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.FURNACE), new ItemStack(Items.COAL, 4))) bot.getInventory().add(s);
        bot.brain.accept(Order.craft("minecraft:iron_ingot", 1, h.absolutePos(new BlockPos(10, 1, 5)), 12, Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order.type == Order.Type.STAY, "still at it");
            NpcConfig.MINE_LENGTH.set(length);
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 6000, batch = "npc_ore_mine")
    public static void digsAMineForOreItCannotSee(GameTestHelper h) {
        fill(h, 0, 0, 0, 20, 6, 20, Blocks.STONE);
        fill(h, 0, 0, 0, 20, 0, 20, Blocks.BEDROCK);
        fill(h, 4, 3, 4, 16, 3, 4, Blocks.IRON_ORE); // a ring of it, all the way round
        fill(h, 4, 3, 16, 16, 3, 16, Blocks.IRON_ORE);
        fill(h, 4, 3, 4, 4, 3, 16, Blocks.IRON_ORE);
        fill(h, 16, 3, 4, 16, 3, 16, Blocks.IRON_ORE);
        fill(h, 10, 2, 10, 10, 3, 10, Blocks.AIR);
        BotPlayer bot = spawn(h, 10, 2, 10);
        for (ItemStack s : List.of(new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.FURNACE), new ItemStack(Items.COAL, 4))) bot.getInventory().add(s);
        bot.brain.accept(Order.craft("minecraft:iron_ingot", 2, h.absolutePos(new BlockPos(10, 2, 10)), 9, Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.IRON_INGOT) >= 2, "no iron; " + bot.record.order.describe().getString() + " at " + h.relativePos(bot.blockPosition()));
            done(bot);
        });
    }

    // ------------------------------------------------------------------ bots nobody is near to

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_far")
    public static void idleBotWakesUpForItemsAndEnemies(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 8, Blocks.STONE);
        BotPlayer bot = spawn(h, 4, 1, 4);
        bot.getInventory().add(new ItemStack(Items.IRON_SWORD));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        int[] ticks = {0};
        int[] before = {0};
        h.runAfterDelay(80, () -> { // (no real player is online here, so it is far from all of them)
            h.assertTrue(bot.brain.idle(), "should be settled");
            before[0] = bot.brain.ticks();
        });
        h.runAfterDelay(120, () -> {
            ticks[0] = bot.brain.ticks() - before[0];
            h.assertTrue(ticks[0] >= 8 && ticks[0] <= 12, "thought " + ticks[0] + " times in 40 ticks");
            h.spawnItem(Items.EMERALD, 4.5f, 1.2f, 4.5f);
        });
        h.runAfterDelay(160, () -> {
            h.assertTrue(count(bot, Items.EMERALD) == 1, "did not pick it up");
            Zombie z = h.spawn(EntityType.ZOMBIE, new BlockPos(9, 1, 4));
            z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
            before[0] = 1 << 30;
        });
        h.succeedWhen(() -> {
            h.assertTrue(before[0] == 1 << 30, "not there yet");
            h.assertEntityNotPresent(EntityType.ZOMBIE);
            h.assertTrue(bot.isAlive(), "died");
            done(bot);
        });
    }

    // ------------------------------------------------------------------ the owner's party

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_party")
    public static void defendsTheOwnersParty(GameTestHelper h) {
        fill(h, 0, 0, 0, 20, 0, 8, Blocks.STONE);
        MinecraftServer server = h.getLevel().getServer();
        java.util.function.BiFunction<UUID, Integer, BotPlayer> someone = (owner, x) -> BotManager.get().hire(owner, "gametest", "P" + (++counter) + "_" + (System.nanoTime() % 10000),
            h.getLevel(), h.absoluteVec(new Vec3(x + 0.5, 1, 4.5)), null, true).entity;
        BotPlayer bot = spawn(h, 2, 1, 4);
        BotPlayer member = someone.apply(UUID.randomUUID(), 14), ally = someone.apply(UUID.randomUUID(), 6), stranger = someone.apply(UUID.randomUUID(), 8);
        Teams.Friends party = new Teams.Friends() {
            @Override public boolean counts(MinecraftServer s, UUID player, UUID other) {
                return player.equals(OWNER) && (other.equals(member.getUUID()) || other.equals(ally.getUUID()));
            }

            @Override public java.util.Collection<UUID> members(MinecraftServer s, UUID player) {
                return player.equals(OWNER) ? List.of(OWNER, member.getUUID()) : List.of();
            }
        };
        Teams.add(party);
        for (BotPlayer b : List.of(bot, member, ally, stranger)) b.brain.accept(Order.stay(b.blockPosition()));
        boolean pvp = server.isPvpAllowed();
        try {
            server.setPvpAllowed(true);
            h.assertFalse(bot.brain.combat.isThreat(stranger, null), "has done nothing");
            member.setLastHurtByMob(stranger);
            h.assertTrue(bot.brain.combat.isThreat(stranger, null), "hit one of the party");
            server.setPvpAllowed(false);
            h.assertFalse(bot.brain.combat.isThreat(stranger, null), "no fighting between players here");
            server.setPvpAllowed(true);
            member.setLastHurtByMob(ally);
            h.assertFalse(bot.brain.combat.isThreat(ally, null), "is an ally");
            h.assertFalse(bot.brain.combat.isThreat(member, null), "is in the party");
        } finally {
            server.setPvpAllowed(pvp);
        }
        for (BotPlayer b : List.of(ally, stranger)) done(b);
        // far outside the distance at which it minds monsters by itself while it stays
        Zombie z = h.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(17, 1, 4));
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        bot.getInventory().add(new ItemStack(Items.IRON_SWORD));
        h.onEachTick(() -> {
            if (member.isAlive() && z.isAlive()) member.setLastHurtByMob(z);
        });
        h.succeedWhen(() -> {
            h.assertTrue(z.getLastHurtByMob() == bot || z.getCombatTracker() != null && bot.position().distanceTo(z.position()) < 4 && z.getHealth() < z.getMaxHealth(), "does not help, at " + h.relativePos(bot.blockPosition()));
            Teams.remove(party);
            z.discard();
            done(bot);
            done(member);
        });
    }
}
