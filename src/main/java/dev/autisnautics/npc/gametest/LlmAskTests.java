package dev.autisnautics.npc.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.llm.LlmClient;
import dev.autisnautics.npc.llm.LlmService;
import dev.autisnautics.npc.llm.Request;
import dev.autisnautics.npc.llm.TrialScene;
import dev.autisnautics.npc.network.LlmAdmin;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/** Talking to a bot (L3) with a fake client: no network. */
@PrefixGameTestTemplate(false)
public final class LlmAskTests {

    private static final class Fake implements LlmClient {
        final AtomicInteger calls = new AtomicInteger();
        volatile JsonObject answer;
        volatile long delayMillis;
        volatile boolean finished;

        @Override
        public CompletableFuture<JsonObject> ask(Request request) {
            calls.incrementAndGet();
            if (delayMillis > 0) {
                return CompletableFuture.supplyAsync(() -> {
                    try { Thread.sleep(delayMillis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    finished = true;
                    return answer;
                });
            }
            finished = true;
            return CompletableFuture.completedFuture(answer);
        }
    }

    private static JsonObject answer(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static boolean postChat(ServerPlayer player,String text){
        var event=new net.neoforged.neoforge.event.ServerChatEvent(player,text,net.minecraft.network.chat.Component.literal(text));
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(event);
        return event.isCanceled();
    }

    private static ServerPlayer player(GameTestHelper h) {return player(h,false);}
    private static ServerPlayer player(GameTestHelper h,boolean admin) {
        return player(h,admin,java.util.UUID.randomUUID());
    }
    private static ServerPlayer player(GameTestHelper h,boolean admin,java.util.UUID id){
        var server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(id, "test-mock-player");
        ClientInformation info = ClientInformation.createDefault();
        ServerPlayer p = new ServerPlayer(server, h.getLevel(), profile, info) {
            @Override public boolean hasPermissions(int level) {return admin && level<=2;}
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return true; }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        server.getPlayerList().placeNewPlayer(connection, p,
            new CommonListenerCookie(profile, 0, info, false, ConnectionType.NEOFORGE));
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 4.5));
        p.teleportTo(at.x, at.y, at.z);
        p.setOnGround(true);
        return p;
    }

    private static BotPlayer bot(GameTestHelper h, ServerPlayer asker, String name) {
        for (int x = 0; x <= 16; x++)
            for (int z = 0; z <= 10; z++)
                h.setBlock(x, 0, z, Blocks.STONE);
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 4.5));
        var r = BotManager.get().hire(asker.getUUID(), "gametest", name, h.getLevel(), at, null, true);
        if (r.entity == null) throw new IllegalStateException("bot did not spawn");
        return r.entity;
    }

    private static void cleanup(GameTestHelper h, BotPlayer bot, ServerPlayer... players) {
        LlmService.installClient(null);
        LlmService.stop();
        for (ServerPlayer p : players) h.getLevel().getServer().getPlayerList().remove(p);
        NpcGameTests.done(bot);
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 600, batch = "npc_llm_ask")
    public static void orderArrives(GameTestHelper h) {
        ServerPlayer asker = player(h);
        BotPlayer bot = bot(h, asker, "ChattyA");
        bot.record.llmMode = true;
        h.assertTrue(dev.autisnautics.npc.bot.BotRecord.load(bot.record.save()).llmMode, "llm mode not saved");
        Fake fake = new Fake();
        fake.answer = answer("{\"action\":\"guard\",\"radius\":3}");
        LlmService.installClient(fake);
        var event=new net.neoforged.neoforge.event.ServerChatEvent(asker,"!@chattya guard me",net.minecraft.network.chat.Component.literal("!@chattya guard me"));
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(event);
        h.assertTrue(event.isCanceled() && fake.calls.get()==1,"Global mention missed or duplicated");
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order.type == Order.Type.GUARD && bot.record.order.radius == 3,
                "order is " + bot.record.order.describe().getString());
            cleanup(h, bot, asker);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 600, batch = "npc_llm_stranger")
    public static void strangersWordsDoNothing(GameTestHelper h) {
        ServerPlayer asker = player(h);
        ServerPlayer stranger = player(h);
        BotPlayer bot = bot(h, asker, "ChattyB");
        Fake fake = new Fake();
        fake.answer = answer("{\"action\":\"guard\",\"radius\":3}");
        LlmService.installClient(fake);
        BotManager.chat(asker, "@ChattyB guard me"); // script mode: ignored
        bot.record.llmMode = true;
        BotManager.chat(stranger, "@ChattyB guard me"); // not the owner: ignored
        h.runAfterDelay(40, () -> {
            h.assertTrue(fake.calls.get() == 0, "fake was asked " + fake.calls.get() + " times");
            h.assertTrue(bot.record.order.type == Order.Type.FOLLOW, "order changed: " + bot.record.order.describe().getString());
            cleanup(h, bot, asker, stranger);
            h.succeed();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 2000, batch = "npc_llm_gone")
    public static void ownerLeavingDoesNoHarm(GameTestHelper h) {
        ServerPlayer asker = player(h);
        BotPlayer bot = bot(h, asker, "ChattyC");
        bot.record.llmMode = true;
        Fake fake = new Fake();
        fake.answer = answer("{\"action\":\"guard\",\"radius\":3}");
        fake.delayMillis = 150;
        LlmService.installClient(fake);
        BotManager.chat(asker, "@ChattyC guard me");
        h.getLevel().getServer().getPlayerList().remove(asker); // leaves before the answer comes back
        h.succeedWhen(() -> {
            h.assertTrue(fake.finished, "answer never came back");
            h.assertTrue(bot.record.order.type != Order.Type.GUARD, "order applied for a departed owner");
            cleanup(h, bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 3000, batch = "npc_llm_stuck")
    public static void failedGatherAsksOnce(GameTestHelper h) {
        ServerPlayer asker = player(h);
        BotPlayer bot = bot(h, asker, "ChattyE");
        bot.record.llmMode = true;
        bot.brain.stuckAskIntervalTicks = 0;
        Fake fake = new Fake();
        fake.answer = answer("{\"action\":\"guard\",\"radius\":2}");
        LlmService.installClient(fake);
        bot.brain.accept(Order.gather("minecraft:diamond_block", bot.blockPosition().immutable(), 4, 1));
        h.succeedWhen(() -> {
            h.assertTrue(fake.calls.get() == 1, "asked " + fake.calls.get() + " times");
            h.assertTrue(bot.record.order.type == Order.Type.GUARD, "order is " + bot.record.order.describe().getString());
            cleanup(h, bot, asker);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 6000, batch = "npc_llm_stuck2")
    public static void sameFailingOrderTwiceThenNoMore(GameTestHelper h) {
        ServerPlayer asker = player(h);
        BotPlayer bot = bot(h, asker, "ChattyF");
        bot.record.llmMode = true;
        bot.brain.stuckAskIntervalTicks = 0;
        Fake fake = new Fake();
        fake.answer = answer("{\"action\":\"gather\",\"block\":\"minecraft:diamond_block\",\"count\":1,\"radius\":4}");
        LlmService.installClient(fake);
        bot.brain.accept(Order.gather("minecraft:diamond_block", bot.blockPosition().immutable(), 4, 1));
        h.succeedWhen(() -> {
            h.assertTrue(fake.calls.get() == 2, "asked " + fake.calls.get() + " times");
            h.assertTrue(bot.record.order.type == Order.Type.FOLLOW, "order is " + bot.record.order.describe().getString());
            h.runAfterDelay(60, () -> {
                h.assertTrue(fake.calls.get() == 2, "asked again after two failures: " + fake.calls.get());
                cleanup(h, bot, asker);
                h.succeed();
            });
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 600, batch = "npc_llm_mode")
    public static void modeCommandAndServiceDown(GameTestHelper h) throws Exception {
        ServerPlayer asker = player(h);
        BotPlayer bot = bot(h, asker, "ChattyD");
        LlmService.installClient(null);
        LlmService.stop();
        var source = asker.createCommandSourceStack().withPermission(2);
        int on = h.getLevel().getServer().getCommands().getDispatcher().execute("npc mode ChattyD llm", source);
        h.assertTrue(on == 1 && bot.record.llmMode, "mode llm did not stick");
        h.assertTrue(BotManager.get().ask(bot, asker, "guard me") == BotManager.AskResult.DOWN, "service down not reported");
        int off = h.getLevel().getServer().getCommands().getDispatcher().execute("npc mode ChattyD script", source);
        h.assertTrue(off == 1 && !bot.record.llmMode, "mode script did not stick");
        cleanup(h, bot, asker);
        h.succeed();
    }
    private static JsonObject makePlan(BotPlayer b,boolean broken) {
        var p=b.blockPosition().east(3);
        return answer("""
            {"action":"plan","skill":"table","goal":{"item":"minecraft:crafting_table","count":1},
            "steps":[{"action":"goto","x":%d,"y":%d,"z":%d},
            {"action":"craft","item":"minecraft:crafting_table","count":1,
            "unless_have":{"item":"minecraft:oak_planks","count":%d}}]}
            """.formatted(p.getX(),p.getY(),p.getZ(),broken?1:60));
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_learn")
    public static void learnAndShare(GameTestHelper h) {
        var owner=player(h);
        var a=bot(h,owner,"Tutor");
        a.record.llmMode=true;
        var start=a.blockPosition();
        var good=makePlan(a,false);
        var bad=makePlan(a,true);
        var plank=net.minecraft.world.item.Items.OAK_PLANKS;
        var table=net.minecraft.world.item.Items.CRAFTING_TABLE;
        a.getInventory().add(new net.minecraft.world.item.ItemStack(plank,12));
        AtomicInteger calls=new AtomicInteger();
        LlmService.installClient(q->{
            int n=calls.incrementAndGet();
            if(n==2) h.assertTrue(q.recentMessages().getLast().contains("Measured target unmet"),"no feedback");
            return CompletableFuture.completedFuture(n==1?bad:good);
        });
        BotManager.get().ask(a,owner,"make a table");
        h.startSequence().thenWaitUntil(()->h.assertTrue(a.getInventory().countItem(table)==1 && a.record.order.type==Order.Type.STAY,
            a.brain.debugAction()+" "+a.record.skills.last()))
        .thenExecute(()->{
            h.assertTrue(calls.get()==2 && a.blockPosition().closerThan(start.east(3),2) && a.record.skills.get("table")==null,"early promotion");
            BotManager.get().ask(a,owner,"make another");
        }).thenWaitUntil(()->h.assertTrue(a.record.skills.get("table")!=null,a.record.skills.last()))
        .thenExecute(()->{
            var saved=dev.autisnautics.npc.bot.BotRecord.load(a.record.save());
            h.assertTrue(saved.skills.get("table").get("wins").getAsInt()==2,"lost experience");
            LlmService.installClient(null);
            var b=bot(h,owner,"Learner");
            b.record.llmMode=true;
            b.getInventory().add(new net.minecraft.world.item.ItemStack(plank,4));
            h.assertTrue(a.brain.behavior.command(owner,"share table Learner").startsWith("Shared"),"share failed");
            NpcGameTests.done(a);
            b.brain.behavior.command(owner,"run table");
            h.succeedWhen(()->{
                h.assertTrue(b.getInventory().countItem(table)==1 && b.record.order.type==Order.Type.STAY && calls.get()==3,b.brain.debugAction());
                cleanup(h,b,owner);
            });
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=120,batch="npc_stale")
    public static void rejectStalePlan(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"TestLate");
        b.record.llmMode=true;
        var invalid=makePlan(b,false);
        invalid.getAsJsonArray("steps").get(1).getAsJsonObject().addProperty("action","execute");
        var old=b.record.order;
        b.brain.behavior.proposed(invalid,owner,"unsafe");
        h.assertTrue(b.record.order==old,"partial action");
        var pending=new CompletableFuture<JsonObject>();
        LlmService.installClient(q->pending);
        BotManager.get().ask(b,owner,"make a table");
        var stay=Order.stay(b.blockPosition());
        b.brain.accept(stay);
        pending.complete(makePlan(b,false));
        h.runAfterDelay(15,()->{
            h.assertTrue(b.record.order==stay,"stale reply");
            cleanup(h,b,owner); h.succeed();
        });
    }

    private static boolean astra() { return "true".equals(System.getenv("NPC_ASTRA_TEST")); }

    private static LlmClient astraClient() {
        return new dev.autisnautics.npc.llm.AnthropicClient(LlmService.ASTRA_URL,
            LlmService.ASTRA,LlmService.bridgeKey(),new dev.autisnautics.npc.llm.LlmBudget(200000,6,4));
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=5000,batch="npc_local_model")
    public static void localModelPlan(GameTestHelper h) {
        boolean ember="true".equals(System.getenv("NPC_EMBER_TEST"));
        if(!astra() && !ember && !"true".equals(System.getenv("NPC_LOCAL_MODEL_TEST"))) { h.succeed(); return; }
        var owner=player(h);
        var bot=bot(h,owner,"LocalAgent");
        bot.record.llmMode=true;
        bot.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS,4));
        var client=astra() ? astraClient() : new dev.autisnautics.npc.llm.AnthropicClient(
            ember?LlmService.OPENROUTER:"http://127.0.0.1:19127/v1/chat/completions",
            ember?LlmService.EMBER:"local",ember?LlmService.openRouterKey():"",
            new dev.autisnautics.npc.llm.LlmBudget(16000,6,4));
        LlmService.installClient(q->client.ask(q).thenApply(result->{
            System.out.println((astra()?"NPC_ASTRA_TEST ":ember?"NPC_EMBER_TEST ":"NPC_LOCAL_MODEL_TEST ")+result);
            return result;
        }));
        BotManager.get().ask(bot,owner,"Create a plan named table. My goal is 1 minecraft:crafting_table. First goto x="
            +(bot.getBlockX()+3)+" y="+bot.getBlockY()+" z="+bot.getBlockZ()+", then craft one minecraft:crafting_table using existing planks.");
        h.succeedWhen(()->{
            h.assertTrue(bot.getInventory().countItem(net.minecraft.world.item.Items.CRAFTING_TABLE)==1 &&
                bot.record.skills.last().contains("\"success\":true"),bot.brain.debugAction()+" "+bot.record.skills.last());
            cleanup(h,bot,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=800,batch="npc_surplus")
    public static void recipeSurplus(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Sticks");
        b.record.llmMode=true;
        var sticks=net.minecraft.world.item.Items.STICK;
        b.getInventory().add(new net.minecraft.world.item.ItemStack(sticks,6));
        b.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS,8));
        b.brain.behavior.proposed(answer("""
            {"action":"plan","skill":"sticks","goal":{"item":"minecraft:stick","count":3},
             "steps":[{"action":"craft","item":"minecraft:stick","count":2},
                      {"action":"craft","item":"minecraft:stick","count":1}]}
            """),owner,"make three more sticks");
        h.succeedWhen(()->{
            String result=b.record.skills.last();
            h.assertTrue(b.getInventory().countItem(sticks)==10 && result.contains("\"netGain\":4")
                && result.contains("\"surplus\":1"),result+" stock "+b.getInventory().countItem(sticks));
            cleanup(h,b,owner);
        });
    }

    private static BotPlayer worker(GameTestHelper h, ServerPlayer owner, String name) {
        var b=bot(h,owner,name);
        b.record.group=1;
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        b.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS,16));
        return b;
    }

    private static int sticks(BotPlayer b) {
        return b.getInventory().countItem(net.minecraft.world.item.Items.STICK);
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=3000,batch="npc_team_ember")
    public static void emberTeam(GameTestHelper h) {
        var owner=player(h);
        var a=worker(h,owner,"AmberA");
        var b=worker(h,owner,"AmberB");
        a.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK,3));
        var calls=new AtomicInteger();
        var fake=new Fake();
        fake.answer=answer("{\"action\":\"teamacquire\",\"item\":\"minecraft:stick\",\"count\":16,\"batch\":8}");
        boolean live=astra() || "true".equals(System.getenv("NPC_EMBER_TEST"));
        LlmClient client=astra() ? astraClient() : live ? new dev.autisnautics.npc.llm.AnthropicClient(LlmService.OPENROUTER,
            LlmService.EMBER,LlmService.openRouterKey(),new dev.autisnautics.npc.llm.LlmBudget(16000,6,4)) : fake;
        LlmService.installClient(q->{
            calls.incrementAndGet();
            return client.ask(q).thenApply(result->{
                System.out.println("NPC_TEAM_PLAN live="+live+" "+result);
                return result;
            });
        });
        owner.server.getCommands().performPrefixedCommand(owner.createCommandSourceStack().withPermission(0),
            "npc teamask g1 \"Make 16 sticks altogether in batches of 8 sticks.\"");
        h.assertTrue(calls.get()==1,"team command did not request one plan");
        h.succeedWhen(()->{
            h.assertTrue(a.record.team==null && b.record.team==null && sticks(a)==11 && sticks(b)==8,
                "inventory "+sticks(a)+"/"+sticks(b));
            h.assertTrue(calls.get()==1,"unexpected inference");
            System.out.println("NPC_TEAM_RESULT net="+(sticks(a)+sticks(b)-3)+" requests="+calls.get());
            NpcGameTests.done(b);
            cleanup(h,a,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=900,batch="npc_team_interrupt")
    public static void teamInterrupt(GameTestHelper h) {
        var owner=player(h);
        var a=worker(h,owner,"InterruptA");
        var b=worker(h,owner,"InterruptB");
        var fake=new Fake();
        LlmService.installClient(fake);
        owner.server.getCommands().performPrefixedCommand(owner.createCommandSourceStack().withPermission(0),
            "npc teamacquire g1 minecraft:stick 16");
        var goal=a.record.team;
        h.assertTrue(goal!=null && goal==b.record.team,"missing goal");
        a.brain.tick(1);
        b.brain.tick(1);
        h.assertTrue(a.record.order.count==8 && b.record.order.count==8,"expected two reservations");
        a.brain.accept(Order.stay(a.blockPosition()));
        h.succeedWhen(()->{
            h.assertTrue(goal.remaining()==0 && b.record.team==null && sticks(b)==16 && sticks(a)==0,
                "remaining "+goal.remaining()+" actual "+sticks(b));
            h.assertTrue(fake.calls.get()==0,"team retried with a model");
            System.out.println("NPC_INTERRUPT_RESULT net="+sticks(b)+" requests="+fake.calls.get());
            NpcGameTests.done(b);
            cleanup(h,a,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=400,batch="npc_team_reject")
    public static void teamReject(GameTestHelper h) {
        var owner=player(h);
        var a=worker(h,owner,"RejectA");
        var b=worker(h,owner,"RejectB");
        var members=java.util.List.of(a.record,b.record);
        var fake=new Fake();
        LlmService.installClient(fake);
        fake.answer=answer("{\"action\":\"teamacquire\",\"item\":\"minecraft:stick\",\"count\":16}");
        h.assertTrue(BotManager.get().askTeam(members,owner,"make sticks"),"not submitted");
        b.brain.accept(Order.stay(b.blockPosition()));
        h.runAfterDelay(6,()->{
            h.assertTrue(a.record.team==null && b.record.team==null,"stale team started");
            fake.answer=answer("{\"action\":\"teamacquire\",\"item\":\"minecraft:stick\",\"count\":2.5}");
            h.assertTrue(BotManager.get().askTeam(members,owner,"make sticks"),"pending ticket stuck");
        });
        h.runAfterDelay(12,()->{
            h.assertTrue(a.brain.availableForTeam() && b.brain.availableForTeam() && sticks(a)+sticks(b)==0,"invalid team started");
            b.record.llmMode=false;
            h.assertTrue(!BotManager.get().askTeam(members,owner,"more") && fake.calls.get()==2,"mode ignored");
            NpcGameTests.done(b);
            cleanup(h,a,owner);
            h.succeed();
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=3000,batch="npc_pool_delivery")
    public static void poolDelivery(GameTestHelper h) {
        var owner=player(h);
        var a=worker(h,owner,"PoolA");
        var b=worker(h,owner,"PoolB");
        a.getInventory().clearContent();
        b.getInventory().clearContent();
        a.getInventory().add(new ItemStack(Items.OAK_PLANKS,8));
        a.getInventory().add(new ItemStack(Items.STICK,3));
        var start=h.absoluteVec(new Vec3(2.5,1,4.5));
        b.teleportTo(start.x,start.y,start.z);
        b.brain.accept(Order.stay(b.blockPosition()));
        var pos=new BlockPos(11,1,5);
        h.setBlock(pos,Blocks.BARREL);
        var barrel=(net.minecraft.world.Container)h.getBlockEntity(pos);
        var calls=new AtomicInteger();
        var fake=new Fake();
        fake.answer=answer("{\"action\":\"teamacquire\",\"item\":\"minecraft:stick\",\"count\":16,\"batch\":8}");
        boolean live=astra() || "true".equals(System.getenv("NPC_EMBER_TEST"));
        LlmClient client=astra() ? astraClient() : live ? new dev.autisnautics.npc.llm.AnthropicClient(LlmService.OPENROUTER,
            LlmService.EMBER,LlmService.openRouterKey(),new dev.autisnautics.npc.llm.LlmBudget(16000,6,4)) : fake;
        LlmService.installClient(q->{
            calls.incrementAndGet();
            return client.ask(q).thenApply(result->{
                System.out.println("NPC_POOL_PLAN live="+live+" "+result);
                return result;
            });
        });
        owner.server.getCommands().performPrefixedCommand(owner.createCommandSourceStack().withPermission(0),
            "npc teamask g1 \"Make 16 sticks altogether in batches of 8 sticks.\" deliver "+h.absolutePos(pos).toShortString().replace(",",""));
        h.assertTrue(calls.get()==1,"teamask delivery command failed");
        boolean[] made={false,false};
        h.onEachTick(()->{
            made[0]|=sticks(a)>=11;
            made[1]|=sticks(b)>=8;
        });
        h.succeedWhen(()->{
            h.assertTrue(a.record.team==null && b.record.team==null && barrel.countItem(Items.STICK)==16,
                "barrel="+barrel.countItem(Items.STICK)+" "+a.brain.debugAction()+" / "+b.brain.debugAction());
            h.assertTrue(made[0] && made[1] && sticks(a)==3 && sticks(b)==0 && calls.get()==1,"wrong allocations");
            h.assertTrue(a.getInventory().countItem(Items.OAK_PLANKS)+b.getInventory().countItem(Items.OAK_PLANKS)==0,"planks duplicated");
            System.out.println("NPC_POOL_RESULT both crafted, barrel=16, original=3, requests="+calls.get());
            NpcGameTests.done(b);
            cleanup(h,a,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=900,batch="npc_pool_blocked")
    public static void blockedPort(GameTestHelper h) {
        var owner=player(h);
        var a=worker(h,owner,"PortA");
        var pos=new BlockPos(10,1,5);
        h.setBlock(pos,Blocks.BARREL);
        var barrel=(net.minecraft.world.Container)h.getBlockEntity(pos);
        for (int i=0;i<barrel.getContainerSize();i++) barrel.setItem(i,new ItemStack(Items.STONE,64));
        barrel.setItem(0,new ItemStack(Items.STICK,62));
        var fake=new Fake();
        LlmService.installClient(fake);
        owner.server.getCommands().performPrefixedCommand(owner.createCommandSourceStack().withPermission(0),
            "npc teamacquire g1 minecraft:stick 8 deliver "+h.absolutePos(pos).toShortString().replace(",",""));
        var team=a.record.team;
        h.assertTrue(team!=null,"teamacquire delivery command failed");
        h.succeedWhen(()->{
            h.assertTrue(a.record.team==null && team.missed()==6 && barrel.countItem(Items.STICK)==64 && sticks(a)==6,
                "missed="+team.missed()+" stock="+sticks(a)+" barrel="+barrel.countItem(Items.STICK));
            h.assertTrue(fake.calls.get()==0,"unexpected request");
            System.out.println("NPC_BLOCKED_RESULT deposited=2 retained=6");
            cleanup(h,a,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1300,batch="nocreds_one")
    public static void candidateOne(GameTestHelper h) throws Exception { candidate(h,"TrialOne"); }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1300,batch="nocreds_two")
    public static void candidateTwo(GameTestHelper h) throws Exception { candidate(h,"TrialTwo"); }

    private static void candidate(GameTestHelper h,String name) throws Exception {
        var file=java.nio.file.Path.of("npc-trial.json");
        if(!java.nio.file.Files.isRegularFile(file)) { h.succeed(); return; }
        h.assertTrue(System.getenv("NPC_BRIDGE_KEY_FILE")==null && System.getenv("NPC_LLM_KEY")==null &&
            !java.nio.file.Files.exists(java.nio.file.Path.of("/home/wyseman")),"unexpected host access");
        LlmService.stop();
        var input=answer(java.nio.file.Files.readString(file));
        var owner=player(h);
        var b=bot(h,owner,name);
        b.record.llmMode=true;
        b.getInventory().clearContent();
        for(var entry:input.getAsJsonObject("stock").entrySet()) {
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(
                net.minecraft.resources.ResourceLocation.parse(entry.getKey())).orElseThrow();
            int n=entry.getValue().getAsInt();
            h.assertTrue(n>0 && n<=2304,"invalid fixture");
            while(n>0) {
                var stack=new ItemStack(item,Math.min(n,item.getDefaultInstance().getMaxStackSize()));
                n-=stack.getCount();
                h.assertTrue(b.getInventory().add(stack) && stack.isEmpty(),"fixture overflow");
            }
        }
        input.getAsJsonObject("state").entrySet().forEach(e->b.record.skills.load("state/"+e.getKey(),e.getValue().toString()));
        var scene=TrialScene.parse(input.get("scene").getAsString());
        TrialFixtures.install(h,scene,name.equals("TrialTwo"));
        long start=h.getLevel().getGameTime()+40;
        boolean[] started={false};
        h.runAfterDelay(40,()->{
            b.brain.behavior.experiment(input.getAsJsonObject("plan"),owner);
            started[0]=true;
        });
        h.onEachTick(()->{
            if(!started[0] || (!b.brain.behavior.idle() && h.getLevel().getGameTime()-start<1100)) return;
            var result=new JsonObject();
            String last=b.record.skills.last();
            if(last.startsWith("{")) {
                var event=answer(last);
                result.add("ok",event.get("success"));
                result.add("cost",event.get("cost"));
                result.add("step",event.get("step"));
                result.add("net",event.get("netGain"));
                result.add("report",event.get("report"));
            } else {
                result.addProperty("ok",false);
                result.addProperty("cost",1100);
                result.addProperty("report","Rejected or timeout: "+b.brain.debugAction().substring(0,Math.min(120,b.brain.debugAction().length())));
            }
            result.addProperty("scene",scene.id());
            if(result.get("ok").getAsBoolean()) {
                var actions=answer(last).getAsJsonArray("actions");
                for(var action:input.getAsJsonArray("required")) if(!actions.contains(action)) {
                    result.addProperty("ok",false);
                    result.addProperty("report","Required action never executed: "+action.getAsString());
                    break;
                }
            }
            System.out.println("NPC_TRIAL "+result);
            cleanup(h,b,owner);
            h.succeed();
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1200,batch="npc_press_lab")
    public static void workshopTrial(GameTestHelper h) throws Exception {
        if(!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        fixtureJob(h,TrialScene.WORKSHOP,"craft","create:iron_sheet");
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1200,batch="npc_quarry_lab")
    public static void quarryTrial(GameTestHelper h) throws Exception {
        fixtureJob(h,TrialScene.QUARRY,"gather","minecraft:oak_log");
    }

    private static void fixtureJob(GameTestHelper h,TrialScene scene,String action,String item) throws Exception {
        var owner=player(h);
        var b=bot(h,owner,"Worker");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(scene==TrialScene.WORKSHOP?Items.IRON_INGOT:Items.IRON_AXE));
        TrialFixtures.install(h,scene,true);
        var plan=answer("""
            {"action":"plan","skill":"fixture","goal":{"item":"%s","count":1},
            "steps":[{"action":"%s","%s":"%s","count":1,"radius":8}]}
            """.formatted(item,action,action.equals("gather")?"block":"item",item));
        h.startSequence().thenExecuteAfter(40,()->b.brain.behavior.experiment(plan,owner))
            .thenWaitUntil(()->h.assertTrue(b.brain.behavior.idle() && b.record.skills.last().startsWith("{")
                && answer(b.record.skills.last()).get("success").getAsBoolean(),b.brain.debugAction()+" "+b.record.skills.last()))
            .thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=600000,batch="npc_develop")
    public static void runtimeDevelopment(GameTestHelper h) {
        if(!"true".equals(System.getenv("NPC_DEVELOP_TEST"))) { h.succeed(); return; }
        var owner=player(h);
        var b=bot(h,owner,"Inventor");
        b.record.llmMode=true;
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,4));
        var client=astraClient();
        LlmService.installClient(q->client.ask(q).thenApply(result->{
            System.out.println("NPC_DEVELOP_CANDIDATE "+result);
            return result;
        }));
        var behavior=b.brain.behavior;
        String msg=behavior.command(owner,"develop table minecraft:crafting_table 1 scene=workshop require=sense,if Use a sense stock of minecraft:oak_planks into variable wood, then if wood ge 4 craft one minecraft:crafting_table.");
        h.assertTrue(msg.startsWith("Designing"),msg);
        h.startSequence().thenWaitUntil(()->h.assertTrue(behavior.idle(),behavior.status()))
            .thenExecute(()->{
                System.out.println("NPC_DEVELOP_STATUS "+behavior.status());
                h.assertTrue(b.record.skills.get("table")!=null && b.record.skills.get("table").get("wins").getAsInt()==2,behavior.status());
                h.assertTrue("workshop".equals(b.record.skills.get("table").get("scene").getAsString()),"lost scene");
                var steps=b.record.skills.get("table").getAsJsonObject("plan").getAsJsonArray("steps").toString();
                h.assertTrue(steps.contains("\"sense\"") && steps.contains("\"if\""),"required sensor and branch missing");
                h.assertTrue(b.getInventory().countItem(Items.OAK_PLANKS)==4 && b.getInventory().countItem(Items.CRAFTING_TABLE)==0,"trial touched live stock");
                LlmService.installClient(null);
                behavior.command(owner,"run table");
            }).thenWaitUntil(()->h.assertTrue(b.getInventory().countItem(Items.CRAFTING_TABLE)==1 && behavior.idle(),behavior.status()))
            .thenExecute(()->{
                System.out.println("NPC_DEVELOP_REPLAY earned one table after promotion");
                cleanup(h,b,owner);
            }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=600,batch="npc_program_recovery")
    public static void programRecovery(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Recovery");
        b.record.llmMode=true;
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,4));
        h.setBlock(10,1,4,Blocks.BARREL);
        var plan=answer("""
            {"action":"plan","skill":"react","goal":{"item":"minecraft:crafting_table","count":1},
             "steps":[{"action":"parallel","lanes":[[{"action":"wait","ticks":6}],
             [{"action":"sense","source":"slots","dx":2,"dy":0,"dz":0,"var":"capacity"}]]},
             {"action":"check","var":"capacity","op":"gt","value":0},{"action":"store","var":"capacity"},
             {"action":"check","var":"missing","op":"eq","value":1}],
             "on_failure":[{"action":"craft","item":"minecraft:crafting_table","count":1}]}
            """);
        b.brain.behavior.experiment(plan,owner);
        h.succeedWhen(()->{
            h.assertTrue(b.getInventory().countItem(Items.CRAFTING_TABLE)==1 && b.brain.behavior.idle(),b.record.skills.last());
            var saved=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(saved.skills.state().getOrDefault("capacity",0)==27,"sensor state not persisted");
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=500,batch="npc_monitor")
    public static void monitorRollback(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Monitor");
        b.record.llmMode=true;
        var behavior=b.brain.behavior;
        var old=makePlan(b,false);
        var broken=answer("""
            {"action":"plan","skill":"table","goal":{"item":"minecraft:crafting_table","count":1},
            "steps":[{"action":"check","var":"absent","op":"gt","value":1}]}
            """);
        broken.add("goal",old.get("goal").deepCopy());
        var book=b.record.skills;
        for(var spec:java.util.List.of(old,old,broken,broken)) {
            var event=new JsonObject();
            event.addProperty("at",b.level().dimension().location().toString()+" fixture");
            book.record(spec,event,true,spec==old?50:10);
        }
        h.assertTrue(book.get("table").get("version").getAsInt()==2,"no second version");
        var pending=new CompletableFuture<JsonObject>();
        var calls=new AtomicInteger();
        LlmService.installClient(q->{calls.incrementAndGet(); return pending;});
        if(!LlmService.bridgeKey().isEmpty()) behavior.command(owner,"auto on");
        behavior.command(owner,"run table");
        h.assertTrue(book.get("table").get("plan").equals(old),"previous version lost");
        if(!LlmService.bridgeKey().isEmpty()) h.assertTrue(calls.get()==1,"no repair request");
        behavior.command(owner,"stop");
        pending.complete(broken);
        h.runAfterDelay(8,()->{
            h.assertTrue(behavior.idle() && book.get("table").get("plan").equals(old),"late result installed");
            cleanup(h,b,owner);
            h.succeed();
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_live_learning")
    public static void liveLearning(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"LiveWorker");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,16));
        var behavior=b.brain.behavior;
        var book=b.record.skills;
        var slow=answer("""
            {"action":"plan","skill":"table","goal":{"item":"minecraft:crafting_table","count":1},
             "steps":[{"action":"wait","ticks":60},{"action":"craft","item":"minecraft:crafting_table","count":1}]}
            """);
        var fast=slow.deepCopy();
        fast.getAsJsonArray("steps").remove(0);
        for(int i=0;i<2;i++) {
            var ev=new JsonObject();
            ev.addProperty("at",b.level().dimension().location()+" isolated");
            book.record(slow,ev,true,100);
        }
        var calls=new AtomicInteger();
        LlmService.installClient(q->{calls.incrementAndGet(); return CompletableFuture.completedFuture(fast);});
        behavior.command(owner,"live on");
        var sequence=h.startSequence();
        for(int i=1;i<=4;i++) {
            int n=i;
            sequence.thenExecute(()->{
                if(n==1){
                    BotManager.get().ask(b,owner,"review always skill");
                    String preview=behavior.command(owner,"run table");
                    h.assertTrue(preview.contains("approve skill table") && behavior.idle(),preview);
                    behavior.command(owner,"approve table");
                    BotManager.get().ask(b,owner,"review default skill");
                }else behavior.command(owner,"run table");
            })
                .thenWaitUntil(()->h.assertTrue(behavior.idle() && b.getInventory().countItem(Items.CRAFTING_TABLE)==n,
                    behavior.command(owner,"status")+" "+book.last()))
                .thenExecute(()->{
                    h.assertTrue(book.get("table").get("plan").equals(n==4?fast:slow),"wrong version on job "+n);
                    h.assertTrue(calls.get()==(n==1?0:1),"wrong model request count");
                    if(n==2) h.assertTrue(behavior.command(owner,"show table").startsWith("Live trial"),behavior.status());
                });
        }
        sequence.thenExecute(()->{
            h.assertTrue(b.getInventory().countItem(Items.OAK_PLANKS)==0,"wrong workload");
            h.assertTrue(book.rollback("table") && book.get("table").get("plan").equals(slow),"live rollback failed");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1000,batch="npc_live_develop")
    public static void liveDevelop(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"LiveMaker");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,8));
        var behavior=b.brain.behavior;
        var plan=answer("""
            {"action":"plan","skill":"table","goal":{"item":"minecraft:crafting_table","count":1},
             "steps":[{"action":"craft","item":"minecraft:crafting_table","count":1}]}
            """);
        LlmService.installClient(q->CompletableFuture.completedFuture(plan));
        behavior.command(owner,"live on");
        var reply=behavior.command(owner,"develop table minecraft:crafting_table 1 require=craft make a table");
        h.assertTrue(reply.startsWith("Designing"),reply);
        h.startSequence().thenWaitUntil(()->h.assertTrue(behavior.idle(),behavior.status()))
            .thenExecute(()->{
                h.assertTrue(b.getInventory().countItem(Items.OAK_PLANKS)==8 && b.record.skills.get("table")==null,"premature execution");
                LlmService.installClient(null);
                behavior.command(owner,"run table");
            }).thenWaitUntil(()->h.assertTrue(behavior.idle() && b.getInventory().countItem(Items.CRAFTING_TABLE)==1,behavior.status()))
            .thenExecute(()->{
                h.assertTrue(b.record.skills.get("table")==null,"early promotion");
                behavior.command(owner,"run table");
            }).thenWaitUntil(()->h.assertTrue(behavior.idle() && b.record.skills.get("table")!=null,behavior.status()))
            .thenExecute(()->{
                h.assertTrue(b.getInventory().countItem(Items.CRAFTING_TABLE)==2,"wrong output");
                cleanup(h,b,owner);
            }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1300,batch="npc_practice_route")
    public static void practiceJourney(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Walker");
        b.record.llmMode=true;
        b.brain.behavior.command(owner,"live on");
        var calls=new AtomicInteger();
        LlmService.installClient(q->{
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(answer("{\"action\":\"plan\",\"style\":\"CAUTIOUS\"}"));
        });
        var seq=h.startSequence();
        for(int i=0;i<4;i++) {
            var pos=h.absolutePos(new BlockPos(i%2==0?2:13,1,4));
            seq.thenExecute(()->b.brain.accept(Order.goTo(pos)))
                .thenWaitUntil(()->h.assertTrue(b.record.order.type==Order.Type.STAY && b.blockPosition().closerThan(pos,1.5),
                    b.brain.debugAction())).thenIdle(3);
            if(i==1) seq.thenExecute(()->{
                h.assertTrue(calls.get()==1,"expected one coach request "+calls);
                h.assertTrue(b.record.skills.tactics("navigation").contains("CAUTIOUS"),b.record.skills.tactics("navigation"));
            });
        }
        seq.thenExecute(()->{
            var stats=answer(b.record.skills.tactics("navigation"));
            h.assertTrue(stats.get("samples").getAsInt()==4 && !stats.has("trial"),stats.toString());
            h.assertTrue(calls.get()==1,"cooldown failed");
            b.brain.behavior.command(owner,"live off");
            h.assertTrue(!b.brain.practice.enabled(),"still learning");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_practice_fight")
    public static void practiceFight(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Duelist");
        b.record.llmMode=true;
        b.brain.behavior.command(owner,"live on");
        LlmService.installClient(null);
        b.getInventory().add(new ItemStack(Items.DIAMOND_SWORD));
        var seq=h.startSequence();
        for(int i=1;i<=4;i++) {
            int n=i;
            seq.thenExecute(()->{
                var z=h.spawn(net.minecraft.world.entity.EntityType.ZOMBIE,new BlockPos(n%2==1?3:13,1,4));
                z.setNoAi(true);
                z.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.LEATHER_HELMET));
                b.brain.accept(Order.attack(z.getUUID(),Order.stay(b.blockPosition())));
            }).thenWaitUntil(()->h.assertTrue(b.record.skills.tactics("melee").contains("\"samples\":"+n),b.brain.debugAction()));
        }
        seq.thenExecute(()->{
            var stats=answer(b.record.skills.tactics("MELEE"));
            h.assertTrue(stats.get("round").getAsInt()==1 && !stats.has("trial"),stats.toString());
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=6000,batch="npc_practice_work")
    public static void practiceWork(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Sorter");
        b.record.llmMode=true;
        b.brain.behavior.command(owner,"live on");
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_LOG,4));
        var pos=new BlockPos(10,1,4);
        h.setBlock(pos,Blocks.BARREL);
        net.minecraft.world.Container barrel=h.getBlockEntity(pos);
        var home=Order.stay(b.blockPosition());
        var seq=h.startSequence();
        var advice=new CompletableFuture<JsonObject>();
        boolean online="true".equals(System.getenv("NPC_TACTICS_TEST"));
        LlmService.installClient(online?q->{
            var response=astraClient().ask(q);
            response.whenComplete((value,error)->{
                if(error==null) advice.complete(value); else advice.completeExceptionally(error);
            });
            return response;
        }:null);
        for(int i=1;i<=4;i++) {
            int n=i;
            seq.thenExecute(()->b.brain.accept(Order.deposit(h.absolutePos(pos),"minecraft:oak_log",1,home)))
                .thenWaitUntil(()->h.assertTrue(b.record.order==home && barrel.getItem(0).getCount()==n,
                    b.brain.debugAction()+" "+b.record.skills.tactics("DEPOSIT")));
            if(n==2 && online) seq.thenWaitUntil(()->h.assertTrue(advice.isDone(),"waiting for Astra"))
                .thenIdle(3).thenExecute(()->{
                    var data=advice.join();
                    String style=data.get("style").getAsString();
                    h.assertTrue(data.keySet().equals(java.util.Set.of("action","style"))
                        && data.get("action").getAsString().equals("plan")
                        && java.util.Set.of("QUICK","CAUTIOUS").contains(style)
                        && b.record.skills.tactics("DEPOSIT").contains(style),"invalid advice "+data);
                    System.out.println("NPC_TACTICS_TEST "+data);
                });
        }
        seq.thenExecute(()->{
            var stats=answer(b.record.skills.tactics("DEPOSIT"));
            h.assertTrue(stats.get("samples").getAsInt()==4 && !stats.has("trial"),stats.toString());
            h.assertTrue(b.getInventory().countItem(Items.OAK_LOG)==0,"cargo duplicated");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=500,batch="personal_tickets")
    public static void personalTickets(GameTestHelper h){
        var owner=player(h);
        var other=player(h);
        var bot=bot(h,owner,"Personal");
        bot.record.llmMode=true;
        bot.record.personal=true;
        var relay=BotManager.get().personal;
        var id=relay.open(owner,bot);
        var reply=new dev.autisnautics.npc.network.Personal.Reply(id,"{\"action\":\"stay\"}");
        h.assertTrue(!relay.receive(other,reply),"cross-owner reply");
        h.assertTrue(relay.receive(owner,reply),"valid owner rejected");
        h.assertTrue(!relay.receive(owner,reply),"replay");
        var malformed=relay.open(owner,bot);
        h.assertTrue(!relay.receive(owner,new dev.autisnautics.npc.network.Personal.Reply(malformed,"[".repeat(4000))),"bad JSON");
        h.assertTrue(!relay.receive(owner,new dev.autisnautics.npc.network.Personal.Reply(malformed,"{}")),"reused malformed ticket");
        var stale=relay.open(owner,bot);
        bot.record.personal=false;
        h.assertTrue(!relay.receive(owner,new dev.autisnautics.npc.network.Personal.Reply(stale,"{}")),"stale mode");
        var access=dev.autisnautics.npc.config.NpcConfig.SERVER_FOR_HIRES;
        boolean prior=access.get();
        try {
            access.set(false);
            LlmService.installClient(q->{throw new AssertionError("unexpected server request");});
            h.assertTrue(BotManager.get().ask(bot,owner,"test")==BotManager.AskResult.DOWN,"shared model access");
        }finally{ access.set(prior); }
        cleanup(h,bot,owner,other);
        h.succeed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=3200,batch="settlement_cycle")
    public static void settlementCycle(GameTestHelper h){
        var op=player(h,true);
        var guest=player(h);
        for(int x=0;x<16;x++)for(int z=0;z<12;z++)h.setBlock(x,0,z,Blocks.STONE);
        var manager=BotManager.get();
        var director=manager.registry.director;
        h.assertTrue(director.command(guest,"start").contains("Operator"),"guest start");
        director.command(op,"start");
        director.command(op,"hire Founder a cheerful carpenter");
        director.command(op,"hire Scout a quiet scout");
        var r=manager.byName("Founder");
        var s=manager.byName("Scout");
        h.assertTrue(r!=null && s!=null && director.awake(r) && !r.isOwner(op),"missing independent workers");
        var bot=r.entity;
        bot.getInventory().clearContent();
        bot.getInventory().add(new ItemStack(Items.EMERALD,1));
        bot.getInventory().add(new ItemStack(Items.OAK_PLANKS,8));
        s.entity.getInventory().add(new ItemStack(Items.OAK_PLANKS,8));
        guest.getInventory().add(new ItemStack(Items.IRON_INGOT,2));
        director.command(op,"stock minecraft:iron_ingot 2");
        director.command(op,"contract metal minecraft:iron_ingot 2 minecraft:emerald 1");
        h.assertTrue(director.command(guest,"board").contains("metal"),"no funded offer");
        var result=director.command(guest,"trade Founder metal");
        h.assertTrue(result.contains("Completed") && guest.getInventory().countItem(Items.EMERALD)==1
            && bot.getInventory().countItem(Items.IRON_INGOT)==2,"trade failed "+result);
        h.assertTrue(!director.command(guest,"trade Founder metal").contains("Completed"),"duplicate payment");
        director.command(op,"stock minecraft:crafting_table 1");
        var plans=new AtomicInteger();
        LlmService.installClient(q->{
            if(q.orderText().equals(Request.TALK))return CompletableFuture.completedFuture(answer("{\"action\":\"say\",\"text\":\"Hello traveler\"}"));
            var menu=q.recentMessages().getFirst();
            h.assertTrue(menu.contains("project 0 Project[item=minecraft:crafting_table") && !menu.contains("minecraft:iron_ingot"),"wrong available menu");
            plans.incrementAndGet();
            if("true".equals(System.getenv("NPC_SETTLEMENT_TEST"))) return astraClient().ask(q).thenApply(data->{
                System.out.println("NPC_DIRECTOR_REPLY project="+data.get("project"));
                return data;
            });
            return CompletableFuture.completedFuture(answer("{\"action\":\"plan\",\"project\":0,\"worker\":0}"));
        });
        h.assertTrue(director.command(guest,"talk Founder hello").startsWith("Waiting"),"no dialogue");
        h.startSequence().thenWaitUntil(()->h.assertTrue(bot.getInventory().countItem(Items.CRAFTING_TABLE)
            +s.entity.getInventory().countItem(Items.CRAFTING_TABLE)>=1, director.command(op,"audit")+" "+bot.brain.debugAction()))
            .thenExecute(()->{
                var tag=manager.registry.save(new net.minecraft.nbt.CompoundTag(),h.getLevel().registryAccess());
                var loaded=dev.autisnautics.npc.bot.BotRegistry.load(tag,h.getLevel().registryAccess());
                h.assertTrue(loaded.director.awake(loaded.get(r.id)) && loaded.director.command(guest,"board").contains("Reputation 1")
                    && new String(tag.getByteArray("settlement"),java.nio.charset.StandardCharsets.UTF_8).contains("Hello traveler") && plans.get()==1,"persistence or chat failure");
                director.command(op,"pause");
                h.assertTrue(!director.awake(r),"pause failed");
                manager.dismiss(s);
                cleanup(h,bot,op,guest);
            }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=10000,batch="npc_mara")
    public static void maraRelay(GameTestHelper h) throws Exception {
        var owner=player(h);
        var worker=bot(h,owner,"Mara");
        worker.record.llmMode=true;
        var fake=new Fake();
        fake.answer=answer("{\"action\":\"gather\",\"block\":\"minecraft:andesite\",\"count\":16,\"radius\":64}");
        var provider=astra()?astraClient():fake;
        LlmService.installClient(q->provider.ask(q).thenApply(result->{System.out.println("NPC_MARA_REPLY "+result);return result;}));
        var request=dev.autisnautics.npc.llm.Address.parse("can you ask mara's llm to gather 16 andesite",true);
        int ok=h.getLevel().getServer().getCommands().getDispatcher().execute(request.command(),owner.createCommandSourceStack());
        h.assertTrue(ok==1,"command rejected");
        h.succeedWhen(()->{
            var order=worker.record.order;
            if(astra() && order.type==Order.Type.FOLLOW)java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            h.assertTrue(order.type==Order.Type.GATHER && order.count==16 && order.blocks.contains("andesite"),order.describe().getString());
            cleanup(h,worker,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=30000,batch="npc_chat_learning")
    public static void chatLearning(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Learner");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,8));
        var behavior=b.brain.behavior;
        var manager=BotManager.get();
        var client=astra()?astraClient():null;
        var responses=new java.util.ArrayDeque<String>(java.util.List.of(
            "{'action':'develop','skill':'table','item':'minecraft:crafting_table','count':1}",
            "{'action':'plan','skill':'table','goal':{'item':'minecraft:crafting_table','count':1},'steps':[{'action':'craft','item':'minecraft:crafting_table','count':1}]}",
            "{'action':'reuse','skill':'table'}","{'action':'practice','style':'CAUTIOUS'}"));
        LlmService.installClient(q->(client==null?CompletableFuture.completedFuture(answer(responses.remove())):client.ask(q))
            .thenApply(result->{System.out.println("NPC_LEARNING_REPLY "+result);return result;}));
        Runnable wait=()->{
            if(client!=null && !behavior.idle()) java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            h.assertTrue(behavior.idle(),behavior.status());
        };
        manager.ask(b,owner,"Develop a reusable live skill named table to craft one minecraft:crafting_table from planks. Do not run it yet.");
        h.startSequence().thenWaitUntil(wait).thenExecute(()->{
            h.assertTrue(behavior.command(owner,"show table").startsWith("Live trial"),behavior.status());
            h.assertTrue(b.getInventory().countItem(Items.OAK_PLANKS)==8,"premature job");
            manager.ask(b,owner,"Run the pending table skill once.");
        }).thenWaitUntil(wait).thenExecute(()->{
            h.assertTrue(b.getInventory().countItem(Items.CRAFTING_TABLE)==1,"wrong output");
            manager.ask(b,owner,"Your pathfinding keeps failing. Adapt your navigation strategy and test a more cautious style.");
        }).thenWaitUntil(wait).thenExecute(()->{
            h.assertTrue(b.record.skills.tactics("navigation").contains("CAUTIOUS"),behavior.learningContext());
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_chat_rewrite")
    public static void chatRewrite(GameTestHelper h) {
        var owner=player(h);
        var b=bot(h,owner,"Rewriter");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,12));
        var behavior=b.brain.behavior;
        var book=b.record.skills;
        var slow=answer("{'action':'plan','skill':'table','goal':{'item':'minecraft:crafting_table','count':1},"
            +"'steps':[{'action':'wait','ticks':80},{'action':'craft','item':'minecraft:crafting_table','count':1}]}");
        for(int i=0;i<2;i++) {
            var event=new JsonObject();
            event.addProperty("at",b.level().dimension().location()+" isolated");
            book.record(slow,event,true,100);
        }
        var fast=slow.deepCopy();
        fast.getAsJsonArray("steps").remove(0);
        var improve=answer("{'action':'improve','skill':'table'}");
        LlmService.installClient(q->CompletableFuture.completedFuture(q.development()?fast:improve));
        h.assertTrue(behavior.learningAction(owner,improve,"Remove delays").contains("baseline"),"missing baseline");
        behavior.command(owner,"run table");
        var seq=h.startSequence().thenWaitUntil(()->h.assertTrue(behavior.idle() && book.get("table").has("liveAverage"),behavior.status()))
            .thenExecute(()->BotManager.get().ask(b,owner,"Rewrite the table skill to remove delays."))
            .thenWaitUntil(()->h.assertTrue(behavior.idle() && behavior.command(owner,"show table").startsWith("Live trial"),behavior.status()));
        for(int i=0;i<2;i++) seq.thenExecute(()->behavior.command(owner,"run table"))
            .thenWaitUntil(()->h.assertTrue(behavior.idle(),behavior.status()));
        seq.thenExecute(()->{
            h.assertTrue(book.get("table").get("plan").equals(fast),"rewrite not promoted");
            behavior.learningAction(owner,answer("{'action':'rollback','skill':'table'}"),"Restore table");
            h.assertTrue(book.get("table").get("plan").equals(slow),"restore failed");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1800,batch="npc_work_loop")
    public static void workLoop(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Worker");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,8));
        b.getInventory().add(new ItemStack(Items.CRAFTING_TABLE,1));
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(switch(calls.incrementAndGet()){
            case 1 -> "{'action':'objective','targets':[{'item':'minecraft:crafting_table','count':2,'additional':true}]}";
            case 2 -> "{'action':'craft','item':'invalid:item','count':1}";
            default -> "{'action':'craft','item':'minecraft:crafting_table','count':1}";
        })));
        BotManager.get().ask(b,owner,"goal: make two more crafting tables");
        h.succeedWhen(()->{
            h.assertTrue(b.record.work.status().startsWith("Complete") && calls.get()==4 &&
                b.getInventory().countItem(Items.CRAFTING_TABLE)==3,b.record.work.status()+" "+b.brain.debugAction());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=900,batch="npc_work_controls")
    public static void workControls(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Repeater");
        b.record.llmMode=true;
        var manager=BotManager.get();
        var calls=new AtomicInteger();
        var late=new CompletableFuture<JsonObject>();
        LlmService.installClient(q->calls.incrementAndGet()==1?late:
            CompletableFuture.completedFuture(answer("{'action':'goto','x':"+b.getBlockX()+",'y':"+b.getBlockY()+",'z':"+b.getBlockZ()+"}")));
        manager.ask(b,owner,"continuous patrol this spot");
        h.startSequence().thenWaitUntil(()->h.assertTrue(calls.get()==1,"no request")).thenExecute(()->{
            manager.ask(b,owner,"goal pause");
            late.complete(answer("{'action':'follow'}"));
            h.assertTrue(dev.autisnautics.npc.bot.BotRecord.load(b.record.save()).work.status().startsWith("Paused"),"pause not saved");
        }).thenExecuteAfter(40,()->{
            h.assertTrue(b.record.order.type==Order.Type.STAY && calls.get()==1,"late reply ran");
            manager.ask(b,owner,"goal resume");
            manager.ask(b,owner,"goal steer stay near home");
            var restored=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(restored.work.active() && restored.work.save().getString("guidance").equals("stay near home"),"steering lost");
        }).thenWaitUntil(()->h.assertTrue(calls.get()>=3,b.record.work.status())).thenExecute(()->{
            manager.ask(b,owner,"goal cancel");
            h.assertTrue(!b.record.work.active(),"cancel ignored");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=12000,batch="npc_work_live")
    public static void workLive(GameTestHelper h){
        if(!astra()){h.succeed();return;}
        var owner=player(h);
        var b=bot(h,owner,"GoalTester");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,4));
        var client=astraClient();
        LlmService.installClient(q->client.ask(q).thenApply(a->{System.out.println("NPC_WORK_REPLY "+a);return a;}));
        BotManager.get().ask(b,owner,"goal craft one crafting table from your oak planks");
        h.succeedWhen(()->{
            if(!b.brain.behavior.idle())java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            h.assertTrue(b.record.work.status().startsWith("Complete") && b.getInventory().countItem(Items.CRAFTING_TABLE)==1,b.record.work.status());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=20000,batch="npc_chat_turns")
    public static void chatTurns(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Turner");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,6));
        var calls=new AtomicInteger();
        var client=astra()?astraClient():null;
        LlmService.installClient(q->{
            int n=calls.incrementAndGet();
            var reply=client!=null?client.ask(q):CompletableFuture.completedFuture(answer(switch(n){
                case 1 -> "{'action':'objective','targets':[{'item':'minecraft:crafting_table','count':1},{'item':'minecraft:stick','count':4}]}";
                case 2 -> "{'action':'craft','item':'minecraft:crafting_table','count':1}";
                default -> "{'action':'craft','item':'minecraft:stick','count':4}";
            }));
            return reply.thenApply(a->{System.out.println("NPC_CHAT_TURN "+a);return a;});
        });
        BotManager.get().ask(b,owner,"Make me a crafting table and four sticks from your oak planks. Keep both in your inventory. Please make a separate model decision after the first craft, omit milestones.");
        h.succeedWhen(()->{
            if(!b.brain.behavior.idle())java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            h.assertTrue(calls.get()>=3 && b.record.chatWork.status().startsWith("Complete") &&
                b.getInventory().countItem(Items.CRAFTING_TABLE)==1 && b.getInventory().countItem(Items.STICK)==4,
                b.record.chatWork.status()+" "+b.brain.debugAction());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2200,batch="npc_chat_wake")
    public static void chatWake(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Waiter");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        var m=BotManager.get();
        m.ask(b,owner,"goal have ten cobblestone");
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(switch(calls.incrementAndGet()){
            case 1 -> "{'action':'objective','targets':[{'item':'minecraft:crafting_table','count':1}]}";
            case 2 -> "{'action':'wait','wake':{'event':'stock','item':'minecraft:oak_planks','count':4}}";
            case 3 -> "{'action':'craft','item':'minecraft:crafting_table','count':1}";
            default -> "{'action':'guard','radius':3}";
        })));
        m.ask(b,owner,"Wait for four oak planks then make a table.");
        h.startSequence().thenWaitUntil(()->h.assertTrue(b.record.chatWork.status().contains("waiting for"),"no wait"))
        .thenExecute(()->{
            m.ask(b,owner,"remind me in 1 second to check the table");
            m.ask(b,owner,"remind me when you're done to get the table");
            m.ask(b,owner,"When you're done, guard this area");
            var saved=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(saved.reminders.pending() && saved.chatWork.active() && saved.chatWork.status().contains("waiting for") && saved.work.status().startsWith("Paused"),"bad persistence");
        }).thenExecuteAfter(160,()->{
            h.assertTrue(calls.get()==2 && b.record.chatWork.active(),"polled or interrupted");
            b.getInventory().add(new ItemStack(Items.OAK_PLANKS,4));
        }).thenWaitUntil(()->{
            if(b.record.reminders.pending()) java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L);
            h.assertTrue(!b.record.reminders.pending() && b.record.chatWork.status().startsWith("Complete") && calls.get()==4 &&
                b.record.order.type==Order.Type.GUARD && b.getInventory().countItem(Items.CRAFTING_TABLE)==1,b.record.chatWork.status());
        }).thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=700,batch="npc_chat_stop")
    public static void chatStop(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Stopper");
        b.record.llmMode=true;
        var m=BotManager.get();
        var calls=new AtomicInteger();
        var late=new CompletableFuture<JsonObject>();
        LlmService.installClient(q->calls.incrementAndGet()==1?
            CompletableFuture.completedFuture(answer("{'action':'say','text':'Hello'}")):late);
        m.ask(b,owner,"How are you?");
        h.startSequence().thenExecuteAfter(120,()->{
            h.assertTrue(!b.record.currentWork().active() && calls.get()==1,"conversation started work");
            m.ask(b,owner,"Make tools.");
            m.ask(b,owner,"Stop!");
            late.complete(answer("{'action':'objective','targets':[{'item':'minecraft:stone','count':1}]}"));
        }).thenExecuteAfter(160,()->{
            h.assertTrue(!b.record.currentWork().active() && calls.get()==2 && b.record.order.type==Order.Type.STAY,"late reply ran");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_chat_delivery")
    public static void chatDelivery(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Courier");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,2));
        var pos=b.blockPosition().east();
        b.level().setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        String parcel="{'item':'minecraft:stick','count':4,'x':"+pos.getX()+",'y':"+pos.getY()+",'z':"+pos.getZ()+"}";
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(switch(calls.incrementAndGet()){
            case 1 -> "{'action':'objective','delivery':"+parcel+"}";
            case 2 -> "{'action':'craft','item':'minecraft:stick','count':4}";
            default -> "{'action':'deposit',"+parcel.substring(1);
        })));
        BotManager.get().ask(b,owner,"Craft four sticks and deposit them in the barrel");
        h.succeedWhen(()->{
            h.assertTrue(b.record.chatWork.status().startsWith("Complete") &&
                ((net.minecraft.world.Container)b.level().getBlockEntity(pos)).countItem(Items.STICK)==4,b.record.chatWork.status());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_chat_timer")
    public static void chatTimer(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"TimerTest");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,2));
        var calls=new AtomicInteger();
        long[] times=new long[2];
        LlmService.installClient(q->{
            int n=calls.incrementAndGet();
            times[Math.min(1,n-1)]=System.currentTimeMillis();
            return CompletableFuture.completedFuture(answer(n==1?
                "{'action':'objective','targets':[{'item':'minecraft:stick','count':4}],'wake':{'event':'timer','seconds':1}}":
                "{'action':'craft','item':'minecraft:stick','count':4}"));
        });
        BotManager.get().ask(b,owner,"In a second, craft four sticks.");
        h.succeedWhen(()->{
            if(calls.get()==1)java.util.concurrent.locks.LockSupport.parkNanos(5_000_000L);
            h.assertTrue(calls.get()==2 && times[1]-times[0]>=1000 && b.record.chatWork.status().startsWith("Complete") &&
                b.getInventory().countItem(Items.STICK)==4,b.record.chatWork.status());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=4800,batch="npc_restart_work")
    public static void restartWork(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"MemoryTest");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,2));
        var m=BotManager.get();
        var calls=new AtomicInteger();
        var context=new java.util.concurrent.atomic.AtomicReference<String>("");
        LlmService.installClient(q->{
            int n=calls.incrementAndGet();
            context.set(q.orderText()+" "+q.recentMessages());
            if(n>2 && n<7)return CompletableFuture.failedFuture(new IllegalStateException("budget used up"));
            return CompletableFuture.completedFuture(answer(switch(n){
                case 1 -> "{'action':'objective','planText':'Check supplies then craft','targets':[{'item':'minecraft:stick','count':4}]}";
                case 2 -> "{'action':'say','text':'Which wood?'}";
                default -> "{'action':'craft','item':'minecraft:stick','count':4}";
            }));
        });
        m.ask(b,owner,"remember the local grove is protected");
        m.ask(b,owner,"make four sticks");
        h.startSequence().thenWaitUntil(()->h.assertTrue(b.record.chatWork.status().contains("Which wood?"),"No question"))
        .thenExecute(()->{
            var restored=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            b.record.chatWork=restored.chatWork;
            h.assertTrue(restored.journal.context("grove").contains("protected") &&
                restored.chatWork.status().contains("Check supplies"),"lost plan or memory");
        }).thenExecuteAfter(150,()->{
            h.assertTrue(calls.get()==2,"called model while awaiting answer");
            m.ask(b,owner,"Use oak already in your inventory");
        }).thenWaitUntil(()->{
            h.assertTrue(b.record.chatWork.status().startsWith("Complete") &&
                context.get().contains("Use oak") && context.get().contains("Which wood?") &&
                b.getInventory().countItem(Items.STICK)==4 && calls.get()==7,b.record.chatWork.status());
        }).thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1800,batch="npc_monitor")
    public static void watchSupplies(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Inspector");
        b.record.llmMode=true;
        var pos=b.blockPosition().east();
        b.level().setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        var barrel=(net.minecraft.world.Container)b.level().getBlockEntity(pos);
        barrel.setItem(0,new ItemStack(Items.STICK,20));
        var m=BotManager.get();
        m.ask(b,owner,"watch contents "+pos.getX()+" "+pos.getY()+" "+pos.getZ()+" 10 minecraft:stick");
        h.assertTrue(b.record.watches.summary().contains("reading 20"),b.record.watches.summary());
        var saved=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
        h.assertTrue(saved.watches.active(),"watch not restored");
        barrel.setItem(0,new ItemStack(Items.STICK,4));
        h.succeedWhen(()->{
            String report=b.brain.behavior.inspect(answer("{'action':'inspect','source':'recipe','item':'minecraft:stick'}"));
            h.assertTrue(report.contains("planks") && report.contains("yields"),report);
            h.assertTrue(b.record.journal.command("history Alert").contains("Alert:"),b.record.watches.summary());
            h.assertTrue(b.record.watches.summary().contains("net -"),"depletion not measured");
            m.ask(b,owner,"clear watches");
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2200,batch="npc_queue")
    public static void queuedWork(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Sequencer");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,6));
        var m=BotManager.get();
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(switch(calls.incrementAndGet()){
            case 1 -> "{'action':'objective','targets':[{'item':'minecraft:stick','count':4}]}";
            case 2 -> "{'action':'inspect','source':'recipe','item':'minecraft:stick'}";
            case 3 -> q.orderText().contains("planks")?"{'action':'craft','item':'minecraft:stick','count':4}":"{}";
            case 4 -> "{'action':'objective','targets':[{'item':'minecraft:crafting_table','count':1}]}";
            default -> "{'action':'craft','item':'minecraft:crafting_table','count':1}";
        })));
        m.ask(b,owner,"goal craft four sticks");
        m.ask(b,owner,"queue make a table");
        h.succeedWhen(()->{
            h.assertTrue(b.record.work.status().startsWith("Complete") && calls.get()==5 &&
                b.getInventory().countItem(Items.CRAFTING_TABLE)==1 && b.getInventory().countItem(Items.STICK)==4,b.record.work.status());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1800,batch="npc_field")
    public static void fieldApproval(GameTestHelper h){
        var owner=player(h);
        var visitor=player(h);
        var b=bot(h,owner,"FieldMaker");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_LOG,2));
        var behavior=b.brain.behavior;
        var plan=answer("""
            {"action":"plan","skill":"fieldtable","goal":{"item":"minecraft:crafting_table","count":1},
             "steps":[{"action":"craft","item":"minecraft:oak_planks","count":4},
                      {"action":"craft","item":"minecraft:crafting_table","count":1}]}
            """);
        LlmService.installClient(q->CompletableFuture.completedFuture(plan));
        behavior.command(owner,"live on");
        String reply=behavior.command(owner,"develop fieldtable minecraft:crafting_table 1 require=craft use logs");
        h.assertTrue(reply.startsWith("Designing"),reply);
        var sequence=h.startSequence().thenWaitUntil(()->h.assertTrue(behavior.idle(),behavior.status()));
        for(int i=1;i<=2;i++){
            int amount=i;
            sequence.thenExecute(()->{
                h.assertTrue(behavior.command(owner,"approve fieldtable").contains("preview"),"approval without preview");
                String preview=behavior.command(owner,"run fieldtable");
                h.assertTrue(preview.contains("approve skill fieldtable") && preview.contains("oak_planks"),preview);
                h.assertTrue(BotManager.get().ask(b,visitor,"approve skill fieldtable")==BotManager.AskResult.NOT_YOURS,"visitor approved");
                postChat(visitor,"@FieldMaker approve skill fieldtable");
                h.assertTrue(behavior.idle() && b.getInventory().countItem(Items.OAK_LOG)==3-amount,"early execution");
                h.assertTrue(postChat(owner,"@FieldMaker approve skill fieldtable"),"owner message leaked to public chat");
            }).thenWaitUntil(()->h.assertTrue(behavior.idle() && b.getInventory().countItem(Items.CRAFTING_TABLE)==amount,
                behavior.status()+" "+b.record.skills.last()));
        }
        sequence.thenExecute(()->{
            h.assertTrue(b.record.skills.get("fieldtable")!=null,"no promotion");
            cleanup(h,b,owner,visitor);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_delegate")
    public static void delegateStock(GameTestHelper h){
        var owner=player(h);
        var visitor=player(h);
        var b=bot(h,owner,"LeadMaker");
        var helper=bot(h,owner,"HelperBot");
        var other=bot(h,visitor,"VisitorBot");
        for(var worker:java.util.List.of(b,helper,other)){
            worker.record.llmMode=true;
            worker.getInventory().clearContent();
            worker.brain.accept(Order.stay(worker.blockPosition()));
        }
        helper.getInventory().add(new ItemStack(Items.OAK_PLANKS,2));
        other.getInventory().add(new ItemStack(Items.STICK,4));
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(switch(calls.incrementAndGet()){
            case 1 -> "{'action':'objective','targets':[{'item':'minecraft:stick','count':4}]}";
            case 2 -> "{'action':'delegate','worker':'VisitorBot','item':'minecraft:stick','count':4}";
            case 3 -> "{'action':'delegate','worker':'HelperBot','item':'minecraft:stick','count':4}";
            default -> "{'action':'wait','wake':{'event':'stock','item':'minecraft:stick','count':4}}";
        })));
        BotManager.get().ask(b,owner,"goal have the helper make four sticks and bring them here");
        h.succeedWhen(()->{
            h.assertTrue(b.record.work.status().startsWith("Complete") && !helper.record.assignment.busy() &&
                b.getInventory().countItem(Items.STICK)==4 && other.getInventory().countItem(Items.STICK)==4 &&
                helper.getInventory().countItem(Items.OAK_PLANKS)==0,b.record.work.status()+" "+helper.brain.debugAction());
            NpcGameTests.done(helper);NpcGameTests.done(other);
            cleanup(h,b,owner,visitor);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_projects")
    public static void projectRestore(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Archivist");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_LOG,2));
        var m=BotManager.get();
        var calls=new AtomicInteger();
        LlmService.installClient(q->{
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(answer("""
                {"action":"objective","targets":[{"item":"minecraft:crafting_table","count":1}],
                 "milestones":[{"id":"wood","action":"craft","item":"minecraft:oak_planks","count":4},
                 {"id":"table","after":["wood"],"action":"craft","item":"minecraft:crafting_table","count":1}]}
                """));
        });
        m.ask(b,owner,"goal make a table from logs");
        h.startSequence().thenWaitUntil(()->h.assertTrue(b.record.work.status().contains("wood done"),b.record.work.status()))
        .thenExecute(()->{
            m.ask(b,owner,"shelve workshop");
            var loaded=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(!loaded.work.active() && loaded.projects.command(b,"project workshop").contains("wood done"),"lost checkpoint");
            b.record.projects.load(loaded.projects.save());
        }).thenExecuteAfter(160,()->{
            h.assertTrue(b.getInventory().countItem(Items.OAK_PLANKS)==4 && calls.get()==1,"continued while shelved");
            m.ask(b,owner,"restore workshop");
        }).thenWaitUntil(()->h.assertTrue(b.record.work.status().startsWith("Complete") && calls.get()==1 &&
            b.getInventory().countItem(Items.CRAFTING_TABLE)==1 && b.getInventory().countItem(Items.OAK_LOG)==1 &&
            b.getInventory().countItem(Items.OAK_PLANKS)==0,b.record.work.status()))
        .thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1800,batch="npc_step_repair")
    public static void stepRepair(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Reviser");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,2));
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(calls.incrementAndGet()==1?
            "{'action':'objective','targets':[{'item':'minecraft:stick','count':4}],'milestones':[{'id':'bad','action':'gather','item':'minecraft:stick','block':'unknown:block','count':4}]}":
            q.orderText().contains("Needs revision")?
            "{'action':'replan','milestones':[{'id':'fixed','action':'craft','item':'minecraft:stick','count':4}]}":"{}")));
        BotManager.get().ask(b,owner,"craft sticks");
        h.succeedWhen(()->{
            h.assertTrue(b.record.chatWork.status().startsWith("Complete") && calls.get()==2 &&
                b.getInventory().countItem(Items.STICK)==4,b.record.chatWork.status());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2600,batch="npc_refill")
    public static void refillLimit(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Restocker");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_PLANKS,4));
        var pos=b.blockPosition().east();
        b.level().setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        var barrel=(net.minecraft.world.Container)b.level().getBlockEntity(pos);
        var m=BotManager.get();
        m.ask(b,owner,"maintain contents "+pos.getX()+" "+pos.getY()+" "+pos.getZ()+" 4 minecraft:stick 6 craft");
        m.ask(b,owner,"pause maintenance");
        h.startSequence().thenExecuteAfter(160,()->{
            h.assertTrue(b.getInventory().countItem(Items.OAK_PLANKS)==4 && barrel.isEmpty(),"paused job ran");
            m.ask(b,owner,"resume maintenance");
        }).thenWaitUntil(()->h.assertTrue(barrel.countItem(Items.STICK)==4,b.record.watches.summary()))
        .thenExecute(()->barrel.clearContent())
        .thenWaitUntil(()->h.assertTrue(barrel.countItem(Items.STICK)==2 && b.record.watches.summary().contains("allowance 0"),b.record.watches.summary()))
        .thenExecuteAfter(220,()->{
            var saved=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(barrel.countItem(Items.STICK)==2 && b.getInventory().countItem(Items.STICK)==2 &&
                saved.watches.summary().contains("allowance 0"),"quota not enforced");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_refill_shared")
    public static void sharedRefill(GameTestHelper h){
        var owner=player(h);
        var a=bot(h,owner,"SharedA");
        var b=bot(h,owner,"SharedB");
        var pos=b.blockPosition().east();
        b.level().setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        var barrel=(net.minecraft.world.Container)b.level().getBlockEntity(pos);
        for(var worker:java.util.List.of(a,b)){
            worker.record.llmMode=true;
            worker.brain.accept(Order.stay(worker.blockPosition()));
            worker.getInventory().clearContent();
            worker.getInventory().add(new ItemStack(Items.STICK,4));
            BotManager.get().ask(worker,owner,"maintain contents "+pos.getX()+" "+pos.getY()+" "+pos.getZ()+" 4 minecraft:stick 8");
        }
        h.startSequence().thenWaitUntil(()->h.assertTrue(barrel.countItem(Items.STICK)==4,"missing delivery"))
            .thenExecuteAfter(240,()->{
                h.assertTrue(barrel.countItem(Items.STICK)==4 && a.getInventory().countItem(Items.STICK)+
                    b.getInventory().countItem(Items.STICK)==4,"duplicate stock delivery");
                NpcGameTests.done(a);cleanup(h,b,owner);
            }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1300,batch="npc_redirect")
    public static void redirectTargets(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Redirection");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.STICK,8));
        var first=b.blockPosition().east();
        var second=b.blockPosition().west();
        for(var p:java.util.List.of(first,second))b.level().setBlockAndUpdate(p,Blocks.BARREL.defaultBlockState());
        var job=answer("{'action':'objective','targets':[{'item':'minecraft:diamond','count':1}],'delivery':{'item':'minecraft:stick','count':4,'x':"+first.getX()+",'y':"+first.getY()+",'z':"+first.getZ()+"}}");
        var move=job.getAsJsonObject("delivery").deepCopy();
        move.addProperty("x",second.getX());move.addProperty("action","deposit");
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(calls.incrementAndGet()==1?job:move));
        var m=BotManager.get();
        m.ask(b,owner,"goal deliver four sticks and have a diamond");
        h.startSequence().thenWaitUntil(()->h.assertTrue(b.record.work.status().contains("deposit remaining"),"No target"))
            .thenExecute(()->{
                m.ask(b,owner,"substitute minecraft:diamond minecraft:stick 4");
                m.ask(b,owner,"redirect delivery "+second.getX()+" "+second.getY()+" "+second.getZ());
            }).thenWaitUntil(()->h.assertTrue(b.record.work.status().startsWith("Complete") &&
                ((net.minecraft.world.Container)b.level().getBlockEntity(first)).isEmpty() &&
                ((net.minecraft.world.Container)b.level().getBlockEntity(second)).countItem(Items.STICK)==4 &&
                b.getInventory().countItem(Items.STICK)==4,b.record.work.status()))
            .thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=12000,batch="npc_planned_craft")
    public static void plannedCraft(GameTestHelper h){
        if(!astra()){h.succeed();return;}
        var owner=player(h);
        var b=bot(h,owner,"PlannerTest");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_LOG,1));
        var client=astraClient();
        var calls=new AtomicInteger();
        LlmService.installClient(q->{
            calls.incrementAndGet();
            return client.ask(q).thenApply(a->{System.out.println("NPC_PROJECT_REPLY "+a);return a;});
        });
        BotManager.get().ask(b,owner,"Make one crafting table using your oak log. Include two executable milestones, first craft 4 oak planks, then use them to craft the table.");
        h.succeedWhen(()->{
            if(!b.brain.behavior.idle())java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            h.assertTrue(calls.get()==1 && b.record.chatWork.status().startsWith("Complete") &&
                b.record.chatWork.status().contains(" done") && b.getInventory().countItem(Items.CRAFTING_TABLE)==1,
                b.record.chatWork.status());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=600,batch="npc_discovery")
    public static void savedPlace(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Atlas");
        b.record.llmMode=true;
        var pos=h.absolutePos(new BlockPos(10,1,4));
        h.setBlock(10,1,4,Blocks.BARREL);
        BotManager.get().ask(b,owner,"mark stock "+pos.getX()+" "+pos.getY()+" "+pos.getZ());
        var places=dev.autisnautics.npc.bot.BotRecord.load(b.record.save()).places;
        h.assertTrue(places.context(b,"stock").contains("minecraft:barrel (verified)"),places.context(b,"stock"));
        h.setBlock(10,1,4,Blocks.STONE);
        h.assertTrue(places.command(b,"locate stock").contains("changed to minecraft:stone"),"stale memory");
        h.assertTrue(b.brain.behavior.inspect(answer("{'source':'catalog','text':'crafting_table'}")).contains("minecraft:crafting_table"),"catalog");
        if(net.neoforged.fml.ModList.get().isLoaded("create"))
            h.assertTrue(b.brain.behavior.inspect(answer("{'source':'tools'}")).contains("Create:"),"mod tools");
        places.command(b,"unmark stock");
        h.assertTrue(places.context(b,"stock").isEmpty(),"forgotten landmark still visible");
        cleanup(h,b,owner);
        h.succeed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1200,batch="npc_review")
    public static void orderApproval(GameTestHelper h){
        var owner=player(h);
        var visitor=player(h);
        var b=bot(h,owner,"Clerk");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.OAK_LOG,2));
        var m=BotManager.get();
        h.assertTrue(b.record.reviewAbove==dev.autisnautics.npc.llm.OrderReview.OFF,"default review should be off");
        m.ask(b,owner,"review above 0");
        h.assertTrue(dev.autisnautics.npc.bot.BotRecord.load(b.record.save()).reviewAbove==0,"policy lost");
        m.ask(b,owner,"review off");
        h.assertTrue(dev.autisnautics.npc.bot.BotRecord.load(b.record.save()).reviewAbove==dev.autisnautics.npc.llm.OrderReview.OFF,"review off lost");
        var review=b.brain.behavior.review;
        var plan=answer("{'action':'plan','skill':'boards','goal':{'item':'minecraft:oak_planks','count':4},'steps':[{'action':'craft','item':'minecraft:oak_planks','count':4}]}");
        m.ask(b,owner,"review above 64");
        m.ask(b,owner,"review always craft");
        h.assertTrue(m.ask(b,visitor,"review default craft")==BotManager.AskResult.NOT_YOURS &&
            dev.autisnautics.npc.bot.BotRecord.load(b.record.save()).reviewActions.contains("craft"),"custom policy lost");
        b.brain.behavior.proposed(plan,owner,"boards");
        h.assertTrue(review.waiting() && m.ask(b,visitor,"approve order")==BotManager.AskResult.NOT_YOURS,"approval ownership");
        m.ask(b,owner,"deny order");
        m.ask(b,owner,"approve order");
        h.assertTrue(!review.waiting() && b.getInventory().countItem(Items.OAK_LOG)==2,"denial failed");
        LlmService.installClient(q->CompletableFuture.completedFuture(answer("{'action':'craft','item':'minecraft:oak_planks','count':4}")));
        m.ask(b,owner,"make four boards");
        h.startSequence().thenWaitUntil(()->h.assertTrue(review.waiting(),"expected pending order"))
          .thenExecuteAfter(40,()->{
            h.assertTrue(b.getInventory().countItem(Items.OAK_LOG)==2,"acted before approval");
            m.ask(b,owner,"approve order");
            m.ask(b,owner,"approve order");
          }).thenWaitUntil(()->h.assertTrue(b.getInventory().countItem(Items.OAK_PLANKS)==4 &&
             b.getInventory().countItem(Items.OAK_LOG)==1 && !review.waiting(),"wrong delivery"))
          .thenExecute(()->{
              m.ask(b,owner,"review default craft");
              h.assertTrue(b.record.reviewActions.isEmpty(),"review reset failed");
              cleanup(h,b,owner,visitor);
          }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=400,batch="npc_claims")
    public static void reserveStock(GameTestHelper h){
        var owner=player(h);
        var a=bot(h,owner,"First");
        var b=bot(h,owner,"Second");
        a.record.llmMode=b.record.llmMode=true;
        var pos=b.blockPosition().east();
        b.level().setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        var barrel=(net.minecraft.world.Container)b.level().getBlockEntity(pos);
        barrel.setItem(0,new ItemStack(Items.STICK,8));
        var request=Order.withdraw(pos,"minecraft:stick",6,null);
        a.brain.accept(request);
        a.brain.accept(dev.autisnautics.npc.bot.BotRecord.load(a.record.save()).order);
        var calls=new AtomicInteger();
        var review=b.brain.behavior.review;
        review.dispatch(b,Order.withdraw(pos,"minecraft:stick",3,null),calls::incrementAndGet);
        h.assertTrue(calls.get()==0 && b.record.work.materials(b).contains("stick x6"),"overbooked a saved withdrawal");
        review.dispatch(b,Order.withdraw(pos,"minecraft:stick",2,null),calls::incrementAndGet);
        h.assertTrue(calls.get()==1,"spare stock blocked");
        a.brain.accept(Order.stay(a.blockPosition()));
        review.dispatch(b,Order.withdraw(pos,"minecraft:stick",8,null),calls::incrementAndGet);
        h.assertTrue(calls.get()==2,"reservation leaked");
        NpcGameTests.done(a);
        cleanup(h,b,owner);
        h.succeed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1400,batch="npc_replace")
    public static void replaceHelper(GameTestHelper h){
        var owner=player(h);
        var lead=bot(h,owner,"Builder");
        var first=bot(h,owner,"ScoutOne");
        var spare=bot(h,owner,"ScoutTwo");
        for(var worker:java.util.List.of(lead,first,spare)){
            worker.record.llmMode=true;
            worker.getInventory().clearContent();
            worker.brain.accept(Order.stay(worker.blockPosition()));
        }
        lead.getInventory().add(new ItemStack(Items.STICK,1));
        spare.getInventory().add(new ItemStack(Items.STICK,4));
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(switch(calls.incrementAndGet()){
            case 1 -> "{'action':'objective','targets':[{'item':'minecraft:stick','count':4}]}";
            case 2 -> "{'action':'delegate','worker':'ScoutOne','item':'minecraft:stick','count':3,'block':'minecraft:oak_log','radius':16}";
            default -> q.orderText().contains("ScoutOne unavailable") && q.orderText().contains("ScoutTwo idle")
                ? "{'action':'delegate','worker':'ScoutTwo','item':'minecraft:stick','count':3}"
                : "{'action':'wait','wake':{'event':'stock','item':'minecraft:stick','count':4}}";
        })));
        BotManager.get().ask(lead,owner,"goal get helpers to deliver the missing sticks");
        h.startSequence().thenWaitUntil(()->h.assertTrue(first.record.assignment.busy(),"no assignment"))
            .thenExecute(()->NpcGameTests.done(first))
            .thenWaitUntil(()->h.assertTrue(lead.record.work.status().startsWith("Complete") &&
                lead.getInventory().countItem(Items.STICK)==4 && spare.getInventory().countItem(Items.STICK)==1,lead.record.work.status()))
            .thenExecute(()->{NpcGameTests.done(spare);cleanup(h,lead,owner);}).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=12000,batch="npc_fieldstock")
    public static void fieldStock(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"StockMaker");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.STICK,8));
        var pos=b.blockPosition().east();
        b.level().setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        var barrel=(net.minecraft.world.Container)b.level().getBlockEntity(pos);
        barrel.setItem(0,new ItemStack(Items.STICK,5));
        var behavior=b.brain.behavior;
        var goal="{'source':'contents','item':'minecraft:stick','count':4,'dx':1,'dy':0,'dz':0}";
        if(astra()){
            var client=astraClient();
            LlmService.installClient(q->client.ask(q).thenApply(a->{System.out.println("NPC_FIELD_REPLY "+a);return a;}));
        }else LlmService.installClient(q->CompletableFuture.completedFuture(answer(q.development()?
            "{'action':'plan','skill':'stockpile','goal':"+goal+",'steps':[{'action':'deposit','item':'minecraft:stick','count':4,'dx':1,'dy':0,'dz':0}]}":
            "{'action':'develop','skill':'stockpile','goal':"+goal+"}")));
        BotManager.get().ask(b,owner,"Develop a new reusable skill called stockpile. Deposit exactly four sticks from your inventory in the barrel one block east of you. Measure success as an increase of four sticks in that barrel using a contents goal at relative offset 1 0 0.");
        var sequence=h.startSequence().thenWaitUntil(()->{
            if(!behavior.idle())java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            h.assertTrue(behavior.idle() && behavior.command(owner,"show stockpile").contains("contents"),behavior.status());
        });
        for(int i=1;i<=2;i++){
            int expected=5+i*4;
            sequence.thenExecute(()->{
                String preview=behavior.command(owner,"run stockpile");
                h.assertTrue(preview.contains("approve skill stockpile") && barrel.countItem(Items.STICK)==expected-4,preview);
                BotManager.get().ask(b,owner,"approve skill stockpile");
            }).thenWaitUntil(()->{
                var last=b.record.skills.last();
                h.assertTrue(behavior.idle() && barrel.countItem(Items.STICK)==expected &&
                    b.getInventory().countItem(Items.STICK)==13-expected &&
                    answer(last).get("before").getAsInt()==expected-4 && answer(last).get("after").getAsInt()==expected,
                    behavior.status()+" "+last);
            });
        }
        sequence.thenExecute(()->{
            var saved=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(saved.skills.get("stockpile")!=null,"missing promotion");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=800,batch="npc_fieldblock")
    public static void fieldBlock(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Bricklayer");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.COBBLESTONE,2));
        var pos=b.blockPosition().east();
        var behavior=b.brain.behavior;
        var goal="{'source':'block','block':'minecraft:cobblestone','count':1,'dx':1,'dy':0,'dz':0}";
        LlmService.installClient(q->CompletableFuture.completedFuture(answer(
            "{'action':'plan','skill':'pave','goal':"+goal+",'steps':[{'action':'place','item':'minecraft:cobblestone','dx':1,'dy':-1,'dz':0}]}")));
        var reply=behavior.learningAction(owner,answer("{'action':'develop','skill':'pave','goal':"+goal+"}"),"place a cobblestone");
        h.assertTrue(reply.startsWith("Designing"),reply);
        Runnable run=()->{
            String preview=behavior.command(owner,"run pave");
            h.assertTrue(preview.contains("approve skill pave"),preview);
            BotManager.get().ask(b,owner,"approve skill pave");
        };
        h.startSequence().thenWaitUntil(()->h.assertTrue(behavior.idle(),behavior.status()))
            .thenExecute(run::run)
            .thenWaitUntil(()->h.assertTrue(behavior.idle() && b.level().getBlockState(pos).is(Blocks.COBBLESTONE),behavior.status()))
            .thenExecute(run::run)
            .thenExecuteAfter(20,()->{
                h.assertTrue(b.getInventory().countItem(Items.COBBLESTONE)==1 && b.record.skills.get("pave")==null &&
                    behavior.command(owner,"show pave").contains("Live trial"),"pre-existing block earned credit");
                b.level().setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
                run.run();
            }).thenWaitUntil(()->h.assertTrue(b.record.skills.get("pave")!=null && b.level().getBlockState(pos).is(Blocks.COBBLESTONE),behavior.status()))
            .thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    private static JsonObject placement(BlockPos pos,String worker){
        var cell=new JsonObject();
        cell.addProperty("block","minecraft:cobblestone");
        cell.addProperty("x",pos.getX());cell.addProperty("y",pos.getY());cell.addProperty("z",pos.getZ());
        if(worker!=null)cell.addProperty("worker",worker);
        return cell;
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_cooperate")
    public static void buildTogether(GameTestHelper h){
        var owner=player(h);
        var lead=bot(h,owner,"Foreman");
        var helper=bot(h,owner,"Mason");
        for(var b:java.util.List.of(lead,helper)){
            b.record.llmMode=true;
            b.brain.accept(Order.stay(b.blockPosition()));
            b.getInventory().clearContent();
            b.getInventory().add(new ItemStack(Items.COBBLESTONE,2));
        }
        var a=lead.blockPosition().east(2);
        var c=lead.blockPosition().west(2);
        var existing=lead.blockPosition().north(2);
        var level=lead.level();
        level.setBlockAndUpdate(existing,Blocks.COBBLESTONE.defaultBlockState());
        var objective=answer("{'action':'objective','blueprint':[]}");
        var rows=objective.getAsJsonArray("blueprint");
        rows.add(placement(a,null));
        rows.add(placement(c,"Mason"));
        rows.add(placement(existing,null));
        var calls=new AtomicInteger();
        LlmService.installClient(q->{calls.incrementAndGet();return CompletableFuture.completedFuture(objective);});
        var m=BotManager.get();
        m.ask(lead,owner,"Build these three blocks with Mason");
        h.startSequence().thenWaitUntil(()->h.assertTrue(lead.brain.behavior.review.waiting(),lead.record.chatWork.status()))
          .thenExecute(()->{
              var restored=dev.autisnautics.npc.bot.BotRecord.load(lead.record.save());
              h.assertTrue(restored.chatWork.status().contains("Blueprint 0/3") && level.isEmptyBlock(a) && level.isEmptyBlock(c),"missing preview state");
              m.ask(lead,owner,"approve order");
              h.assertTrue(helper.record.assignment.busy() && lead.record.order.type==Order.Type.BUILD &&
                  helper.record.order.type==Order.Type.BUILD,"did not divide work");
          }).thenWaitUntil(()->h.assertTrue(lead.record.chatWork.status().startsWith("Complete") &&
              level.getBlockState(a).is(Blocks.COBBLESTONE) && level.getBlockState(c).is(Blocks.COBBLESTONE) &&
              level.getBlockState(existing).is(Blocks.COBBLESTONE) && !helper.record.assignment.busy() &&
              lead.getInventory().countItem(Items.COBBLESTONE)==1 && helper.getInventory().countItem(Items.COBBLESTONE)==1 &&
              calls.get()==1,lead.record.chatWork.status()+" "+helper.brain.debugAction()))
          .thenExecute(()->{NpcGameTests.done(helper);cleanup(h,lead,owner);}).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_repairbuild")
    public static void repairBuild(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Repairer");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        b.getInventory().clearContent();
        b.getInventory().add(new ItemStack(Items.COBBLESTONE,2));
        var pos=b.blockPosition().east(2);
        var level=b.level();
        var objective=answer("{'action':'objective','blueprint':[]}");
        objective.getAsJsonArray("blueprint").add(placement(pos,null));
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(calls.incrementAndGet()==1?objective:answer("{'action':'build'}")));
        var m=BotManager.get();
        m.ask(b,owner,"Build a block here");
        h.startSequence().thenWaitUntil(()->h.assertTrue(b.brain.behavior.review.waiting(),b.record.chatWork.status()))
          .thenExecute(()->{
              level.setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
              m.ask(b,owner,"approve order");
              h.assertTrue(level.getBlockState(pos).is(Blocks.BARREL) && b.record.order.type!=Order.Type.BUILD,"overwrote new obstruction");
              level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
              m.ask(b,owner,"resume task");
          }).thenWaitUntil(()->h.assertTrue(b.brain.behavior.review.waiting(),b.record.chatWork.status()))
          .thenExecute(()->m.ask(b,owner,"approve order"))
          .thenWaitUntil(()->h.assertTrue(b.record.chatWork.status().startsWith("Complete") &&
              level.getBlockState(pos).is(Blocks.COBBLESTONE) && b.getInventory().countItem(Items.COBBLESTONE)==1,b.record.chatWork.status()))
          .thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    /** Opt-in, two separate server JVMs against the same disposable test world. */
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2000,batch="npc_crossprocess")
    public static void deliveryRestart(GameTestHelper h){
        String phase=System.getenv("NPC_DELIVERY_RESTART");
        if(phase==null || !(h.getLevel().getServer() instanceof net.minecraft.gametest.framework.GameTestServer)){
            h.succeed();return;
        }
        var manager=BotManager.get();
        var record=manager.byName("CarryOver");
        boolean resume="resume".equals(phase);
        h.assertTrue(resume || "save".equals(phase),"Use save or resume");
        h.assertTrue(resume==(record!=null),"Unexpected worker state at start of "+phase);
        var level=h.getLevel();
        var owner=resume?player(h,false,record.owner):player(h);
        var calls=new AtomicInteger();
        BlockPos pos;
        BotPlayer b;
        if(resume){
            h.assertTrue(record.chatWork.active() && record.chatWork.status().contains("deposit remaining 3 "),record.chatWork.status());
            pos=Order.load(record.chatWork.save().getCompound("delivery")).pos;
            var chunk=new net.minecraft.world.level.ChunkPos(pos);
            level.setChunkForced(chunk.x,chunk.z,true);
            level.getChunk(pos);
            level.getChunk(record.lastPos);
            owner.teleportTo(record.lastPos.getX()+.5,record.lastPos.getY(),record.lastPos.getZ()+.5);
            b=manager.wake(record,level,Vec3.atBottomCenterOf(record.lastPos));
        }else{
            b=bot(h,owner,"CarryOver");
            b.record.alwaysActive=false;
            b.record.llmMode=true;
            b.getInventory().clearContent();
            b.getInventory().add(new ItemStack(Items.STICK,8));
            pos=b.blockPosition().east();
            level.setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
            var chunk=new net.minecraft.world.level.ChunkPos(pos);
            level.setChunkForced(chunk.x,chunk.z,true);
        }
        var barrel=(net.minecraft.world.Container)level.getBlockEntity(pos);
        h.assertTrue(barrel!=null && barrel.countItem(Items.STICK)==(resume?2:0) &&
            b.getInventory().countItem(Items.STICK)==(resume?6:8),"unexpected saved storage or inventory");
        var transfer=answer("{'action':'deposit','item':'minecraft:stick','count':5}");
        transfer.addProperty("x",pos.getX());transfer.addProperty("y",pos.getY());transfer.addProperty("z",pos.getZ());
        var objective=answer("{'action':'objective'}");
        objective.add("delivery",transfer.deepCopy());
        transfer.addProperty("count",resume?3:2);
        LlmService.installClient(q->{
            int n=calls.incrementAndGet();
            if(resume && !q.orderText().contains("deposit remaining 3 "))return CompletableFuture.failedFuture(new IllegalStateException("Lost partial progress"));
            return CompletableFuture.completedFuture(!resume && n==1?objective:transfer);
        });
        if(!resume)manager.ask(b,owner,"Deliver five sticks to the barrel in two batches");
        h.succeedWhen(()->{
            String status=b.record.chatWork.status();
            h.assertTrue(barrel.countItem(Items.STICK)==(resume?5:2) && b.getInventory().countItem(Items.STICK)==(resume?3:6)
                && (resume?status.startsWith("Complete"):status.contains("deposit remaining 3 "))
                && calls.get()==(resume?1:2),status);
            System.out.println("NPC_RESTART_"+phase+" barrel="+barrel.countItem(Items.STICK)+" inventory="+b.getInventory().countItem(Items.STICK)+" "+status);
            if(resume){
                var chunk=new net.minecraft.world.level.ChunkPos(pos);
                level.setChunkForced(chunk.x,chunk.z,false);
                cleanup(h,b,owner);
            }else{
                manager.sleep(b.record);
                level.getServer().getPlayerList().remove(owner);
                LlmService.installClient(null);LlmService.stop();
            }
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1400,batch="npc_sensorwake")
    public static void sensorWake(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Waiter");
        b.record.llmMode=true;
        b.getInventory().clearContent();
        var pos=b.blockPosition().east();
        var level=b.level();
        level.setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        var wake=answer("{'event':'contents','item':'minecraft:stick','count':4}");
        wake.addProperty("x",pos.getX());wake.addProperty("y",pos.getY());wake.addProperty("z",pos.getZ());
        var objective=answer("{'action':'objective','targets':[{'item':'minecraft:stick','count':4}]}");
        objective.add("wake",wake);
        var withdraw=wake.deepCopy();withdraw.remove("event");withdraw.addProperty("action","withdraw");
        var calls=new AtomicInteger();
        LlmService.installClient(q->CompletableFuture.completedFuture(calls.incrementAndGet()==1?objective:withdraw));
        BotManager.get().ask(b,owner,"When the barrel has four sticks take them");
        h.startSequence().thenWaitUntil(()->h.assertTrue(b.record.chatWork.status().contains("waiting for contents"),b.record.chatWork.status()))
            .thenExecute(()->{
                b.record.chatWork=dev.autisnautics.npc.bot.BotRecord.load(b.record.save()).chatWork;
                level.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
            }).thenExecuteAfter(150,()->{
                h.assertTrue(calls.get()==1,"woke on invalid sensor");
                level.setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
                ((net.minecraft.world.Container)level.getBlockEntity(pos)).setItem(0,new ItemStack(Items.STICK,3));
            }).thenExecuteAfter(120,()->{
                h.assertTrue(calls.get()==1,"woke before target");
                ((net.minecraft.world.Container)level.getBlockEntity(pos)).setItem(0,new ItemStack(Items.STICK,4));
            }).thenWaitUntil(()->h.assertTrue(calls.get()==2 && b.record.chatWork.status().startsWith("Complete") &&
                b.getInventory().countItem(Items.STICK)==4,b.record.chatWork.status()))
            .thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    /** The site supplies power, water and a guarded wash channel. The workers build the processing equipment. */
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=14000,batch="npc_ironproject")
    public static void ironProject(GameTestHelper h) throws Exception {
        if(!net.neoforged.fml.ModList.get().isLoaded("create")){h.succeed();return;}
        var owner=player(h);
        var b=bot(h,owner,"Ironworker");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        var inv=b.getInventory();
        inv.clearContent();
        var site=ironSite(b);
        var level=b.serverLevel();
        var depot=site.depot();var fan=site.fan();var supply=site.supply();
        var barrel=site.barrel();var input=site.input();
        var fanBlock=site.fanBlock();var depotBlock=site.depotBlock();
        var east=net.minecraft.core.Direction.EAST;
        var facing=net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        barrel.setItem(0,new ItemStack(input,1));
        barrel.setItem(1,new ItemStack(fanBlock,1));
        barrel.setItem(2,new ItemStack(depotBlock,2));
        var objective=answer("{'action':'objective','targets':[{'item':'minecraft:iron_nugget','count':9}],'blueprint':[],'milestones':[]}");
        for(String item:java.util.List.of("create:crushed_raw_iron","create:depot","create:encased_fan")){
            var step=placement(supply,null);step.remove("block");
            step.addProperty("action","withdraw");step.addProperty("item",item);
            step.addProperty("count",item.equals("create:depot")?2:1);
            step.addProperty("id",item.substring(7));
            objective.getAsJsonArray("milestones").add(step);
        }
        var work=placement(depot,null);work.addProperty("block","create:depot");
        var drive=placement(fan,null);drive.addProperty("block","create:encased_fan");drive.addProperty("facing","east");
        objective.getAsJsonArray("blueprint").add(work);
        objective.getAsJsonArray("blueprint").add(drive);
        var calls=new AtomicInteger();
        var repair=new AtomicInteger();
        var approvals=new AtomicInteger();
        boolean[] processing={false};
        var client=astra()?astraClient():null;
        LlmService.installClient(q->{
            int n=calls.incrementAndGet();
            if(client!=null)return client.ask(q).thenApply(a->{System.out.println("NPC_IRON_PLAN "+a);return a;});
            return CompletableFuture.completedFuture(n==1?objective:repair.get()==1?answer("{'action':'build'}"):
                answer("{'action':'craft','item':'minecraft:iron_nugget','count':9}"));
        });
        BotManager.get().ask(b,owner,"Build a Create iron washing station, then obtain 9 iron nuggets. Use a blueprint with two cells: create:depot at "+
            depot.toShortString()+" and create:encased_fan facing east at "+fan.toShortString()+
            ". Include three withdrawal milestones before building: 1 create:crushed_raw_iron, 2 create:depot (one spare for repairs) and 1 create:encased_fan from the barrel at "+
            supply.toShortString()+". The motor and water service are provided. If the depot breaks, use action build to restore it. When both cells match, use craft minecraft:iron_nugget count 9 to run the washer.");
        h.onEachTick(()->{
            if(b.brain.behavior.review.waiting()){
                approvals.incrementAndGet();
                BotManager.get().ask(b,owner,"approve order");
            }else if(!b.brain.behavior.idle())java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            if(!level.getBlockState(depot).is(depotBlock) || !level.getBlockState(fan).is(fanBlock))return;
            if(repair.get()==0 && b.record.order.type==Order.Type.STAY){
                level.setBlockAndUpdate(depot,Blocks.AIR.defaultBlockState());
                repair.set(1);
                return;
            }
            if(repair.get()==1){
                level.setBlockAndUpdate(fan.east(),Blocks.WATER.defaultBlockState());
                repair.set(2);
            }
            var handler=level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,depot,net.minecraft.core.Direction.UP);
            if(handler!=null && handler.getStackInSlot(0).is(input))processing[0]=true;
        });
        h.succeedWhen(()->{
            h.assertTrue(b.record.chatWork.status().startsWith("Complete") && approvals.get()==2 &&
                repair.get()==2 && level.getBlockState(fan).getValue(facing)==east && level.getBlockState(depot).is(depotBlock) &&
                barrel.isEmpty() && processing[0] && inv.countItem(input)==0 && inv.countItem(Items.IRON_NUGGET)==9,
                b.record.chatWork.status()+" approvals="+approvals+" stage="+repair+" washing="+processing[0]+" "+b.brain.debugAction());
            System.out.println("NPC_IRON_RESULT calls="+calls+" approvals="+approvals+" nuggets="+inv.countItem(Items.IRON_NUGGET));
            cleanup(h,b,owner);
        });
    }

    private record IronSite(BlockPos depot,BlockPos fan,BlockPos supply,net.minecraft.world.Container barrel,
        net.minecraft.world.item.Item input,net.minecraft.world.level.block.Block fanBlock,net.minecraft.world.level.block.Block depotBlock){}
    private static IronSite ironSite(BotPlayer b) throws Exception {
        var level=b.serverLevel();
        var depot=b.blockPosition().south(3);
        var fan=depot.above().west(2);
        var supply=b.blockPosition().east();
        var registry=net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var east=net.minecraft.core.Direction.EAST;
        var facing=net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        var motorBlock=registry.get(net.minecraft.resources.ResourceLocation.parse("create:creative_motor"));
        var fanBlock=registry.get(net.minecraft.resources.ResourceLocation.parse("create:encased_fan"));
        var depotBlock=registry.get(net.minecraft.resources.ResourceLocation.parse("create:depot"));
        var input=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse("create:crushed_raw_iron"));
        level.setBlockAndUpdate(fan.west(),motorBlock.defaultBlockState().setValue(facing,east));
        var motor=level.getBlockEntity(fan.west());
        var speed=motor.getClass().getField("generatedSpeed").get(motor);
        speed.getClass().getMethod("setValue",int.class).invoke(speed,64);
        for(var p:java.util.List.of(fan.below(),fan.east().north(),fan.east().south(),depot.west().north(),depot.west().south(),depot.west()))
            level.setBlockAndUpdate(p,Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(depot.above(),Blocks.IRON_BARS.defaultBlockState());
        level.setBlockAndUpdate(supply,Blocks.BARREL.defaultBlockState());
        var barrel=(net.minecraft.world.Container)level.getBlockEntity(supply);
        return new IronSite(depot,fan,supply,barrel,input,fanBlock,depotBlock);
    }
    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=12000,batch="npc_sustain")
    public static void sustainIron(GameTestHelper h) throws Exception {
        if(!net.neoforged.fml.ModList.get().isLoaded("create")){h.succeed();return;}
        var owner=player(h);
        var b=bot(h,owner,"Refiner");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        var inv=b.getInventory();
        inv.clearContent();
        var site=ironSite(b);
        var level=b.serverLevel();
        level.setBlockAndUpdate(site.depot(),site.depotBlock().defaultBlockState());
        level.setBlockAndUpdate(site.fan(),site.fanBlock().defaultBlockState().setValue(
            net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING,net.minecraft.core.Direction.EAST));
        level.setBlockAndUpdate(site.fan().east(),Blocks.WATER.defaultBlockState());
        var output=b.blockPosition().west();
        level.setBlockAndUpdate(output,Blocks.BARREL.defaultBlockState());
        var bin=(net.minecraft.world.Container)level.getBlockEntity(output);
        var manager=BotManager.get();
        var request=placement(output,null);request.remove("block");
        request.addProperty("action","maintain");request.addProperty("item","minecraft:iron_nugget");
        request.addProperty("count",9);request.addProperty("batch",9);request.addProperty("continuous",true);
        var input=placement(site.supply(),null);input.remove("block");
        input.addProperty("item","create:crushed_raw_iron");input.addProperty("count",1);
        request.add("input",input);
        var client=astra()?astraClient():null;
        var calls=new AtomicInteger();
        LlmService.installClient(q->{
            calls.incrementAndGet();
            if(client==null)return CompletableFuture.completedFuture(request);
            return client.ask(q).thenApply(r->{System.out.println("NPC_PRODUCTION_RULE "+r);return r;});
        });
        manager.ask(b,owner,"Keep at least 9 minecraft:iron_nugget in the output barrel at "+output.toShortString()+
            " continuously. Use one create:crushed_raw_iron from the input barrel at "+site.supply().toShortString()+
            " per batch of 9 output nuggets. Set up a maintenance rule.");
        var watches=b.record.watches;
        h.startSequence().thenWaitUntil(()->{
            if(!b.brain.behavior.idle())java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
            h.assertTrue(b.brain.behavior.review.waiting() && !watches.active(),"missing review "+watches.summary());
        }).thenExecute(()->manager.ask(b,owner,"approve order"))
        .thenWaitUntil(()->h.assertTrue(watches.summary().contains("waiting for input"),watches.summary()))
        .thenExecute(()->{
            bin.setItem(0,new ItemStack(Items.IRON_NUGGET,2));
            site.barrel().setItem(0,new ItemStack(site.input(),2));
        }).thenWaitUntil(()->h.assertTrue(bin.countItem(Items.IRON_NUGGET)==9 &&
            watches.summary().contains("withdrawn 1, Create collected 9, delivered 7"),watches.summary()))
        .thenExecute(()->{
            manager.ask(b,owner,"pause maintenance");
            bin.clearContent();
        }).thenExecuteAfter(240,()->{
            h.assertTrue(bin.isEmpty() && site.barrel().countItem(site.input())==1 && inv.countItem(Items.IRON_NUGGET)==2,"paused supply changed");
            manager.ask(b,owner,"resume maintenance");
        }).thenWaitUntil(()->h.assertTrue(bin.countItem(Items.IRON_NUGGET)==9 && site.barrel().isEmpty() &&
            inv.countItem(Items.IRON_NUGGET)==2 && watches.summary().contains("withdrawn 2, Create collected 18, delivered 16"),watches.summary()))
        .thenExecute(()->{
            var restored=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(calls.get()==1 && restored.watches.summary().contains("withdrawn 2, Create collected 18, delivered 16") &&
                restored.watches.summary().contains("continuous"),restored.watches.summary());
            h.assertTrue(watches.summary().contains("reading 9") &&
                restored.journal.command("lessons iron").contains("Create collected 9"),"stale delivery or lesson "+watches.summary());
            System.out.println("NPC_PRODUCTION_RESULT "+watches.summary());
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_speedtrial")
    public static void speedTrial(GameTestHelper h) throws Exception {machineTrial(h,"rpm",64);}

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_energytrial")
    public static void energyTrial(GameTestHelper h) throws Exception {machineTrial(h,"energy",1);}

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_fluidtrial")
    public static void fluidTrial(GameTestHelper h) throws Exception {machineTrial(h,"fluid",1000);}

    private static void machineTrial(GameTestHelper h,String source,int count) throws Exception {
        boolean fluid=source.equals("fluid");
        boolean energy=source.equals("energy");
        var mods=net.neoforged.fml.ModList.get();
        if(!mods.isLoaded("create") || energy && !mods.isLoaded("createaddition")){h.succeed();return;}
        var owner=player(h);
        var b=bot(h,owner,"Mechanic");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        var inv=b.getInventory();
        inv.clearContent();
        var level=b.serverLevel();
        var pos=b.blockPosition().east(2);
        var registry=net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var facing=net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        if(fluid){
            level.setBlockAndUpdate(pos,registry.get(net.minecraft.resources.ResourceLocation.parse("create:fluid_tank")).defaultBlockState());
            inv.add(new ItemStack(Items.WATER_BUCKET));
        }else{
            var motorBlock=registry.get(net.minecraft.resources.ResourceLocation.parse("create:creative_motor"));
            level.setBlockAndUpdate(pos.west(),motorBlock.defaultBlockState().setValue(facing,net.minecraft.core.Direction.EAST));
            var motor=level.getBlockEntity(pos.west());
            var speed=motor.getClass().getField("generatedSpeed").get(motor);
            speed.getClass().getMethod("setValue",int.class).invoke(speed,128);
            if(energy){
                var alternator=registry.get(net.minecraft.resources.ResourceLocation.parse("createaddition:alternator"));
                level.setBlockAndUpdate(pos.east(),alternator.defaultBlockState().setValue(facing,net.minecraft.core.Direction.EAST));
            }
            inv.add(new ItemStack(registry.get(net.minecraft.resources.ResourceLocation.parse("create:shaft"))));
        }
        var goal=answer("{'dx':2,'dy':0,'dz':0}");
        goal.addProperty("source",source);goal.addProperty("count",count);
        if(energy)goal.addProperty("dx",3);
        var program=answer("{'action':'plan','skill':'connect','steps':[]}");
        program.add("goal",goal);
        var steps=program.getAsJsonArray("steps");
        steps.add(answer(fluid?"{'action':'deposit','item':'minecraft:water_bucket','count':1,'dx':2,'dy':0,'dz':0}":
            "{'action':'place','item':'create:shaft','dx':2,'dy':-1,'dz':0}"));
        steps.add(answer("{'action':'wait','ticks':60}"));
        var proposal=answer("{'action':'develop','skill':'connect'}");
        proposal.add("goal",goal);
        var behavior=b.brain.behavior;
        LlmService.installClient(q->CompletableFuture.completedFuture(program));
        h.startSequence().thenExecuteAfter(40,()->{
            var reply=behavior.learningAction(owner,proposal,"Connect the equipment.");
            h.assertTrue(reply.startsWith("Designing"),reply+" "+behavior.inspect(answer("{'source':'machine','dx':3,'dy':0,'dz':0}")));
        }).thenWaitUntil(()->h.assertTrue(behavior.idle(),behavior.status()))
        .thenExecute(()->{
            String preview=behavior.command(owner,"run connect");
            h.assertTrue(preview.contains("approve skill connect"),preview+" "+behavior.status());
            BotManager.get().ask(b,owner,"approve skill connect");
        }).thenWaitUntil(()->h.assertTrue(behavior.idle(),behavior.status()))
        .thenExecute(()->{
            var last=b.record.skills.last();
            System.out.println("NPC_MACHINE_TRIAL "+source+" "+last+" "+level.getBlockState(pos));
            h.assertTrue(last.contains("success") && answer(last).get("success").getAsBoolean() &&
                answer(last).get("before").getAsInt()==0 && answer(last).get("after").getAsInt()>=count,last);
            for(int i=0;i<100;i++)b.record.journal.event("noise "+i);
            var saved=dev.autisnautics.npc.bot.BotRecord.load(b.record.save());
            h.assertTrue(saved.journal.command("lessons connect").contains(source),"lost measured outcome");
            cleanup(h,b,owner);
        }).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=1600,batch="npc_noisy")
    public static void noisyWatch(GameTestHelper h){
        var owner=player(h);
        var b=bot(h,owner,"Meter");
        b.record.llmMode=true;
        var pos=b.blockPosition().east();
        var level=b.level();
        level.setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
        var barrel=(net.minecraft.world.Container)level.getBlockEntity(pos);
        BotManager.get().ask(b,owner,"watch contents "+pos.getX()+" "+pos.getY()+" "+pos.getZ()+" 4 minecraft:stick");
        var watches=b.record.watches;
        var journal=b.record.journal;
        h.startSequence().thenWaitUntil(()->h.assertTrue(journal.command("history Alert").contains("Alert:"),"missing alert"))
        .thenExecute(()->barrel.setItem(0,new ItemStack(Items.STICK,4)))
        .thenWaitUntil(()->h.assertTrue(watches.summary().contains("reading 4"),watches.summary()))
        .thenExecute(()->barrel.setItem(0,new ItemStack(Items.STICK,3)))
        .thenWaitUntil(()->h.assertTrue(watches.summary().contains("reading 3"),watches.summary()))
        .thenExecute(()->{
            h.assertTrue(!journal.command("history Recovered").contains("Recovered:"),"one good sample cleared alarm");
            level.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
        }).thenWaitUntil(()->h.assertTrue(watches.summary().contains("unavailable"),watches.summary()))
        .thenExecute(()->{
            level.setBlockAndUpdate(pos,Blocks.BARREL.defaultBlockState());
            ((net.minecraft.world.Container)level.getBlockEntity(pos)).setItem(0,new ItemStack(Items.STICK,6));
        }).thenWaitUntil(()->h.assertTrue(watches.summary().contains("reading 6"),watches.summary()))
        .thenExecute(()->h.assertTrue(!watches.summary().contains("net ") && !journal.command("history Recovered").contains("Recovered:"),"bridged sensor gap"))
        .thenWaitUntil(()->h.assertTrue(journal.command("history Recovered").contains("Recovered:"),"recovery missing"))
        .thenExecute(()->cleanup(h,b,owner)).thenSucceed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=8000,batch="npc_surveywasher")
    public static void surveyWasher(GameTestHelper h) throws Exception {
        if(!net.neoforged.fml.ModList.get().isLoaded("create")){h.succeed();return;}
        var owner=player(h);
        var b=bot(h,owner,"Designer");
        b.record.llmMode=true;
        b.brain.accept(Order.stay(b.blockPosition()));
        var inv=b.getInventory();
        inv.clearContent();
        var level=b.serverLevel();
        var motor=b.blockPosition().south(3).west(3).above();
        var fan=motor.east();
        var depot=fan.east(2).below();
        var water=fan.east();
        var registry=net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var itemRegistry=net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var facing=net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        var motorBlock=registry.get(net.minecraft.resources.ResourceLocation.parse("create:creative_motor"));
        var input=itemRegistry.get(net.minecraft.resources.ResourceLocation.parse("create:crushed_raw_iron"));
        level.setBlockAndUpdate(motor,motorBlock.defaultBlockState().setValue(facing,net.minecraft.core.Direction.EAST));
        var drive=level.getBlockEntity(motor);
        var speed=drive.getClass().getField("generatedSpeed").get(drive);
        speed.getClass().getMethod("setValue",int.class).invoke(speed,64);
        inv.add(new ItemStack(input));
        inv.add(new ItemStack(Items.WATER_BUCKET));
        inv.add(new ItemStack(Items.GLASS,7));
        inv.add(new ItemStack(Items.IRON_BARS));
        for(var part:java.util.List.of("create:encased_fan","create:depot"))
            inv.add(new ItemStack(itemRegistry.get(net.minecraft.resources.ResourceLocation.parse(part))));
        var client=astra()?astraClient():null;
        int[] calls={0},approvals={0};
        LlmService.installClient(q->{
            ++calls[0];
            System.out.println("NPC_DESIGN_CONTEXT "+q.orderText().substring(0,Math.min(1900,q.orderText().length())));
            if(client!=null && calls[0]>6)return CompletableFuture.failedFuture(new IllegalStateException("Washer test exceeded six model calls"));
            if(client!=null)return client.ask(q).thenApply(a->{System.out.println("NPC_DESIGN_REPLY "+a);return a;});
            return CompletableFuture.completedFuture(answer(calls[0]==1?
                "{'action':'objective','washer':true,'targets':[{'item':'minecraft:iron_nugget','count':9}]}":
                "{'action':'craft','item':'minecraft:iron_nugget','count':9}"));
        });
        h.runAfterDelay(60,()->BotManager.get().ask(b,owner,
            "Design and build a working Create washing station using the nearby power and the parts you carry. Choose the layout yourself. Then wash your crushed raw iron into nine iron nuggets."));
        h.onEachTick(()->{
            if(b.brain.behavior.review.waiting() && approvals[0]<3){
                approvals[0]++;
                System.out.println("NPC_DESIGN_APPROVAL "+approvals[0]+" "+b.blockPosition()+" "+b.record.chatWork.status());
                BotManager.get().ask(b,owner,"approve order");
            }else if(!b.brain.behavior.idle())java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
        });
        h.succeedWhen(()->{
            h.assertTrue(b.record.chatWork.status().startsWith("Complete") && approvals[0]==2 &&
                dev.autisnautics.npc.ai.FanWork.washingAt(b,fan,depot) &&
                level.getBlockState(water).is(Blocks.WATER) && inv.countItem(Items.BUCKET)==1 &&
                inv.countItem(Items.GLASS)==0 && inv.countItem(input)==0 && inv.countItem(Items.IRON_NUGGET)==9,
                b.record.chatWork.status()+" "+b.brain.debugAction()+" "+b.blockPosition()+" "+inv.items);
            System.out.println("NPC_DESIGN_RESULT "+b.record.chatWork.status());
            cleanup(h,b,owner);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",timeoutTicks=2500,batch="npc_unloadwatch")
    public static void unloadWatch(GameTestHelper h){
        var level=h.getLevel();
        var owner=player(h);
        var home=owner.blockPosition().offset(2048,0,2048);
        var dest=home.east(112);
        var chunk=new net.minecraft.world.level.ChunkPos(home);
        level.setChunkForced(chunk.x,chunk.z,true);
        level.getChunk(home);
        level.setBlockAndUpdate(home.below(),Blocks.STONE.defaultBlockState());
        var m=BotManager.get();
        var r=m.hire(owner.getUUID(),"gametest","RemoteMeter",level,Vec3.atBottomCenterOf(home),null,true);
        var b=r.entity;
        r.llmMode=true;
        b.brain.accept(Order.stay(home));
        level.getChunk(dest);
        level.setBlockAndUpdate(dest,Blocks.BARREL.defaultBlockState());
        ((net.minecraft.world.Container)level.getBlockEntity(dest)).setItem(0,new ItemStack(Items.STICK,6));
        m.ask(b,owner,"watch contents "+dest.getX()+" "+dest.getY()+" "+dest.getZ()+" 3 minecraft:stick");
        h.assertTrue(r.watches.summary().contains("reading 6"),r.watches.summary());
        h.startSequence().thenWaitUntil(()->h.assertTrue(!level.hasChunkAt(dest) && r.watches.summary().contains("unavailable"),
            "expected sleeping barrel "+r.watches.summary()))
            .thenExecuteAfter(210,()->{
                h.assertTrue(!level.hasChunkAt(dest) && r.watches.summary().contains("unavailable"),"monitor loaded the target chunk");
                level.getChunk(dest);
                var remote=new net.minecraft.world.level.ChunkPos(dest);
                level.setChunkForced(remote.x,remote.z,true);
                ((net.minecraft.world.Container)level.getBlockEntity(dest)).setItem(0,new ItemStack(Items.STICK,1));
            }).thenWaitUntil(()->h.assertTrue(r.watches.summary().contains("reading 1") &&
                r.journal.command("history Alert").contains("Alert:"),r.watches.summary()))
            .thenExecute(()->{
                h.assertTrue(!r.watches.summary().contains("net "),"included unloaded time in trend");
                var remote=new net.minecraft.world.level.ChunkPos(dest);
                level.setChunkForced(remote.x,remote.z,false);
                level.setChunkForced(chunk.x,chunk.z,false);
                cleanup(h,b,owner);
            }).thenSucceed();
    }

    /** {@code /npc llm}: ops change the model live; nobody else can, and the key is never shown or sent. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 200, batch = "npc_llm_live")
    public static void operatorsChangeSettingsLive(GameTestHelper h) throws java.io.IOException {
        String key = "sk-gametest-must-never-appear";
        var server = h.getLevel().getServer();
        var dir = java.nio.file.Files.createTempDirectory("npc-llm-live");
        var file = dir.resolve("autisnautics_npc-llm.toml");
        java.nio.file.Files.writeString(file, dev.autisnautics.npc.llm.LlmSettings.DEFAULTS.toToml());
        LlmService.open(file, dir.resolve("hosts"), url -> key);

        var seen = new StringBuilder();
        var capture = new net.minecraft.commands.CommandSource() {
            @Override public void sendSystemMessage(net.minecraft.network.chat.Component m) {
                seen.append(m.getString()).append(m).append('\n');
            }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        var op = server.createCommandSourceStack().withSource(capture).withPermission(2);
        var admin = op.withPermission(4);
        java.util.function.BiConsumer<net.minecraft.commands.CommandSourceStack, String> run =
            (source, command) -> server.getCommands().performPrefixedCommand(source, command);

        GameProfile profile = new GameProfile(java.util.UUID.randomUUID(), "test-mock-player");
        ClientInformation info = ClientInformation.createDefault();
        ServerPlayer guest = new ServerPlayer(server, h.getLevel(), profile, info);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel wire = new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        server.getPlayerList().placeNewPlayer(connection, guest,
            new CommonListenerCookie(profile, 0, info, false, ConnectionType.NEOFORGE));

        try {
            h.assertTrue(LlmService.client() == null && LlmService.status().offBecause() != null, "on with empty settings");
            String untouched = java.nio.file.Files.readString(file);
            run.accept(guest.createCommandSourceStack(), "npc llm set url https://guest.invalid/v1/chat/completions");
            run.accept(guest.createCommandSourceStack(), "npc llm set enabled true");
            run.accept(guest.createCommandSourceStack(), "npc llm trust");
            h.assertTrue(java.nio.file.Files.readString(file).equals(untouched), "a player without op changed the settings");

            run.accept(op, "npc llm set url https://one.invalid/v1/chat/completions");
            run.accept(op, "npc llm set model first-model");
            run.accept(op, "npc llm set routineModel small-model");
            run.accept(op, "npc llm set maxTokensPerDay 1234");
            run.accept(op, "npc llm set maxRequestsPerMinute 7");
            run.accept(op, "npc llm set perPlayerPerMinute 3");
            run.accept(op, "npc llm set enabled true");
            var s = LlmService.status().settings();
            h.assertTrue(s.enabled() && s.model().equals("first-model") && s.routineModel().equals("small-model")
                && s.maxTokensPerDay() == 1234 && s.maxRequestsPerMinute() == 7 && s.perPlayerPerMinute() == 3,
                "not applied: " + s);
            var first = LlmService.client();
            h.assertTrue(first != null, "no client: " + LlmService.status().offBecause());

            run.accept(op, "npc llm set maxTokensPerDay lots");
            h.assertTrue(LlmService.status().settings().maxTokensPerDay() == 1234, "bad value accepted");
            run.accept(op, "npc llm set model second-model");
            h.assertTrue(LlmService.client() != null && LlmService.client() != first, "client not replaced");

            String good = java.nio.file.Files.readString(file);
            java.nio.file.Files.writeString(file, "enabled = maybe");
            run.accept(op, "npc llm reload");
            h.assertTrue(LlmService.client() != null && LlmService.status().fileProblem() != null
                && LlmService.status().settings().model().equals("second-model"), "bad edit not held off");
            java.nio.file.Files.writeString(file, good.replace("second-model", "third-model"));
            run.accept(op, "npc llm reload");
            h.assertTrue(LlmService.status().fileProblem() == null
                && LlmService.status().settings().model().equals("third-model"), "file edit not read");

            run.accept(op, "npc llm set url https://two.invalid/v1/chat/completions");
            h.assertTrue(LlmService.client() == null, "the key followed the url to another host");
            run.accept(op, "npc llm trust");
            h.assertTrue(LlmService.client() == null, "level 2 moved the key");
            run.accept(admin, "npc llm trust");
            h.assertTrue(LlmService.client() != null, "trust did nothing: " + LlmService.status().offBecause());
            run.accept(op, "npc llm status");

            h.assertTrue(seen.indexOf("third-model") >= 0, "status did not name the model");
            h.assertTrue(seen.indexOf(key) < 0, "the key was printed");
            h.assertTrue(!java.nio.file.Files.readString(file).contains(key), "the key was written to the settings");
            for (Object packet : wire.outboundMessages()) {
                String text = String.valueOf(packet);
                h.assertTrue(!text.contains(key) && !text.contains("one.invalid") && !text.contains("two.invalid"),
                    "sent to a player: " + packet.getClass().getSimpleName());
            }
        } finally {
            LlmService.stop();
            server.getPlayerList().remove(guest);
        }
        h.succeed();
    }

    /** The settings screen's packets: op only, one change per save, never over a newer file, never a key. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 200, batch = "npc_llm_screen")
    public static void settingsScreenPacketsAreChecked(GameTestHelper h) throws Exception {
        String key = "sk-screen-gametest-must-never-appear";
        var dir = java.nio.file.Files.createTempDirectory("npc-llm-screen");
        var file = dir.resolve("autisnautics_npc-llm.toml");
        java.nio.file.Files.writeString(file, dev.autisnautics.npc.llm.LlmSettings.DEFAULTS.toToml());
        LlmService.open(file, dir.resolve("hosts"), url -> key);
        var op = player(h, true);
        var guest = player(h);
        var states = new java.util.ArrayList<LlmAdmin.State>();
        String one = "https://one.invalid/v1/chat/completions";
        try {
            String untouched = java.nio.file.Files.readString(file);
            var denied = LlmAdmin.query(guest);
            h.assertTrue(denied.outcome() == LlmAdmin.Outcome.DENIED, "a player without op could read");
            var seen = LlmAdmin.query(op);
            h.assertTrue(seen.outcome() == LlmAdmin.Outcome.CURRENT && !seen.offBecause().isEmpty(), "op could not read");

            var wanted = new LlmAdmin.Save(seen.settings().revision(), true, one, "first-model", "small-model", 1234, 7, 3);
            var forbidden = LlmAdmin.save(guest, wanted);
            h.assertTrue(forbidden.outcome() == LlmAdmin.Outcome.DENIED && forbidden.equals(denied),
                "a player without op could write, or learned something");
            h.assertTrue(java.nio.file.Files.readString(file).equals(untouched), "a player without op changed the file");

            var refused = LlmAdmin.save(op, new LlmAdmin.Save(seen.settings().revision(), true, one, "first-model", "", -1, 7, 3));
            h.assertTrue(refused.outcome() == LlmAdmin.Outcome.REFUSED && refused.refusal().contains("maxTokensPerDay"),
                "bad value accepted: " + refused);
            h.assertTrue(java.nio.file.Files.readString(file).equals(untouched), "part of a refused form was saved");

            var saved = LlmAdmin.save(op, wanted);
            var s = LlmService.status().settings();
            h.assertTrue(saved.outcome() == LlmAdmin.Outcome.SAVED && s.enabled() && s.url().equals(one)
                && s.model().equals("first-model") && s.routineModel().equals("small-model") && s.maxTokensPerDay() == 1234
                && s.maxRequestsPerMinute() == 7 && s.perPlayerPerMinute() == 3, "not applied: " + s);
            h.assertTrue(LlmService.client() != null && saved.offBecause().isEmpty(), "not live: " + saved.offBecause());
            h.assertTrue(saved.key() == dev.autisnautics.npc.llm.KeyState.THIS_HOST, "key state " + saved.key());

            java.nio.file.Files.writeString(file, java.nio.file.Files.readString(file).replace("first-model", "by-hand"));
            var stale = LlmAdmin.save(op, new LlmAdmin.Save(saved.settings().revision(), true, one, "from-screen", "", 1, 1, 1));
            h.assertTrue(stale.outcome() == LlmAdmin.Outcome.STALE && stale.settings().model().equals("by-hand")
                && java.nio.file.Files.readString(file).contains("by-hand"), "a newer file was overwritten: " + stale);

            var moved = LlmAdmin.save(op, new LlmAdmin.Save(stale.settings().revision(), true,
                "https://two.invalid/v1/chat/completions", "by-hand", "", 1234, 7, 3));
            h.assertTrue(moved.outcome() == LlmAdmin.Outcome.SAVED && LlmService.client() == null
                && moved.key() == dev.autisnautics.npc.llm.KeyState.OTHER_HOST, "the key followed the url: " + moved);

            java.util.Collections.addAll(states, denied, seen, forbidden, refused, saved, stale, moved);
            String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            for (var state : states) {
                var bytes = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
                LlmAdmin.State.CODEC.encode(bytes, state);
                String text = bytes.toString(java.nio.charset.StandardCharsets.ISO_8859_1);
                for (int i = 0; i + 8 <= key.length(); i++)
                    h.assertTrue(!text.contains(key.substring(i, i + 8)), "key material in " + state.outcome());
                h.assertTrue(!text.contains(digest.substring(0, 16)), "key digest in " + state.outcome());
                h.assertTrue(LlmAdmin.State.CODEC.decode(bytes).equals(state), "packet does not round trip");
            }
            boolean bounded = false;
            try {
                LlmAdmin.Save.CODEC.encode(new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer()),
                    new LlmAdmin.Save(0, true, "x".repeat(dev.autisnautics.npc.llm.LlmSettings.MAX_URL + 1), "", "", 1, 1, 1));
            } catch (RuntimeException expected) {
                bounded = true;
            }
            h.assertTrue(bounded, "an oversized url went into a packet");
        } finally {
            LlmService.stop();
            h.getLevel().getServer().getPlayerList().remove(op);
            h.getLevel().getServer().getPlayerList().remove(guest);
        }
        h.succeed();
    }

    /** NeoForge's screen shows the raw translation key for any option without a label. */
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_llm_screen")
    public static void everyServerOptionHasAnEnglishLabel(GameTestHelper h) throws java.io.IOException {
        try (var in = NpcMod.class.getResourceAsStream("/assets/autisnautics_npc/lang/en_us.json")) {
            var lang = JsonParser.parseString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                .getAsJsonObject();
            var missing = new java.util.ArrayList<String>();
            unlabelled(dev.autisnautics.npc.config.NpcConfig.SPEC.getValues().valueMap(), lang, missing);
            h.assertTrue(missing.isEmpty(), "no label for " + missing);
        }
        h.succeed();
    }

    private static void unlabelled(java.util.Map<String, Object> options, JsonObject lang, java.util.List<String> missing) {
        options.forEach((name, value) -> {
            String label = NpcMod.MODID + ".configuration." + name;
            if (value instanceof com.electronwill.nightconfig.core.UnmodifiableConfig section) {
                if (!lang.has(label)) missing.add(label);
                unlabelled(section.valueMap(), lang, missing);
                return;
            }
            var option = (net.neoforged.neoforge.common.ModConfigSpec.ConfigValue<?>) value;
            net.neoforged.neoforge.common.ModConfigSpec.ValueSpec spec =
                dev.autisnautics.npc.config.NpcConfig.SPEC.getSpec().get(option.getPath());
            String comment = spec.getComment();
            if (comment != null && comment.startsWith(dev.autisnautics.npc.config.NpcConfig.MOVED)) return;
            if (!lang.has(label)) missing.add(label);
            if ((comment == null || comment.isBlank()) && !lang.has(label + ".tooltip")) missing.add(label + ".tooltip");
        });
    }
}
