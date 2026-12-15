package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.BotManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Tells the snapshots which sections have changed. Should another mod replace the method, they are renewed by age alone. */
@Mixin(LevelChunk.class)
abstract class LevelChunkMixin {
    @Shadow @Final private Level level;

    @Inject(method = "setBlockState", require = 0, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
        target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private void autisnauticsNpc$changed(BlockPos pos, BlockState state, boolean moving, CallbackInfoReturnable<BlockState> cir) {
        BotManager m = BotManager.getOrNull();
        if (m != null && level instanceof ServerLevel s && m.server.isSameThread()) m.thinking.snapshots.changed(s, pos);
    }
}
