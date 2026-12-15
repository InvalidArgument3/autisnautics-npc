package dev.autisnautics.npc.mixin.compat;

import com.llamalad7.mixinextras.sugar.Local;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import java.util.UUID;

/**
 * Open Parties and Claims decides each claim exception ("who may open doors here": nobody, party, allies,
 * everyone) in this one method, by the acting player. For a bot, that is its owner.
 */
@Pseudo
@Mixin(targets = "xaero.pac.common.server.claims.protection.ChunkProtection", remap = false)
abstract class OpacGroupMixin {
    @Inject(method = "checkPlayerGroupExceptionOption(Ljava/lang/String;Lxaero/pac/common/server/player/config/api/v2/IPlayerConfigOptionSpecAPI;Lxaero/pac/common/server/player/config/IPlayerConfig;Lnet/minecraft/world/entity/Entity;Ljava/util/UUID;)Z",
        at = @At("HEAD"))
    private void autisnauticsNpc$askForTheOwner(CallbackInfoReturnable<Boolean> cir, @Local(argsOnly = true) LocalRef<Entity> accessor,
                                                @Local(argsOnly = true) LocalRef<UUID> accessorId) {
        if (accessor.get() instanceof BotPlayer bot) {
            accessorId.set(bot.record.owner);
            accessor.set(bot.server.getPlayerList().getPlayer(bot.record.owner));
        }
    }
}
