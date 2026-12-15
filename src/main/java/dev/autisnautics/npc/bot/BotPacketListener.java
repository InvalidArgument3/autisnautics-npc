package dev.autisnautics.npc.bot;

import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;

/**
 * Game listener for a bot. Everything the server would send to a client is dropped before it is encoded, so
 * a bot costs nothing on the network.
 * <p>
 * Bots have no client, so they cannot be "missing" a client mod. They claim every network channel (mods that
 * check for their channel treat the bot as fully modded; what those mods send is dropped), and while the
 * server runs they ignore kicks: some mods kick players that did not answer a client handshake, which would
 * otherwise kick a bot every second. Use {@code /npc dismiss} to remove a bot. Kicks during shutdown still put
 * the bot to sleep.
 */
public final class BotPacketListener extends ServerGamePacketListenerImpl {
    private static final Logger LOG = LoggerFactory.getLogger(BotPacketListener.class);
    private static final Set<String> loggedReasons = new HashSet<>();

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
    public boolean hasChannel(ResourceLocation payloadId) {
        return true;
    }

    @Override
    public void disconnect(DisconnectionDetails details) {
        if (!(player instanceof BotPlayer bot)) return;
        if (server.isRunning()) {
            String reason = details.reason().getString();
            if (loggedReasons.size() < 64 && loggedReasons.add(reason)) {
                LOG.info("[autisnautics_npc] ignored a kick of bot {} (bots have no client): {}", bot.getName().getString(),
                    reason.lines().findFirst().orElse(reason));
            }
            return;
        }
        BotManager.get().onKicked(bot);
    }
}
