package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.function.Predicate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Follow Enigmatic Legacy Plus's server key handler for combat spellstones. */
public final class Spellstones {
    private static Method equipped,activate,cooldown;

    static void init() throws ReflectiveOperationException {
        var api = Class.forName("auviotre.enigmatic.legacy.api.item.ISpellstone");
        activate = api.getMethod("triggerActiveAbility",ServerLevel.class,ServerPlayer.class,ItemStack.class);
        cooldown = api.getMethod("getCooldown",ItemStack.class);
        equipped = api.getMethod("get",LivingEntity.class);
    }

    public static boolean angelBoost(BotPlayer bot, boolean launch) {
        if (equipped==null || bot.isUsingItem() || bot.isFallFlying() || bot.getAbilities().flying) return false;
        return Compat.attempt("Angel's Blessing",false,() -> {
            var stack = (ItemStack)equipped.invoke(null,bot);
            if (stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("enigmaticlegacyplus:angel_blessing")
                    || bot.getCooldowns().isOnCooldown(stack.getItem())) return false;
            // Ledge planning assumes the default vertical impulse and ordinary gravity.
            var speed = (java.util.function.Supplier<?>)stack.getItem().getClass().getField("accelerationModifier").get(null);
            if (((Number)speed.get()).doubleValue()!=1.0 || Math.abs(bot.getGravity()-0.08)>0.001
                    || bot.hasEffect(net.minecraft.world.effect.MobEffects.JUMP)) return false;
            if (launch) {
                if (bot.onGround() || bot.getXRot()>-89 || bot.getDeltaMovement().horizontalDistance()>0.05) return false;
                activate.invoke(stack.getItem(),bot.serverLevel(),bot,stack);
            }
            return true;
        });
    }

    private static boolean canHeal(BotPlayer bot, LivingEntity target, Predicate<LivingEntity> threat) {
        if (bot.totalExperience < 40 || bot.getHealth() > bot.getMaxHealth()/2
                || bot.hasEffect(net.minecraft.world.effect.MobEffects.REGENERATION)
                || bot.isInvertedHealAndHarm() || !threat.test(target)) return false;
        // Revival Leaves excludes non-undead attackers aimed at the caster. It also
        // affects creatures behind walls, including enemies attacking someone else.
        for (var e : bot.level().getEntitiesOfClass(LivingEntity.class,bot.getBoundingBox().inflate(16))) {
            if (e==bot || !e.isAlive()) continue;
            if (e instanceof net.minecraft.world.entity.Targeting t && t.getTarget()==bot
                    && !e.isInvertedHealAndHarm()) continue;
            if (e instanceof Player && !e.getUUID().equals(bot.record.owner)
                    || e instanceof Enemy || e==target || threat.test(e)) return false;
        }
        // Native activation turns every wither rose in this cube into a poppy.
        var p = bot.blockPosition();
        var min = p.offset(-5,-5,-5);
        var max = p.offset(5,5,5);
        if (!bot.level().hasChunksAt(min,max)) return false;
        for (var pos : net.minecraft.core.BlockPos.betweenClosed(min,max))
            if (bot.level().getBlockState(pos).is(net.minecraft.world.level.block.Blocks.WITHER_ROSE)) return false;
        return true;
    }

    public static boolean defend(BotPlayer bot,LivingEntity target,Predicate<LivingEntity> threat) {
        if (equipped==null || bot.isUsingItem() || !target.isAlive() || !bot.hasLineOfSight(target)) return false;
        return Compat.attempt("Enigmatic spellstones",false,() -> {
            var stack = (ItemStack)equipped.invoke(null,bot);
            if (stack.isEmpty() || bot.getCooldowns().isOnCooldown(stack.getItem())) return false;
            var id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (id.equals("enigmaticlegacyplus:forgotten_ice")) {
                // The native attack includes every living entity in this box, even behind walls.
                var area = bot.getBoundingBox().inflate(5);
                if (!area.intersects(target.getBoundingBox())) return false;
                for (var entity : bot.level().getEntitiesOfClass(LivingEntity.class,area)) {
                    if (entity==bot) continue;
                    if (entity instanceof Player || !(entity instanceof Enemy) || !threat.test(entity)
                            || !bot.hasLineOfSight(entity)) return false;
                }
            } else if (id.equals("enigmaticlegacyplus:etherium_core")) {
                if (bot.distanceToSqr(target)>144 || !threat.test(target) || (int)cooldown.invoke(stack.getItem(),stack)<=0)
                    return false;
            } else if (id.equals("enigmaticlegacyplus:revival_leaf")) {
                if (!canHeal(bot,target,threat)) return false;
            } else return false;
            activate.invoke(stack.getItem(),bot.serverLevel(),bot,stack);
            return true;
        });
    }
}
