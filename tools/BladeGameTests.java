package dev.autisnautics.npc.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only packaged into the scratch server test jar. Keep normal production mod behavior. */
@Mixin(targets = "net.neoforged.neoforge.gametest.GameTestHooks", remap = false)
abstract class BladeGameTests {
    @Inject(method = {"isGametestEnabled", "isGametestServer"}, at = @At("HEAD"), cancellable = true)
    private static void enable(CallbackInfoReturnable<Boolean> result) {
        if (Boolean.getBoolean("neoforge.gameTestServer")) result.setReturnValue(true);
    }
}
