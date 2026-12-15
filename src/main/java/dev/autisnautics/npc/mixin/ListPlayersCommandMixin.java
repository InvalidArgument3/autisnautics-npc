package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.autisnautics.npc.bot.HiddenBots;
import net.minecraft.server.commands.ListPlayersCommand;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** {@code /list} shows real players; {@code /npc list} shows bots. */
@Mixin(ListPlayersCommand.class)
abstract class ListPlayersCommandMixin {
    @ModifyExpressionValue(method = "format", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;"))
    private static List<ServerPlayer> autisnauticsNpc$listWithoutBots(List<ServerPlayer> players) {
        return HiddenBots.realPlayers(players);
    }
}
