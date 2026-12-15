package dev.autisnautics.npc.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.autisnautics.npc.bot.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Create leaves a player's collision with contraptions to its client. A bot has none, so it is carried here, like a mob. */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.contraptions.ContraptionCollider", remap = false)
abstract class CreateCollisionMixin {
    @WrapOperation(method = "getPlayerType", at = @At(value = "CONSTANT", args = "classValue=net/minecraft/world/entity/player/Player"))
    private static boolean autisnauticsNpc$botsCollide(Object entity, Operation<Boolean> original) {
        return !(entity instanceof BotPlayer) && original.call(entity);
    }
}
