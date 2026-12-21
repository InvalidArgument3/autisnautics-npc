package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.status.NpcStatus;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Tiny client-bound payload syncing an NPC's floating nametag status indicator.
 * Zero extra server entities, zero GameProfile mutation.
 */
public record BotStatusPayload(int entityId, int modeOrdinal, boolean thinking, String label)
    implements CustomPacketPayload {

    public static final Type<BotStatusPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "bot_status"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BotStatusPayload> CODEC =
        StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.entityId);
                buf.writeVarInt(p.modeOrdinal);
                buf.writeBoolean(p.thinking);
                buf.writeUtf(NpcStatus.sanitizeLabel(p.label), NpcStatus.MAX_LABEL_LENGTH);
            },
            buf -> new BotStatusPayload(
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readBoolean(),
                NpcStatus.sanitizeLabel(buf.readUtf(NpcStatus.MAX_LABEL_LENGTH))
            )
        );

    public BotStatusPayload {
        label = NpcStatus.sanitizeLabel(label);
    }

    public static BotStatusPayload fromEntry(NpcStatus.Entry entry) {
        return new BotStatusPayload(entry.entityId(), entry.mode().ordinal(), entry.thinking(), entry.label());
    }

    public NpcStatus.Mode mode() {
        return NpcStatus.Mode.byOrdinal(modeOrdinal);
    }

    public boolean isActive() {
        return thinking || mode() != NpcStatus.Mode.NONE;
    }

    public String displayText() {
        if (thinking) return NpcStatus.Mode.THINKING.label();
        if (!label.isEmpty()) return label;
        return mode().label();
    }

    @Override
    public Type<BotStatusPayload> type() {
        return TYPE;
    }
}
