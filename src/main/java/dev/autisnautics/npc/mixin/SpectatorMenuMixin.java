package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.autisnautics.npc.bot.BotRecord;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.spectator.categories.TeleportToPlayerMenuCategory;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collection;
import java.util.LinkedHashSet;

/** Include our unlisted players only in vanilla's teleport menu. Keep tab and other hidden players private. */
@Mixin(TeleportToPlayerMenuCategory.class)
abstract class SpectatorMenuMixin {
    @ModifyExpressionValue(method = "<init>()V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;getListedOnlinePlayers()Ljava/util/Collection;"))
    private static Collection<PlayerInfo> autisnauticsNpc$includeBots(Collection<PlayerInfo> listed) {
        var players = new LinkedHashSet<>(listed);
        for (PlayerInfo info : Minecraft.getInstance().getConnection().getOnlinePlayers()) {
            if (info.getProfile().getProperties().containsKey(BotRecord.BOT_PROPERTY)) players.add(info);
        }
        return players;
    }
}
