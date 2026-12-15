package dev.autisnautics.npc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** A bot that nobody is near to looks for items to pick up only every few ticks. */
@Mixin(Player.class)
abstract class PlayerMixin {
    @WrapOperation(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
    private List<Entity> autisnauticsNpc$pickUp(Level level, Entity self, AABB box, Operation<List<Entity>> look) {
        return self instanceof BotPlayer b && !b.looksAround() ? List.of() : look.call(level, self, box);
    }
}
