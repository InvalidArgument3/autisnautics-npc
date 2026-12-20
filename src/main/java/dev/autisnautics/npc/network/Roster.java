package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.item.CommandStaffItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.util.List;
import java.util.UUID;

public record Roster(boolean offhand, List<Entry> bots) implements CustomPacketPayload {
    public record Entry(UUID id,String name,boolean selected) {}
    public static final Type<Roster> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID,"roster"));
    public Type<Roster> type() { return TYPE; }
    public static final StreamCodec<RegistryFriendlyByteBuf,Roster> CODEC=StreamCodec.of((b,p)->{
        b.writeBoolean(p.offhand);
        b.writeCollection(p.bots,(buf,e)->{
            buf.writeUUID(e.id);
            buf.writeUtf(e.name);
            buf.writeBoolean(e.selected);
        });
    },b->new Roster(b.readBoolean(),b.readList(buf->new Entry(buf.readUUID(),buf.readUtf(),buf.readBoolean()))));

    public static Roster owned(ServerPlayer player,boolean offhand) {
        var held=player.getItemInHand(offhand?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
        var selected=CommandStaffItem.selection(held);
        return new Roster(offhand,BotManager.get().botsOf(player.getUUID()).stream()
            .map(r->new Entry(r.id,r.name,selected.contains(r.id))).toList());
    }

    public static void send(ServerPlayer player,boolean offhand) {
        if(NetworkRegistry.hasChannel(player.connection,TYPE.id()) && NetworkRegistry.hasChannel(player.connection,Choose.TYPE.id()))
            PacketDistributor.sendToPlayer(player,owned(player,offhand));
    }

    public record Choose(boolean offhand,UUID id,boolean selected) implements CustomPacketPayload {
        public static final Type<Choose> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID,"choose"));
        public Type<Choose> type() { return TYPE; }
        public static final StreamCodec<RegistryFriendlyByteBuf,Choose> CODEC=StreamCodec.of((b,p)->{
            b.writeBoolean(p.offhand);
            b.writeUUID(p.id);
            b.writeBoolean(p.selected);
        },b->new Choose(b.readBoolean(),b.readUUID(),b.readBoolean()));

        public boolean apply(ServerPlayer player) {
            var held=player.getItemInHand(offhand?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
            var record=BotManager.get().registry.get(id);
            if(!(held.getItem() instanceof CommandStaffItem) || record==null || !record.isOwner(player)) return false;
            CommandStaffItem.choose(held,id,selected);
            return true;
        }
    }
}
