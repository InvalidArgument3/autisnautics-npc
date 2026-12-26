package dev.autisnautics.npc.gametest;

import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.WheelPayload;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.config.NpcConfig;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import dev.autisnautics.npc.ai.Formation;
import dev.autisnautics.npc.ai.Formations;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.Arrow;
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
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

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

    static net.minecraft.world.item.Item ironDrop(GameTestHelper h, net.minecraft.core.BlockPos pos, BotPlayer miner) {
        var drops = Blocks.IRON_ORE.defaultBlockState().getDrops(new net.minecraft.world.level.storage.loot.LootParams.Builder(h.getLevel())
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, net.minecraft.world.phys.Vec3.atCenterOf(pos))
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.THIS_ENTITY, miner)
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, new ItemStack(Items.IRON_PICKAXE)));
        return drops.stream().filter(s -> s.is(Items.RAW_IRON) || s.is(Items.IRON_ORE) ||
            net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals("create:crushed_raw_iron"))
            .findFirst().orElseThrow(() -> new IllegalStateException("Unexpected iron ore loot: " + drops)).getItem();
    }

    // Quark intercepts player drops. Verify actual contents and ownership instead of assuming loose items.
    static int storedDiamonds(GameTestHelper h, java.util.UUID owner, net.minecraft.world.phys.AABB bounds) {
        int count = 0;
        for (var e : h.getLevel().getEntities((net.minecraft.world.entity.Entity)null, bounds,
                x -> dev.autisnautics.npc.compat.Recovery.owned(x, owner))) {
            if (dev.autisnautics.npc.compat.Recovery.isCorpse(e)) {
                try {
                    var death = e.getClass().getMethod("getDeath").invoke(e);
                    for (Object obj : (Iterable<?>)death.getClass().getMethod("getAllItems").invoke(death))
                        if (obj instanceof ItemStack s && s.is(Items.DIAMOND)) count += s.getCount();
                } catch (ReflectiveOperationException problem) { throw new IllegalStateException(problem); }
                continue;
            }
            var tag = e.saveWithoutId(new net.minecraft.nbt.CompoundTag());
            for (var entry : tag.getList("storedItems", 10)) {
                var item = ItemStack.parse(h.getLevel().registryAccess(), entry).orElse(ItemStack.EMPTY);
                if (item.is(Items.DIAMOND)) count += item.getCount();
            }
        }
        return count;
    }

    static BotPlayer spawn(GameTestHelper h, int x, int y, int z) {
        String name = "T" + (++counter) + "_" + (System.nanoTime() % 10000);
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        BotRecord r = BotManager.get().hire(OWNER, "gametest", name, h.getLevel(), at, null, true);
        if (r.entity == null) throw new IllegalStateException("bot did not spawn");
        return r.entity;
    }

    static void done(BotPlayer bot) {
        BotManager.get().dismiss(bot.record);
    }

    private static void fill(GameTestHelper h, int x0, int y0, int z0, int x1, int y1, int z1, Block b) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) h.setBlock(x, y, z, b);
    }

    /** Stone floor at y=0 over the given x range, z 0..6, fenced with barriers so the only way is forward. */
    static void lane(GameTestHelper h, int x0, int x1, int y) {
        fill(h, x0, y, 0, x1, y, 6, Blocks.STONE);
        fill(h, x0, y + 1, 0, x1, y + 4, 0, Blocks.BARRIER);
        fill(h, x0, y + 1, 6, x1, y + 4, 6, Blocks.BARRIER);
    }

    private static boolean near(GameTestHelper h, BotPlayer bot, int x, int y, int z, double r) {
        Vec3 t = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        return bot.position().distanceToSqr(t) <= r * r;
    }

    static int count(BotPlayer bot, net.minecraft.world.item.Item item) {
        int n = 0;
        for (int i = 0; i < bot.getInventory().getContainerSize(); i++) {
            ItemStack s = bot.getInventory().getItem(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    @GameTest(template = "arena", batch = "npc_ground")
    public static void skipsBlockedFormationSlots(GameTestHelper h) {
        fill(h, 8, 0, 5, 12, 0, 5, Blocks.STONE);
        fill(h, 10, 1, 5, 10, 6, 5, Blocks.STONE);
        h.setBlock(12, 1, 5, Blocks.STONE);
        BlockPos center = h.absolutePos(new BlockPos(10, 1, 5));
        List<BlockPos> spots = Formations.place(h.getLevel(), center, Direction.NORTH, Formation.LINE, 2);
        h.assertTrue(spots.equals(List.of(center.offset(2, 1, 0), center.offset(-2, 0, 0))), "spots " + spots);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_staff_groups")
    public static void staffSelectsGroups(GameTestHelper h) {
        fill(h, 1, 0, 1, 12, 0, 12, Blocks.STONE);
        ServerPlayer owner = owner(h, 3, 1, 3);
        BotPlayer a = spawnFor(h, owner, 5, 1, 5);
        BotPlayer b = spawnFor(h, owner, 7, 1, 5);
        b.record.group = 3;
        ItemStack staff = new ItemStack(NpcMod.COMMAND_STAFF.get());
        InteractionHand hand = InteractionHand.MAIN_HAND;
        owner.setItemInHand(hand, staff);
        CustomData.update(DataComponents.CUSTOM_DATA, staff, tag -> tag.putString("mode", "GROUP"));
        staff.getItem().interactLivingEntity(staff, owner, a, hand);
        h.assertTrue(a.record.group == 1 && a.record.order.type == Order.Type.FOLLOW, "staff assignment");
        for (int group = 2; group <= 3; group++) {
            CustomData.update(DataComponents.CUSTOM_DATA, staff, tag -> tag.putString("mode", "GROUP"));
            staff.use(h.getLevel(), owner, hand);
            h.assertTrue(b.record.order.type == Order.Type.FOLLOW, "cycling gave an order");
            CustomData.update(DataComponents.CUSTOM_DATA, staff, tag -> tag.putString("mode", "STAY"));
            staff.use(h.getLevel(), owner, hand);
            h.assertTrue(a.record.order.type == Order.Type.FOLLOW, "broadcast outside group");
            h.assertTrue(b.record.order.type == (group == 2 ? Order.Type.FOLLOW : Order.Type.STAY), "wrong selection");
        }
        done(a);
        done(b, owner);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_groups")
    public static void groupsTakeOrders(GameTestHelper h) {
        fill(h, 1, 0, 1, 12, 0, 12, Blocks.STONE);
        ServerPlayer owner = owner(h, 3, 1, 3);
        BotPlayer a = spawnFor(h, owner, 5, 1, 5);
        BotPlayer b = spawnFor(h, owner, 7, 1, 5);
        BotPlayer c = spawnFor(h, owner, 9, 1, 5);
        var commands = owner.server.getCommands();
        var source = owner.createCommandSourceStack().withPermission(2);
        commands.performPrefixedCommand(source, "npc group all 1");
        commands.performPrefixedCommand(source, "npc group " + c.record.name + " 0");
        h.assertTrue(BotRecord.load(a.record.save()).group == 1, "group lost on reload");
        h.assertTrue(!c.record.save().contains("group"), "ungrouped bot saved a group");
        commands.performPrefixedCommand(source, "npc stay g1");
        h.assertTrue(a.record.order.type == Order.Type.STAY && b.record.order.type == Order.Type.STAY,
            "group members did not stay");
        h.assertTrue(c.record.order.type == Order.Type.FOLLOW, "ungrouped bot stopped following");
        done(a);
        done(b);
        done(c, owner);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_line")
    public static void linesUp(GameTestHelper h) {
        fill(h, 1, 0, 1, 20, 0, 20, Blocks.STONE);
        ServerPlayer player = owner(h, 3, 1, 3);
        player.setYRot(180);
        player.setXRot(0);
        int[] xs = {14, 8, 12, 10};
        BotPlayer[] bots = new BotPlayer[4];
        for (int i = 0; i < bots.length; i++) bots[i] = spawn(h, xs[i], 1, 17);
        BlockPos center = h.absolutePos(new BlockPos(10, 1, 5));
        h.assertTrue(Formations.issue(player, List.of(bots), center, Formation.LINE, 0) == 4, "missing orders");
        for (int i = 0; i < bots.length; i++) {
            BlockPos expected = h.absolutePos(new BlockPos(xs[i], 1, 5));
            h.assertTrue(expected.equals(bots[i].record.order.pos), "wrong line slot " + i);
        }
        h.succeedWhen(() -> {
            for (int i = 0; i < bots.length; i++) {
                h.assertTrue(near(h, bots[i], xs[i], 1, 5, 1.3), "bot " + i + " at " + bots[i].blockPosition());
            }
            for (BotPlayer bot : bots) done(bot);
            player.server.getPlayerList().remove(player);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_ie_coil")
    public static void immersiveCoilDetour(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("immersiveengineering")) { h.succeed(); return; }
        var coil = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("immersiveengineering:tesla_coil"));
        fill(h,0,0,0,22,0,20,Blocks.STONE);
        var center = new BlockPos(11,1,10);
        h.setBlock(center,coil);
        h.assertTrue(h.getLevel().getBlockEntity(h.absolutePos(center)) != null,"missing coil");
        var field = new net.minecraft.world.phys.AABB(h.absolutePos(center)).inflate(5.5);
        BotPlayer bot = spawn(h,1,1,10);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(21,1,10))));
        h.onEachTick(() -> {
            if (field.intersects(bot.getBoundingBox())) h.fail("entered IE Tesla targeting zone");
        });
        h.succeedWhen(() -> {
            h.assertTrue(near(h,bot,21,1,10,1.3),"failed to detour at " + bot.blockPosition());
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_bulb")
    public static void gathersPastTeslaBulb(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("alexscaves")) { h.succeed(); return; }
        var bulb = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("alexscaves:tesla_bulb"));
        fill(h,0,0,0,22,0,20,Blocks.STONE);
        var center = new BlockPos(11,1,10);
        h.setBlock(center,bulb);
        var target = new BlockPos(21,1,10);
        h.setBlock(target,Blocks.CLAY);
        BotPlayer bot = spawn(h,1,1,10);
        bot.getInventory().add(new ItemStack(Items.IRON_SHOVEL));
        var field = new net.minecraft.world.phys.AABB(h.absolutePos(center)).inflate(6);
        bot.brain.accept(Order.gather("minecraft:clay", h.absolutePos(target), 4, 1));
        h.onEachTick(() -> {
            if (field.intersects(bot.getBoundingBox()) || bot.getHealth() < bot.getMaxHealth())
                h.fail("unsafe path past Tesla bulb");
            if (!h.getLevel().getBlockState(h.absolutePos(center)).is(bulb)) h.fail("lost Tesla bulb");
        });
        h.succeedWhen(() -> {
            h.assertTrue(count(bot,Items.CLAY_BALL) > 0, "no clay at " + h.relativePos(bot.blockPosition()));
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 420, batch = "npc_coil")
    public static void detoursAroundTeslaField(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("createaddition")) { h.succeed(); return; }
        var blocks = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var coil = blocks.get(net.minecraft.resources.ResourceLocation.parse("createaddition:tesla_coil"));
        fill(h, 0,0,0,22,0,20,Blocks.STONE);
        var center = new BlockPos(11,1,10);
        h.setBlock(center.below(), coil.defaultBlockState().setValue(
            net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.DOWN));
        h.setBlock(center.below().west(), Blocks.REDSTONE_BLOCK);
        var energy = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.BLOCK,
                h.absolutePos(center.below()), net.minecraft.core.Direction.DOWN);
        h.assertTrue(energy != null && energy.receiveEnergy(40000, false) >= 1000, "coil did not charge");
        int initial = energy.getEnergyStored();
        var field = new net.minecraft.world.phys.AABB(h.absolutePos(center)).inflate(3);
        BotPlayer bot = spawn(h,2,1,10);
        bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(20,1,10))));
        h.onEachTick(() -> {
            if (field.intersects(bot.getBoundingBox())) h.fail("entered Tesla discharge field");
        });
        h.succeedWhen(() -> {
            h.assertTrue(near(h,bot,20,1,10,1.3), "failed to detour at " + bot.blockPosition());
            h.assertTrue(energy.getEnergyStored() < initial, "coil did not discharge");
            done(bot);
        });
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
    static void pool(GameTestHelper h, boolean lid) {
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

    @GameTest(template="arena",timeoutTicks=550,batch="npc_sealed_air")
    public static void escapeFloodedPassage(GameTestHelper h) {
        fill(h,0,0,0,14,6,6,Blocks.GLASS);
        fill(h,2,1,3,12,2,3,Blocks.WATER);
        fill(h,2,3,3,2,5,3,Blocks.AIR);
        // A closer surface directly overhead is separated by the glass roof.
        fill(h,7,4,3,9,4,3,Blocks.WATER);
        fill(h,7,5,3,9,5,3,Blocks.AIR);
        var bot=spawn(h,8,1,3);
        bot.record.autoEquip=false;
        bot.brain.accept(Order.stay(bot.blockPosition()));
        float[] health={0,Float.MAX_VALUE};
        h.onEachTick(()->{ if (health[0]>0) health[1]=Math.min(health[1],bot.getHealth()); });
        h.startSequence().thenExecuteAfter(12,()->{
            h.assertTrue(bot.isEyeInFluid(net.minecraft.tags.FluidTags.WATER),"submerged start");
            health[0]=bot.getHealth();
            bot.setAirSupply(105);
        }).thenWaitUntil(()->{
            h.assertTrue(near(h,bot,2,2,3,1.2) && !bot.isEyeInFluid(net.minecraft.tags.FluidTags.WATER)
                    && bot.getAirSupply()>=260 && health[1]>=health[0],
                "air "+bot.getAirSupply()+" at "+bot.position()+" goal "+h.absolutePos(new BlockPos(2,2,3))
                +" health start/min/max "+health[0]+"/"+health[1]+"/"+bot.getMaxHealth()+" "+bot.brain.debugAction());
            for (int x=3;x<=12;x++) h.assertTrue(h.getBlockState(new BlockPos(x,3,3)).is(Blocks.GLASS),"breached roof");
        }).thenExecute(()->done(bot)).thenSucceed();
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

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_submarine_mine")
    public static void swimsAroundAssembledMine(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("create_submarine")) { h.succeed(); return; }
        fill(h, 0,0,0,22,3,20,Blocks.STONE);
        fill(h, 5,1,1,17,3,19,Blocks.WATER);
        var pos = new BlockPos(11,2,10);
        var mine = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("create_submarine:underwater_mine"));
        h.setBlock(pos, mine);
        var level = h.getLevel();
        var at = h.absolutePos(pos);
        var ship = dev.ryanhcode.sable.api.SubLevelAssemblyHelper.assembleBlocks(level, at, java.util.List.of(at),
                new dev.ryanhcode.sable.companion.math.BoundingBox3i(at, at));
        var plot = ship.getPlot().getCenterBlock();
        h.assertTrue(level.getBlockState(plot).is(mine), "mine failed to assemble");
        h.setBlock(pos, Blocks.WATER);
        BotPlayer bot = spawn(h,2,4,10);
        boolean[] swam = {false};
        h.startSequence().thenExecuteAfter(12, () ->
                bot.brain.accept(Order.goTo(h.absolutePos(new BlockPos(20,4,10)))))
            .thenWaitUntil(() -> h.assertTrue(near(h,bot,20,4,10,1.3), "failed to swim around mine at " + bot.blockPosition()))
            .thenExecute(() -> {
                h.assertTrue(swam[0], "avoided the pool entirely");
                done(bot);
                dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(level).removeSubLevel(ship,
                        dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason.REMOVED);
            }).thenSucceed();
        h.onEachTick(() -> {
            if (bot.isRemoved()) return;
            if (ship.isRemoved() || !level.getBlockState(plot).is(mine)) h.fail("mine disappeared");
            var center = dev.autisnautics.npc.compat.Ships.toWorld(ship, Vec3.atCenterOf(plot));
            if (new net.minecraft.world.phys.AABB(center, center).inflate(3).intersects(bot.getBoundingBox()))
                h.fail("entered mine trigger area");
            if (bot.isInWater() && Math.abs(bot.getX() - center.x) < 1) {
                Vec3 direct = Vec3.atCenterOf(at.above());
                h.assertTrue(new net.minecraft.world.phys.AABB(center, center).inflate(3).contains(direct),
                    "mine drifted off the direct route: " + center);
                swam[0] = true;
            }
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

    static void packGear(GameTestHelper h, BotPlayer bot, ItemStack... gear) {
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
            net.minecraft.resources.ResourceLocation.parse("sophisticatedbackpacks:backpack"))));
        int count = 0;
        for (var stack : gear) {
            count += stack.getCount();
            inv.add(stack);
        }
        h.assertTrue(dev.autisnautics.npc.compat.Packs.stow(bot, s -> true) == count, "could not pack gear");
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_pack_melee")
    public static void packedSwordWhileTravelling(GameTestHelper h) {
        packedMelee(h, Items.IRON_SWORD);
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_pack_longsword")
    public static void packedLongswordWhileTravelling(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("simplyswords")) { h.succeed(); return; }
        packedMelee(h, net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("simplyswords:iron_longsword")));
    }

    private static void packedMelee(GameTestHelper h, net.minecraft.world.item.Item weapon) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        fill(h, 0,0,0,21,0,12,Blocks.STONE);
        BotPlayer bot = spawn(h, 3,1,6);
        var broken = new ItemStack(Items.NETHERITE_SWORD);
        broken.setDamageValue(broken.getMaxDamage() - 1);
        packGear(h, bot, broken, new ItemStack(weapon));
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.WOODEN_PICKAXE));
        for (int i=0; i<36; i++) if (inv.getItem(i).isEmpty()) inv.setItem(i,new ItemStack(Items.DIAMOND,64));
        var end = h.absolutePos(new BlockPos(19,1,6));
        bot.brain.accept(Order.goTo(end));
        Zombie z = h.spawn(EntityType.ZOMBIE, new BlockPos(9,1,6));
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        z.setTarget(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!z.isAlive() && z.getLastHurtByMob() == bot, "did not defeat zombie");
            h.assertTrue(bot.blockPosition().closerThan(end,1.5), "did not resume trip");
            h.assertTrue(inv.items.stream().anyMatch(s -> s.is(weapon) && s.getDamageValue() > 0), "did not fight with packed sword");
            var pack = dev.autisnautics.npc.compat.Packs.contents(bot);
            h.assertTrue(pack.stream().anyMatch(s -> s.is(Items.NETHERITE_SWORD) && s.getDamageValue() == s.getMaxDamage()-1)
                && pack.stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == 64, "lost gear or cargo");
            done(bot);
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

    @GameTest(template = "arena", timeoutTicks = 450, batch = "npc_worker_defense")
    public static void interruptsGatheringThenResumes(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.STONE);
        BotPlayer bot = spawn(h, 4, 1, 8);
        bot.getInventory().setItem(10, new ItemStack(Items.DIAMOND_SWORD));
        h.setBlock(new BlockPos(4, 1, 14), Blocks.OAK_LOG);
        bot.brain.accept(Order.gather("#minecraft:logs", bot.blockPosition(), 12, 1));
        Zombie z = h.spawn(EntityType.ZOMBIE, new BlockPos(14, 1, 8));
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        z.setTarget(bot);
        h.succeedWhen(() -> {
            h.assertTrue(!z.isAlive() && z.getLastHurtByMob() == bot, "worker did not kill zombie");
            h.assertTrue(bot.isAlive() && count(bot, Items.OAK_LOG) > 0, "worker did not resume harvesting");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_dodge")
    public static void strafesTowardSkeleton(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.STONE);
        BotPlayer bot = spawn(h, 2, 1, 8);
        bot.getInventory().setItem(10, new ItemStack(Items.DIAMOND_SWORD));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var skeleton = h.spawn(EntityType.SKELETON, new BlockPos(15, 1, 8));
        skeleton.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        skeleton.setNoAi(true);
        skeleton.setTarget(bot);
        double start = bot.getZ();
        boolean[] moved = {false};
        h.succeedWhen(() -> {
            double d = bot.distanceTo(skeleton);
            if (d > 5 && d < 12 && Math.abs(bot.getZ() - start) > 0.6) moved[0] = true;
            h.assertTrue(moved[0], "no lateral movement during pursuit");
            h.assertTrue(!skeleton.isAlive() && skeleton.getLastHurtByMob() == bot, "did not finish pursuit");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 420, batch = "npc_arrow_response")
    public static void dodgesAfterArrowFromNonSkeleton(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.STONE);
        BotPlayer bot = spawn(h, 2, 1, 8);
        bot.brain.accept(Order.stay(bot.blockPosition()));
        double start = bot.getZ();
        h.runAtTickTime(265, () -> {
            var shooter = h.spawn(EntityType.PILLAGER, new BlockPos(15, 1, 8));
            shooter.setNoAi(true);
            Arrow arrow = new Arrow(h.getLevel(), shooter, new ItemStack(Items.ARROW), new ItemStack(Items.CROSSBOW));
            h.assertTrue(bot.hurt(bot.damageSources().arrow(arrow, shooter), 3), "arrow damage rejected");
            h.succeedWhen(() -> {
                h.assertTrue(bot.brain.debugTarget() == shooter && bot.distanceTo(shooter) < 11
                        && Math.abs(bot.getZ() - start) > 0.6, "did not strafe toward shooter");
                shooter.discard();
                done(bot);
            });
        });
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_melee")
    public static void fightsWithBareHands(GameTestHelper h) {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.STONE);
        fill(h, 0, 1, 0, 16, 3, 0, Blocks.BARRIER);
        fill(h, 0, 1, 16, 16, 3, 16, Blocks.BARRIER);
        fill(h, 0, 1, 0, 0, 3, 16, Blocks.BARRIER);
        fill(h, 16, 1, 0, 16, 3, 16, Blocks.BARRIER);
        BotPlayer bot = spawn(h, 3, 1, 3);
        for (int i = 0; i < 9; i++) bot.getInventory().setItem(i, new ItemStack(Items.BOOK));
        Zombie z = h.spawn(EntityType.ZOMBIE, new BlockPos(12, 1, 12));
        z.setHealth(4);
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET)); // no sunlight burning
        bot.brain.accept(Order.attack(z.getUUID(), Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(!z.isAlive(), "zombie alive with " + z.getHealth() + " hp");
            h.assertTrue(z.getLastHurtByMob() == bot, "killed by something else");
            h.assertTrue(bot.getMainHandItem().isEmpty(), "should fight with bare hands");
            done(bot);
        });
    }

    private static BotPlayer duel(GameTestHelper h, int z, boolean shield) {
        BotPlayer bot = spawn(h, 4, 1, z);
        bot.getInventory().add(new ItemStack(Items.IRON_SWORD));
        if (shield) bot.getInventory().setItem(12, new ItemStack(Items.SHIELD));
        // Identical counterattack timing in both lanes, independent of pathfinding and knockback.
        var enemy = h.spawnWithNoFreeWill(EntityType.VINDICATOR, new BlockPos(6, 1, z));
        enemy.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        bot.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        enemy.setHealth(100);
        // Counter each sword strike during recovery. An axe would disable the shield for 100 ticks.
        enemy.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        float[] health = {enemy.getHealth()};
        var counters = new java.util.ArrayDeque<Long>();
        h.onEachTick(() -> {
            if (enemy.getHealth() < health[0]) {
                health[0] = enemy.getHealth();
                counters.addLast(h.getTick() + 7L);
            }
            if (!counters.isEmpty() && counters.getFirst() <= h.getTick()) {
                counters.removeFirst();
                if (enemy.isAlive() && bot.isAlive()) enemy.doHurtTarget(bot);
            }
        });
        bot.brain.accept(Order.attack(enemy.getUUID(), Order.stay(bot.blockPosition())));
        return bot;
    }

    @GameTest(template = "arena", timeoutTicks = 320, batch = "npc_shield")
    public static void blocksWithAShield(GameTestHelper h) {
        lane(h, 0, 16, 0);
        fill(h, 0, 1, 3, 16, 4, 3, Blocks.STONE);
        BotPlayer guarded = duel(h, 1, true);
        BotPlayer exposed = duel(h, 5, false);
        // Pack effects and natural regeneration can heal either fighter by tick 300.
        // Compare actual incoming damage over both fights, including lethal hits.
        float[] damage = new float[2];
        Consumer<net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post> listener = event -> {
            if (!(event.getSource().getEntity() instanceof net.minecraft.world.entity.monster.Vindicator)) return;
            if (event.getEntity() == guarded) damage[0] += event.getNewDamage();
            if (event.getEntity() == exposed) damage[1] += event.getNewDamage();
        };
        NeoForge.EVENT_BUS.addListener(listener);
        h.runAtTickTime(300, () -> {
            NeoForge.EVENT_BUS.unregister(listener);
            float blocked = damage[0];
            float normal = damage[1];
            done(guarded);
            done(exposed);
            h.assertTrue(blocked < normal / 2, "health lost with shield " + blocked + ", without " + normal);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 340, batch = "npc_shield_arrows")
    public static void raisesTheShieldAgainstArrows(GameTestHelper h) {
        arrowGuard(h, false, Items.SHIELD);
    }

    @GameTest(template = "arena", timeoutTicks = 340, batch = "npc_pack_guard")
    public static void blocksWithPackedShield(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        arrowGuard(h, true, Items.SHIELD);
    }

    @GameTest(template = "arena", timeoutTicks = 340, batch = "npc_pack_kite")
    public static void blocksWithPackedKiteShield(GameTestHelper h) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("sophisticatedbackpacks") || !mods.isLoaded("magistuarmory")) { h.succeed(); return; }
        arrowGuard(h, true, net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("magistuarmory:iron_kiteshield")));
    }

    private static void arrowGuard(GameTestHelper h, boolean packed, net.minecraft.world.item.Item shield) {
        pit(h);
        BotPlayer bot = spawn(h, 3, 5, 3);
        if (packed) packGear(h, bot, new ItemStack(shield));
        else bot.getInventory().setItem(12, new ItemStack(Items.SHIELD));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        // This fixture isolates blocking from strafing. The separate live skeleton
        // test exercises movement. Spawn the archer only after login grace expires.
        bot.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        var archer = new net.minecraft.world.entity.monster.Skeleton[1];
        h.runAtTickTime(265, () -> {
            var skeleton = h.spawnWithNoFreeWill(EntityType.SKELETON, new BlockPos(15, 5, 3));
            archer[0] = skeleton;
            skeleton.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
            skeleton.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            skeleton.setNoAi(true);
            skeleton.setSilent(true);
            skeleton.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
            skeleton.setTarget(bot);
            skeleton.startUsingItem(InteractionHand.MAIN_HAND);
        });
        h.runAtTickTime(285, () -> {
            var skeleton = archer[0];
            h.assertTrue(bot.isBlocking(), "shield not active before release, range=" + bot.distanceTo(skeleton)
                + " draw=" + skeleton.getTicksUsingItem() + " looking=" + (skeleton.getTarget() == bot)
                + " offhand=" + bot.getOffhandItem() + " action=" + bot.brain.debugAction());
            skeleton.stopUsingItem();
            Arrow arrow = new Arrow(h.getLevel(), skeleton, new ItemStack(Items.ARROW), skeleton.getMainHandItem());
            arrow.setBaseDamage(4);
            Vec3 aim = bot.getEyePosition().subtract(arrow.position());
            arrow.shoot(aim.x, aim.y + 0.6, aim.z, 2, 0);
            h.getLevel().addFreshEntity(arrow);
        });
        h.runAtTickTime(310, () -> {
            h.assertTrue(bot.getOffhandItem().is(shield) && bot.getOffhandItem().getDamageValue() > 0, "first arrow did not damage shield");
            h.assertTrue(bot.getHealth() == bot.getMaxHealth(), "arrow hurt guard");
            h.assertTrue(!bot.isBlocking(), "guard did not lower shield after shot");
            archer[0].discard();
            done(bot);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 590, batch = "npc_axe_guard")
    public static void blocksAnAxeBeforeCooldown(GameTestHelper h) {
        naturalGuard(h, true);
    }

    @GameTest(template = "arena", timeoutTicks = 590, batch = "npc_zombie_guard")
    public static void blocksAnUnarmedZombie(GameTestHelper h) {
        naturalGuard(h, false);
    }

    /** Leave movement and swing timing to the mobs. Count actual blocks, not ticks using a shield. */
    private static void naturalGuard(GameTestHelper h, boolean axe) {
        lane(h, 0, 16, 0);
        fill(h, 0, 1, 0, 0, 4, 6, Blocks.STONE);
        fill(h, 16, 1, 0, 16, 4, 6, Blocks.STONE);
        BotPlayer bot = spawn(h, 4, 1, 3);
        bot.getInventory().add(new ItemStack(Items.IRON_SWORD));
        bot.getInventory().setItem(12, new ItemStack(Items.SHIELD));
        class BlocksSeen {
            net.minecraft.world.entity.Mob enemy;
            boolean blocked;
            boolean cooldown;
            float healthAtBlock;
            int guarding, swings, targeted;
        }
        BlocksSeen seen = new BlocksSeen();
        // Spawn grace bypasses the shield event entirely. Age the idle bot
        // before introducing the live attacker, including at quarter speed.
        bot.brain.accept(Order.stay(bot.blockPosition()));
        h.runAtTickTime(265, () -> {
            var enemy = axe ? h.spawn(EntityType.VINDICATOR, new BlockPos(10, 1, 3))
                    : h.spawn(EntityType.ZOMBIE, new BlockPos(12, 1, 3));
            enemy.setItemSlot(EquipmentSlot.MAINHAND, axe ? new ItemStack(Items.IRON_AXE) : ItemStack.EMPTY);
            if (!axe) enemy.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
            enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
            enemy.setHealth(100);
            enemy.setTarget(bot);
            bot.brain.accept(Order.attack(enemy.getUUID(), Order.stay(bot.blockPosition())));
            seen.enemy = enemy;
        });
        Consumer<LivingShieldBlockEvent> listener = event -> {
            if (event.getEntity() == bot && seen.enemy != null && event.getDamageSource().getEntity() == seen.enemy
                    && event.getBlocked() && event.getBlockedDamage() > 0 && !seen.blocked) {
                seen.blocked = true;
                seen.healthAtBlock = seen.enemy.getHealth();
            }
        };
        NeoForge.EVENT_BUS.addListener(listener);
        h.onEachTick(() -> {
            if (bot.getCooldowns().isOnCooldown(Items.SHIELD)) seen.cooldown = true;
            if (seen.enemy == null) return;
            if (bot.isBlocking()) seen.guarding++;
            if (seen.enemy.swinging && seen.enemy.swingTime == 1) seen.swings++;
            if (seen.enemy.getTarget() == bot) seen.targeted++;
        });
        h.runAtTickTime(565, () -> {
            NeoForge.EVENT_BUS.unregister(listener);
            var enemy = seen.enemy;
            float health = enemy.getHealth();
            enemy.discard();
            done(bot);
            h.assertTrue(seen.blocked, "no incoming attack blocked, guarding ticks=" + seen.guarding
                    + " targeted ticks=" + seen.targeted + " swings=" + seen.swings
                    + " enemy HP=" + health + " bot HP=" + bot.getHealth());
            h.assertTrue(seen.cooldown == axe, "unexpected shield cooldown");
            h.assertTrue(health < seen.healthAtBlock, "never struck back after blocking");
            h.succeed();
        });
    }

    static void pit(GameTestHelper h) {
        lane(h, 0, 19, 4);
        fill(h, 7, 2, 1, 10, 4, 5, Blocks.AIR);
        fill(h, 7, 1, 1, 10, 1, 5, Blocks.STONE);
    }

    private static BotPlayer archer(GameTestHelper h, boolean crossbow) {
        pit(h);
        BotPlayer bot = spawn(h, 3, 5, 3);
        bot.getInventory().setItem(10, new ItemStack(crossbow ? Items.CROSSBOW : Items.BOW));
        bot.getInventory().setItem(11, new ItemStack(Items.ARROW, 16));
        return bot;
    }

    static Zombie target(GameTestHelper h, BotPlayer bot, int x) {
        Zombie z = h.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(x, 5, 3));
        z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        z.setNoAi(true); // Stationary archery fixture, including during Spawn Animations.
        bot.brain.accept(Order.attack(z.getUUID(), Order.stay(bot.blockPosition())));
        return z;
    }

    private static void shootAcrossPit(GameTestHelper h, boolean crossbow) {
        BotPlayer bot = archer(h, crossbow);
        // Pack zombies can survive enough shots for knockback to push the
        // stationary target off the end of the lane and below the firing line.
        fill(h, 19, 5, 1, 19, 8, 5, Blocks.STONE);
        Zombie z = target(h, bot, 15);
        h.succeedWhen(() -> {
            h.assertTrue(!z.isAlive(), "zombie still has " + z.getHealth() + " hp");
            h.assertTrue(z.getLastHurtByMob() == bot && count(bot, Items.ARROW) < 16, "expected arrow kill");
            h.assertTrue(bot.getHealth() == bot.getMaxHealth(), "archer hurt");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_bow")
    public static void shootsWithABow(GameTestHelper h) {
        shootAcrossPit(h, false);
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_crossbow")
    public static void shootsWithACrossbow(GameTestHelper h) {
        shootAcrossPit(h, true);
    }

    @GameTest(template = "arena", timeoutTicks = 90, batch = "npc_last_arrow")
    public static void firesLastLoadedArrowThenTakesSword(GameTestHelper h) {
        BotPlayer bot = archer(h, true);
        bot.getInventory().setItem(11, new ItemStack(Items.ARROW));
        bot.getInventory().setItem(2, new ItemStack(Items.IRON_SWORD));
        Zombie z = target(h, bot, 15);
        h.succeedWhen(() -> {
            h.assertTrue(z.getLastHurtByMob() == bot, "last loaded arrow did not hit");
            h.assertTrue(count(bot, Items.ARROW) == 0 && bot.getMainHandItem().is(Items.IRON_SWORD),
                    "did not switch after last arrow");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 180, batch = "npc_misses")
    public static void stopsAfterFiveIneffectiveShots(GameTestHelper h) {
        BotPlayer bot = archer(h, false);
        bot.getInventory().setItem(2, new ItemStack(Items.IRON_SWORD));
        // After switching to melee, walking into the pit can recover the five deflected arrows.
        bot.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        target(h, bot, 15).setInvulnerable(true);
        h.runAtTickTime(160, () -> {
            h.assertTrue(count(bot, Items.ARROW) == 11, "expected exactly five arrows used, remaining=" + count(bot, Items.ARROW));
            h.assertTrue(bot.getMainHandItem().is(Items.IRON_SWORD), "did not fall back to melee");
            done(bot);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 40, batch = "npc_close")
    public static void takesTheSwordWhenClose(GameTestHelper h) {
        BotPlayer bot = archer(h, false);
        bot.getInventory().setItem(2, new ItemStack(Items.IRON_SWORD));
        target(h, bot, 6);
        h.succeedWhen(() -> {
            h.assertTrue(bot.getMainHandItem().is(Items.IRON_SWORD), "expected sword");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 120, batch = "npc_friend")
    public static void doesNotShootThroughAFriend(GameTestHelper h) {
        BotPlayer bot = archer(h, false);
        fill(h, 0, 5, 2, 19, 7, 2, Blocks.STONE);
        fill(h, 0, 5, 4, 19, 7, 4, Blocks.STONE);
        BotPlayer friend = spawn(h, 6, 5, 3);
        friend.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        Zombie z = target(h, bot, 15);
        h.runAtTickTime(100, () -> {
            h.assertTrue(bot.isUsingItem() && bot.getTicksUsingItem() >= 20, "expected held draw");
            h.assertTrue(count(bot, Items.ARROW) == 16 && z.getHealth() == z.getMaxHealth(), "shot past friend");
            h.assertTrue(bot.xxa == 0, "stepping into wall");
            done(friend);
            done(bot);
            h.succeed();
        });
    }

    @GameTest(template = "arena", batch = "npc_footing")
    public static void checksBlocksAndFooting(GameTestHelper h) {
        BotPlayer bot = archer(h, false);
        Zombie z = target(h, bot, 15);
        var combat = bot.brain.combat;
        Vec3 from = bot.getEyePosition(), to = z.getBoundingBox().getCenter();
        h.assertTrue(combat.clearShot(z, from, to), "open lane blocked");
        fill(h, 6, 5, 3, 6, 6, 3, Blocks.GLASS);
        h.assertTrue(!combat.clearShot(z, from, to), "ignored glass");
        combat.keepDistance(z, 13, 30, true, 12);
        h.assertTrue(bot.zza == -1, "did not back up");
        bot.zza = 0;
        h.setBlock(2, 4, 3, Blocks.AIR);
        combat.keepDistance(z, 13, 30, true, 12);
        h.assertTrue(bot.zza == 0, "backed over a drop");
        combat.sidestep();
        combat.keepDistance(z, 8, 30, true, 12);
        h.assertTrue(Math.abs(bot.xxa) == 0.7f, "did not step sideways");
        done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 680, batch = "npc_gen_cobble")
    public static void repeatCobble(GameTestHelper h) { generator(h,Blocks.GLASS,Blocks.COBBLESTONE,false); }

    @GameTest(template = "arena", timeoutTicks = 680, batch = "npc_gen_andesite")
    public static void repeatAndesite(GameTestHelper h) { generator(h,Blocks.BEDROCK,Blocks.ANDESITE,false); }

    @GameTest(template = "arena", timeoutTicks = 680, batch = "npc_gen_deepslate")
    public static void repeatDeepslate(GameTestHelper h) { generator(h,Blocks.MAGMA_BLOCK,Blocks.DEEPSLATE,true); }

    @GameTest(template = "arena", timeoutTicks = 680, batch = "npc_gen_stone")
    public static void repeatStone(GameTestHelper h) { generator(h,Blocks.GLASS,Blocks.STONE,true); }

    @GameTest(template = "arena", timeoutTicks = 680, batch = "npc_gen_basalt")
    public static void repeatBasalt(GameTestHelper h) { generator(h,Blocks.SOUL_SOIL,Blocks.BASALT,false); }

    @GameTest(template = "arena", timeoutTicks = 680, batch = "npc_gen_attractor")
    public static void attractorGenerator(GameTestHelper h) { generator(h,Blocks.GLASS,Blocks.COBBLESTONE,false,"artifacts:universal_attractor"); }

    @GameTest(template = "arena", timeoutTicks = 680, batch = "npc_gen_ring")
    public static void magneticRingGenerator(GameTestHelper h) { generator(h,Blocks.GLASS,Blocks.COBBLESTONE,false,"enigmaticlegacyplus:magnet_ring"); }

    private static void generator(GameTestHelper h, Block base, Block output, boolean vertical) {
        generator(h,base,output,vertical,null);
    }

    private static void generator(GameTestHelper h, Block base, Block output, boolean vertical, String magnet) {
        var mods = net.neoforged.fml.ModList.get();
        if (magnet != null && (!mods.isLoaded(magnet.split(":")[0]) || !mods.isLoaded("sophisticatedbackpacks"))) {
            h.succeed(); return;
        }
        if ((base == Blocks.BEDROCK || base == Blocks.MAGMA_BLOCK) && !net.neoforged.fml.ModList.get().isLoaded("cobblegen")) { h.succeed(); return; }
        fill(h,4,0,4,11,3,12,Blocks.GLASS);
        fill(h,4,2,8,7,4,8,Blocks.AIR);
        var pos = new BlockPos(8,2,8);
        var lava = vertical ? pos.above() : pos.south();
        h.setBlock(pos.below(),base);
        h.setBlock(pos,Blocks.AIR);
        var shield = Blocks.CRIMSON_FENCE_GATE.defaultBlockState()
            .setValue(net.minecraft.world.level.block.FenceGateBlock.OPEN,true);
        h.setBlock(pos.west(),shield);
        if (vertical) {
            h.setBlock(pos.west().above(),shield);
            // One feeder keeps the output water flowing instead of forming a source.
            h.setBlock(pos.north(),Blocks.WATER);
        } else if (output == Blocks.BASALT) {
            h.setBlock(pos.north(),Blocks.BLUE_ICE);
        } else {
            h.setBlock(pos.north().below(),Blocks.AIR);
            h.setBlock(pos.north(),Blocks.AIR);
            h.setBlock(pos.north(2),Blocks.WATER);
        }
        h.setBlock(lava,Blocks.LAVA);
        var target = h.absolutePos(pos);
        var bot = spawn(h,magnet==null ? 7 : 5,2,8);
        var start = bot.position();
        if (magnet != null) {
            bot.getInventory().clearContent();
            for (String id : new String[]{"sophisticatedbackpacks:backpack",magnet})
                bot.getInventory().add(new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id))));
            h.assertTrue(dev.autisnautics.npc.compat.Packs.stow(bot,s -> true)==1,"magnet not packed");
        }
        bot.getInventory().add(new ItemStack(Items.DIAMOND_PICKAXE));
        var drop = output == Blocks.STONE ? Items.COBBLESTONE : output == Blocks.DEEPSLATE ? Items.COBBLED_DEEPSLATE : output.asItem();
        int before = count(bot,drop);
        var job = Order.gather(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(output).toString(),target,3,4);
        var home = Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        boolean[] safe = {true};
        h.onEachTick(() -> safe[0] &= !bot.isOnFire() && !bot.isInLava() && bot.getX()<target.getX()
            && (magnet==null || bot.position().distanceToSqr(start)<0.25));
        h.startSequence().thenWaitUntil(() -> h.assertBlockPresent(output,pos))
            .thenExecute(() -> {
                bot.record.autoEquip = magnet!=null;
                bot.brain.accept(job);
            })
            .thenWaitUntil(() -> h.assertTrue(job.progress==4 && bot.record.order!=job && safe[0]
                    && bot.isAlive() && bot.getHealth()>=20 && count(bot,drop)>before,
                output+" mined="+job.progress+" collected="+(count(bot,drop)-before)+" safe="+safe[0]+" status="+bot.brain.debugAction()
                    +" output="+h.getLevel().getBlockState(target)))
            .thenWaitUntil(() -> h.assertBlockPresent(output,pos))
            .thenExecute(() -> {
                if (magnet!=null) h.assertTrue(dev.autisnautics.npc.compat.Wearables.slots(bot).stream()
                    .anyMatch(s -> net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.get().getItem()).toString().equals(magnet)),
                    "magnet not worn");
                System.out.println("NPC_GENERATOR "+magnet+" "+output+" collected="+(count(bot,drop)-before)+" mined="+job.progress);
                h.assertBlockPresent(base,pos.below());
                h.assertBlockPresent(Blocks.LAVA,lava);
                h.assertBlockPresent(Blocks.CRIMSON_FENCE_GATE,pos.west());
                if (vertical) h.assertBlockPresent(Blocks.CRIMSON_FENCE_GATE,pos.west().above());
                done(bot);
            }).thenSucceed();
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
        return owner(h, x, y, z, true);
    }

    static ServerPlayer owner(GameTestHelper h, int x, int y, int z, boolean creative) {
        return owner(h,x,y,z,creative,null);
    }

    static ServerPlayer owner(GameTestHelper h, int x, int y, int z, boolean creative,
                                      java.util.List<net.minecraft.network.chat.Component> inbox) {
        // Vanilla's deprecated helper skips configuration, so login payloads fail channel validation.
        // Model a matching NeoForge peer while retaining the ordinary server listener and login events.
        MinecraftServer server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "Mock" + (++counter));
        ClientInformation info = ClientInformation.createDefault();
        ServerPlayer p = new ServerPlayer(server, h.getLevel(), profile, info) {
            @Override public boolean isCreative() { return creative; }
            @Override public void sendSystemMessage(net.minecraft.network.chat.Component message, boolean overlay) {
                if (inbox!=null && !overlay) inbox.add(message);
                super.sendSystemMessage(message,overlay);
            }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        server.getPlayerList().placeNewPlayer(connection, p,
                new CommonListenerCookie(profile, 0, info, false, ConnectionType.NEOFORGE));
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        p.teleportTo(at.x, at.y, at.z);
        dev.autisnautics.npc.compat.LoginProtection.ready(p);
        dev.autisnautics.npc.compat.NeoOrigins.onLogin(p);
        p.setOnGround(true);
        return p;
    }

    @GameTest(template = "arena", batch = "npc_private_chat", timeoutTicks = 100)
    public static void privateBotWhispers(GameTestHelper h) {
        fill(h,0,0,0,12,0,12,Blocks.STONE);
        var mine = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        var other = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        ServerPlayer recipient = owner(h,3,1,3,true,mine);
        ServerPlayer stranger = owner(h,7,1,3,true,other);
        BotPlayer bot = spawnFor(h,recipient,5,1,3);
        h.runAfterDelay(5, () -> {
            mine.clear();
            other.clear();
            String marker = "private-test-" + bot.getId();
            bot.brain.say(net.minecraft.network.chat.Component.literal(marker));
            bot.brain.say(net.minecraft.network.chat.Component.literal(marker));
            h.assertTrue(mine.size()==1 && mine.getFirst().getString().contains(marker)
                    && mine.getFirst().getString().contains(bot.record.name)
                    && mine.getFirst().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                    && text.getKey().equals("commands.message.display.incoming"),"missing or duplicate whisper "+mine);
            h.assertTrue(other.isEmpty(),"stranger saw a reply "+other);
            mine.clear();
            bot.hurt(bot.damageSources().genericKill(),1000);
            h.assertTrue(bot.isDeadOrDying(),"test bot survived");
            h.assertTrue(other.stream().noneMatch(m -> m.getString().contains(bot.record.name)), "public death "+other);
            if (h.getLevel().getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_SHOWDEATHMESSAGES))
                h.assertTrue(mine.stream().filter(m -> m.getString().contains(bot.record.name)).count()==1,"death notice "+mine);
            recipient.server.getPlayerList().remove(recipient);
            other.clear();
            BotManager.get().tell(bot.record,net.minecraft.network.chat.Component.literal(marker));
            h.assertTrue(other.isEmpty(),"offline owner message leaked");
            done(bot,stranger);
            h.succeed();
        });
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

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_come_regroup")
    public static void comeReachesOwnerOnFlatGround(GameTestHelper h) {
        fill(h, 0, 0, 0, 20, 0, 10, Blocks.STONE);
        ServerPlayer owner = owner(h, 15, 1, 5);
        BotPlayer bot = spawnFor(h, owner, 3, 1, 5);
        var commands = owner.server.getCommands();
        var source = owner.createCommandSourceStack().withPermission(0);
        boolean[] issued = {false};
        h.runAfterDelay(20, () -> {
            commands.performPrefixedCommand(source, "npc stay all");
            commands.performPrefixedCommand(source, "npc follow all");
            commands.performPrefixedCommand(source, "npc come all");
            issued[0] = true;
        });
        h.succeedWhen(() -> {
            h.assertTrue(issued[0], "waiting for order");
            h.assertTrue(bot.position().distanceTo(owner.position()) < 2, "bot " + h.relativePos(bot.blockPosition()) + " owner " + h.relativePos(owner.blockPosition()) + " order " + bot.record.order.type);
            h.assertTrue(bot.record.order.type == Order.Type.STAY, "still moving");
            done(bot, owner);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 900, batch = "npc_follow_stay_movement")
    public static void followsMovingOwnerAndStays(GameTestHelper h) {
        fill(h, 0, 0, 0, 22, 0, 10, Blocks.STONE);
        ServerPlayer owner = owner(h, 10, 1, 5);
        BotPlayer bot = spawnFor(h, owner, 3, 1, 5);
        var commands = owner.server.getCommands();
        var source = owner.createCommandSourceStack().withPermission(0);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(bot.distanceTo(owner) < 3, "did not follow to first position"))
            .thenExecute(() -> { Vec3 next = h.absoluteVec(new Vec3(19.5, 1, 5.5)); owner.teleportTo(next.x, next.y, next.z); owner.setOnGround(true); })
            .thenWaitUntil(() -> h.assertTrue(bot.distanceTo(owner) < 3, "did not follow moved owner"))
            .thenExecute(() -> { commands.performPrefixedCommand(source, "npc stay all"); Vec3 next = h.absoluteVec(new Vec3(5.5, 1, 5.5)); owner.teleportTo(next.x, next.y, next.z); owner.setOnGround(true); })
            .thenExecuteAfter(80, () -> {
                h.assertTrue(bot.record.order.type == Order.Type.STAY && bot.distanceTo(owner) > 8, "stay followed owner");
                done(bot, owner);
            }).thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_come_unreachable")
    public static void unreachableComeDoesNotBreakBedrock(GameTestHelper h) {
        fill(h, 0, 0, 0, 20, 0, 10, Blocks.BEDROCK);
        fill(h, 10, 1, 0, 10, 8, 10, Blocks.BEDROCK);
        fill(h, 0, 1, 0, 20, 8, 0, Blocks.BEDROCK);
        fill(h, 0, 1, 10, 20, 8, 10, Blocks.BEDROCK);
        ServerPlayer owner = owner(h, 16, 1, 5);
        BotPlayer bot = spawnFor(h, owner, 4, 1, 5);
        owner.server.getCommands().performPrefixedCommand(owner.createCommandSourceStack().withPermission(0), "npc come all");
        h.runAfterDelay(400, () -> {
            h.assertBlockPresent(Blocks.BEDROCK, new BlockPos(10, 1, 5));
            h.assertTrue(h.relativePos(bot.blockPosition()).getX() < 10, "crossed barrier");
            h.assertTrue(bot.isAlive(), "bot died trying to reach an unreachable owner");
            done(bot, owner);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 900, batch = "npc_uneven_owner")
    public static void followsOwnerAroundAnUnevenObstacle(GameTestHelper h) {
        // Coordinates are relative to arena: a grass field rises one block at x=8,
        // with a three-block-high wall at x=10, z=0..6. The gap is z=7..10.
        fill(h, 0, 0, 0, 20, 0, 10, Blocks.GRASS_BLOCK);
        fill(h, 8, 1, 0, 20, 1, 10, Blocks.DIRT);
        fill(h, 10, 2, 0, 10, 4, 6, Blocks.STONE);
        ServerPlayer owner = owner(h, 5, 1, 5);
        BotPlayer bot = spawnFor(h, owner, 2, 1, 5);
        boolean[] wentAround = {false};
        h.onEachTick(() -> {
            BlockPos p = bot.blockPosition(), a = h.absolutePos(new BlockPos(9, 2, 7));
            BlockPos b = h.absolutePos(new BlockPos(11, 2, 10));
            if (p.getX() >= Math.min(a.getX(), b.getX()) && p.getX() <= Math.max(a.getX(), b.getX())
                && p.getZ() >= Math.min(a.getZ(), b.getZ()) && p.getZ() <= Math.max(a.getZ(), b.getZ())) wentAround[0] = true;
        });
        Vec3[] course = {new Vec3(5.5, 1, 5.5), new Vec3(7.5, 1, 5.5), new Vec3(8.5, 2, 5.5),
            new Vec3(8.5, 2, 8.5), new Vec3(12.5, 2, 8.5), new Vec3(12.5, 2, 4.5), new Vec3(17.5, 2, 4.5)};
        int tick = 40;
        for (int i = 1; i < course.length; i++) {
            Vec3 from = course[i - 1], to = course[i];
            int steps = (int) Math.ceil(from.distanceTo(to) / 0.15);
            for (int n = 1; n <= steps; n++) {
                Vec3 position = h.absoluteVec(from.lerp(to, (double) n / steps));
                h.runAtTickTime(tick++, () -> { owner.teleportTo(position.x, position.y, position.z); owner.setOnGround(true); });
            }
        }
        int finishTick = tick;
        boolean[] ownerFinished = {false};
        h.runAtTickTime(finishTick, () -> ownerFinished[0] = true);
        h.succeedWhen(() -> {
            h.assertTrue(ownerFinished[0], "owner still moving");
            h.assertTrue(wentAround[0], "did not use the gap, bot at " + h.relativePos(bot.blockPosition()));
            h.assertTrue(bot.distanceTo(owner) < 3 && bot.getY() >= owner.getY() - 0.5,
                "did not reach moved owner, bot at " + h.relativePos(bot.blockPosition()));
            com.mojang.logging.LogUtils.getLogger().info("[npc-test] uneven course bot={} owner={} distance={} gap={}",
                bot.position(), owner.position(), bot.distanceTo(owner), wentAround[0]);
            done(bot, owner);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_owner_damage")
    public static void defendsOwnerWithoutHittingFriends(GameTestHelper h) {
        fill(h, 0, 0, 0, 20, 0, 10, Blocks.STONE);
        ServerPlayer owner = owner(h, 14, 1, 5, false);
        var difficulty = h.getLevel().getDifficulty();
        owner.server.setDifficulty(net.minecraft.world.Difficulty.NORMAL, true);
        owner.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        BotPlayer defender = spawnFor(h, owner, 3, 1, 5);
        BotPlayer friend = spawnFor(h, owner, 6, 1, 5);
        friend.brain.accept(Order.stay(friend.blockPosition()));
        defender.getInventory().add(new ItemStack(Items.IRON_SWORD));
        Zombie zombie = h.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(15, 1, 5));
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
        zombie.setHealth(200);
        zombie.setTarget(owner);
        boolean[] attackedOwner = {false}, defenderHit = {false}, friendlyHit = {false};
        Consumer<net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post> listener = event -> {
            var victim = event.getEntity();
            var attacker = event.getSource().getEntity();
            if (event.getNewDamage() <= 0) return;
            if (victim == owner && attacker == zombie) attackedOwner[0] = true;
            if (victim == zombie && attacker == defender) defenderHit[0] = true;
            if ((victim == owner || victim == friend || victim == defender)
                && (attacker == defender || attacker == friend) && attacker != victim) friendlyHit[0] = true;
        };
        NeoForge.EVENT_BUS.addListener(listener);
        // The embedded mock connection does not tick its ServerPlayer like a real client does.
        // Tick it explicitly so vanilla's 60-tick login immunity expires before the attack.
        h.onEachTick(owner::tick);
        h.runAfterDelay(90, () -> { owner.invulnerableTime = 0; zombie.doHurtTarget(owner); });
        h.runAfterDelay(500, () -> {
            NeoForge.EVENT_BUS.unregister(listener);
            owner.server.setDifficulty(difficulty, true);
            com.mojang.logging.LogUtils.getLogger().info("[npc-test] ownerHurtByZombie={} defenderHurtZombie={} friendlyHit={}",
                attackedOwner[0], defenderHit[0], friendlyHit[0]);
            zombie.discard();
            done(friend);
            done(defender, owner);
            h.assertTrue(attackedOwner[0], "zombie did not damage owner");
            h.assertTrue(defenderHit[0], "defender did not damage zombie");
            h.assertFalse(friendlyHit[0], "a bot damaged its owner or ally");
            h.succeed();
        });
    }

    @GameTest(template = "arena", batch = "npc_ordinary_controls")
    public static void ordinaryOwnerCanHireAndControl(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 12, Blocks.STONE);
        ServerPlayer owner = owner(h, 3, 1, 3);
        ServerPlayer stranger = owner(h, 8, 1, 8);
        BotManager manager = BotManager.get();
        ItemStack contract = new ItemStack(NpcMod.HIRE_CONTRACT.get());
        owner.setItemInHand(InteractionHand.MAIN_HAND, contract);
        contract.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(manager.botsOf(owner.getUUID()).size() == 1, "contract did not hire one bot");
        BotRecord record = manager.botsOf(owner.getUUID()).get(0);
        h.assertTrue(record.entity != null, "hired bot not awake");
        var commands = owner.server.getCommands();
        var own = owner.createCommandSourceStack().withPermission(0);
        var other = stranger.createCommandSourceStack().withPermission(0);
        commands.performPrefixedCommand(own, "npc stay " + record.name);
        h.assertTrue(record.order.type == Order.Type.STAY, "owner cannot order stay");
        commands.performPrefixedCommand(other, "npc follow " + record.name);
        commands.performPrefixedCommand(other, "npc dismiss " + record.name);
        h.assertTrue(record.order.type == Order.Type.STAY && manager.byId(record.id) == record, "stranger controlled bot");
        commands.performPrefixedCommand(own, "npc follow " + record.name);
        h.assertTrue(record.order.type == Order.Type.FOLLOW, "owner cannot order follow");
        commands.performPrefixedCommand(own, "npc come " + record.name);
        h.assertTrue(record.order.type == Order.Type.GOTO, "owner cannot call bot");
        manager.sleep(record);
        h.assertTrue(record.entity == null, "sleep did not remove bot");
        manager.wake(record, null, null);
        BotPlayer first = record.entity;
        h.assertTrue(first != null && manager.wake(record, null, null) == first, "wake created a duplicate");
        h.assertTrue(BotRecord.load(record.save()).id.equals(record.id), "record did not round trip");
        commands.performPrefixedCommand(own, "npc dismiss " + record.name);
        h.assertTrue(manager.byId(record.id) == record, "dismiss without confirm removed bot");
        commands.performPrefixedCommand(own, "npc dismiss " + record.name + " confirm");
        h.assertTrue(manager.byId(record.id) == null && record.entity == null, "dismiss confirm did not remove bot");
        owner.server.getPlayerList().remove(owner);
        stranger.server.getPlayerList().remove(stranger);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_group_limits")
    public static void groupLimitCommandAndEnforcement(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 12, Blocks.STONE);
        ServerPlayer owner = owner(h, 3, 1, 3);
        BotManager manager = BotManager.get();
        var commands = owner.server.getCommands();
        var nonOp = owner.createCommandSourceStack().withPermission(0);
        var op = owner.createCommandSourceStack().withPermission(2);

        Integer priorGlobal = manager.limits.getGlobalLimit();
        Integer priorPlayer = manager.limits.getPlayerLimit(owner.getUUID());
        try {
            int before = manager.maxBotsFor(owner.getUUID());
            commands.performPrefixedCommand(nonOp, "npc limit all 1");
            h.assertTrue(manager.maxBotsFor(owner.getUUID()) == before, "non-op changed global limit");

            commands.performPrefixedCommand(op, "npc limit all 1");
            h.assertTrue(manager.maxBotsFor(owner.getUUID()) == 1, "op failed to set global limit");

            commands.performPrefixedCommand(op, "npc limit " + owner.getGameProfile().getName() + " 2");
            h.assertTrue(manager.maxBotsFor(owner.getUUID()) == 2, "op failed to set player limit");

            commands.performPrefixedCommand(op, "npc limit get");
            commands.performPrefixedCommand(op, "npc limit get " + owner.getGameProfile().getName());

            net.minecraft.nbt.CompoundTag saved = manager.limits.save(new net.minecraft.nbt.CompoundTag(), owner.server.registryAccess());
            dev.autisnautics.npc.bot.NpcLimits reloaded = dev.autisnautics.npc.bot.NpcLimits.load(saved, owner.server.registryAccess());
            h.assertTrue(reloaded.getEffectiveLimit(owner.getUUID(), 4) == 2, "reloaded player limit mismatch");
            h.assertTrue(reloaded.getEffectiveGlobalLimit(4) == 1, "reloaded global limit mismatch");

            commands.performPrefixedCommand(op, "npc hire LimitBot1");
            commands.performPrefixedCommand(op, "npc hire LimitBot2");
            commands.performPrefixedCommand(op, "npc hire LimitBot3");
            h.assertTrue(manager.botsOf(owner.getUUID()).size() == 2, "hired past player limit");

            commands.performPrefixedCommand(op, "npc limit " + owner.getGameProfile().getName() + " 1");
            commands.performPrefixedCommand(nonOp, "npc group all 1");
            long inGroup1 = manager.botsOf(owner.getUUID()).stream().filter(r -> r.group == 1).count();
            h.assertTrue(inGroup1 == 0, "grouped past lowered limit");
        } finally {
            if (priorGlobal == null) manager.limits.clearGlobalLimit();
            else manager.limits.setGlobalLimit(priorGlobal);
            if (priorPlayer == null) manager.limits.clearPlayerLimit(owner.getUUID());
            else manager.limits.setPlayerLimit(owner.getUUID(), priorPlayer);
            for (BotRecord r : new java.util.ArrayList<>(manager.botsOf(owner.getUUID()))) {
                manager.dismiss(r);
            }
            owner.server.getPlayerList().remove(owner);
        }
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_column")
    public static void followsInColumn(GameTestHelper h) {
        walkColumn(h, false);
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_column_door")
    public static void followsInColumnThroughDoor(GameTestHelper h) {
        walkColumn(h, true);
    }

    private static void walkColumn(GameTestHelper h, boolean doorway) {
        fill(h, 0, 0, 0, 20, 0, 12, Blocks.STONE);
        if (doorway) {
            fill(h, 10, 1, 0, 10, 6, 12, Blocks.BEDROCK);
            fill(h, 10, 1, 6, 10, 2, 6, Blocks.AIR);
        }
        ServerPlayer owner = owner(h, 6, 1, 6);
        List<BotPlayer> bots = List.of(spawnFor(h, owner, 3, 1, 6), spawnFor(h, owner, 3, 1, 8),
            spawnFor(h, owner, 1, 1, 6));
        var commands = owner.server.getCommands();
        var source = owner.createCommandSourceStack().withPermission(2);
        commands.performPrefixedCommand(source, "npc formation all column follow");
        h.assertTrue(bots.stream().map(b -> b.record.place).distinct().count() == 3, "duplicate slots");
        for (BotPlayer bot : bots) {
            BotRecord saved = BotRecord.load(bot.record.save());
            h.assertTrue(saved.formation == Formation.COLUMN && saved.place == bot.record.place,
                "formation lost on reload");
        }
        Vec3 start = owner.position();
        for (int tick = 1; tick <= 60; tick++) {
            double x = start.x + tick * 0.2;
            h.runAtTickTime(tick, () -> {
                owner.teleportTo(x, start.y, start.z);
                owner.setYRot(0); // look south while walking east
                owner.setOnGround(true);
            });
        }
        h.succeedWhen(() -> {
            h.assertTrue(owner.getX() >= start.x + 12, "still walking");
            for (BotPlayer bot : bots) {
                int i = bot.record.place;
                Vec3 expected = start.add(i == 2 ? 7 : 9, 0, i == 1 ? 2 : 0);
                h.assertTrue(bot.position().distanceToSqr(expected) < 4,
                    "slot " + i + " error " + bot.position().subtract(expected));
            }
            commands.performPrefixedCommand(source, "npc follow all");
            for (BotPlayer bot : bots) {
                h.assertTrue(bot.record.formation == null, "ordinary follow kept a shape");
                done(bot);
            }
            owner.server.getPlayerList().remove(owner);
        });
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
        h.assertTrue(packet.entries().get(0).profile().getProperties().containsKey(BotRecord.BOT_PROPERTY),
            "spectator menu cannot identify this unlisted bot");
        done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 80, batch = "npc_spectator")
    public static void spectatorKeepsBotAwake(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 12, Blocks.STONE);
        ServerPlayer viewer = owner(h, 8, 1, 5, false);
        BotPlayer bot = spawn(h, 3, 1, 5);
        // Offline owner and no work. Cross a full 20-tick sleep check while watching.
        bot.record.alwaysActive = false;
        bot.record.order = Order.stay(bot.blockPosition());
        viewer.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
        viewer.attack(bot);
        h.runAfterDelay(24, () -> {
            h.assertTrue(viewer.getCamera() == bot && bot.isAlive(), "watched bot fell asleep");
            viewer.setCamera(viewer);
        });
        h.runAfterDelay(48, () -> {
            h.assertTrue(viewer.getCamera() == viewer, "detach failed");
            if (NpcConfig.SLEEP_WHEN_OWNER_OFFLINE.get()) {
                h.assertTrue(bot.record.entity == null, "spectator kept bot awake after detaching");
            }
            done(bot, viewer);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 170, batch = "npc_death_tracking")
    public static void deathTracking(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 12, Blocks.STONE);
        ServerPlayer viewer = owner(h, 8, 1, 5, false);
        BotPlayer old = spawnFor(h, viewer, 3, 1, 5);
        BotRecord r = old.record;
        viewer.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
        viewer.attack(old);
        h.assertTrue(viewer.getCamera() == old, "spectator attack did not enter POV");
        Vec3 target = h.absoluteVec(new Vec3(5.5, 1, 5.5));
        old.teleportTo(target.x, target.y, target.z);
        boolean keep = h.getLevel().getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_KEEPINVENTORY)
                || !NpcConfig.DROP_ITEMS_ON_DEATH.get();
        old.getInventory().add(new ItemStack(Items.DIAMOND, 5));
        int delay = NpcConfig.RESPAWN_DELAY_TICKS.get();
        h.runAfterDelay(4, () -> {
            h.assertTrue(viewer.getCamera() == old && viewer.distanceToSqr(old) < 0.1, "camera did not follow");
            old.hurt(old.damageSources().genericKill(), 1000);
            h.assertTrue(!old.hurt(old.damageSources().genericKill(), 1000), "second lethal hit accepted");
            RespawnTests.holdDiamondDrops(h, old.position());
        });
        h.runAfterDelay(10, () -> {
            h.assertTrue(viewer.getCamera() == viewer, "camera stuck on dead bot");
            h.assertTrue(old.deathTime > 0 && old.deathTime < 20, "missing death animation");
            // Recreate the login boundary without calling wake: health must be valid before
            // placeNewPlayer sends the initial entity metadata to nearby clients.
            BotPlayer loaded = new BotPlayer(viewer.server, h.getLevel(), r.profile(), r);
            loaded.load(old.saveWithoutId(new net.minecraft.nbt.CompoundTag()));
            h.assertTrue(loaded.isAlive() && loaded.deathTime == 0, "first tracked state was dead");
        });
        h.runAfterDelay(28, () -> {
            h.assertTrue(old.isRemoved() && h.getLevel().getEntity(r.id) == null, "corpse still in level");
            // Awake bots stay in the player list until respawn so death does not look like a disconnect (#22).
            h.assertTrue(viewer.server.getPlayerList().getPlayer(r.id) == old, "bot dropped from player list before respawn");
            int drops = h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                old.getBoundingBox().inflate(5), e -> e.getItem().is(Items.DIAMOND)).stream()
                .mapToInt(e -> e.getItem().getCount()).sum();
            drops += storedDiamonds(h, r.id, old.getBoundingBox().inflate(5));
            h.assertTrue(drops == (keep ? 0 : 5), "incorrect death drops: " + drops);
        });
        h.runAfterDelay(delay + 9, () -> {
            BotPlayer next = r.entity;
            h.assertTrue(next != null && next != old && next.isAlive() && next.deathTime == 0, "bad respawn");
            h.assertTrue(viewer.server.getPlayerList().getPlayer(r.id) == next && h.getLevel().getEntity(r.id) == next,
                "replacement missing from tracking");
            h.assertTrue(count(next, Items.DIAMOND) == (keep ? 5 : 0), "incorrect retained diamonds");
            viewer.attack(next);
            BotManager.get().sleep(r);
        });
        h.runAfterDelay(delay + 12, () -> {
            h.assertTrue(viewer.getCamera() == viewer, "camera stuck after logout");
            done(old, viewer);
            h.succeed();
        });
    }

    @GameTest(template = "arena", batch = "npc_harvest")
    public static void protectsOreAndSwapsForDrops(GameTestHelper h) {
        fill(h, 0, 0, 0, 8, 0, 8, Blocks.STONE);
        BotPlayer bot = spawn(h, 3, 1, 3);
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var miner = bot.brain.miner;
        var level = h.getLevel();
        BlockPos pos = h.absolutePos(new BlockPos(4, 1, 3));
        bot.getInventory().clearContent();
        bot.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE_PICKAXE));
        level.setBlockAndUpdate(pos, Blocks.DIAMOND_ORE.defaultBlockState());
        h.assertTrue(!miner.tick(bot, pos) && miner.failed() && !miner.busy()
            && level.getBlockState(pos).is(Blocks.DIAMOND_ORE)
            && miner.debugReason(bot).contains("tool"), "stone pick started diamond");
        miner.reset(bot);
        bot.getInventory().setItem(15, new ItemStack(Items.IRON_PICKAXE));
        // A mod can deny even a normally correct stack at this exact position.
        var bus = net.neoforged.neoforge.common.NeoForge.EVENT_BUS;
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.player.PlayerEvent.HarvestCheck> deny = e -> {
            if (e.getEntity() == bot && e.getPos().equals(pos)) e.setCanHarvest(false);
        };
        bus.addListener(deny);
        try {
            h.assertTrue(!miner.tick(bot, pos) && miner.failed() && !miner.busy()
                && level.getBlockState(pos).is(Blocks.DIAMOND_ORE), "ignored NeoForge harvest veto");
        } finally {
            bus.unregister(deny);
        }
        miner.reset(bot);
        miner.tick(bot, pos);
        h.assertTrue(miner.busy() && bot.getMainHandItem().is(Items.IRON_PICKAXE), "iron not selected");
        bot.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        h.assertTrue(!miner.tick(bot, pos) && miner.failed() && !miner.busy()
            && level.getBlockState(pos).is(Blocks.DIAMOND_ORE), "lost tool continued");
        miner.reset(bot);
        bot.getInventory().setItem(16, new ItemStack(Items.IRON_PICKAXE));
        h.succeedWhen(() -> {
            miner.tick(bot, pos);
            h.assertTrue(level.getBlockState(pos).isAir(), "diamond intact with iron");
            h.assertTrue(bot.getInventory().countItem(Items.DIAMOND) > 0 ||
                !level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(pos).inflate(2), item -> item.getItem().is(Items.DIAMOND)).isEmpty(),
                "no diamond drop");
            done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_hand_mining")
    public static void handMiningAndBedrock(GameTestHelper h) {
        fill(h, 0, 0, 0, 8, 0, 8, Blocks.STONE);
        BotPlayer bot = spawn(h, 3, 1, 3);
        bot.brain.accept(Order.stay(bot.blockPosition()));
        bot.getInventory().clearContent();
        var miner = bot.brain.miner;
        BlockPos pos = h.absolutePos(new BlockPos(4, 1, 3));
        h.getLevel().setBlockAndUpdate(pos, Blocks.BEDROCK.defaultBlockState());
        h.assertTrue(!miner.tick(bot, pos) && miner.failed() && !miner.busy()
            && h.getLevel().getBlockState(pos).is(Blocks.BEDROCK), "bedrock accepted");
        miner.reset(bot);
        h.getLevel().setBlockAndUpdate(pos, Blocks.DIRT.defaultBlockState());
        h.succeedWhen(() -> {
            miner.tick(bot, pos);
            h.assertTrue(h.getLevel().getBlockState(pos).isAir(), "hand mining dirt failed");
            done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_debug")
    public static void debugScopeAndToggle(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 12, Blocks.STONE);
        ServerPlayer viewer = owner(h, 8, 1, 5);
        BotPlayer mine = spawnFor(h, viewer, 3, 1, 5);
        BotPlayer other = spawn(h, 4, 1, 5);
        BotManager manager = BotManager.get();
        var commands = manager.server.getCommands();
        var source = viewer.createCommandSourceStack().withPermission(0);
        h.assertTrue(manager.debug.snapshot(manager, viewer).isEmpty(), "debug default on");
        commands.performPrefixedCommand(source, "npc debug all");
        mine.brain.tick(1);
        var rows = manager.debug.snapshot(manager, viewer);
        h.assertTrue(rows.size() == 1 && rows.getFirst().id().equals(mine.getUUID()), "wrong debug scope");
        String label = rows.getFirst().label();
        h.assertTrue(label.contains(mine.record.name) && label.contains("HP") && label.contains("FOLLOW")
            && label.contains("follow") && label.contains("path") && rows.getFirst().target() != null, label);
        h.assertTrue(manager.debug.snapshot(manager, other).isEmpty(), "subscription leaked");
        commands.performPrefixedCommand(source, "npc debug off");
        h.assertTrue(manager.debug.snapshot(manager, viewer).isEmpty(), "still subscribed");
        commands.performPrefixedCommand(source, "npc debug all");
        done(other);
        done(mine, viewer);
        h.assertTrue(manager.debug.snapshot(manager, viewer).isEmpty(), "still subscribed after logout");
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_wheel_order")
    public static void wheelOrder(GameTestHelper h) {
        fill(h, 0, 0, 0, 12, 0, 12, Blocks.STONE);
        ServerPlayer player = owner(h, 8, 1, 5);
        BotPlayer mine = spawnFor(h, player, 3, 1, 5);
        BotPlayer other = spawn(h, 4, 1, 5);
        Order original = other.record.order;
        ItemStack staff = new ItemStack(NpcMod.COMMAND_STAFF.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, staff);
        h.assertTrue(WheelPayload.handle(new WheelPayload(CommandStaffItem.Mode.STAY.ordinal(), false), player), "payload refused");
        h.assertTrue(mine.record.order.type != Order.Type.STAY, "release issued an order before use");
        staff.use(h.getLevel(), player, InteractionHand.MAIN_HAND);
        h.assertTrue(mine.record.order.type == Order.Type.STAY && other.record.order == original, "wrong order or owner");
        done(other);
        done(mine, player);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 100, batch = "npc_death_keep")
    public static void keepsItemsOnDeathIfConfigured(GameTestHelper h) {
        fill(h, 0, 0, 0, 8, 0, 8, Blocks.STONE);
        boolean original = NpcConfig.DROP_ITEMS_ON_DEATH.get();
        boolean keep = h.getLevel().getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_KEEPINVENTORY);
        try {
            for (boolean drop : new boolean[]{true, false}) {
                NpcConfig.DROP_ITEMS_ON_DEATH.set(drop);
                BotPlayer bot = spawn(h, 3, 1, 3);
                bot.getInventory().add(new ItemStack(Items.DIAMOND, 5));
                bot.hurt(bot.damageSources().genericKill(), 1000);
                h.assertTrue(bot.isDeadOrDying(), "should be dead");
                int kept = count(bot, Items.DIAMOND);
                done(bot);
                h.killAllEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class);
                h.assertTrue(kept == (drop && !keep ? 0 : 5), "dropItemsOnDeath=" + drop + " kept " + kept);
            }
        } finally {
            NpcConfig.DROP_ITEMS_ON_DEATH.set(original);
        }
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

    private static java.util.List<net.minecraft.world.item.crafting.RecipeHolder<?>> beforeToolTest;

    @net.minecraft.gametest.framework.AfterBatch(batch = "npc_craft_remainder")
    public static void restoreToolRecipes(net.minecraft.server.level.ServerLevel level) {
        if (beforeToolTest != null) level.getRecipeManager().replaceRecipes(beforeToolTest);
        beforeToolTest = null;
    }

    @GameTest(template = "arena", timeoutTicks = 600, batch = "npc_craft_remainder")
    public static void craftsWithWornTool(GameTestHelper h) {
        var manager = h.getLevel().getRecipeManager();
        beforeToolTest = java.util.List.copyOf(manager.getRecipes());
        var recipes = new java.util.ArrayList<>(beforeToolTest);
        var recipe = new net.minecraft.world.item.crafting.ShapelessRecipe("",
                net.minecraft.world.item.crafting.CraftingBookCategory.MISC, new ItemStack(Items.ECHO_SHARD),
                net.minecraft.core.NonNullList.of(net.minecraft.world.item.crafting.Ingredient.EMPTY,
                        net.minecraft.world.item.crafting.Ingredient.of(Items.SHEARS),
                        net.minecraft.world.item.crafting.Ingredient.of(Items.IRON_INGOT))) {
            @Override public net.minecraft.core.NonNullList<ItemStack> getRemainingItems(
                    net.minecraft.world.item.crafting.CraftingInput input) {
                var result = net.minecraft.core.NonNullList.withSize(input.size(), ItemStack.EMPTY);
                for (int i = 0; i < input.size(); i++) {
                    var tool = input.getItem(i).copy();
                    if (!tool.is(Items.SHEARS) || tool.getDamageValue() + 1 >= tool.getMaxDamage()) continue;
                    tool.setDamageValue(tool.getDamageValue() + 1);
                    result.set(i, tool);
                }
                return result;
            }
        };
        recipes.add(new net.minecraft.world.item.crafting.RecipeHolder<>(
                net.minecraft.resources.ResourceLocation.parse("autisnautics_npc:test_plate"), recipe));
        manager.replaceRecipes(recipes);
        BotPlayer bot = spawn(h, 8, 1, 8);
        var tool = new ItemStack(Items.SHEARS);
        tool.setDamageValue(tool.getMaxDamage() - 4);
        bot.getInventory().add(tool);
        bot.getInventory().add(new ItemStack(Items.IRON_INGOT, 4));
        bot.brain.accept(craft(h, "echo_shard", 4, Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.ECHO_SHARD) == 4, bot.record.order.describe().getString());
            h.assertTrue(count(bot, Items.SHEARS) == 0 && count(bot, Items.IRON_INGOT) == 0, "last use");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 2400, batch = "npc_craft_chest")
    public static void craftsChestFromTrees(GameTestHelper h) {
        wilderness(h, false);
        fill(h, 2, 1, 2, 2, 2, 6, Blocks.OAK_LOG); // a log wall: not a tree, so not material
        BotPlayer bot = spawn(h, 8, 1, 8);
        // Quark's eight-log recipe yields a batch of four from the same request.
        int mixedBatch = h.getLevel().getRecipeManager().byKey(
            net.minecraft.resources.ResourceLocation.parse("quark:building/crafting/chests/mixed_chest_wood"))
            .map(r -> r.value().getResultItem(h.getLevel().registryAccess()))
            .filter(s -> s.is(Items.CHEST)).map(ItemStack::getCount).orElse(1);
        bot.brain.accept(craft(h, "chest", 1, Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, Items.CHEST) == 1 || count(bot, Items.CHEST) == mixedBatch, "unexpected chest count; " + bot.record.order.describe().getString());
            h.assertTrue(bot.record.order.type == Order.Type.STAY, "should go back to its post");
            h.assertTrue(count(bot, Items.CRAFTING_TABLE) == 1 && !stationLeft(h), "left its crafting table");
            for (int z = 2; z <= 6; z++) h.assertBlockPresent(Blocks.OAK_LOG, new BlockPos(2, 1, z));
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 9000, batch = "npc_diamond")
    public static void diamondAfterLosingPick(GameTestHelper h) {
        wilderness(h, true);
        BlockPos ore = new BlockPos(6, 1, 6);
        h.setBlock(ore, Blocks.DIAMOND_ORE);
        BotPlayer bot = spawn(h, 8, 1, 8);
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        bot.getInventory().add(new ItemStack(Items.DIAMOND));
        Order goal = craft(h, "diamond", 1, Order.stay(bot.blockPosition()));
        bot.brain.accept(goal);
        boolean[] lost = {false}, equipped = {false}, smelting = {false};
        h.succeedWhen(() -> {
            String task = bot.brain.debugAction();
            if (!lost[0] && task.contains("collect minecraft:diamond")) {
                bot.getInventory().clearOrCountMatchingItems(s -> s.is(Items.IRON_PICKAXE), 1, bot.inventoryMenu.getCraftSlots());
                lost[0] = true;
            }
            if (lost[0] && task.contains("smelt minecraft:iron_ingot")) smelting[0] = true;
            if (smelting[0] && bot.getMainHandItem().is(Items.IRON_PICKAXE)) equipped[0] = true;
            h.assertTrue(bot.record.order.type == Order.Type.STAY, task);
            h.assertTrue(equipped[0] && h.getBlockState(ore).isAir(), "no replacement iron pick used");
            h.assertTrue(count(bot, Items.DIAMOND) == 2 && goal.progress == 1, "missing actual drop");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 650, batch = "npc_blocked_goal")
    public static void diamondHarvestDenied(GameTestHelper h) {
        wilderness(h, false);
        BlockPos ore = new BlockPos(6, 1, 6);
        h.setBlock(ore, Blocks.DIAMOND_ORE);
        BotPlayer bot = spawn(h, 8, 1, 8);
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        var bus = net.neoforged.neoforge.common.NeoForge.EVENT_BUS;
        boolean[] refused = {false};
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.player.PlayerEvent.HarvestCheck> deny = e -> {
            if (e.getEntity() == bot && e.getPos().equals(h.absolutePos(ore))) {
                refused[0] = true;
                e.setCanHarvest(false);
            }
        };
        bus.addListener(deny);
        bot.brain.accept(craft(h, "diamond", 1, Order.stay(bot.blockPosition())));
        h.runAfterDelay(600, () -> {
            bus.unregister(deny);
            h.assertTrue(refused[0] && bot.record.order.type == Order.Type.STAY, "did not stop after veto");
            h.assertTrue(h.getBlockState(ore).is(Blocks.DIAMOND_ORE) && count(bot, Items.DIAMOND) == 0, "veto bypassed");
            done(bot);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 500, batch = "npc_cancel_goal")
    public static void cancelsDiamondPlan(GameTestHelper h) {
        wilderness(h, true);
        BlockPos ore = new BlockPos(6, 1, 6);
        h.setBlock(ore, Blocks.DIAMOND_ORE);
        BotPlayer bot = spawn(h, 8, 1, 8);
        bot.brain.accept(craft(h, "diamond", 1, Order.follow()));
        h.runAfterDelay(5, () -> bot.brain.accept(Order.stay(bot.blockPosition())));
        h.runAfterDelay(200, () -> {
            h.assertTrue(bot.record.order.type == Order.Type.STAY && h.getBlockState(ore).is(Blocks.DIAMOND_ORE)
                && count(bot, Items.DIAMOND) == 0 && !stationLeft(h), "cancelled task continued");
            done(bot);
            h.succeed();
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
        // Modded loot can make a nether star a valid scouting target. Test the
        // exhausted search case without changing the pack's recipes or global config.
        Order missing = craft(h, "beacon", 1, Order.stay(bot.blockPosition()));
        var exhausted = missing.save();
        // Order.load clamps scoutStops to ResourceSearch.MAX_POINTS.
        exhausted.putInt("scoutStops", Integer.MAX_VALUE);
        bot.brain.accept(Order.load(exhausted));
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
        var expectedIron = ironDrop(h, bot.blockPosition(), bot);
        bot.brain.accept(Order.gather("minecraft:iron_ore", h.absolutePos(new BlockPos(10, 1, 10)), 12, 3));
        h.succeedWhen(() -> {
            h.assertTrue(count(bot, expectedIron) >= 3, "mined iron: " + count(bot, expectedIron) + ", " + bot.record.order.describe().getString());
            h.assertTrue(count(bot, Items.STONE_PICKAXE) == 1, "with what?");
            done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 800, batch = "npc_routes")
    public static void sortsByTagAndExactItem(GameTestHelper h) throws Exception {
        fill(h, 0, 0, 0, 16, 0, 16, Blocks.STONE);
        BlockPos oak = new BlockPos(9,1,8), other = new BlockPos(13,1,8);
        h.setBlock(oak, Blocks.CHEST);
        h.setBlock(other, Blocks.BARREL);
        BotPlayer bot = spawn(h, 3,1,8);
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var server = h.getLevel().getServer();
        var source = server.createCommandSourceStack().withPermission(2);
        String command = "npc route " + bot.record.name + " set ";
        server.getCommands().getDispatcher().execute(command + h.absolutePos(other).toShortString().replace(",", "") + " #minecraft:saplings", source);
        server.getCommands().getDispatcher().execute(command + h.absolutePos(oak).toShortString().replace(",", "") + " minecraft:oak_sapling", source);
        var restored = BotRecord.load(bot.record.save());
        h.assertTrue(restored.routes.describe().equals(bot.record.routes.describe()), "storage rules lost on reload");
        bot.getInventory().add(new ItemStack(Items.BIRCH_SAPLING, 7));
        bot.getInventory().add(new ItemStack(Items.OAK_SAPLING, 3));
        bot.getInventory().add(new ItemStack(Items.DIAMOND, 2));
        net.minecraft.world.Container a = h.getBlockEntity(oak), b = h.getBlockEntity(other);
        h.succeedWhen(() -> {
            h.assertTrue(a.countItem(Items.OAK_SAPLING) == 3 && b.countItem(Items.BIRCH_SAPLING) == 7, "wrong destinations");
            h.assertTrue(count(bot, Items.DIAMOND) == 2 && bot.record.order.type == Order.Type.STAY, "did not resume");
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
        z.setNoAi(true);
        z.setSilent(true);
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
