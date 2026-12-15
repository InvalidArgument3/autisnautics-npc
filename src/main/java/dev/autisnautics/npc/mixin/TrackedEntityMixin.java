package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No entity is shown to a bot: it has no client. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
abstract class TrackedEntityMixin {
    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$notToBots(ServerPlayer player, CallbackInfo ci) {
        if (player instanceof BotPlayer && !NpcConfig.TRACK_FOR_BOTS.get()) ci.cancel();
    }
}
