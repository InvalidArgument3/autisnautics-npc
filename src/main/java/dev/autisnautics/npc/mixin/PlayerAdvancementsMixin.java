package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Bots earn no advancements: no chat announcements, no recipe unlock spam, no advancement files. */
@Mixin(PlayerAdvancements.class)
abstract class PlayerAdvancementsMixin {
    @Shadow private ServerPlayer player;

    /** Nothing watches for what it would earn: with many advancements and recipes that is work on every change of the inventory. */
    @Inject(method = "registerListeners(Lnet/minecraft/server/ServerAdvancementManager;)V", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$nothingToWatch(ServerAdvancementManager manager, CallbackInfo ci) {
        if (player instanceof BotPlayer) ci.cancel();
    }

    @Inject(method = "award", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$noneForBots(AdvancementHolder advancement, String criterion, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(false);
    }
}
