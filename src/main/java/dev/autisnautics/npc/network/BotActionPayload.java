package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.item.HireContractItem;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * Quick-action button payload sent from BotInventoryScreen to the server.
 */
public record BotActionPayload(UUID botId, Action action) implements CustomPacketPayload {

    public enum Action {
        FOLLOW,
        STAY,
        GUARD,
        SIT,
        RECALL,
        DISMISS
    }

    public static final Type<BotActionPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "bot_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BotActionPayload> STREAM_CODEC =
        StreamCodec.of((buf, p) -> {
            buf.writeUUID(p.botId);
            buf.writeEnum(p.action);
        }, buf -> new BotActionPayload(buf.readUUID(), buf.readEnum(Action.class)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(BotActionPayload payload, ServerPlayer player) {
        BotManager manager = BotManager.getOrNull();
        if (manager == null) return;
        if (!(player.getServer().getPlayerList().getPlayer(payload.botId) instanceof BotPlayer bot)) return;
        if (!bot.record.isOwner(player) && !player.hasPermissions(2)) return;
        if (player.level() != bot.level() || player.distanceToSqr(bot) > 12 * 12) return;

        switch (payload.action) {
            case FOLLOW -> bot.brain.accept(Order.follow());
            case STAY -> bot.brain.accept(Order.stay(bot.blockPosition()));
            case GUARD -> bot.brain.accept(Order.guard(bot.blockPosition(), 8));
            case SIT -> bot.brain.accept(Order.sit(null));
            case RECALL -> {
                var spot = BotManager.findSafeTeleportSpot(bot.serverLevel(), player, bot.getBoundingBox(), player.getRandom());
                if (spot == null) {
                    player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                            "autisnautics_npc.cmd.recall_skipped",1,0,0,1));
                    return;
                }
                if (bot.isPassenger()) bot.stopRiding();
                if (bot.isSleeping()) bot.stopSleeping();
                bot.teleportTo(spot.x, spot.y, spot.z);
                dev.autisnautics.npc.compat.Ships.landed(bot,dev.autisnautics.npc.compat.Ships.under(player));
                bot.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                bot.fallDistance=0;
                manager.areas.release(bot.record);
                bot.brain.accept(Order.follow());
            }
            case DISMISS -> {
                if (bot.isRemoved() || bot.record.entity != bot || manager.byId(bot.record.id) != bot.record) return;
                player.closeContainer();
                net.minecraft.world.item.ItemStack filled = HireContractItem.createFilled(manager.packageBot(bot.record));
                net.minecraft.world.item.ItemStack held = player.getMainHandItem();
                if (held.getItem() instanceof HireContractItem && !HireContractItem.isFilled(held) && held.getCount() == 1) {
                    player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, filled);
                } else if (!player.getInventory().add(filled)) {
                    player.drop(filled, false);
                }
            }
        }
    }
}
