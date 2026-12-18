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
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.block.Blocks;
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

    private static ServerPlayer player(GameTestHelper h) {
        var server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(java.util.UUID.randomUUID(), "test-mock-player");
        ClientInformation info = ClientInformation.createDefault();
        ServerPlayer p = new ServerPlayer(server, h.getLevel(), profile, info) {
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
        BotManager.chat(asker, "@ChattyA guard me");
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
}
