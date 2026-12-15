package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.autisnautics.npc.bot.HiddenBots;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** The server list ping and the query protocol report real players only. */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    @Shadow public abstract PlayerList getPlayerList();

    @ModifyExpressionValue(method = "buildPlayerStatus", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;"))
    private List<ServerPlayer> autisnauticsNpc$pingWithoutBots(List<ServerPlayer> players) {
        return HiddenBots.realPlayers(players);
    }

    @ModifyReturnValue(method = "getPlayerCount", at = @At("RETURN"))
    private int autisnauticsNpc$countWithoutBots(int count) {
        return count - HiddenBots.count(getPlayerList().getPlayers());
    }

    @ModifyReturnValue(method = "getPlayerNames", at = @At("RETURN"))
    private String[] autisnauticsNpc$namesWithoutBots(String[] names) {
        return HiddenBots.realPlayers(getPlayerList().getPlayers()).stream().map(p -> p.getGameProfile().getName()).toArray(String[]::new);
    }
}
