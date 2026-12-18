package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/** Complete replacement, including an empty snapshot when disabled. */
public record DebugPayload(List<Row> rows) implements CustomPacketPayload {
    public record Row(UUID id, String label, Vec3 destination, Vec3 target, List<Vec3> path) {}

    public static final Type<DebugPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "debug"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DebugPayload> CODEC =
        StreamCodec.of((buf, payload) -> buf.writeCollection(payload.rows, (b, row) -> {
            b.writeUUID(row.id);
            b.writeUtf(row.label, 512);
            b.writeNullable(row.destination, (out, v) -> out.writeVec3(v));
            b.writeNullable(row.target, (out, v) -> out.writeVec3(v));
            b.writeCollection(row.path, (out, v) -> out.writeVec3(v));
        }), buf -> new DebugPayload(buf.readList(b -> new Row(b.readUUID(), b.readUtf(512),
            b.readNullable(in -> in.readVec3()), b.readNullable(in -> in.readVec3()), b.readList(in -> in.readVec3())))));

    @Override public Type<DebugPayload> type() { return TYPE; }
}
