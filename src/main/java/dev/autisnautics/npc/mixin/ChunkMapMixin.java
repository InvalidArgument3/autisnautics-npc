package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Bots do not load chunks the way players do (a view-distance ticket each) and do not make mobs spawn
 * around them. They keep only the small ticket BotManager gives them.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
    @Inject(method = "skipPlayer", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$skipBots(ServerPlayer player, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(true);
    }

    @Inject(method = "playerIsCloseEnoughForSpawning", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$noSpawningForBots(ServerPlayer player, ChunkPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(false);
    }
}
