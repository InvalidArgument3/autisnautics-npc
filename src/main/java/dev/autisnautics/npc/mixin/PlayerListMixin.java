package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.autisnautics.npc.bot.BotPacketListener;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.Optional;

@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    /** Place a waking or respawning bot directly into its target dimension and position, never at a stale death spot. */
    @WrapOperation(method = "placeNewPlayer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/players/PlayerList;load(Lnet/minecraft/server/level/ServerPlayer;)Ljava/util/Optional;"))
    private Optional<CompoundTag> autisnauticsNpc$botPendingSpawn(PlayerList self, ServerPlayer player,
                                                                  Operation<Optional<CompoundTag>> original) {
        Optional<CompoundTag> loaded = original.call(self, player);
        if (!(player instanceof BotPlayer bot) || !bot.hasPendingSpawn()) return loaded;
        boolean respawnReset = bot.isPendingRespawnReset();
        ServerLevel targetLevel = bot.pendingSpawnLevel();
        bot.applyPendingSpawn();
        if (targetLevel == null) return loaded;
        CompoundTag tag = loaded.map(CompoundTag::copy).orElseGet(CompoundTag::new);
        tag.putString("Dimension", targetLevel.dimension().location().toString());
        // Some login hooks re-read Pos from the loaded tag after the dimension is set.
        var position = new net.minecraft.nbt.ListTag();
        position.add(net.minecraft.nbt.DoubleTag.valueOf(bot.getX()));
        position.add(net.minecraft.nbt.DoubleTag.valueOf(bot.getY()));
        position.add(net.minecraft.nbt.DoubleTag.valueOf(bot.getZ()));
        tag.put("Pos", position);
        if (respawnReset) tag.remove("RootVehicle");
        return Optional.of(tag);
    }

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
