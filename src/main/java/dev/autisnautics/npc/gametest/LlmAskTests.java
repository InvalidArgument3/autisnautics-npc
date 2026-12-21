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

    private static ServerPlayer player(GameTestHelper h) {return player(h,false);}
    private static ServerPlayer player(GameTestHelper h,boolean admin) {
        var server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(java.util.UUID.randomUUID(), "test-mock-player");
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
            if(n==2) h.assertTrue(q.recentMessages().getLast().contains("Inventory target unmet"),"no feedback");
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
            sequence.thenExecute(()->behavior.command(owner,"run table"))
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
}
