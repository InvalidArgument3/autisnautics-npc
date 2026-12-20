package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.item.CommandStaffItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/**
 * "Set the staff's mode" from the radial wheel (S2). Sent by the client when the wheel closes;
 * the server checks that the named hand holds a command staff and that the mode number is in
 * range, then writes the mode into that stack. Anything else is quietly ignored.
 */
public record WheelPayload(int mode, boolean offhand) implements CustomPacketPayload {

    public static final Type<WheelPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "wheel_mode"));

    public static final StreamCodec<RegistryFriendlyByteBuf, WheelPayload> STREAM_CODEC =
        StreamCodec.of((buf, p) -> {
            buf.writeVarInt(p.mode);
            buf.writeBoolean(p.offhand);
        }, buf -> new WheelPayload(buf.readVarInt(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Server side of the payload. Returns true when a mode was written. */
    public static boolean handle(WheelPayload payload, ServerPlayer player) {
        CommandStaffItem.Mode[] modes = CommandStaffItem.Mode.values();
        if (payload.mode < 0 || payload.mode >= modes.length) return false;
        ItemStack held = player.getItemInHand(payload.offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        if (!(held.getItem() instanceof CommandStaffItem)) return false;
        CommandStaffItem.setMode(held, modes[payload.mode]);
        if(modes[payload.mode]==CommandStaffItem.Mode.SELECT) Roster.send(player,payload.offhand);
        return true;
    }
}
