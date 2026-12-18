package dev.autisnautics.npc.gametest;

import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Bots handing things to each other (S1). */
@PrefixGameTestTemplate(false)
public final class GiveTests {

    private static void floor(GameTestHelper h) {
        for (int x = 0; x <= 18; x++)
            for (int z = 0; z <= 10; z++)
                h.setBlock(x, 0, z, Blocks.STONE);
    }

    private static int count(BotPlayer bot, Item item) {
        int n = 0;
        for (int i = 0; i < bot.getInventory().getContainerSize(); i++) {
            ItemStack s = bot.getInventory().getItem(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    private static ServerPlayer player(GameTestHelper h, int x, int y, int z) {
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
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        p.teleportTo(at.x, at.y, at.z);
        p.setOnGround(true);
        return p;
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 1200, batch = "npc_give")
    public static void handsOver(GameTestHelper h) {
        floor(h);
        BotPlayer giver = NpcGameTests.spawn(h, 4, 1, 4);
        BotPlayer receiver = NpcGameTests.spawn(h, 10, 1, 4);
        giver.getInventory().add(new ItemStack(Items.IRON_INGOT, 30));
        giver.brain.accept(Order.give(receiver.getUUID(), "minecraft:iron_ingot", 20, null));
        h.succeedWhen(() -> {
            h.assertTrue(count(receiver, Items.IRON_INGOT) == 20, "receiver has " + count(receiver, Items.IRON_INGOT));
            h.assertTrue(count(giver, Items.IRON_INGOT) == 10, "giver kept " + count(giver, Items.IRON_INGOT));
            h.assertTrue(count(giver, Items.IRON_INGOT) + count(receiver, Items.IRON_INGOT) == 30, "sum changed");
            h.assertTrue(giver.record.order.type != Order.Type.GIVE, "still giving");
            NpcGameTests.done(giver);
            NpcGameTests.done(receiver);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 1200, batch = "npc_give_full")
    public static void receiverFull(GameTestHelper h) {
        floor(h);
        BotPlayer giver = NpcGameTests.spawn(h, 4, 1, 4);
        BotPlayer receiver = NpcGameTests.spawn(h, 10, 1, 4);
        for (int i = 0; i < 36; i++) receiver.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
        giver.getInventory().add(new ItemStack(Items.IRON_INGOT, 10));
        giver.brain.accept(Order.give(receiver.getUUID(), "minecraft:iron_ingot", 10, null));
        h.succeedWhen(() -> {
            h.assertTrue(giver.record.order.type != Order.Type.GIVE, "still giving");
            h.assertTrue(count(receiver, Items.IRON_INGOT) == 0, "receiver took ingots it cannot hold");
            h.assertTrue(count(giver, Items.IRON_INGOT) == 10, "giver lost ingots: " + count(giver, Items.IRON_INGOT));
            NpcGameTests.done(giver);
            NpcGameTests.done(receiver);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 1200, batch = "npc_give_gone")
    public static void receiverGoneOnTheWay(GameTestHelper h) {
        floor(h);
        BotPlayer giver = NpcGameTests.spawn(h, 2, 1, 2);
        BotPlayer receiver = NpcGameTests.spawn(h, 14, 1, 2);
        giver.getInventory().add(new ItemStack(Items.IRON_INGOT, 10));
        giver.brain.accept(Order.give(receiver.getUUID(), "minecraft:iron_ingot", 10, null));
        BotManager.get().dismiss(receiver.record);
        h.succeedWhen(() -> {
            h.assertTrue(giver.record.order.type != Order.Type.GIVE, "still giving to a gone receiver");
            h.assertTrue(count(giver, Items.IRON_INGOT) == 10, "giver lost ingots: " + count(giver, Items.IRON_INGOT));
            NpcGameTests.done(giver);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 1200, batch = "npc_give_player")
    public static void handsToAPlayer(GameTestHelper h) {
        floor(h);
        ServerPlayer person = player(h, 12, 1, 4);
        BotPlayer giver = NpcGameTests.spawn(h, 6, 1, 4);
        giver.getInventory().add(new ItemStack(Items.IRON_INGOT, 5));
        giver.brain.accept(Order.give(person.getUUID(), "minecraft:iron_ingot", 5, null));
        h.succeedWhen(() -> {
            h.assertTrue(giver.record.order.type != Order.Type.GIVE, "still giving");
            h.assertTrue(count(giver, Items.IRON_INGOT) == 0, "giver kept " + count(giver, Items.IRON_INGOT));
            int onGround = 0;
            for (ItemEntity e : h.getLevel().getEntitiesOfClass(ItemEntity.class,
                    new AABB(person.position().add(-4, -4, -4), person.position().add(4, 4, 4))))
                if (e.getItem().is(Items.IRON_INGOT)) onGround += e.getItem().getCount();
            int carried = 0;
            for (int i = 0; i < person.getInventory().getContainerSize(); i++) {
                ItemStack s = person.getInventory().getItem(i);
                if (s.is(Items.IRON_INGOT)) carried += s.getCount();
            }
            h.assertTrue(onGround + carried == 5, "ingots on ground " + onGround + " carried " + carried);
            h.getLevel().getServer().getPlayerList().remove(person);
            NpcGameTests.done(giver);
        });
    }
}
