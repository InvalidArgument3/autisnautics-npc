package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.sort.SortContainers;
import dev.autisnautics.npc.sort.SortFilter;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.List;

/**
 * "Open the sort filter editor for this container" from the server, after the player right-clicks a container with a
 * command staff in SORT mode. Carries what is already set, so saving does not wipe it. Client-only screen.
 */
public record SortOpenPayload(String dimension, long pos, String role, boolean smartMatch, List<String> rules)
    implements CustomPacketPayload {

    public static final Type<SortOpenPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "sort_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SortOpenPayload> STREAM_CODEC =
        StreamCodec.of((buf, p) -> {
            buf.writeUtf(p.dimension);
            buf.writeLong(p.pos);
            buf.writeUtf(p.role, 32);
            buf.writeBoolean(p.smartMatch);
            buf.writeCollection(p.rules, (b, rule) -> b.writeUtf(rule, SortFilter.MAX_RULE_LENGTH));
        }, buf -> new SortOpenPayload(buf.readUtf(), buf.readLong(), buf.readUtf(32), buf.readBoolean(),
            buf.readList(b -> b.readUtf(SortFilter.MAX_RULE_LENGTH))));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** What to show for the container at {@code pos}; a new one starts as a filtered destination. */
    public static SortOpenPayload of(ServerPlayer player, BlockPos pos) {
        var e = SortContainers.entry(player.serverLevel(), pos);
        String dimension = player.serverLevel().dimension().location().toString();
        if (e == null) return new SortOpenPayload(dimension, pos.asLong(), SortFilter.Role.FILTERED.name(), true, List.of());
        return new SortOpenPayload(dimension, pos.asLong(), e.role().name(), e.smartMatch(),
            e.rules().stream().map(SortFilter.Rule::raw).toList());
    }

    public static void send(ServerPlayer player, BlockPos pos) {
        if (!NetworkRegistry.hasChannel(player.connection, TYPE.id())) return;
        PacketDistributor.sendToPlayer(player, of(player, pos));
    }
}
