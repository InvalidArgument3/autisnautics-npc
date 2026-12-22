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

    @GameTest(template="arena",batch="npc_mixed_ore",timeoutTicks=600)
    public static void mixedOreFamily(GameTestHelper h) throws Exception {
        stoneFloor(h,1,10,1,9);
        for(String type:java.util.List.of("diamond","iron","copper","coal","gold","emerald","lapis","redstone")) {
            String family=dev.autisnautics.npc.ai.Gatherer.oreFamily("minecraft:deepslate_"+type+"_ore");
            var match=dev.autisnautics.npc.ai.Gatherer.parse(family);
            var plain=net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse("minecraft:"+type+"_ore"));
            h.assertTrue(match!=null && match.test(plain.defaultBlockState()) && !match.test(Blocks.STONE.defaultBlockState()),family);
        }
        h.assertTrue(dev.autisnautics.npc.ai.Gatherer.oreFamily("minecraft:diamond").equals("#c:ores/diamond"),"diamond item alias");
        var bot=NpcGameTests.spawn(h,5,1,5);
        bot.getInventory().clearContent();
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        h.setBlock(4,1,4,Blocks.DIAMOND_ORE);
        h.setBlock(6,1,4,Blocks.DEEPSLATE_DIAMOND_ORE);
        h.setBlock(5,1,3,Blocks.IRON_ORE);
        var server=h.getLevel().getServer();
        var source=server.createCommandSourceStack().withLevel(h.getLevel()).withPermission(2);
        int result=server.getCommands().getDispatcher().execute("npc gather "+bot.record.name+" minecraft:deepslate_diamond_ore 5 2",source);
        h.assertTrue(result==1,"gather command");
        h.succeedWhen(()->{
            h.assertTrue(bot.getInventory().countItem(Items.DIAMOND)>=2 && h.getBlockState(new BlockPos(5,1,3)).is(Blocks.IRON_ORE),
                "mixed ores "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_mixed_diamond_craft",timeoutTicks=900)
    public static void diamondMaterials(GameTestHelper h) {
        stoneFloor(h,1,10,1,9);
        var bot=NpcGameTests.spawn(h,5,1,5);
        bot.getInventory().clearContent();
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        h.setBlock(4,1,4,Blocks.DIAMOND_ORE);
        h.setBlock(6,1,4,Blocks.DEEPSLATE_DIAMOND_ORE);
        var home=Order.stay(bot.blockPosition());
        bot.brain.accept(Order.craft("minecraft:diamond",2,bot.blockPosition(),5,home));
        h.succeedWhen(()->{
            h.assertTrue(bot.record.order==home && bot.getInventory().countItem(Items.DIAMOND)>=2
                && h.getBlockState(new BlockPos(4,1,4)).isAir() && h.getBlockState(new BlockPos(6,1,4)).isAir(),
                "diamond material acquisition "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_sable_deck",timeoutTicks=500)
    public static void sableDeckFollow(GameTestHelper h) {
        if(!net.neoforged.fml.ModList.get().isLoaded("sable")) { h.succeed(); return; }
        // GameTestServer puts arenas up to 15 million blocks out, and past about 8.4 million (2^23) Sable lets an
        // assembled deck fall through stone. Build this scene within a million blocks of the origin instead.
        var arena=h.absolutePos(BlockPos.ZERO);
        int dx=Math.floorMod(arena.getX(),1_000_000)-arena.getX(), dz=Math.floorMod(arena.getZ(),1_000_000)-arena.getZ();
        var forced=new java.util.ArrayList<net.minecraft.world.level.ChunkPos>();
        var first=new net.minecraft.world.level.ChunkPos(arena.offset(dx,0,dz));
        net.minecraft.world.level.ChunkPos.rangeClosed(first,new net.minecraft.world.level.ChunkPos(first.x+1,first.z+1))
            .forEach(c->{if(h.getLevel().setChunkForced(c.x,c.z,true)) forced.add(c);});
        // Wait for the chunks to tick: a bot hired before that is parked and replaced, and ticks are not real time here.
        h.startSequence().thenWaitUntil(()->h.assertTrue(forced.stream().allMatch(c->h.getLevel().isPositionEntityTicking(c.getWorldPosition())),"deck chunks not ticking"))
            .thenExecute(()->h.runAfterDelay(1,()->{
            stoneFloor(h,1+dx,16+dx,1+dz,10+dz);
            var center=h.absolutePos(new BlockPos(9+dx,1,5+dz));
            var lo=center.offset(-2,0,-2);
            var hi=center.offset(2,0,2);
            var deck=BlockPos.betweenClosedStream(lo,hi).map(BlockPos::immutable).toList();
            for(var pos:deck) h.getLevel().setBlockAndUpdate(pos,Blocks.OAK_PLANKS.defaultBlockState());
            var ship=dev.ryanhcode.sable.api.SubLevelAssemblyHelper.assembleBlocks(h.getLevel(),center,deck,
                new dev.ryanhcode.sable.companion.math.BoundingBox3i(lo,hi));
            var owner=owner(h,9+dx,2,5+dz);
            var bot=BotManager.get().hire(owner.getUUID(),"Owner","DeckBot",h.getLevel(),h.absoluteVec(new Vec3(5.5+dx,1,5.5+dz)),null,true).entity;
            bot.brain.accept(Order.follow());
            var dock=h.absolutePos(new BlockPos(3+dx,1,5+dz));
            h.startSequence().thenExecute(()->{
                ((dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension)owner).sable$setTrackingSubLevel(ship);
                var spot=BotManager.findSafeTeleportSpot(h.getLevel(),owner,bot.getBoundingBox(),bot.getRandom());
                h.assertTrue(spot!=null && spot.y>center.getY()+0.8,"no clear deck spot "+spot);
            }).thenIdle(5).thenExecute(()->{
                h.assertTrue(dev.autisnautics.npc.compat.Ships.under(bot)==ship && Math.abs(bot.getY()-owner.getY())<0.35,
                    "failed boarding tracked="+(dev.autisnautics.npc.compat.Ships.under(bot)==ship)+" "+bot.position()+" owner "+owner.position()+" "+bot.brain.debugAction());
                System.out.println("NPC Sable deck boarding verified");
                bot.brain.accept(Order.goTo(dock));
            }).thenWaitUntil(()->h.assertTrue(dev.autisnautics.npc.compat.Ships.under(bot)==null
                && bot.position().distanceTo(Vec3.atBottomCenterOf(dock))<1.6,"failed disembark "+bot.position()+" "+bot.brain.debugAction()))
                .thenExecute(()->bot.brain.accept(Order.goTo(dev.autisnautics.npc.compat.Ships.nativeBlock(owner).east())))
                .thenWaitUntil(()->h.assertTrue(dev.autisnautics.npc.compat.Ships.under(bot)==ship,
                    "failed walk back "+bot.position()+" "+bot.brain.debugAction()+" "+bot.record.order.type))
                .thenExecute(()->{ChunkAndPlanningGameTests.releaseOwners(owner); forced.forEach(c->h.getLevel().setChunkForced(c.x,c.z,false));}).thenSucceed();
        }));
    }

    @GameTest(template="arena",batch="npc_owned_tp",timeoutTicks=120)
    public static void ownerTeleport(GameTestHelper h) {
        stoneFloor(h,0,26,0,8);
        var player=owner(h,23,1,4);
        var other=owner(h,23,1,6);
        var manager=BotManager.get();
        var start=h.absoluteVec(new Vec3(3.5,1,4.5));
        var mine=manager.hire(player.getUUID(),"Owner","MyWorker",h.getLevel(),start,null,true);
        var theirs=manager.hire(other.getUUID(),"Other","OtherWorker",h.getLevel(),start.add(0,0,2),null,true);
        var src=player.createCommandSourceStack().withPermission(2);
        var commands=h.getLevel().getServer().getCommands();
        var dispatcher=commands.getDispatcher();
        for(String prefix:java.util.List.of("npc tp ","npc follow ","npc inventory ")) {
            var names=dispatcher.getCompletionSuggestions(dispatcher.parse(prefix,src)).join().getList().stream()
                .map(com.mojang.brigadier.suggestion.Suggestion::getText).toList();
            h.assertTrue(names.contains("MyWorker") && !names.contains("OtherWorker"),prefix+names);
        }
        commands.performPrefixedCommand(src,"npc tp OtherWorker");
        h.assertTrue(theirs.entity.distanceTo(player)>15,"teleported another owner's bot");
        commands.performPrefixedCommand(src,"npc tp MyWorker");
        h.assertTrue(mine.entity.distanceTo(player)<6,"active tp failed");
        mine.entity.teleportTo(start.x,start.y,start.z);
        manager.sleep(mine);
        commands.performPrefixedCommand(src,"npc tp MyWorker");
        h.assertTrue(mine.entity!=null && mine.entity.distanceTo(player)<6 && mine.order.type==Order.Type.FOLLOW,"owner tp failed");
        ChunkAndPlanningGameTests.releaseOwners(player,other);
        h.succeed();
    }
}
