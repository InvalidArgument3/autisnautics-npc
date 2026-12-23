package dev.autisnautics.npc.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.llm.OrderReader;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.network.CommonListenerCookie;

/** Checked JSON orders (L1): a table of good and bad inputs. */
@PrefixGameTestTemplate(false)
public final class OrderReaderTests {

    private static ServerPlayer player(GameTestHelper h, boolean login) {
        // Model a matching NeoForge peer, like NpcGameTests.owner does.
        var server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(java.util.UUID.randomUUID(), "test-mock-player");
        ClientInformation info = ClientInformation.createDefault();
        ServerPlayer p = new ServerPlayer(server, h.getLevel(), profile, info) {
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return true; }
        };
        if (login) {
            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            new EmbeddedChannel(connection);
            NetworkRegistry.configureMockConnection(connection);
            server.getPlayerList().placeNewPlayer(connection, p,
                new CommonListenerCookie(profile, 0, info, false, ConnectionType.NEOFORGE));
        }
        return p;
    }

    private static BotPlayer botFor(GameTestHelper h, ServerPlayer asker) {
        for (int x = 0; x <= 16; x++)
            for (int z = 0; z <= 10; z++)
                h.setBlock(x, 0, z, Blocks.STONE);
        Vec3 at = h.absoluteVec(new Vec3(8.5, 1, 4.5));
        String name = "JT" + System.nanoTime() % 100000;
        var r = BotManager.get().hire(asker.getUUID(), "gametest", name, h.getLevel(), at, null, true);
        if (r.entity == null) throw new IllegalStateException("bot did not spawn");
        return r.entity;
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static void ok(GameTestHelper h, OrderReader.Result r, Order.Type type) {
        h.assertTrue(r.error() == null && r.order() != null && r.order().type == type,
            "expected ok " + type + " got error=" + r.error() + " order=" + (r.order() == null ? null : r.order().type));
    }

    private static void bad(GameTestHelper h, OrderReader.Result r, String contains) {
        h.assertTrue(r.order() == null && r.error() != null && r.error().contains(contains),
            "expected error containing '" + contains + "' got error=" + r.error() + " order=" + r.order());
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 300, batch = "npc_orderreader")
    public static void checksJsonOrders(GameTestHelper h) {
        ServerPlayer asker = player(h, true);
        BotPlayer bot = botFor(h, asker);
        BlockPos bp = bot.blockPosition();
        Zombie zombie = h.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(15, 1, 9));
        Sheep sheep = h.spawnWithNoFreeWill(EntityType.SHEEP, new BlockPos(16, 1, 9));
        ServerPlayer other = player(h, false);

        bad(h, OrderReader.read(json("{\"action\":\"dance\"}"), bot, asker), "Unknown action");
        bad(h, OrderReader.read(json("{\"action\":\"gather\",\"block\":\"minecraft:not_a_block\"}"), bot, asker), "Unknown block");
        bad(h, OrderReader.read(json("{\"action\":\"gather\",\"block\":\"minecraft:oak_log\",\"count\":-1}"), bot, asker), "between 0 and 2304");
        bad(h, OrderReader.read(json("{\"action\":\"craft\",\"item\":\"minecraft:oak_planks\",\"count\":2305}"), bot, asker), "between 0 and 2304");
        bad(h, OrderReader.read(json("{\"action\":\"goto\",\"x\":%d,\"y\":1,\"z\":1}".formatted(bp.getX() + 10000)), bot, asker),
            "too far away");
        bad(h, OrderReader.read(json("{\"action\":\"attack\",\"entity_type\":\"minecraft:player\"}"), bot, asker),
            "cannot attack a player");
        bad(h, OrderReader.read(json("{\"action\":\"goto\",\"y\":1,\"z\":2}"), bot, asker), "x is missing");
        bad(h, OrderReader.read(json("{\"action\":\"gather\",\"block\":\"minecraft:oak_log\",\"count\":\"three\"}"), bot, asker),
            "count must be a whole number");
        bad(h, OrderReader.read(json("{\"action\":\"goto\",\"x\":\"1\",\"y\":1,\"z\":2}"), bot, asker), "x must be a whole number");
        bad(h, OrderReader.read(json("{\"action\":\"guard\",\"radius\":100}"), bot, asker), "between 1 and 48");
        bad(h, OrderReader.read(json("{\"action\":\"guard\",\"radius\":0}"), bot, asker), "between 1 and 48");
        bad(h, OrderReader.read(json("{\"action\":\"follow\"}"), bot, other), "not yours");
        bad(h, OrderReader.read(json("{\"action\":\"attack\",\"entity_type\":\"minecraft:creeper\"}"), bot, asker), "nearby");
        bad(h, OrderReader.read(json("{\"action\":\"craft\",\"item\":\"minecraft:not_an_item\"}"), bot, asker), "Unknown item");
        bad(h, OrderReader.read(json("{}"), bot, asker), "No action");

        ok(h, OrderReader.read(json("{\"action\":\"follow\"}"), bot, asker), Order.Type.FOLLOW);
        ok(h, OrderReader.read(json("{\"action\":\"stay\"}"), bot, asker), Order.Type.STAY);
        ok(h, OrderReader.read(json("{\"action\":\"come\"}"), bot, asker), Order.Type.GOTO);
        ok(h, OrderReader.read(json("{\"action\":\"none\"}"), bot, asker), Order.Type.FOLLOW);
        ok(h, OrderReader.read(json("{\"action\":\"goto\",\"x\":%d,\"y\":%d,\"z\":%d}".formatted(bp.getX() + 2, bp.getY(), bp.getZ())), bot, asker), Order.Type.GOTO);
        ok(h, OrderReader.read(json("{\"action\":\"guard\",\"radius\":5}"), bot, asker), Order.Type.GUARD);
        var gather = OrderReader.read(json("{\"action\":\"gather\",\"block\":\"minecraft:oak_log\",\"count\":3,\"radius\":4}"), bot, asker);
        ok(h, gather, Order.Type.GATHER);
        h.assertTrue(gather.order().count == 3 && gather.order().radius == 4, "gather fields: " + gather.order().count + "/" + gather.order().radius);
        ok(h, OrderReader.read(json("{\"action\":\"craft\",\"item\":\"minecraft:oak_planks\",\"count\":2}"), bot, asker), Order.Type.CRAFT);
        ok(h, OrderReader.read(json("{\"action\":\"deposit\",\"x\":%d,\"y\":%d,\"z\":%d,\"item\":\"minecraft:oak_planks\",\"count\":5}".formatted(bp.getX() + 1, bp.getY(), bp.getZ())), bot, asker), Order.Type.DEPOSIT);
        ok(h, OrderReader.read(json("{\"action\":\"withdraw\",\"x\":%d,\"y\":%d,\"z\":%d}".formatted(bp.getX() + 1, bp.getY(), bp.getZ())), bot, asker), Order.Type.WITHDRAW);
        var attackZombie = OrderReader.read(json("{\"action\":\"attack\",\"entity_type\":\"minecraft:zombie\"}"), bot, asker);
        ok(h, attackZombie, Order.Type.ATTACK);
        h.assertTrue(zombie.getUUID().equals(attackZombie.order().target), "attack target is not the zombie");
        var attackSheep = OrderReader.read(json("{\"action\":\"attack\",\"entity_type\":\"minecraft:sheep\"}"), bot, asker);
        ok(h, attackSheep, Order.Type.ATTACK);
        h.assertTrue(sheep.getUUID().equals(attackSheep.order().target), "attack target is not the sheep");

        String longText = "a".repeat(5000);
        var say = OrderReader.read(json("{\"action\":\"say\",\"text\":\"%s\"}".formatted(longText)), bot, asker);
        ok(h, say, Order.Type.SAY);
        h.assertTrue(say.order().blocks.length() == 1200, "say text cut to " + say.order().blocks.length());

        // and a say order actually says something, then hands back
        bot.brain.accept(say.order());
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order.type == Order.Type.FOLLOW, "say order did not hand back");
            h.getLevel().getServer().getPlayerList().remove(asker);
            NpcGameTests.done(bot);
        });
    }
}
