package dev.autisnautics.npc.gametest;

import com.mojang.authlib.properties.Property;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.skin.SkinSource;
import dev.autisnautics.npc.skin.Skins;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** /npc skin: who may use it, what it keeps, what watchers are sent, and what a failed look-up leaves. */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public class SkinTests {
    private static final String COPIED = textures("copied"), HIRED = textures("hired");

    private static String textures(String name) {
        return Base64.getEncoder().encodeToString(
            ("{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + name + "\"}}}")
                .getBytes(StandardCharsets.UTF_8));
    }

    private static void floor(GameTestHelper h) {
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) h.setBlock(x, 0, z, Blocks.STONE);
    }

    private static BotRecord hire(GameTestHelper h, ServerPlayer owner, String name, int x) {
        return BotManager.get().hire(owner.getUUID(), owner.getGameProfile().getName(), name, h.getLevel(),
            h.absoluteVec(new Vec3(x + 0.5, 1, 2.5)), null, true);
    }

    /** Runs a command as that source and records what it is told. */
    private static void run(GameTestHelper h, CommandSourceStack as, List<String> told, String command) {
        var recorder = new CommandSource() {
            @Override public void sendSystemMessage(Component message) {
                // a failure arrives wrapped in an empty red component
                Component inner = message.getSiblings().isEmpty() ? message : message.getSiblings().getFirst();
                told.add(inner.getContents() instanceof TranslatableContents t ? t.getKey() : message.getString());
            }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        try {
            h.getLevel().getServer().getCommands().getDispatcher().execute(command, as.withSource(recorder));
        } catch (CommandSyntaxException e) {
            Component message = Component.empty();
            if (e.getRawMessage() instanceof Component c) message = c;
            told.add("refused:" + (message.getContents() instanceof TranslatableContents t ? t.getKey() : e.getMessage()));
        }
    }

    private static List<String> run(GameTestHelper h, ServerPlayer player, String command) {
        var told = new ArrayList<String>();
        run(h, player.createCommandSourceStack(), told, command);
        return told;
    }

    private static boolean refused(List<String> told) {
        return told.size() == 1 && told.getFirst().startsWith("refused:");
    }

    private static String base(BotRecord r) {
        return r.entity.getGameProfile().getProperties().get(BotRecord.SKIN_PROPERTY).stream()
            .map(Property::value).findFirst().orElse(null);
    }

    private static String worn(BotRecord r) {
        return r.entity.getGameProfile().getProperties().get("textures").stream()
            .map(Property::value).findFirst().orElse(null);
    }

    @GameTest(template = "arena", timeoutTicks = 100)
    public static void skinPermissionAndBadInput(GameTestHelper h) {
        floor(h);
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        ServerPlayer other = ChunkAndPlanningGameTests.mockOwner(h, 5, 1, 4);
        BotRecord r = hire(h, owner, "SkinGuard", 1);
        h.assertTrue(!other.createCommandSourceStack().hasPermission(2), "mock player must not be op");
        for (String command : new String[]{"default alex", "reset", "player Notch", "url https://example.org/a.png"}) {
            var told = run(h, other, "npc skin SkinGuard " + command);
            h.assertTrue(refused(told), "a stranger ran " + command + ": " + told);
        }
        for (String command : new String[]{"default herobrine", "default steve medium", "url http://example.org/a.png",
                "url https://user@example.org/a.png", "url https://example.org/a.png wide", "player Not.A.Name", ""}) {
            var told = run(h, owner, "npc skin SkinGuard " + command);
            h.assertTrue(refused(told), "accepted '" + command + "': " + told);
        }
        boolean links = NpcConfig.SKIN_LINKS.get();
        NpcConfig.SKIN_LINKS.set(false);
        var off = run(h, owner, "npc skin SkinGuard url https://example.org/a.png");
        NpcConfig.SKIN_LINKS.set(links);
        h.assertTrue(off.equals(List.of("refused:autisnautics_npc.skin.links_off")), "switch ignored: " + off);
        h.assertTrue(r.worn == null, "a refused command changed the skin");

        var console = new ArrayList<String>();
        run(h, h.getLevel().getServer().createCommandSourceStack(), console, "npc skin SkinGuard default kai");
        h.assertTrue("wide/kai".equals(base(r)), "an op may change any NPC: " + console);
        BotManager.get().dismiss(r);
        ChunkAndPlanningGameTests.releaseOwners(owner, other);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 60)
    public static void skinKeptWithItemsAndOrders(GameTestHelper h) {
        floor(h);
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        BotManager m = BotManager.get();
        BotRecord r = hire(h, owner, "SkinKeep", 1);
        var bot = r.entity;
        bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 3));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        int players = h.getLevel().getServer().getPlayerList().getPlayerCount();
        var id = r.id;

        run(h, owner, "npc skin SkinKeep default alex");
        h.assertTrue("slim/alex".equals(base(r)), "alex has slim arms unless asked: " + base(r));
        h.assertTrue(r.entity == bot && !bot.isRemoved() && bot.getUUID().equals(id), "the NPC was replaced");
        h.assertTrue(h.getLevel().getServer().getPlayerList().getPlayerCount() == players, "duplicated or kicked");
        h.assertTrue(bot.getInventory().getItem(0).getCount() == 3 && r.order.type == Order.Type.STAY,
            "items or order lost");
        var saved = BotRecord.load(r.save());
        h.assertTrue(r.worn.equals(saved.worn), "not saved");

        Vec3 pos = bot.position();
        m.sleep(r);
        m.wake(r, h.getLevel(), pos);
        h.assertTrue("slim/alex".equals(base(r)), "lost by sleeping");
        var data = m.packageBot(r);
        BotRecord back = m.unpackBot(data, h.getLevel(), pos);
        h.assertTrue("slim/alex".equals(base(back)), "lost in the hiring contract");
        h.assertTrue(back.entity.getInventory().getItem(0).getCount() == 3, "items lost in the contract");

        // Reset goes back to the skin from hiring.
        back.skinValue = HIRED;
        back.skinSignature = "sig";
        run(h, owner, "npc skin SkinKeep default steve classic");
        h.assertTrue("wide/steve".equals(base(back)) && worn(back) == null, "base skin not on");
        run(h, owner, "npc skin SkinKeep reset");
        h.assertTrue(base(back) == null && HIRED.equals(worn(back)) && back.worn == null, "reset");
        run(h, owner, "npc skin all default zuri slim");
        h.assertTrue("slim/zuri".equals(base(back)), "all selector");

        m.dismiss(back);
        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 400)
    public static void skinKeptAfterDeath(GameTestHelper h) {
        floor(h);
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        BotRecord r = hire(h, owner, "SkinDead", 1);
        run(h, owner, "npc skin SkinDead default sunny slim");
        var first = r.entity;
        first.kill();
        h.succeedWhen(() -> {
            h.assertTrue(r.entity != null && r.entity != first && r.entity.isAlive(), "waiting for respawn");
            h.assertTrue("slim/sunny".equals(base(r)), "lost by dying");
            BotManager.get().dismiss(r);
            ChunkAndPlanningGameTests.releaseOwners(owner);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 100)
    public static void skinShownToWatchers(GameTestHelper h) {
        floor(h);
        var server = h.getLevel().getServer();
        ServerPlayer watcher = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        BotRecord r = hire(h, watcher, "SkinSeen", 1);
        var channel = (EmbeddedChannel) watcher.connection.getConnection().channel();
        h.startSequence().thenWaitUntil(() -> {
                // A player that never moves is never offered the NPC again, once its chunk has arrived.
                h.getLevel().getChunkSource().move(watcher);
                h.assertTrue(packets(channel).stream().anyMatch(p -> p instanceof ClientboundAddEntityPacket a
                    && a.getId() == r.entity.getId()), "watcher does not see the NPC yet");
            })
            .thenExecute(() -> {
                channel.outboundMessages().clear();
                run(h, watcher, "npc skin SkinSeen default makena");
                var sent = packets(channel);
                int forget = -1, info = -1, gone = -1, again = -1;
                for (int i = 0; i < sent.size(); i++) {
                    var p = sent.get(i);
                    if (p instanceof ClientboundPlayerInfoRemovePacket x && x.profileIds().contains(r.id)) forget = i;
                    if (p instanceof ClientboundPlayerInfoUpdatePacket x && x.entries().stream().anyMatch(e ->
                            e.profileId().equals(r.id) && !e.listed() && e.profile().getProperties()
                                .get(BotRecord.SKIN_PROPERTY).stream().anyMatch(v -> v.value().equals("wide/makena"))))
                        info = i;
                    if (p instanceof ClientboundRemoveEntitiesPacket x && x.getEntityIds().contains(r.entity.getId()))
                        gone = i;
                    if (p instanceof ClientboundAddEntityPacket x && x.getId() == r.entity.getId()) again = i;
                }
                h.assertTrue(forget >= 0 && forget < info && info < again && gone >= 0 && gone < again,
                    "order of " + forget + " " + info + " " + gone + " " + again);
                var queued = ((ClientboundPlayerInfoUpdatePacket) sent.get(info)).entries().stream()
                    .filter(e -> e.profileId().equals(r.id)).findFirst().orElseThrow().profile();
                channel.outboundMessages().clear();
                run(h, watcher, "npc skin SkinSeen default makena");
                h.assertTrue(packets(channel).stream().noneMatch(p -> p instanceof ClientboundPlayerInfoRemovePacket),
                    "nothing changed, yet the NPC was sent again");
                // The network thread may still be writing an earlier packet: a later change must not reach into it.
                run(h, watcher, "npc skin SkinSeen default zuri");
                h.assertTrue(queued.getProperties().get(BotRecord.SKIN_PROPERTY).stream()
                    .allMatch(v -> v.value().equals("wide/makena")), "a packet already sent changed with the skin");
                BotManager.get().dismiss(r);
                ChunkAndPlanningGameTests.releaseOwners(watcher);
            }).thenSucceed();
    }

    private static void pause() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<Packet<?>> packets(EmbeddedChannel channel) {
        var out = new ArrayList<Packet<?>>();
        channel.flush(); // the server holds packets back until the end of its tick
        for (Object message : channel.outboundMessages()) {
            if (message instanceof ClientboundBundlePacket bundle) bundle.subPackets().forEach(out::add);
            else if (message instanceof Packet<?> packet) out.add(packet);
        }
        return out;
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_skin_lookup")
    public static void skinLookupsAndFailures(GameTestHelper h) {
        floor(h);
        ServerPlayer a = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        ServerPlayer b = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 5);
        ServerPlayer c = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 6);
        ServerPlayer d = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 7);
        BotRecord fail = hire(h, a, "SkinFail", 1), good = hire(h, b, "SkinGood", 2), late = hire(h, c, "SkinLate", 3),
            copy = hire(h, d, "SkinCopy", 5);
        var returned = new AtomicBoolean();
        var answer = new java.util.concurrent.CountDownLatch(1);
        SkinSource real = Skins.source;
        Skins.source = new SkinSource() {
            @Override public Signed player(String name) throws Failed {
                if (name.equals("Offline")) throw new Failed(Reason.NETWORK);
                if (name.equals("Slow")) {
                    try {
                        answer.await();
                    } catch (InterruptedException ignored) {
                    }
                    returned.set(true);
                }
                if (name.equals("Good") || name.equals("Slow")) return new Signed(COPIED, "sig");
                throw new Failed(Reason.UNKNOWN_PLAYER);
            }
            @Override public Signed link(String url, Boolean slim) throws Failed {
                throw new Failed(Reason.BAD_IMAGE, "no");
            }
        };
        run(h, a, "npc skin SkinFail default ari");
        var toldFail = new ArrayList<String>();
        run(h, a.createCommandSourceStack(), toldFail, "npc skin SkinFail player Offline");
        var again = run(h, a, "npc skin SkinFail player Good");
        var toldLink = new ArrayList<String>();
        run(h, a.createCommandSourceStack(), toldLink, "npc skin SkinGood url https://example.org/a.png");
        run(h, b, "npc skin SkinGood player Good");
        run(h, c, "npc skin SkinLate player Slow");
        run(h, c, "npc skin SkinLate default noor"); // chosen while the look-up is still out
        answer.countDown();

        // An online player's skin is copied as they wear it, without asking Mojang.
        a.getGameProfile().getProperties().put("textures", new Property("textures", HIRED, "sig"));
        run(h, d, "npc skin SkinCopy player " + a.getGameProfile().getName());

        h.startSequence()
            .thenWaitUntil(() -> {
                pause(); // test ticks run flat out; give the look-up threads some real time
                h.assertTrue(toldFail.contains("autisnautics_npc.skin.network"), "no failure message yet " + toldFail);
                h.assertTrue(COPIED.equals(worn(good)), "player skin not on yet");
                h.assertTrue(returned.get(), "slow look-up still out");
            })
            .thenExecuteAfter(10, () -> {
                Skins.source = real;
                h.assertTrue("wide/ari".equals(base(fail)), "a failed look-up changed the skin");
                h.assertTrue(again.contains("refused:autisnautics_npc.skin.running")
                    || again.contains("refused:autisnautics_npc.skin.wait"), "no rate limit: " + again);
                h.assertTrue(toldLink.contains("refused:autisnautics_npc.cmd.no_bot"), "not a's NPC: " + toldLink);
                h.assertTrue("wide/noor".equals(base(late)) && worn(late) == null, "the late answer won");
                h.assertTrue(HIRED.equals(worn(copy)), "online player's skin not copied: " + worn(copy));
                h.assertTrue(COPIED.equals(BotRecord.load(good.save()).worn.value()), "not saved");
                for (BotRecord r : new BotRecord[]{fail, good, late, copy}) BotManager.get().dismiss(r);
                ChunkAndPlanningGameTests.releaseOwners(a, b, c, d);
            })
            .thenSucceed();
    }
}
