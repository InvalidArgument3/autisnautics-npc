package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.TemptGoal;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Every animal asks what every player in the dimension holds before it asks how far away they are (10 blocks count).
 * With hundreds of bots that is worth asking the other way round.
 */
@Mixin(TemptGoal.class)
abstract class TemptGoalMixin {
    private static final double FAR = 64 * 64;

    @Shadow @Final protected PathfinderMob mob;

    @Inject(method = "shouldFollow", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$farBots(LivingEntity who, CallbackInfoReturnable<Boolean> cir) {
        if (who instanceof BotPlayer && who.distanceToSqr(mob) > FAR) cir.setReturnValue(false);
    }
}
