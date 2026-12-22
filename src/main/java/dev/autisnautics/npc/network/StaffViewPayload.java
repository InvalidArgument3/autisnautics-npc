package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import java.util.List;

/** Outlines a player holding the Command Staff sees: marked inventories and protected boundaries. */
public record StaffViewPayload(List<Box> boxes) implements CustomPacketPayload {
    /**
     * A box as one corner and the far end of each of its three edges, in world space, so that one on a turned
     * ship is drawn turned.
     */
    public record Box(boolean mark,Vec3 corner,Vec3 x,Vec3 y,Vec3 z) {}
    public static final Type<StaffViewPayload> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID,"staff_view"));
    public Type<StaffViewPayload> type() { return TYPE; }
    public static final StreamCodec<RegistryFriendlyByteBuf,StaffViewPayload> CODEC=StreamCodec.of((b,p)->
        b.writeCollection(p.boxes,(buf,box)->{
            buf.writeBoolean(box.mark);
            for(var v:new Vec3[]{box.corner,box.x,box.y,box.z}) buf.writeVec3(v);
        }),b->new StaffViewPayload(b.readList(buf->new Box(buf.readBoolean(),buf.readVec3(),buf.readVec3(),buf.readVec3(),buf.readVec3()))));
}
