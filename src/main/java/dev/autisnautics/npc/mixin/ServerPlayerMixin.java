package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotManager;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.scores.Team;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A bot that nobody is near to compares its inventory with what a client would have been told only every few ticks. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    /** Keep the vanilla death sequence, but skip its public and team announcements for bots. */
    @WrapOperation(method = "die", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/GameRules;getBoolean(Lnet/minecraft/world/level/GameRules$Key;)Z"))
    private boolean autisnauticsNpc$privateDeath(GameRules rules, GameRules.Key<GameRules.BooleanValue> key,
                                                 Operation<Boolean> original) {
        boolean enabled = original.call(rules, key);
        if (key != GameRules.RULE_SHOWDEATHMESSAGES || !enabled || !((Object)this instanceof BotPlayer bot))
            return enabled;
        Team team = bot.getTeam();
        if (team == null || team.getDeathMessageVisibility() != Team.Visibility.NEVER)
            BotManager.get().tell(bot.record, bot.getCombatTracker().getDeathMessage());
        return false;
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;broadcastChanges()V"))
    private void autisnauticsNpc$inventory(AbstractContainerMenu menu, Operation<Void> compare) {
        if (!((Object) this instanceof BotPlayer b) || b.looksAround()) compare.call(menu);
    }
}
