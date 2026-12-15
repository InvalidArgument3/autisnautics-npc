package dev.autisnautics.npc.mixin;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.List;

/** Bots never block skipping the night. */
@Mixin(SleepStatus.class)
abstract class SleepStatusMixin {
    @ModifyVariable(method = "update", at = @At("HEAD"), argsOnly = true)
    private List<ServerPlayer> autisnauticsNpc$withoutBots(List<ServerPlayer> players) {
        for (ServerPlayer p : players) {
            if (p instanceof BotPlayer) {
                List<ServerPlayer> real = new ArrayList<>(players.size());
                for (ServerPlayer q : players) if (!(q instanceof BotPlayer)) real.add(q);
                return real;
            }
        }
        return players;
    }
}
