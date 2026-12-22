package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * "Open the sort filter editor for this container" from the server, after the player
 * right-clicks a container with a command staff in SORT mode. Client-only screen.
 */
public record SortOpenPayload(String dimension, long pos) implements CustomPacketPayload {

    public static final Type<SortOpenPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "sort_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SortOpenPayload> STREAM_CODEC =
        StreamCodec.of((buf, p) -> {
            buf.writeUtf(p.dimension);
            buf.writeLong(p.pos);
        }, buf -> new SortOpenPayload(buf.readUtf(), buf.readLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void send(ServerPlayer player, String dimension, BlockPos pos) {
        if (!NetworkRegistry.hasChannel(player.connection, TYPE.id())) return;
        PacketDistributor.sendToPlayer(player, new SortOpenPayload(dimension, pos.asLong()));
    }
}
