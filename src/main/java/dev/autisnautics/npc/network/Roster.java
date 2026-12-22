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
    public record Entry(UUID id,String name,boolean selected,int group) {}
    public static final Type<Roster> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID,"roster"));
    public Type<Roster> type() { return TYPE; }
    public static final StreamCodec<RegistryFriendlyByteBuf,Roster> CODEC=StreamCodec.of((b,p)->{
        b.writeBoolean(p.offhand);
        b.writeCollection(p.bots,(buf,e)->{
            buf.writeUUID(e.id);
            buf.writeUtf(e.name);
            buf.writeBoolean(e.selected);
            buf.writeVarInt(e.group);
        });
    },b->new Roster(b.readBoolean(),b.readList(buf->new Entry(buf.readUUID(),buf.readUtf(),buf.readBoolean(),buf.readVarInt()))));

    public static Roster owned(ServerPlayer player,boolean offhand) {
        var held=player.getItemInHand(offhand?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
        var selected=CommandStaffItem.selection(held);
        return new Roster(offhand,BotManager.get().botsOf(player.getUUID()).stream()
            .map(r->new Entry(r.id,r.name,selected.contains(r.id),r.group)).toList());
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

    /** Selects many at once: {@link #ALL}, {@link #NONE} or a group number (1-9). The server picks the members. */
    public record Bulk(boolean offhand,int group) implements CustomPacketPayload {
        public static final int NONE=-1, ALL=0;
        public static final Type<Bulk> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID,"choose_many"));
        public Type<Bulk> type() { return TYPE; }
        public static final StreamCodec<RegistryFriendlyByteBuf,Bulk> CODEC=StreamCodec.of((b,p)->{
            b.writeBoolean(p.offhand);
            b.writeVarInt(p.group);
        },b->new Bulk(b.readBoolean(),b.readVarInt()));

        public boolean apply(ServerPlayer player) {
            var held=player.getItemInHand(offhand?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
            if(!(held.getItem() instanceof CommandStaffItem) || group<NONE || group>9) return false;
            CommandStaffItem.chooseAll(held,BotManager.get().botsOf(player.getUUID()).stream()
                .filter(r->group==ALL || r.group==group).map(r->r.id).toList());
            return true;
        }
    }
}
