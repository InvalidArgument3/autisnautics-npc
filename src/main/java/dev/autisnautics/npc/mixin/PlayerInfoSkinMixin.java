package dev.autisnautics.npc.mixin;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.skin.BaseSkins;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Supplier;

/**
 * An NPC given a base skin carries only its name ("slim/alex"). Draw it from the game's own textures, with that
 * arm width, whatever skin its UUID would have picked.
 */
@Mixin(PlayerInfo.class)
abstract class PlayerInfoSkinMixin {
    @Inject(method = "createSkinLookup", at = @At("HEAD"), cancellable = true)
    private static void autisnauticsNpc$baseSkin(GameProfile profile, CallbackInfoReturnable<Supplier<PlayerSkin>> cir) {
        Property chosen = profile.getProperties().get(BotRecord.SKIN_PROPERTY).stream().findFirst().orElse(null);
        if (chosen == null || !BaseSkins.valid(chosen.value())) return;
        PlayerSkin skin = new PlayerSkin(
            ResourceLocation.withDefaultNamespace("textures/entity/player/" + chosen.value() + ".png"), null, null, null,
            chosen.value().startsWith("slim/") ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE, true);
        cir.setReturnValue(() -> skin);
    }
}
