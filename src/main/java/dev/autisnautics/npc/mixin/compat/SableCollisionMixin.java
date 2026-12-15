package dev.autisnautics.npc.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.autisnautics.npc.bot.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Sable leaves a player's collision with ships to its client. A bot has none, so it collides here, like a mob. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision", remap = false)
abstract class SableCollisionMixin {
    @WrapOperation(method = "collide", at = @At(value = "CONSTANT", args = "classValue=net/minecraft/server/level/ServerPlayer"))
    private static boolean autisnauticsNpc$botsCollide(Object entity, Operation<Boolean> original) {
        return !(entity instanceof BotPlayer) && original.call(entity);
    }
}
