package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Gatherer;
import dev.autisnautics.npc.llm.OrderReader;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.Roster;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.negotiation.*;
import net.neoforged.neoforge.network.registration.*;
import java.util.*;

@PrefixGameTestTemplate(false)
public final class IssueTests {
    private static void floor(GameTestHelper h) {
        for(int x=1;x<=22;x++) for(int z=1;z<=9;z++) {
            h.setBlock(x,0,z,Blocks.STONE);
            for(int y=1;y<=6;y++) h.setBlock(x,y,z,Blocks.AIR);
        }
    }

    private static void click(ServerPlayer player,CommandStaffItem.Mode mode,BlockPos pos) {
        var stack=player.getMainHandItem();
        CommandStaffItem.setMode(stack,mode);
        stack.getItem().useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(pos),Direction.UP,pos,false)));
    }

    // #10: a worn, fuelled harness lets the pathfinder plan a deep drop, with climb mode catching the body.
    // Without fuel there is no safe way off the ledge, so the NPC stays on it.
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_harness_drop",timeoutTicks=600)
    public static void harnessDrop(GameTestHelper h) throws Exception { ledge(h,true); }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_dry_drop",timeoutTicks=600)
    public static void emptyHarnessStaysOnLedge(GameTestHelper h) throws Exception { ledge(h,false); }

    private static void ledge(GameTestHelper h,boolean fuel) throws Exception {
        floor(h);
        var harness=BuiltInRegistries.ITEM.get(ResourceLocation.parse("adventurers_harness:diamond_harness")).getDefaultInstance();
        if(harness.isEmpty()) { h.succeed(); return; }
        for(int x=2;x<=4;x++) for(int z=4;z<=6;z++) h.setBlock(x,8,z,Blocks.STONE);
        var bot=NpcGameTests.spawn(h,3,9,5);
        if(fuel) Class.forName("com.kompot.adventurersharness.harness.HarnessData")
            .getMethod("setCharge",ItemStack.class,int.class,int.class).invoke(null,harness,5000,5000);
        bot.getInventory().add(harness.copy());
        h.assertTrue(!dev.autisnautics.npc.compat.Wearables.equip(bot,s->s.is(harness.getItem())).isEmpty(),"harness not worn");
        bot.brain.accept(Order.stay(bot.blockPosition()));
        BlockPos end=h.absolutePos(new BlockPos(14,1,5));
        h.runAfterDelay(8,()->bot.brain.accept(Order.goTo(end)));
        double top=bot.getY();
        var caught=new boolean[1];
        h.onEachTick(()->caught[0]|=dev.autisnautics.npc.compat.HarnessClimb.engaged(bot) && bot.getY()<top-3);
        if(!fuel) {
            h.runAfterDelay(300,()->{
                h.assertTrue(bot.getY()>top-1,"left the ledge without fuel, fell "+(top-bot.getY()));
                NpcGameTests.done(bot);
                h.succeed();
            });
            return;
        }
        h.succeedWhen(()->{
            h.assertTrue(bot.onGround() && bot.position().distanceTo(Vec3.atBottomCenterOf(end))<1.5,
                "not down: fell "+(top-bot.getY())+", "+bot.position().distanceTo(Vec3.atBottomCenterOf(end))+" to go");
            h.assertTrue(caught[0],"climb mode was not on during the drop");
            h.assertTrue(bot.getHealth()==bot.getMaxHealth() && !dev.autisnautics.npc.compat.HarnessClimb.engaged(bot),
                "hurt or still climbing");
            NpcGameTests.done(bot);
        });
    }

    // Modpack #383: an order for diamond ore mines it, in stone and in deepslate.
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_diamond",timeoutTicks=600)
    public static void minesDiamondOre(GameTestHelper h) {
        floor(h);
        h.setBlock(8,1,7,Blocks.DEEPSLATE_DIAMOND_ORE);
        h.setBlock(8,1,3,Blocks.DIAMOND_ORE);
        var bot=NpcGameTests.spawn(h,4,1,5);
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var order=Order.gather("minecraft:diamond_ore",bot.blockPosition(),12,2);
        bot.brain.accept(order);
        h.succeedWhen(()->{
            h.assertTrue(bot.getInventory().countItem(Items.DIAMOND)==2,"diamonds "+bot.getInventory().countItem(Items.DIAMOND));
            NpcGameTests.done(bot);
        });
    }

    // #5: a large order outlives the per-step limit; only a stalled step ends it, and says which.
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_long_step",timeoutTicks=2600)
    public static void longCraftStep(GameTestHelper h) { campfireStep(h,false); }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_stall",timeoutTicks=900)
    public static void stalledCraftStep(GameTestHelper h) { campfireStep(h,true); }

    private static void campfireStep(GameTestHelper h,boolean stall) {
        floor(h);
        h.setBlock(6,1,4,Blocks.CAMPFIRE);
        var bot=NpcGameTests.spawn(h,3,1,4);
        int count=stall?4:12; // a campfire cooks four at a time
        bot.getInventory().add(new ItemStack(Items.BEEF,count));
        var home=Order.stay(bot.blockPosition());
        var order=Order.craft("minecraft:cooked_beef",count,bot.blockPosition(),7,home);
        bot.brain.accept(order);
        var aged=new boolean[1];
        var failure=new String[]{""};
        // Where campfire food lands is chance, and another test's subject: hand it straight to the bot.
        h.onEachTick(()->{
            for(var drop:h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,bot.getBoundingBox().inflate(8)))
                if(drop.getItem().is(Items.COOKED_BEEF)) drop.setPos(bot.position());
        });
        h.succeedWhen(()->{
            var reason=(String)crafter(bot,"reason",null);
            if(reason.contains("Steak made")) failure[0]=reason;
            int limit=(int)crafter(bot,"MAX_STEP_TICKS",null);
            // Age the step instead of waiting out half an hour.
            if(!aged[0] && (stall ? (int)crafter(bot,"loaded",null)>0 : order.progress>=4)) {
                aged[0]=true;
                crafter(bot,"stepTicks",stall?limit:limit-900);
            }
            if(stall) h.assertTrue(failure[0].contains("30 minutes while getting Steak"),
                "failure '"+failure[0]+"' "+bot.brain.debugAction());
            else {
                h.assertTrue(failure[0].isEmpty(),failure[0]);
                h.assertTrue(bot.record.order==home && bot.getInventory().countItem(Items.COOKED_BEEF)==12,
                    "cooked "+bot.getInventory().countItem(Items.COOKED_BEEF)+" "+bot.brain.debugAction());
            }
            NpcGameTests.done(bot);
        });
    }

    /** Reads a field of the bot's crafter, or sets it when a value is given. */
    private static Object crafter(BotPlayer bot,String name,Object value) {
        try {
            var field=bot.brain.crafter.getClass().getDeclaredField(name);
            field.setAccessible(true);
            if(value!=null) field.set(bot.brain.crafter,value);
            return field.get(bot.brain.crafter);
        } catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    // #16: tag and id patterns as in the sorting rules, bounded, and kept off machines and building blocks.
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_pattern",timeoutTicks=900)
    public static void tagWildcardGather(GameTestHelper h) throws Exception {
        floor(h);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,3,1,5);
        var bot=BotManager.get().hire(owner.getUUID(),"Owner","PatternWorker",h.getLevel(),h.absoluteVec(new Vec3(3.5,1,3.5)),null,true).entity;
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        h.setBlock(6,1,3,Blocks.IRON_ORE);
        h.setBlock(6,1,6,Blocks.GOLD_ORE);
        h.setBlock(4,1,6,Blocks.COBBLESTONE);

        var ores=Gatherer.parse("#c:ores/*");
        h.assertTrue(ores.test(Blocks.IRON_ORE.defaultBlockState()) && ores.test(Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState())
            && !ores.test(Blocks.COBBLESTONE.defaultBlockState()),"tag pattern");
        // In a sorting rule no namespace means "minecraft:"; in a gather pattern it still means every namespace.
        h.assertTrue(Gatherer.matching("#ores/*").contains(Blocks.IRON_ORE),"tag pattern without a namespace");
        h.assertTrue(Gatherer.matching("*chest*").contains(Blocks.CHEST) && !Gatherer.parse("*chest*").test(Blocks.CHEST.defaultBlockState())
            && !Gatherer.parse("*glass").test(Blocks.GLASS.defaultBlockState()),"a pattern reached a chest or glass");
        h.assertTrue(Gatherer.parse("minecraft:*")==null && Gatherer.parse("*")==null && Gatherer.parse("!*_ore")==null,"unbounded pattern");

        var broad=OrderReader.read(com.google.gson.JsonParser.parseString("{\"action\":\"gather\",\"block\":\"minecraft:*\"}").getAsJsonObject(),bot,owner);
        h.assertTrue(broad.order()==null && broad.error().contains("too many"),"reader "+broad);
        var read=OrderReader.read(com.google.gson.JsonParser.parseString("{\"action\":\"gather\",\"block\":\"#c:ores/*\"}").getAsJsonObject(),bot,owner);
        h.assertTrue(read.order()!=null && read.order().blocks.equals("#c:ores/*"),"reader "+read);

        var dispatcher=h.getLevel().getServer().getCommands().getDispatcher();
        var source=owner.createCommandSourceStack();
        boolean refused=false;
        try { dispatcher.execute("npc gather PatternWorker wildcard minecraft:* 8 2",source); }
        catch(com.mojang.brigadier.exceptions.CommandSyntaxException e) { refused=e.getMessage().contains("narrower"); }
        h.assertTrue(refused,"broad command accepted");
        var typed="npc gather PatternWorker wildcard ";
        var offered=dispatcher.getCompletionSuggestions(dispatcher.parse(typed,source)).join().getList().stream().map(x->x.getText()).toList();
        h.assertTrue(offered.contains("*_log") && offered.contains("#c:ores/*") && !offered.contains("minecraft:*"),"suggestions "+offered);
        dispatcher.execute(typed+"#c:ores/* 8 2",source);
        h.succeedWhen(()->{
            h.assertTrue(bot.getInventory().countItem(Items.RAW_IRON)==1 && bot.getInventory().countItem(Items.RAW_GOLD)==1,
                "pattern "+bot.brain.debugAction());
            h.assertTrue(h.getBlockState(new BlockPos(4,1,6)).is(Blocks.COBBLESTONE),"cobblestone taken");
            ChunkAndPlanningGameTests.releaseOwners(owner);
        });
    }

    // #11: HT TreeChop turns a break into a chop; the NPC keeps chopping until the tree falls and picks
    // all of it up. A leafless pillar is no tree to TreeChop and breaks as before.
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_treechop",timeoutTicks=2400)
    public static void treeChopFelling(GameTestHelper h) {
        floor(h);
        var leaves=Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1);
        for(int x=9;x<=11;x++) for(int z=4;z<=6;z++) for(int y=4;y<=6;y++) h.setBlock(x,y,z,leaves);
        for(int y=1;y<=5;y++) h.setBlock(10,y,5,Blocks.OAK_LOG);
        for(int y=1;y<=2;y++) h.setBlock(16,y,5,Blocks.OAK_LOG);
        var bot=NpcGameTests.spawn(h,4,1,5);
        bot.getInventory().add(new ItemStack(Items.IRON_AXE));
        var home=Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var order=Order.gather("minecraft:oak_log",bot.blockPosition(),18,0);
        bot.brain.accept(order);
        var chopped=new boolean[1];
        h.onEachTick(()->{
            for(int y=1;y<=5;y++) chopped[0]|=BuiltInRegistries.BLOCK.getKey(h.getBlockState(new BlockPos(10,y,5)).getBlock())
                .getNamespace().equals("treechop");
        });
        h.succeedWhen(()->{
            int held=bot.getInventory().countItem(Items.OAK_LOG);
            h.assertTrue(held==7 && order.progress==7 && bot.record.order!=order,
                "logs "+held+" progress "+order.progress+" "+bot.brain.debugAction());
            if(net.neoforged.fml.ModList.get().isLoaded("treechop")) h.assertTrue(chopped[0],"TreeChop never chopped");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_network")
    public static void optionalChannels(GameTestHelper h) throws Exception {
        var field=NetworkRegistry.class.getDeclaredField("PAYLOAD_REGISTRATIONS");
        field.setAccessible(true);
        var play=(Map<?,?>)((Map<?,?>)field.get(null)).get(net.minecraft.network.ConnectionProtocol.PLAY);
        var channels=new ArrayList<NegotiableNetworkComponent>();
        for(var entry:play.entrySet()) {
            var key=(ResourceLocation)entry.getKey();
            if(!key.getNamespace().equals(NpcMod.MODID)) continue;
            var registration=(PayloadRegistration<?>)entry.getValue();
            channels.add(new NegotiableNetworkComponent(key,registration.version(),registration.flow(),registration.optional()));
        }
        h.assertTrue(channels.size()==5,"channels "+channels);
        h.assertTrue(NetworkComponentNegotiator.negotiate(List.of(),channels).success(),"server missing NPC channels rejected");
        var result=NetworkComponentNegotiator.negotiate(channels,channels);
        h.assertTrue(result.success() && result.components().size()==5,"matching channel negotiation");
        h.succeed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_staff",timeoutTicks=1400)
    public static void staffSearch(GameTestHelper h) {
        floor(h);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,5,1,5);
        var other=ChunkAndPlanningGameTests.mockOwner(h,8,1,5);
        var manager=BotManager.get();
        var mine=manager.hire(owner.getUUID(),"Owner","StaffOne",h.getLevel(),h.absoluteVec(new Vec3(3.5,1,4.5)),null,true);
        var theirs=manager.hire(other.getUUID(),"Other","StaffTwo",h.getLevel(),h.absoluteVec(new Vec3(10.5,1,4.5)),null,true);
        var bot=mine.entity;
        var home=Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        bot.getInventory().clearContent();
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(NpcMod.COMMAND_STAFF.get()));
        var roster=Roster.owned(owner,false);
        h.assertTrue(roster.bots().size()==1 && roster.bots().getFirst().id().equals(mine.id),"wrong roster");
        var buf=new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(),h.getLevel().registryAccess());
        try {
            Roster.CODEC.encode(buf,roster);
            h.assertTrue(Roster.CODEC.decode(buf).equals(roster),"roster codec");
            Roster.Choose.CODEC.encode(buf,new Roster.Choose(false,mine.id,true));
            h.assertTrue(Roster.Choose.CODEC.decode(buf).apply(owner) && !new Roster.Choose(false,theirs.id,true).apply(owner),"selection authorization");
        } finally { buf.release(); }
        h.assertTrue(Roster.owned(owner,false).bots().getFirst().selected(),"selection lost");
        var barrel=new BlockPos(6,1,5);
        h.setBlock(barrel,Blocks.BARREL);
        var pos=h.absolutePos(barrel);
        click(owner,CommandStaffItem.Mode.SUPPLY,pos);
        h.assertTrue(!mine.supplies.describe().equals("[]") && theirs.supplies.describe().equals("[]"),"supply permission");
        h.assertTrue(BotRecord.load(mine.save()).supplies.describe().equals(mine.supplies.describe()),"mark lost on save");
        net.minecraft.world.Container storage=h.getBlockEntity(barrel);
        storage.setItem(0,new ItemStack(Items.DIAMOND,4));
        var second=new BlockPos(8,1,5);
        h.setBlock(second,Blocks.CHEST);
        net.minecraft.world.Container reserve=h.getBlockEntity(second);
        reserve.setItem(0,new ItemStack(Items.DIAMOND,8));
        click(owner,CommandStaffItem.Mode.SUPPLY,h.absolutePos(second));
        h.setBlock(4,1,3,Blocks.CRAFTING_TABLE);
        bot.brain.accept(Order.craft("minecraft:diamond_block",1,bot.blockPosition(),8,home));
        h.succeedWhen(()->{
            h.assertTrue(mine.order==home && bot.getInventory().countItem(Items.DIAMOND_BLOCK)==1,"staff supply "+bot.brain.debugAction());
            h.assertTrue(storage.getItem(0).isEmpty() && reserve.getItem(0).getCount()==3,"wrong split withdrawal");
            click(owner,CommandStaffItem.Mode.SUPPLY,h.absolutePos(second));
            click(owner,CommandStaffItem.Mode.SUPPLY,pos);
            h.assertTrue(mine.supplies.describe().equals("[]"),"failed to revoke");
            ChunkAndPlanningGameTests.releaseOwners(owner,other);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_terrain",timeoutTicks=900)
    public static void protectedWildcard(GameTestHelper h) throws Exception {
        floor(h);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,5,1,5);
        var manager=BotManager.get();
        var bot=manager.hire(owner.getUUID(),"Owner","ZoneWorker",h.getLevel(),h.absoluteVec(new Vec3(4.5,1,4.5)),null,true).entity;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(NpcMod.COMMAND_STAFF.get()));
        var a=h.absolutePos(new BlockPos(3,1,3));
        for(int x=1;x<=7;x++) for(int z=1;z<=7;z++) h.setBlock(x,0,z,Blocks.WHITE_WOOL);
        h.setBlock(3,1,3,Blocks.WHITE_WOOL);
        h.setBlock(10,1,3,Blocks.RED_WOOL);
        h.setBlock(11,1,3,Blocks.BLUE_WOOL);
        click(owner,CommandStaffItem.Mode.PROTECT,h.absolutePos(new BlockPos(1,0,1)));
        click(owner,CommandStaffItem.Mode.PROTECT,h.absolutePos(new BlockPos(7,0,7)));
        click(owner,CommandStaffItem.Mode.PROTECT,a.above().east());
        click(owner,CommandStaffItem.Mode.PROTECT,a);
        h.assertTrue(!Protection.canBreak(bot,a) && !Protection.canPlace(bot,a.above()) && Protection.canUse(bot,a),"terrain permissions");
        var registries=h.getLevel().registryAccess();
        var copy=BotRegistry.load(manager.registry.save(new net.minecraft.nbt.CompoundTag(),registries),registries);
        h.assertTrue(copy.zones.blocked(bot,a),"zone lost on save");
        var dispatcher=h.getLevel().getServer().getCommands().getDispatcher();
        dispatcher.execute("npc protect 2",owner.createCommandSourceStack());
        h.assertTrue(!Protection.canPlace(bot,owner.blockPosition().above()),"radius ignored");
        dispatcher.execute("npc protect remove",owner.createCommandSourceStack());
        h.assertTrue(Protection.canPlace(bot,owner.blockPosition().above()),"radius not removed");
        dispatcher.execute("npc gather ZoneWorker wildcard minecraft:*_wool 8 2",owner.createCommandSourceStack());
        h.succeedWhen(()->{
            h.assertTrue(bot.getInventory().countItem(Items.RED_WOOL)==1 && bot.getInventory().countItem(Items.BLUE_WOOL)==1,
                "wildcard "+bot.brain.debugAction());
            h.assertTrue(h.getLevel().getBlockState(a).is(Blocks.WHITE_WOOL),"protected wool broken");
            manager.registry.zones.edit(owner,a,null);
            h.assertTrue(Protection.canBreak(bot,a),"zone removal");
            ChunkAndPlanningGameTests.releaseOwners(owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_logs",timeoutTicks=1300)
    public static void nearbyTaggedWood(GameTestHelper h) {
        if(!net.neoforged.fml.ModList.get().isLoaded("regions_unexplored")) { h.succeed(); return; }
        floor(h);
        var bot=NpcGameTests.spawn(h,4,1,4);
        bot.getInventory().clearContent();
        bot.getInventory().add(new ItemStack(Items.IRON_AXE));
        for(int x:new int[]{6,17,20}) {
            var log=x==6?BuiltInRegistries.BLOCK.get(ResourceLocation.parse("regions_unexplored:maple_log")):Blocks.OAK_LOG;
            var leaves=x==6?BuiltInRegistries.BLOCK.get(ResourceLocation.parse("regions_unexplored:maple_leaves")):Blocks.OAK_LEAVES;
            h.setBlock(x,0,4,Blocks.GRASS_BLOCK);
            for(int y=1;y<=4;y++) h.setBlock(x,y,4,log);
            for(int z=3;z<=5;z++) for(int dx=-1;dx<=1;dx++)
                h.setBlock(x+dx,5,z,leaves.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1));
        }
        var home=Order.stay(bot.blockPosition());
        bot.brain.accept(Order.craft("minecraft:stick",4,bot.blockPosition(),18,home));
        h.succeedWhen(()->{
            h.assertTrue(bot.record.order==home && bot.getInventory().countItem(Items.STICK)>=4,"wood "+bot.brain.debugAction());
            h.assertTrue(java.util.stream.IntStream.rangeClosed(1,4).anyMatch(y->h.getBlockState(new BlockPos(6,y,4)).isAir()),"near maple ignored");
            for(int x:new int[]{17,20}) for(int y=1;y<=4;y++) h.assertTrue(h.getBlockState(new BlockPos(x,y,4)).is(Blocks.OAK_LOG),"distant oak used");
            NpcGameTests.done(bot);
        });
    }
}
