package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A bot that nobody is near to compares its inventory with what a client would have been told only every few ticks. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;broadcastChanges()V"))
    private void autisnauticsNpc$inventory(AbstractContainerMenu menu, Operation<Void> compare) {
        if (!((Object) this instanceof BotPlayer b) || b.looksAround()) compare.call(menu);
    }
}
