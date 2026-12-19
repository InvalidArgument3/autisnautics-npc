package dev.autisnautics.npc.mixin.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Sigils;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="com.breakinblocks.neovitae.common.item.sigil.SigilItem", remap=false)
abstract class SigilMixin {
    @Inject(method="serverTickActive", at=@At("HEAD"), cancellable=true)
    private void npc$checkEV(ItemStack stack, Level level, Player player, int slot, boolean selected, CallbackInfo ci) {
        if (player instanceof BotPlayer bot && !Sigils.mayTick(bot,stack)) ci.cancel();
    }
}
