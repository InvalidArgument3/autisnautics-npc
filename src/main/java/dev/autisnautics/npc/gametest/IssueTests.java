package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Gatherer;
import dev.autisnautics.npc.llm.OrderReader;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.*;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.Roster;
import dev.autisnautics.npc.sort.SortFilter.Role;
import dev.autisnautics.npc.sort.SortRegistry;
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
    /** Hired bots stay active for good: leave none behind for the tests that follow. */
    static void dismissAll(ServerPlayer... owners) {
        var manager=BotManager.get();
        for(var owner:owners) for(var record:List.copyOf(manager.botsOf(owner.getUUID()))) manager.dismiss(record);
        ChunkAndPlanningGameTests.releaseOwners(owners);
    }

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

    // #12 against gathering: a tree reaching into a protected zone loses nothing there, TreeChop or not
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_treezone",timeoutTicks=2400)
    public static void gatherLeavesProtectedTree(GameTestHelper h) {
        floor(h);
        var leaves=Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1);
        for(int x=9;x<=11;x++) for(int z=4;z<=6;z++) for(int y=4;y<=6;y++) h.setBlock(x,y,z,leaves);
        for(int y=1;y<=5;y++) h.setBlock(10,y,5,Blocks.OAK_LOG);
        for(int y=1;y<=2;y++) h.setBlock(16,y,5,Blocks.OAK_LOG);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,5,1,8);
        var manager=BotManager.get();
        var record=manager.hire(owner.getUUID(),"Owner","ZoneLogger",h.getLevel(),h.absoluteVec(new Vec3(4.5,1,5.5)),null,true);
        var bot=record.entity;
        bot.getInventory().add(new ItemStack(Items.IRON_AXE));
        // only the crown is protected: the trunk's foot is not, and chopping it would bring the crown down
        var zoneFrom=new BlockPos(8,3,3);
        var zoneTo=new BlockPos(12,8,7);
        manager.registry.zones.edit(owner,h.absolutePos(zoneFrom),h.absolutePos(zoneTo));
        var before=new HashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
        for(var at:BlockPos.betweenClosed(zoneFrom,zoneTo)) before.put(at.immutable(),h.getBlockState(at));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var order=Order.gather("minecraft:oak_log",bot.blockPosition(),18,0);
        bot.brain.accept(order);
        h.succeedWhen(()->{
            h.assertTrue(record.order!=order && bot.getInventory().countItem(Items.OAK_LOG)>=2,
                "still gathering "+bot.brain.debugAction());
            // leaves may update their distance, so compare blocks
            for(var entry:before.entrySet()) h.assertTrue(h.getBlockState(entry.getKey()).is(entry.getValue().getBlock()),
                "changed protected "+entry.getKey()+" to "+h.getBlockState(entry.getKey()));
            if(net.neoforged.fml.ModList.get().isLoaded("treechop"))
                h.assertTrue(h.getBlockState(new BlockPos(10,1,5)).is(Blocks.OAK_LOG),"felled a tree that reaches into the zone");
            manager.registry.zones.edit(owner,h.absolutePos(zoneFrom),null);
            dismissAll(owner);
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
        h.assertTrue(channels.size()>=5 && channels.stream().allMatch(NegotiableNetworkComponent::optional),"channels "+channels);
        h.assertTrue(NetworkComponentNegotiator.negotiate(List.of(),channels).success(),"server missing NPC channels rejected");
        var result=NetworkComponentNegotiator.negotiate(channels,channels);
        h.assertTrue(result.success() && result.components().size()==channels.size(),"matching channel negotiation");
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

    // #13: one NPC, all, none or a group, always only the player's own and decided on the server
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_select",timeoutTicks=200)
    public static void staffSelectMany(GameTestHelper h) {
        floor(h);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,5,1,5);
        var other=ChunkAndPlanningGameTests.mockOwner(h,8,1,5);
        var manager=BotManager.get();
        var mine=new ArrayList<BotRecord>();
        for(int i=0;i<3;i++) mine.add(manager.hire(owner.getUUID(),"Owner","Pick"+i,h.getLevel(),h.absoluteVec(new Vec3(3.5+i*2,1,3.5)),null,true));
        var theirs=manager.hire(other.getUUID(),"Other","PickOther",h.getLevel(),h.absoluteVec(new Vec3(12.5,1,3.5)),null,true);
        mine.get(1).group=2;
        mine.get(2).group=2;
        theirs.group=2;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(NpcMod.COMMAND_STAFF.get()));
        var staff=owner.getMainHandItem();
        CommandStaffItem.setMode(staff,CommandStaffItem.Mode.SELECT);
        var buf=new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(),h.getLevel().registryAccess());
        try {
            var roster=Roster.owned(owner,false);
            Roster.CODEC.encode(buf,roster);
            h.assertTrue(Roster.CODEC.decode(buf).equals(roster) && roster.bots().stream().filter(e->e.group()==2).count()==2,"roster groups "+roster);
            Roster.Bulk.CODEC.encode(buf,new Roster.Bulk(false,Roster.Bulk.ALL));
            h.assertTrue(Roster.Bulk.CODEC.decode(buf).apply(owner),"select all refused");
        } finally { buf.release(); }
        var all=mine.stream().map(r->r.id).collect(java.util.stream.Collectors.toSet());
        h.assertTrue(CommandStaffItem.selection(staff).equals(all),"all "+CommandStaffItem.selection(staff));
        h.assertTrue(new Roster.Bulk(false,2).apply(owner)
            && CommandStaffItem.selection(staff).equals(Set.of(mine.get(1).id,mine.get(2).id)),"group "+CommandStaffItem.selection(staff));
        h.assertTrue(new Roster.Bulk(false,Roster.Bulk.NONE).apply(owner) && CommandStaffItem.selection(staff).isEmpty(),"none");
        h.assertTrue(!new Roster.Bulk(false,10).apply(owner) && !new Roster.Bulk(false,-2).apply(owner)
            && !new Roster.Bulk(true,Roster.Bulk.ALL).apply(owner),"bad group or empty hand accepted");
        h.assertTrue(CommandStaffItem.mode(staff)==CommandStaffItem.Mode.SELECT,"mode changed");
        // an explicitly empty selection gives no orders to whoever stands nearby
        var order=mine.get(0).order;
        click(owner,CommandStaffItem.Mode.MOVE,h.absolutePos(new BlockPos(9,0,7)));
        h.assertTrue(mine.get(0).order==order,"empty selection broadcast");
        dismissAll(owner,other);
        h.succeed();
    }

    // #15: the staff marks containers, one rule says what NPCs may take from, and a mark goes with its container
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_marks",timeoutTicks=600)
    public static void storageMarks(GameTestHelper h) throws Exception {
        floor(h);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,5,1,5);
        var manager=BotManager.get();
        var first=manager.hire(owner.getUUID(),"Owner","MarkOne",h.getLevel(),h.absoluteVec(new Vec3(3.5,1,3.5)),null,true);
        var second=manager.hire(owner.getUUID(),"Owner","MarkTwo",h.getLevel(),h.absoluteVec(new Vec3(3.5,1,6.5)),null,true);
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(NpcMod.COMMAND_STAFF.get()));
        var staff=owner.getMainHandItem();
        var barrel=new BlockPos(6,1,5);
        h.setBlock(barrel,Blocks.BARREL);
        var pos=h.absolutePos(barrel);
        var dim=h.getLevel().dimension().location();
        CommandStaffItem.choose(staff,first.id,true);
        click(owner,CommandStaffItem.Mode.SUPPLY,pos);
        h.assertTrue(first.supplies.marked(dim,pos) && !second.supplies.marked(dim,pos),"one selected");
        CommandStaffItem.choose(staff,second.id,true);
        click(owner,CommandStaffItem.Mode.SUPPLY,pos);
        h.assertTrue(first.supplies.marked(dim,pos) && second.supplies.marked(dim,pos),"a mixed selection flipped");
        click(owner,CommandStaffItem.Mode.SUPPLY,pos);
        h.assertTrue(!first.supplies.marked(dim,pos) && !second.supplies.marked(dim,pos),"not unmarked");
        click(owner,CommandStaffItem.Mode.SUPPLY,pos);
        h.assertTrue(BotRecord.load(first.save()).supplies.marked(dim,pos),"mark lost on save");
        var outlines=dev.autisnautics.npc.bot.StaffView.boxes(manager,owner);
        h.assertTrue(outlines.size()==1 && outlines.getFirst().mark()
            && outlines.getFirst().corner().distanceTo(Vec3.atLowerCornerOf(pos))<0.01,"mark outline "+outlines);
        var buf=new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(),h.getLevel().registryAccess());
        try {
            var sent=new dev.autisnautics.npc.network.StaffViewPayload(outlines);
            dev.autisnautics.npc.network.StaffViewPayload.CODEC.encode(buf,sent);
            h.assertTrue(dev.autisnautics.npc.network.StaffViewPayload.CODEC.decode(buf).equals(sent),"outline codec");
        } finally { buf.release(); }
        // a chest nobody marked: usable as before, unless the owner limits their NPCs to marked ones
        var loose=new BlockPos(8,1,5);
        h.setBlock(loose,Blocks.CHEST);
        ((net.minecraft.world.Container)h.getBlockEntity(loose)).setItem(0,new ItemStack(Items.EMERALD,4));
        var bot=first.entity;
        var dispatcher=h.getLevel().getServer().getCommands().getDispatcher();
        dispatcher.execute("npc storage marked-only on",owner.createCommandSourceStack());
        h.assertTrue(!dev.autisnautics.npc.ai.StorageIndex.autoPull(bot)
            && dev.autisnautics.npc.ai.StorageIndex.findNearby(bot,new ItemStack(Items.EMERALD))==null,"unmarked chest used");
        var registries=h.getLevel().registryAccess();
        h.assertTrue(BotRegistry.load(manager.registry.save(new net.minecraft.nbt.CompoundTag(),registries),registries)
            .markedOnly(owner.getUUID()),"marked-only lost on save");
        dispatcher.execute("npc storage marked-only off",owner.createCommandSourceStack());
        h.assertTrue(h.absolutePos(loose).equals(dev.autisnautics.npc.ai.StorageIndex.findNearby(bot,new ItemStack(Items.EMERALD))),
            "default no longer finds a nearby chest");
        h.setBlock(barrel,Blocks.AIR);
        h.succeedWhen(()->{
            h.assertTrue(!first.supplies.marked(dim,pos) && !second.supplies.marked(dim,pos),"mark outlived its container");
            dismissAll(owner);
        });
    }

    // #12: what a tool, a fall or an explosion does counts as a terrain change too
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_guards",timeoutTicks=200)
    public static void protectedSideEffects(GameTestHelper h) {
        floor(h);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,5,1,5);
        var manager=BotManager.get();
        var bot=manager.hire(owner.getUUID(),"Owner","ZoneBlaster",h.getLevel(),h.absoluteVec(new Vec3(20.5,1,8.5)),null,true).entity;
        var level=h.getLevel();
        var field=h.absolutePos(new BlockPos(3,0,3));
        var farmland=h.absolutePos(new BlockPos(4,0,3));
        level.setBlockAndUpdate(field,Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(farmland,Blocks.FARMLAND.defaultBlockState());
        h.setBlock(5,1,3,Blocks.DIRT);
        h.setBlock(14,1,3,Blocks.DIRT);
        manager.registry.zones.edit(owner,h.absolutePos(new BlockPos(1,0,1)),h.absolutePos(new BlockPos(8,3,8)));
        for(int x:new int[]{5,14}) {
            var at=h.absoluteVec(new Vec3(x+1.5,1.5,3.5));
            level.explode(bot,at.x,at.y,at.z,3,net.minecraft.world.level.Level.ExplosionInteraction.TNT);
        }
        h.assertTrue(h.getBlockState(new BlockPos(5,1,3)).is(Blocks.DIRT),"explosion changed a protected boundary");
        h.assertTrue(h.getBlockState(new BlockPos(14,1,3)).isAir(),"explosion outside did nothing");
        h.assertTrue(!net.neoforged.neoforge.common.CommonHooks.onFarmlandTrample(level,farmland,Blocks.DIRT.defaultBlockState(),4,bot),
            "trample allowed");
        var till=new UseOnContext(bot,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(field),Direction.UP,field,false));
        h.assertTrue(net.neoforged.neoforge.event.EventHooks.onToolUse(level.getBlockState(field),till,
            net.neoforged.neoforge.common.ItemAbilities.HOE_TILL,false)==null,"tilling allowed");
        h.assertTrue(dev.autisnautics.npc.bot.StaffView.boxes(manager,owner).stream().anyMatch(b->!b.mark()),"no boundary outline");
        manager.registry.zones.edit(owner,field,null);
        dismissAll(owner);
        h.succeed();
    }

    // #9: a claim that blocks NPCs keeps other players' bots out and idle; the claim owner's stay as before
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_claim",timeoutTicks=900)
    public static void claimBlocksNpcs(GameTestHelper h) throws Exception {
        floor(h);
        int edge=5;
        while(h.absolutePos(new BlockPos(edge,1,4)).getX()>>4==h.absolutePos(new BlockPos(edge-1,1,4)).getX()>>4) edge++;
        int border=edge, chunk=h.absolutePos(new BlockPos(edge,1,4)).getX()>>4;
        // only over this arena: other tests share the level
        var area=net.minecraft.world.level.levelgen.structure.BoundingBox.fromCorners(
            h.absolutePos(new BlockPos(border,0,0)),h.absolutePos(new BlockPos(23,7,10)));
        var landlord=ChunkAndPlanningGameTests.mockOwner(h,border+1,1,8);
        var stranger=ChunkAndPlanningGameTests.mockOwner(h,border+1,1,7);
        var manager=BotManager.get();
        var claim=new dev.autisnautics.npc.compat.LandClaims.Claim(landlord.getUUID(),-1);
        var installed=dev.autisnautics.npc.compat.LandClaims.install(new dev.autisnautics.npc.compat.LandClaims.Provider() {
            public dev.autisnautics.npc.compat.LandClaims.Claim at(net.minecraft.server.level.ServerLevel level,int x,int z) {
                return level==h.getLevel() && x>=chunk && x<=area.maxX()>>4 && z>=area.minZ()>>4 && z<=area.maxZ()>>4 ? claim : null;
            }
            public boolean partyManages(ServerPlayer player,dev.autisnautics.npc.compat.LandClaims.Claim c) { return false; }
        });
        var intruder=manager.hire(stranger.getUUID(),"Stranger","Intruder",h.getLevel(),h.absoluteVec(new Vec3(border-3.5,1,3.5)),null,true).entity;
        var resident=manager.hire(landlord.getUUID(),"Landlord","Resident",h.getLevel(),h.absoluteVec(new Vec3(border-3.5,1,6.5)),null,true).entity;
        var inside=h.absolutePos(new BlockPos(border+1,0,4));
        h.assertTrue(Protection.canBreak(intruder,inside),"default changed");
        var dispatcher=h.getLevel().getServer().getCommands().getDispatcher();
        dispatcher.execute("npc claim npcs block",stranger.createCommandSourceStack());
        h.assertTrue(!manager.registry.npcsBlocked(claim),"a stranger changed the claim");
        dispatcher.execute("npc claim npcs block",landlord.createCommandSourceStack());
        h.assertTrue(manager.registry.npcsBlocked(claim),"the owner could not block");
        var registries=h.getLevel().registryAccess();
        h.assertTrue(BotRegistry.load(manager.registry.save(new net.minecraft.nbt.CompoundTag(),registries),registries).npcsBlocked(claim),
            "setting lost on save");
        h.assertTrue(!Protection.canBreak(intruder,inside) && !Protection.canPlace(intruder,inside.above())
            && !Protection.canUse(intruder,inside) && !Protection.canAttack(intruder,landlord),"stranger's bot may act");
        h.assertTrue(Protection.canBreak(resident,inside) && Protection.canUse(resident,inside),"owner's own bot barred");
        h.assertTrue(Protection.canBreak(intruder,h.absolutePos(new BlockPos(border-2,0,4))),"barred outside the claim");
        var goal=h.absolutePos(new BlockPos(border+1,1,4));
        intruder.brain.accept(Order.goTo(goal));
        resident.brain.accept(Order.goTo(goal.south(2)));
        boolean[] entered={false};
        h.onEachTick(()->{
            if(h.getTick()<300 && intruder.blockPosition().getX()>>4>=chunk) entered[0]=true;
        });
        h.runAtTickTime(300,()->{
            h.assertTrue(!entered[0],"walked into a blocking claim");
            h.assertTrue(resident.blockPosition().getX()>>4>=chunk,"owner's bot kept out "+resident.brain.debugAction());
            intruder.brain.accept(Order.stay(intruder.blockPosition()));
            var there=h.absoluteVec(new Vec3(border+1.5,1,2.5));
            var before=intruder.position();
            intruder.teleportTo(there.x,there.y,there.z); // any way in that is not the pathfinder
            h.runAfterDelay(2,()->{
                h.assertTrue(intruder.position().distanceTo(before)<1.5,"not sent back "+intruder.position());
                // already inside when the claim starts blocking: left alone, and able to walk out
                manager.registry.setNpcsBlocked(claim,false);
                intruder.teleportTo(there.x,there.y,there.z);
                h.runAfterDelay(2,()->{
                    manager.registry.setNpcsBlocked(claim,true);
                    h.runAfterDelay(5,()->{
                        h.assertTrue(intruder.blockPosition().getX()>>4>=chunk,"thrown out of the claim it was in");
                        intruder.brain.accept(Order.goTo(h.absolutePos(new BlockPos(border-3,1,3))));
                        h.succeedWhen(()->{
                            h.assertTrue(intruder.blockPosition().getX()>>4<chunk,"cannot walk out "+intruder.brain.debugAction());
                            manager.registry.setNpcsBlocked(claim,false);
                            dev.autisnautics.npc.compat.LandClaims.install(installed);
                            dismissAll(landlord,stranger);
                        });
                    });
                });
            });
        });
    }

    private static void yard(GameTestHelper h) {
        for(int x=0;x<24;x++) for(int z=0;z<24;z++) {
            h.setBlock(x,0,z,Blocks.STONE);
            for(int y=1;y<=5;y++) h.setBlock(x,y,z,Blocks.AIR);
        }
    }

    private static net.minecraft.world.Container sortChest(GameTestHelper h,ServerPlayer owner,int x,int z,Role role,String... rules) {
        var at=new BlockPos(x,1,z);
        h.setBlock(at,Blocks.CHEST);
        SortRegistry.get(h.getLevel()).put(h.getLevel().dimension().location().toString(),h.absolutePos(at),
            owner.getUUID(),role,List.of(rules),true);
        return h.getBlockEntity(at);
    }

    private static void endSorting(GameTestHelper h,ServerPlayer owner) {
        var registry=SortRegistry.get(h.getLevel());
        var dim=h.getLevel().dimension().location().toString();
        for(var entry:registry.forOwner(owner.getUUID(),dim)) registry.remove(dim,BlockPos.of(entry.posLong()));
        dismissAll(owner);
    }

    // #9 and #15 against the sort job: a blocking claim is respected, marks and sort settings leave each other alone
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_sort_claim",timeoutTicks=2400)
    public static void sortHonoursClaimBlock(GameTestHelper h) {
        yard(h);
        int edge=8;
        while(h.absolutePos(new BlockPos(edge,1,4)).getX()>>4==h.absolutePos(new BlockPos(edge-1,1,4)).getX()>>4) edge++;
        int chunk=h.absolutePos(new BlockPos(edge,1,4)).getX()>>4;
        var area=net.minecraft.world.level.levelgen.structure.BoundingBox.fromCorners(
            h.absolutePos(new BlockPos(edge,0,0)),h.absolutePos(new BlockPos(23,7,23)));
        var owner=ChunkAndPlanningGameTests.mockOwner(h,3,1,6);
        var claim=new dev.autisnautics.npc.compat.LandClaims.Claim(UUID.randomUUID(),-1);
        var installed=dev.autisnautics.npc.compat.LandClaims.install(new dev.autisnautics.npc.compat.LandClaims.Provider() {
            public dev.autisnautics.npc.compat.LandClaims.Claim at(net.minecraft.server.level.ServerLevel level,int x,int z) {
                return level==h.getLevel() && x>=chunk && x<=area.maxX()>>4 && z>=area.minZ()>>4 && z<=area.maxZ()>>4 ? claim : null;
            }
            public boolean partyManages(ServerPlayer player,dev.autisnautics.npc.compat.LandClaims.Claim c) { return false; }
        });
        // the claimed chests sit just over the border, within reach of a bot standing outside
        var inbox=sortChest(h,owner,edge-4,3,Role.INBOX);
        var claimed=sortChest(h,owner,edge,3,Role.FILTERED,"apple");
        var overflow=sortChest(h,owner,edge-4,12,Role.OVERFLOW);
        var claimedInbox=sortChest(h,owner,edge,8,Role.INBOX);
        inbox.setItem(0,new ItemStack(Items.APPLE,10));
        claimedInbox.setItem(0,new ItemStack(Items.DIAMOND,4));
        var manager=BotManager.get();
        var record=manager.hire(owner.getUUID(),"Owner","SortClaim",h.getLevel(),
            h.absoluteVec(new Vec3(edge-2.5,1,5.5)),null,true);
        var dim=h.getLevel().dimension().location();
        var claimedPos=h.absolutePos(new BlockPos(edge,1,3));
        var settings=SortRegistry.get(h.getLevel()).get(dim.toString(),claimedPos);
        manager.registry.setNpcsBlocked(claim,true);
        h.assertTrue(manager.sort(record),"no inbox");
        h.startSequence()
            .thenWaitUntil(()->h.assertTrue(record.order.type!=Order.Type.SORT,"still sorting "+record.entity.brain.debugAction()))
            .thenExecute(()->{
                h.assertTrue(claimed.countItem(Items.APPLE)==0,"filled a chest in a blocking claim");
                h.assertTrue(claimedInbox.countItem(Items.DIAMOND)==4,"emptied a chest in a blocking claim");
                h.assertTrue(overflow.countItem(Items.APPLE)==10,"no fallback "+overflow.countItem(Items.APPLE));
                manager.registry.setNpcsBlocked(claim,false);
                manager.registry.setMarkedOnly(owner.getUUID(),true);
                record.supplies.mark(h.getLevel(),claimedPos,true);
                inbox.setItem(0,new ItemStack(Items.APPLE,5));
                h.assertTrue(manager.sort(record),"no inbox");
            })
            .thenWaitUntil(()->h.assertTrue(record.order.type!=Order.Type.SORT,"still sorting "+record.entity.brain.debugAction()))
            .thenExecute(()->{
                h.assertTrue(claimed.countItem(Items.APPLE)==5 && overflow.countItem(Items.DIAMOND)==4,
                    "allowed claim or marked-only stopped the sort");
                h.assertTrue(record.supplies.marked(dim,claimedPos),"sorting dropped the mark");
                h.assertTrue(settings!=null && settings.equals(SortRegistry.get(h.getLevel()).get(dim.toString(),claimedPos)),
                    "marking or sorting changed the sort settings");
                manager.registry.setMarkedOnly(owner.getUUID(),false);
                dev.autisnautics.npc.compat.LandClaims.install(installed);
                endSorting(h,owner);
            })
            .thenSucceed();
    }

    // #12 against the sort job: it does not dig its way to a container inside a protected zone
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="npc_issues_sort_zone",timeoutTicks=2400)
    public static void sortHonoursProtectedZone(GameTestHelper h) {
        yard(h);
        var wall=new ArrayList<BlockPos>();
        for(int x=12;x<=22;x++) for(int z=6;z<=18;z++) for(int y=1;y<=4;y++)
            if(x==12 || x==22 || z==6 || z==18) wall.add(new BlockPos(x,y,z));
        for(var at:wall) h.setBlock(at,Blocks.DIRT);
        var owner=ChunkAndPlanningGameTests.mockOwner(h,3,1,6);
        var inbox=sortChest(h,owner,4,12,Role.INBOX);
        var walledIn=sortChest(h,owner,17,12,Role.FILTERED,"apple");
        inbox.setItem(0,new ItemStack(Items.APPLE,8));
        var manager=BotManager.get();
        var record=manager.hire(owner.getUUID(),"Owner","SortZone",h.getLevel(),h.absoluteVec(new Vec3(6.5,1,12.5)),null,true);
        var corner=h.absolutePos(new BlockPos(0,0,0));
        manager.registry.zones.edit(owner,corner,h.absolutePos(new BlockPos(23,5,23)));
        h.assertTrue(!Protection.canBreak(record.entity,h.absolutePos(wall.getFirst())),"no zone");
        h.assertTrue(manager.sort(record),"no inbox");
        h.startSequence()
            .thenWaitUntil(()->h.assertTrue(record.order.type!=Order.Type.SORT,"still sorting "+record.entity.brain.debugAction()))
            .thenExecute(()->{
                h.assertTrue(wall.stream().allMatch(at->h.getBlockState(at).is(Blocks.DIRT)),"dug into a protected zone");
                h.assertTrue(walledIn.countItem(Items.APPLE)==0 && inbox.countItem(Items.APPLE)+record.entity.getInventory()
                    .countItem(Items.APPLE)==8,"apples lost");
                // the same job without the zone gets through, so the zone is what stopped it
                manager.registry.zones.edit(owner,corner,null);
                h.assertTrue(manager.sort(record),"no inbox");
            })
            .thenWaitUntil(()->h.assertTrue(walledIn.countItem(Items.APPLE)==8,"not delivered "+record.entity.brain.debugAction()))
            .thenExecute(()->endSorting(h,owner))
            .thenSucceed();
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
