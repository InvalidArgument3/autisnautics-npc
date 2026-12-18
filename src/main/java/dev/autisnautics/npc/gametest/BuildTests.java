package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.build.AwsReader;
import dev.autisnautics.npc.build.BuildPlan;
import dev.autisnautics.npc.build.LegacyStates;
import dev.autisnautics.npc.build.Template;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** The build order (B4): a bot builds a hut from a template file, survives a restart mid-build, and respects claims. */
@PrefixGameTestTemplate(false)
public final class BuildTests {

    /** 5x4x5 hut: plank floor and walls, a dark oak door in the south wall, oak stair roof, one torch inside. */
    private static String hutText() {
        StringBuilder layer0 = new StringBuilder();
        for (int z = 0; z < 5; z++) layer0.append("1,1,1,1,1\n");
        String wall = "1,1,1,1,1\n";
        String hollow = "1,0,0,0,1\n";
        StringBuilder layer1 = new StringBuilder();
        layer1.append(wall).append(hollow).append("1,0,5,0,1\n").append(hollow).append("1,1,2,1,1\n"); // torch on the floor at (2,1,2), door at (2,1,4)
        StringBuilder layer2 = new StringBuilder();
        layer2.append(wall).append(hollow).append(hollow).append(hollow)
            .append("1,1,3,1,1\n"); // door upper at (2,2,4)
        StringBuilder layer3 = new StringBuilder();
        for (int z = 0; z < 5; z++) layer3.append("4,4,4,4,4\n");
        return """
            header:
            version=2.11
            name=huttest
            size=5,4,5
            offset=2,0,2
            :endheader
            rule:
            plugin=vanillaBlocks
            number=1
            data:
            JSON:{blockState:{blockName:"minecraft:planks",properties:{variant:"oak"}}}
            :enddata
            :endrule
            rule:
            plugin=doors
            number=2
            data:
            JSON:{blockState:{blockName:"minecraft:dark_oak_door",properties:{hinge:"left",half:"lower",powered:"false",facing:"south",open:"false"}}}
            :enddata
            :endrule
            rule:
            plugin=doors
            number=3
            data:
            JSON:{blockState:{blockName:"minecraft:dark_oak_door",properties:{hinge:"left",half:"upper",powered:"false",facing:"south",open:"false"}}}
            :enddata
            :endrule
            rule:
            plugin=vanillaBlocks
            number=4
            data:
            JSON:{blockState:{blockName:"minecraft:oak_stairs",properties:{facing:"north"}}}
            :enddata
            :endrule
            rule:
            plugin=vanillaBlocks
            number=5
            data:
            JSON:{blockState:{blockName:"minecraft:torch"}}
            :enddata
            :endrule
            layer: 0
            %s:endlayer
            layer: 1
            %s:endlayer
            layer: 2
            %s:endlayer
            layer: 3
            %s:endlayer
            """.formatted(layer0, layer1, layer2, layer3);
    }

    private static void writeTemplate(GameTestHelper h, String name) {
        try {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("autisnautics_npc").resolve("buildings");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(name + ".aws"), hutText(), StandardCharsets.ISO_8859_1);
        } catch (Exception e) {
            throw new AssertionError("could not write template", e);
        }
    }

    private static BuildPlan expectedPlan(GameTestHelper h, BlockPos clicked) {
        try {
            Template t = AwsReader.read(new BufferedReader(new StringReader(hutText())));
            Map<Integer, BlockState> byRule = new HashMap<>();
            for (Map.Entry<Integer, Template.Rule> e : t.rules().entrySet()) {
                BlockState s = LegacyStates.convert(e.getValue().plugin(), e.getValue().data());
                if (s != null) byRule.put(e.getKey(), s);
            }
            return BuildPlan.of(t, byRule, clicked, Direction.SOUTH);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static BotPlayer hutBot(GameTestHelper h, BlockPos clicked) {
        BotPlayer bot = NpcGameTests.spawn(h, 8, 1, 10);
        bot.getInventory().add(new ItemStack(Items.OAK_PLANKS, 64));
        bot.getInventory().add(new ItemStack(Items.OAK_PLANKS, 64));
        bot.getInventory().add(new ItemStack(Items.OAK_STAIRS, 64));
        bot.getInventory().add(new ItemStack(Items.DARK_OAK_DOOR, 1));
        bot.getInventory().add(new ItemStack(Items.TORCH, 1));
        bot.brain.accept(Order.build("huttest", clicked, Direction.SOUTH.get2DDataValue()));
        return bot;
    }

    private static void floor(GameTestHelper h) {
        for (int x = 0; x < 20; x++)
            for (int z = 0; z < 12; z++)
                h.setBlock(x, 0, z, Blocks.STONE);
    }

    private static int right(GameTestHelper h, BuildPlan plan) {
        int n = 0;
        for (BuildPlan.Cell cell : plan)
            if (h.getLevel().getBlockState(cell.pos()).equals(cell.state())) n++;
        return n;
    }

    private static String wrong(GameTestHelper h, BuildPlan plan) {
        StringBuilder out = new StringBuilder();
        for (BuildPlan.Cell cell : plan) {
            BlockState got = h.getLevel().getBlockState(cell.pos());
            if (!got.equals(cell.state())) out.append(cell.pos()).append(" want ").append(cell.state().getBlock()).append(" got ").append(got.getBlock()).append("; ");
        }
        return out.toString();
    }

    private static String stray(GameTestHelper h, BuildPlan plan, BlockPos clicked) {
        BlockPos min = clicked, max = clicked;
        for (BuildPlan.Cell c : plan) {
            min = BlockPos.min(min, c.pos());
            max = BlockPos.max(max, c.pos());
        }
        java.util.Set<BlockPos> wanted = new java.util.HashSet<>();
        for (BuildPlan.Cell c : plan) {
            wanted.add(c.pos());
            if (c.state().getBlock() instanceof net.minecraft.world.level.block.DoorBlock) wanted.add(c.pos().above()); // the door's own upper half
        }
        StringBuilder out = new StringBuilder();
        for (BlockPos p : BlockPos.betweenClosed(min.offset(-3, 0, -3), max.offset(3, 2, 3))) {
            if (p.getY() <= clicked.getY()) continue; // the arena floor and the hut floor sit at this level
            BlockState got = h.getLevel().getBlockState(p);
            if (!wanted.contains(p) && !got.isAir()) out.append(p).append("=").append(got.getBlock()).append("; ");
        }
        return out.toString();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_build_supply")
    public static void barrelSupplyHut(GameTestHelper h) { barrelHut(h,false); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_build_partial")
    public static void partialSupplyHut(GameTestHelper h) { barrelHut(h,true); }

    private static void barrelHut(GameTestHelper h,boolean partial) {
        floor(h);
        var bot = NpcGameTests.spawn(h,8,1,10);
        bot.getInventory().clearContent();
        var pos = new BlockPos(18,1,9);
        h.setBlock(pos,Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var named = new ItemStack(Items.OAK_PLANKS,10);
        named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Reserve"));
        barrel.setItem(0,named.copy());
        barrel.setItem(1,new ItemStack(Items.OAK_PLANKS,partial ? 44 : 64));
        if (partial) bot.getInventory().add(new ItemStack(Items.OAK_LOG));
        h.assertTrue(bot.record.supplies.set(h.getLevel().dimension().location(),h.absolutePos(pos),"#minecraft:planks"),"plank rule");
        suppliedHut(h,bot,new BlockPos(8,1,5),left -> {
            h.assertTrue(ItemStack.matches(named,barrel.getItem(0)) && barrel.getItem(1).getCount()==(partial ? 0 : left)
                    && bot.getInventory().countItem(Items.OAK_LOG)==0,"barrel or log stock");
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    static void suppliedHut(GameTestHelper h,BotPlayer bot,BlockPos anchor,java.util.function.IntConsumer complete) {
        writeTemplate(h,"huttest");
        var clicked = h.absolutePos(anchor);
        var plan = expectedPlan(h,clicked);
        plan.materials().forEach((item,n) -> bot.getInventory().add(new ItemStack(item,item==Items.OAK_PLANKS ? 7 : n)));
        var order = Order.build("huttest",clicked,Direction.SOUTH.get2DDataValue());
        bot.brain.accept(order);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(right(h,plan)==plan.size()
                && bot.record.order.type!=Order.Type.BUILD && bot.getInventory().countItem(Items.OAK_PLANKS)==0,
                "supplied hut "+right(h,plan)+" "+bot.brain.debugAction()+" "+wrong(h,plan)))
            .thenExecute(() -> complete.accept(64+7-plan.materials().get(Items.OAK_PLANKS)));
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_build_pack")
    public static void backpackHut(GameTestHelper h) { packedHut(h,false,false); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_build_harness")
    public static void harnessHut(GameTestHelper h) { packedHut(h,true,false); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_build_full_pack")
    public static void fullInventoryHut(GameTestHelper h) { packedHut(h,false,true); }

    private static void packedHut(GameTestHelper h,boolean harness,boolean full) {
        String mod = harness ? "adventurers_harness" : "sophisticatedbackpacks";
        if (!net.neoforged.fml.ModList.get().isLoaded(mod)) { h.succeed(); return; }
        floor(h);
        writeTemplate(h,"huttest");
        var clicked = h.absolutePos(new BlockPos(8,1,5));
        var plan = expectedPlan(h,clicked);
        var bot = NpcGameTests.spawn(h,8,1,10);
        var inv = bot.getInventory();
        inv.clearContent();
        var gear = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(
                mod+(harness ? ":diamond_harness" : ":backpack")));
        inv.add(new ItemStack(gear));
        if (harness) dev.autisnautics.npc.compat.Wearables.equip(bot,s -> s.is(gear));
        var expected = new java.util.HashMap<>(plan.materials());
        expected.merge(Items.OAK_PLANKS,70,Integer::sum);
        expected.forEach((item,count) -> {
            for (int left=count;left>0;left-=64) inv.add(new ItemStack(item,Math.min(left,64)));
        });
        var named = new ItemStack(Items.OAK_PLANKS,3);
        named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Reserved"));
        inv.add(named);
        int n = dev.autisnautics.npc.compat.Packs.stow(bot,s -> expected.containsKey(s.getItem()));
        h.assertTrue(n==expected.values().stream().mapToInt(Integer::intValue).sum()+3,"failed to pack supplies "+n);
        h.assertTrue(dev.autisnautics.npc.ai.CarriedSupplies.counts(bot).equals(expected),"wrong preview count");
        if (full) for (int i=0;i<inv.items.size();i++)
            if (inv.getItem(i).isEmpty()) inv.setItem(i,new ItemStack(Items.DIAMOND,64));
        bot.brain.accept(Order.build("huttest",clicked,Direction.SOUTH.get2DDataValue()));
        h.succeedWhen(() -> {
            h.assertTrue(right(h,plan)==plan.size() && stray(h,plan,clicked).isEmpty()
                    && bot.record.order.type!=Order.Type.BUILD,"hut "+right(h,plan)+"/"+plan.size()+" "+bot.brain.debugAction());
            var rest = dev.autisnautics.npc.compat.Packs.contents(bot);
            if (full) h.assertTrue(inv.countItem(Items.DIAMOND)+rest.stream().filter(s -> s.is(Items.DIAMOND))
                    .mapToInt(ItemStack::getCount).sum()==35*64,"lost cargo");
            h.assertTrue(rest.stream().filter(s -> s.is(Items.OAK_PLANKS)).mapToInt(ItemStack::getCount).sum()==73
                    && rest.stream().anyMatch(s -> s.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)
                        && s.getCount()==3),"wrong leftover materials "+rest);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_build")
    public static void buildsAHut(GameTestHelper h) {
        floor(h);
        writeTemplate(h, "huttest");
        BlockPos clicked = h.absolutePos(new BlockPos(8, 1, 5));
        BuildPlan plan = expectedPlan(h, clicked);
        BotPlayer bot = hutBot(h, clicked);
        h.succeedWhen(() -> {
            h.assertTrue(right(h, plan) == plan.size(), "built " + right(h, plan) + " of " + plan.size() + "; wrong: " + wrong(h, plan));
            h.assertTrue(stray(h, plan, clicked).isEmpty(), "stray scaffold left: " + stray(h, plan, clicked));
            h.assertTrue(bot.record.order.type != Order.Type.BUILD, "still building");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 600, batch = "npc_roof")
    public static void stepsOntoStairsToFinishRoof(GameTestHelper h) {
        floor(h);
        writeTemplate(h, "huttest");
        BlockPos clicked = h.absolutePos(new BlockPos(8, 1, 5));
        BuildPlan plan = expectedPlan(h, clicked);
        BlockPos gap = clicked.offset(2, 3, -1);
        for (BuildPlan.Cell cell : plan) {
            if (!cell.pos().equals(gap)) h.getLevel().setBlock(cell.pos(), cell.state(), 2);
        }
        BotPlayer bot = hutBot(h, clicked);
        bot.teleportTo(gap.getX() + 0.5, gap.getY(), gap.getZ() + 0.5);
        h.succeedWhen(() -> {
            h.assertTrue(h.getLevel().getBlockState(gap).is(Blocks.OAK_STAIRS), "bot did not fill roof gap");
            h.assertTrue(bot.record.order.type != Order.Type.BUILD, "still building");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_build_restart")
    public static void goesOnAfterARestart(GameTestHelper h) {
        floor(h);
        writeTemplate(h, "huttest");
        BlockPos clicked = h.absolutePos(new BlockPos(8, 1, 5));
        BuildPlan plan = expectedPlan(h, clicked);
        BotPlayer bot = hutBot(h, clicked);
        BotRecord r = bot.record;
        boolean[] restarted = {false};
        h.succeedWhen(() -> {
            if (!restarted[0]) {
                h.assertTrue(right(h, plan) >= 10, "restarted too early: " + right(h, plan));
                BotManager.get().sleep(r);
                r.order = BotRecord.load(r.save()).order; // what a restart would read
                h.assertTrue(r.order.type == Order.Type.BUILD, "build order lost");
                BotManager.get().wake(r, null, null);
                restarted[0] = true;
            }
            h.assertTrue(right(h, plan) == plan.size(), "built " + right(h, plan) + " of " + plan.size() + "; wrong: " + wrong(h, plan));
            h.assertTrue(stray(h, plan, clicked).isEmpty(), "stray scaffold left: " + stray(h, plan, clicked));
            h.assertTrue(r.order.type != Order.Type.BUILD, "still building");
            NpcGameTests.done(r.entity);
        });
    }

    /** A small forest like the wilderness helper, with extra oak trees and two coal ore blocks. */
    private static void forest(GameTestHelper h) {
        for (int x = 0; x <= 20; x++)
            for (int z = 0; z <= 20; z++)
                h.setBlock(x, 0, z, Blocks.GRASS_BLOCK);
        var leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, 1);
        for (int[] t : new int[][] {{5, 12}, {10, 15}, {15, 13}, {3, 8}, {4, 17}, {12, 18}, {17, 10}, {2, 16}, {19, 17}}) {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = 4; y <= 6; y++) h.setBlock(t[0] + x, y, t[1] + z, leaves);
            for (int y = 1; y <= 5; y++) h.setBlock(t[0], y, t[1], Blocks.OAK_LOG);
        }
        h.setBlock(18, 1, 2, Blocks.COAL_ORE);
        h.setBlock(18, 1, 3, Blocks.COAL_ORE);
        // dark oak for the door recipe, which only takes dark oak planks
        for (int[] t : new int[][] {{16, 16}, {6, 18}}) {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = 4; y <= 6; y++) h.setBlock(t[0] + x, y, t[1] + z, leaves);
            for (int y = 1; y <= 5; y++) h.setBlock(t[0], y, t[1], Blocks.DARK_OAK_LOG);
        }
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 12000, batch = "npc_build_gather")
    public static void gathersForTheHut(GameTestHelper h) {
        forest(h);
        writeTemplate(h, "huttest");
        BlockPos clicked = h.absolutePos(new BlockPos(8, 1, 5));
        BuildPlan plan = expectedPlan(h, clicked);
        BotPlayer bot = NpcGameTests.spawn(h, 8, 1, 10); // no material given
        bot.brain.accept(Order.build("huttest", clicked, Direction.SOUTH.get2DDataValue()));
        h.succeedWhen(() -> {
            h.assertTrue(right(h, plan) == plan.size(), "built " + right(h, plan) + " of " + plan.size() + "; wrong: " + wrong(h, plan) + "; order " + bot.record.order.describe().getString());
            h.assertTrue(bot.record.order.type != Order.Type.BUILD, "still building");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 200, batch = "npc_build_dry")
    public static void dryRunListsMaterials(GameTestHelper h) {
        writeTemplate(h, "huttest");
        BotPlayer bot = NpcGameTests.spawn(h, 8, 1, 10);
        bot.getInventory().add(new ItemStack(Items.OAK_PLANKS, 10));
        var source = h.getLevel().getServer().createCommandSourceStack().withPermission(2);
        int result;
        try {
            result = h.getLevel().getServer().getCommands().getDispatcher()
                .execute("npc build " + bot.record.name + " huttest dry", source);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        h.assertTrue(result == 1, "dry run listed " + result + " bots");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 600, batch = "npc_presets")
    public static void loadsBundledPresets(GameTestHelper h) {
        var futures = java.util.Map.of(
            "hut", "hut", "watchtower", "watchtower", "wall", "wall", "shelter", "hut");
        var expected = java.util.Map.of(
            "hut", java.util.Map.of(Items.OAK_PLANKS, 55, Items.OAK_STAIRS, 25, Items.DARK_OAK_DOOR, 1, Items.TORCH, 1, Items.RED_BED, 1),
            "watchtower", java.util.Map.of(Items.COBBLESTONE, 151, Items.OAK_PLANKS, 24, Items.LADDER, 8, Items.TORCH, 1, Items.DARK_OAK_DOOR, 1),
            "wall", java.util.Map.of(Items.COBBLESTONE, 31, Items.TORCH, 1));
        var loading = new java.util.HashMap<String, java.util.concurrent.CompletableFuture<dev.autisnautics.npc.build.TemplateStore.Loaded>>();
        for (String alias : futures.keySet()) loading.put(alias, dev.autisnautics.npc.build.TemplateStore.load(alias));
        h.succeedWhen(() -> {
            for (var e : loading.entrySet()) {
                h.assertTrue(e.getValue().isDone(), e.getKey() + " not loaded yet");
                var loaded = e.getValue().getNow(null);
                h.assertTrue(loaded.error() == null && loaded.template() != null, e.getKey() + " failed: " + loaded.error());
                h.assertTrue(loaded.template().name().equals(futures.get(e.getKey())),
                    e.getKey() + " loaded template " + loaded.template().name());
                for (int rule : loaded.template().rules().keySet())
                    h.assertTrue(loaded.byRule().containsKey(rule), e.getKey() + " rule " + rule + " did not convert");
                var plan = BuildPlan.of(loaded.template(), loaded.byRule(), BlockPos.ZERO, Direction.SOUTH);
                h.assertTrue(plan.materials().equals(expected.get(futures.get(e.getKey()))),
                    e.getKey() + " materials " + plan.materials() + " expected " + expected.get(futures.get(e.getKey())));
            }
            h.succeed();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 600, batch = "npc_build_claim")
    public static void leavesClaimedLandAlone(GameTestHelper h) {
        floor(h);
        writeTemplate(h, "huttest");
        BlockPos clicked = h.absolutePos(new BlockPos(8, 1, 5));
        BuildPlan plan = expectedPlan(h, clicked);
        BotPlayer bot = hutBot(h, clicked);
        Protection.install(new Protection.Rules() {
            public boolean fullAccess(BotPlayer b, int cx, int cz) { return false; }
            public boolean canBreak(BotPlayer b, BlockPos p) { return true; }
            public boolean canPlace(BotPlayer b, BlockPos p) { return false; }
            public boolean canUse(BotPlayer b, BlockPos p) { return true; }
            public boolean canAttack(BotPlayer b, net.minecraft.world.entity.Entity t) { return true; }
        });
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order.type != Order.Type.BUILD, "still building on claimed land");
            h.assertTrue(right(h, plan) == 0, "placed something on claimed land");
            Protection.install(null);
            NpcGameTests.done(bot);
        });
    }
}
