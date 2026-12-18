package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class RecallAndLeashTests {

    private static ServerPlayer owner(GameTestHelper h, int x, int y, int z) {
        ServerPlayer p = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        p.teleportTo(at.x, at.y, at.z);
        p.setOnGround(true);
        return p;
    }

    @GameTest(template="arena",batch="npc_recall_fluid")
    public static void recallAvoidsMoltenMetal(GameTestHelper h) {
        var owner=owner(h,8,6,8);
        var pad=new BlockPos(10,5,8);
        h.setBlock(8,5,8,Blocks.STONE);
        h.setBlock(pad,Blocks.STONE);
        var shortBox=owner.getBoundingBox().contract(0,1.2,0);
        java.util.function.Supplier<Vec3> spot=() -> BotManager.findSafeTeleportSpot(h.getLevel(),owner,shortBox,owner.getRandom());
        var expected=Vec3.atBottomCenterOf(h.absolutePos(pad.above()));
        h.assertTrue(expected.equals(spot.get()),"missing clear pad");
        for (String id : java.util.List.of("minecraft:lava","modernfoundry:molten_iron_fluid",
                "modernfoundry:molten_gold_fluid","blazinghot:molten_iron","blazinghot:nether_lava")) {
            var key=net.minecraft.resources.ResourceLocation.parse(id);
            if (!key.getNamespace().equals("minecraft") && !net.neoforged.fml.ModList.get().isLoaded(key.getNamespace())) continue;
            var block=net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(key);
            h.assertTrue(block instanceof net.minecraft.world.level.block.LiquidBlock,"missing liquid "+id);
            for (int height : new int[]{0,1,2}) {
                for (int depth : new int[]{0,3}) {
                    var state=block.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,depth);
                    h.setBlock(pad.above(height),state);
                    h.assertTrue(dev.autisnautics.npc.ai.Snapshots.isDanger(state) && spot.get()==null,
                            id+" unsafe recall height "+height+" depth "+depth);
                    h.setBlock(pad.above(height),height==0 ? Blocks.STONE : Blocks.AIR);
                }
            }
        }
        h.assertTrue(!dev.autisnautics.npc.ai.Snapshots.isDanger(Blocks.WATER.defaultBlockState())
                && expected.equals(spot.get()),"safe pad not restored");
        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    @GameTest(template="arena",batch="npc_recall_coil")
    public static void recallAvoidsCoil(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("createaddition")) { h.succeed(); return; }
        var owner=owner(h,8,6,8);
        h.setBlock(8,5,8,Blocks.STONE);
        h.setBlock(10,5,8,Blocks.STONE);
        h.setBlock(18,5,8,Blocks.STONE);
        var start=h.absoluteVec(new Vec3(18.5,6,8.5));
        var bot=BotManager.get().hire(owner.getUUID(),"Owner","CoilRecall",h.getLevel(),start,null,true).entity;
        var stay=Order.stay(bot.blockPosition());
        bot.brain.accept(stay);
        var coil=net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("createaddition:tesla_coil"));
        h.setBlock(12,6,8,coil.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING,
                net.minecraft.core.Direction.DOWN));
        var commands=h.getLevel().getServer().getCommands();
        commands.performPrefixedCommand(owner.createCommandSourceStack(),"npc recall CoilRecall confirm");
        h.assertTrue(bot.record.order==stay && bot.position().distanceTo(start)<0.2,"recalled into field");
        h.setBlock(12,6,8,Blocks.AIR);
        commands.performPrefixedCommand(owner.createCommandSourceStack(),"npc recall CoilRecall confirm");
        h.assertTrue(bot.blockPosition().equals(h.absolutePos(new BlockPos(10,6,8))),"safe recall failed");
        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    private static void stoneFloor(GameTestHelper h, int minX, int maxX, int minZ, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= 4; y++) {
                    h.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 120)
    public static void followLeashTeleports(GameTestHelper h) {
        stoneFloor(h, 0, 26, 0, 8);
        ServerPlayer owner = owner(h, 3, 1, 4);
        Vec3 botStart = h.absoluteVec(new Vec3(3.5, 1, 4.5));
        BotRecord rec = BotManager.get().hire(owner.getUUID(), "Owner", "LeashBot", h.getLevel(), botStart, null, true);
        BotPlayer bot = rec.entity;
        bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 3));
        bot.brain.accept(Order.follow());

        Vec3 far = h.absoluteVec(new Vec3(23.5, 1, 4.5));
        h.startSequence()
            .thenExecute(() -> {
                owner.teleportTo(far.x, far.y, far.z);
                owner.setOnGround(true);
            })
            .thenIdle(10)
            .thenExecute(() -> {
                double d = bot.distanceTo(owner);
                h.assertTrue(d <= 5.5, "Expected bot to teleport near owner, dist=" + d);
                h.assertTrue(d >= 1.5, "Expected bot not to teleport inside owner, dist=" + d);
                h.assertTrue(bot.record.order.type == Order.Type.FOLLOW, "Expected FOLLOW order preserved");
                h.assertTrue(bot.getInventory().getItem(0).is(Items.DIAMOND), "Expected inventory preserved");
            })
            .thenExecute(() -> ChunkAndPlanningGameTests.releaseOwners(owner))
            .thenSucceed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100)
    public static void followLeashIgnoresSit(GameTestHelper h) {
        stoneFloor(h, 0, 26, 0, 8);
        ServerPlayer owner = owner(h, 3, 1, 4);
        Vec3 botStart = h.absoluteVec(new Vec3(3.5, 1, 4.5));
        BotRecord rec = BotManager.get().hire(owner.getUUID(), "Owner", "SitBot", h.getLevel(), botStart, null, true);
        BotPlayer bot = rec.entity;
        bot.brain.accept(Order.stay(bot.blockPosition()));

        Vec3 far = h.absoluteVec(new Vec3(23.5, 1, 4.5));
        h.startSequence()
            .thenExecute(() -> {
                owner.teleportTo(far.x, far.y, far.z);
                owner.setOnGround(true);
            })
            .thenIdle(25)
            .thenExecute(() -> {
                double d = bot.position().distanceTo(botStart);
                h.assertTrue(d < 2.0, "Expected sitting bot not to teleport, moved " + d);
            })
            .thenExecute(() -> ChunkAndPlanningGameTests.releaseOwners(owner))
            .thenSucceed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 120)
    public static void recallCommandAndDormant(GameTestHelper h) {
        stoneFloor(h, 0, 26, 0, 8);
        ServerPlayer owner = owner(h, 23, 1, 4);
        ServerPlayer other = owner(h, 23, 1, 6);
        // A clear floor must always yield a destination, regardless of the search seed.
        for (int seed = 0; seed < 256; seed++) {
            var spot = BotManager.findSafeTeleportSpot(h.getLevel(), owner, owner.getBoundingBox(),
                net.minecraft.util.RandomSource.create(seed));
            h.assertTrue(spot != null, "No recall spot on flat floor for seed " + seed);
        }
        Vec3 botStart = h.absoluteVec(new Vec3(3.5, 1, 4.5));
        BotRecord rec = BotManager.get().hire(owner.getUUID(), "Owner", "RecallBot", h.getLevel(), botStart, null, true);
        BotPlayer bot = rec.entity;
        bot.brain.accept(Order.stay(bot.blockPosition()));

        var commands = h.getLevel().getServer().getCommands();
        CommandSourceStack ownerSrc = owner.createCommandSourceStack();
        CommandSourceStack otherSrc = other.createCommandSourceStack();

        h.startSequence()
            .thenExecute(() -> {
                commands.performPrefixedCommand(ownerSrc, "npc recall RecallBot");
            })
            .thenIdle(2)
            .thenExecute(() -> {
                h.assertTrue(bot.position().distanceTo(botStart) < 2.0, "Recall without confirm should not move bot");
                commands.performPrefixedCommand(otherSrc, "npc recall RecallBot confirm");
            })
            .thenIdle(2)
            .thenExecute(() -> {
                h.assertTrue(bot.position().distanceTo(botStart) < 2.0, "Non-owner should not recall bot");
                BotManager.get().sleep(rec);
                h.assertTrue(rec.entity == null, "Expected bot to be dormant");
                commands.performPrefixedCommand(ownerSrc, "npc recall RecallBot confirm");
            })
            .thenIdle(2)
            .thenExecute(() -> {
                h.assertTrue(rec.entity != null && rec.entity.isAlive(), "Expected dormant bot to wake on recall");
                double d = rec.entity.distanceTo(owner);
                h.assertTrue(d <= 5.5, "Expected recalled bot near owner, dist=" + d);
                h.assertTrue(rec.order.type == Order.Type.FOLLOW, "Expected FOLLOW order after recall");
            })
            .thenExecute(() -> ChunkAndPlanningGameTests.releaseOwners(owner,other))
            .thenSucceed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 80)
    public static void recallSkipsOtherDimension(GameTestHelper h) {
        stoneFloor(h, 0, 10, 0, 8);
        ServerPlayer owner = owner(h, 5, 1, 4);
        Vec3 botStart = h.absoluteVec(new Vec3(3.5, 1, 4.5));
        BotRecord rec = BotManager.get().hire(owner.getUUID(), "Owner", "DimBot", h.getLevel(), botStart, null, true);
        BotPlayer bot = rec.entity;
        BotManager.get().sleep(rec);
        ServerLevel nether = h.getLevel().getServer().getLevel(Level.NETHER);
        if (nether != null) {
            rec.dimension = Level.NETHER;
        }

        var commands = h.getLevel().getServer().getCommands();
        CommandSourceStack ownerSrc = owner.createCommandSourceStack();
        h.startSequence()
            .thenExecute(() -> commands.performPrefixedCommand(ownerSrc, "npc recall DimBot confirm"))
            .thenIdle(2)
            .thenExecute(() -> {
                if (nether != null) {
                    h.assertTrue(rec.entity == null, "Bot in another dimension should not be recalled/woken");
                }
            })
            .thenExecute(() -> ChunkAndPlanningGameTests.releaseOwners(owner))
            .thenSucceed();
    }
}
