package dev.autisnautics.npc.bot;

import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import javax.annotation.Nullable;

/**
 * Game listener for a bot. Everything the server would send to a client is dropped before it is encoded, so
 * a bot costs nothing on the network. A kick (/kick, server stop) puts the bot to sleep instead.
 */
public final class BotPacketListener extends ServerGamePacketListenerImpl {
    public BotPacketListener(MinecraftServer server, Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        super(server, connection, player, cookie);
    }

    @Override
    public void send(Packet<?> packet) {
    }

    @Override
    public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
    }

    @Override
    public void tick() {
    }

    @Override
    public void disconnect(DisconnectionDetails details) {
        if (player instanceof BotPlayer bot) BotManager.get().onKicked(bot);
    }
}
