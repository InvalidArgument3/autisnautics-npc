package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Bots earn no advancements: no chat announcements, no recipe unlock spam, no advancement files. */
@Mixin(PlayerAdvancements.class)
abstract class PlayerAdvancementsMixin {
    @Shadow private ServerPlayer player;

    @Inject(method = "award", at = @At("HEAD"), cancellable = true)
    private void autisnauticsNpc$noneForBots(AdvancementHolder advancement, String criterion, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(false);
    }
}
