package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Bots do not load chunks the way players do (a view-distance ticket each) and do not make mobs spawn
 * around them. They keep only the small ticket BotManager gives them.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin implements dev.autisnautics.npc.skin.Retrack {
    @Inject(method = "skipPlayer", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$skipBots(ServerPlayer player, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(true);
    }

    // A bot has no client that would have to be told about chunks and entities, so nothing is kept for it. That others
    // see the bot is the business of its own TrackedEntity, which is updated as usual.

    @Shadow @Final private Int2ObjectMap<ChunkMap.TrackedEntity> entityMap;
    @Shadow @Final ServerLevel level;

    @Override
    public void autisnauticsNpc$retrack(net.minecraft.world.entity.Entity entity) {
        ChunkMap.TrackedEntity tracked = entityMap.get(entity.getId());
        if (tracked == null) return;
        for (ServerPlayer viewer : level.players()) tracked.removePlayer(viewer);
        tracked.updatePlayers(level.players());
    }
    @Shadow private void updatePlayerPos(ServerPlayer player) { throw new AssertionError(); }

    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$moveBot(ServerPlayer player, CallbackInfo ci) {
        if (!(player instanceof BotPlayer) || NpcConfig.TRACK_FOR_BOTS.get()) return;
        updatePlayerPos(player);
        ChunkMap.TrackedEntity own = entityMap.get(player.getId());
        if (own != null) own.updatePlayers(level.players());
        ci.cancel();
    }

    @Inject(method = "updateChunkTracking", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$noChunksForBots(ServerPlayer player, CallbackInfo ci) {
        if (player instanceof BotPlayer && !NpcConfig.TRACK_FOR_BOTS.get()) ci.cancel();
    }

    /** The players for whom all entities are looked at again because they have moved. */
    @WrapOperation(method = "tick()V", at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z"))
    private boolean autisnauticsNpc$botsSeeNothing(List<Object> moved, Object player, Operation<Boolean> add) {
        return (!(player instanceof BotPlayer) || NpcConfig.TRACK_FOR_BOTS.get()) && add.call(moved, player);
    }

    @Inject(method = "playerIsCloseEnoughForSpawning", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$noSpawningForBots(ServerPlayer player, ChunkPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(false);
    }
}
