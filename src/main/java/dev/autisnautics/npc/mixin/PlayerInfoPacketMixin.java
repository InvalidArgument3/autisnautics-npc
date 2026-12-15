package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.HiddenBots;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;

/**
 * Bots are sent as unlisted: the client still gets the entry (without it, it cannot render the player or its
 * skin) but leaves it out of the tab list.
 */
@Mixin(ClientboundPlayerInfoUpdatePacket.class)
abstract class PlayerInfoPacketMixin {
    @Shadow @Final @Mutable private List<ClientboundPlayerInfoUpdatePacket.Entry> entries;

    @Inject(method = "<init>(Ljava/util/EnumSet;Ljava/util/Collection;)V", at = @At("TAIL"))
    private void autisnauticsNpc$unlistBots(EnumSet<ClientboundPlayerInfoUpdatePacket.Action> actions, Collection<ServerPlayer> players, CallbackInfo ci) {
        if (actions.contains(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED)) entries = HiddenBots.unlist(entries, players);
    }

    @Inject(method = "<init>(Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket$Action;Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("TAIL"))
    private void autisnauticsNpc$unlistBot(ClientboundPlayerInfoUpdatePacket.Action action, ServerPlayer player, CallbackInfo ci) {
        if (action == ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED) entries = HiddenBots.unlist(entries, List.of(player));
    }
}
