package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.WheelPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The wheel's server side (S2): every mode sets, junk does not, the hand must hold the staff. */
@PrefixGameTestTemplate(false)
public final class WheelTests {

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 300, batch = "npc_wheel")
    public static void wheelSetsEachMode(GameTestHelper h) {
        for (int x = 0; x <= 10; x++)
            for (int z = 0; z <= 10; z++)
                h.setBlock(x, 0, z, Blocks.STONE);
        BotPlayer bot = NpcGameTests.spawn(h, 5, 1, 5);
        ItemStack staff = new ItemStack(NpcMod.COMMAND_STAFF.get());
        bot.getInventory().setItem(0, staff);
        bot.getInventory().selected = 0;

        for (CommandStaffItem.Mode mode : CommandStaffItem.Mode.values()) {
            boolean ok = WheelPayload.handle(new WheelPayload(mode.ordinal(), false), bot);
            h.assertTrue(ok, "handle refused " + mode);
            h.assertTrue(CommandStaffItem.mode(bot.getMainHandItem()) == mode,
                "mode is " + CommandStaffItem.mode(bot.getMainHandItem()) + " after setting " + mode);
        }

        h.assertTrue(!WheelPayload.handle(new WheelPayload(99, false), bot), "out-of-range mode accepted");
        h.assertTrue(!WheelPayload.handle(new WheelPayload(-1, false), bot), "negative mode accepted");
        h.assertTrue(CommandStaffItem.mode(bot.getMainHandItem()) == CommandStaffItem.Mode.values()[CommandStaffItem.Mode.values().length - 1],
            "junk changed the mode");

        bot.getInventory().setItem(0, ItemStack.EMPTY);
        h.assertTrue(!WheelPayload.handle(new WheelPayload(0, false), bot), "set a mode with no staff in hand");

        ItemStack offhand = new ItemStack(NpcMod.COMMAND_STAFF.get());
        bot.setItemInHand(InteractionHand.OFF_HAND, offhand);
        h.assertTrue(WheelPayload.handle(new WheelPayload(CommandStaffItem.Mode.GUARD.ordinal(), true), bot),
            "offhand staff refused");
        h.assertTrue(CommandStaffItem.mode(offhand) == CommandStaffItem.Mode.GUARD, "offhand mode not written");

        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), null, null);
        WheelPayload sent = new WheelPayload(7, true);
        WheelPayload.STREAM_CODEC.encode(buf, sent);
        WheelPayload decoded = WheelPayload.STREAM_CODEC.decode(buf);
        h.assertTrue(sent.equals(decoded), "codec round trip: " + decoded);

        NpcGameTests.done(bot);
        h.succeed();
    }
}
