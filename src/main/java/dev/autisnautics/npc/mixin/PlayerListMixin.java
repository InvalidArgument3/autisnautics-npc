package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.autisnautics.npc.bot.BotPacketListener;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    /** A bot gets a listener that drops every outgoing packet instead of encoding it. */
    @WrapOperation(method = "placeNewPlayer", at = @At(value = "NEW",
        target = "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)Lnet/minecraft/server/network/ServerGamePacketListenerImpl;"))
    private ServerGamePacketListenerImpl autisnauticsNpc$botListener(MinecraftServer server, Connection connection, ServerPlayer player,
                                                                     CommonListenerCookie cookie, Operation<ServerGamePacketListenerImpl> original) {
        if (player instanceof BotPlayer) return new BotPacketListener(server, connection, player, cookie);
        return original.call(server, connection, player, cookie);
    }

    /** No "joined the game" line for bots: they wake and sleep often. The owner gets their own message. */
    @WrapWithCondition(method = "placeNewPlayer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private boolean autisnauticsNpc$noJoinMessage(PlayerList self, Component message, boolean overlay, @Local(argsOnly = true) ServerPlayer player) {
        return !(player instanceof BotPlayer);
    }

    /** Bots never take a real player's slot when the server is full. */
    @WrapOperation(method = "canPlayerLogin", at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int autisnauticsNpc$countRealPlayers(List<?> list, Operation<Integer> original) {
        int n = original.call(list);
        for (Object o : list) if (o instanceof BotPlayer) n--;
        return n;
    }
}
