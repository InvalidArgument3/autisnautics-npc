package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.ItemAbilities;

/** Offhand defense during melee, including the approach. */
public final class Shield {
    private final BotPlayer bot;
    private int waitUntil;
    private int checkPackAt;
    private double guardDistance;

    Shield(BotPlayer bot) {
        this.bot = bot;
    }

    private boolean usable(ItemStack stack) {
        return stack.canPerformAction(ItemAbilities.SHIELD_BLOCK)
                && (!stack.isDamageableItem() || stack.getMaxDamage() - stack.getDamageValue() > 6)
                && !bot.getCooldowns().isOnCooldown(stack.getItem());
    }

    public void lower() {
        waitUntil = 0;
        if (bot.isUsingItem() && bot.getUsedItemHand() == InteractionHand.OFF_HAND
                && bot.getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK)) bot.releaseUsingItem();
    }

    public boolean tick(LivingEntity target, double dist, boolean visible, boolean inReach) {
        float charge = bot.getAttackStrengthScale(0.5f);
        boolean danger = target instanceof RangedAttackMob && dist > 4 && visible
                && !(target instanceof net.minecraft.world.entity.monster.AbstractSkeleton)
                || target instanceof Creeper creeper && creeper.getSwellDir() > 0;
        boolean close = dist <= 4 && bot.getCurrentItemAttackStrengthDelay() >= 10;
        boolean recovering = close && charge < (bot.isUsingItem() ? 0.9f : 0.5f);
        // A closing mob can hit during the critical jump, before a newly raised shield is active.
        // Slow mobs can take more than an attack interval to cross four blocks.
        // Extend the guard only while they actually close, never for a stalled mob.
        boolean closing = close && visible && target instanceof Mob mob && mob.getTarget() == bot
                && !(target instanceof RangedAttackMob) && !(target instanceof Creeper)
                && !target.swinging;
        if (closing && waitUntil == 0) {
            waitUntil = bot.tickCount + 20;
            guardDistance = dist;
        } else if (closing && dist < guardDistance - 0.4) {
            guardDistance = dist;
            waitUntil = Math.max(waitUntil, bot.tickCount + 12);
        }
        boolean waiting = closing && (bot.tickCount < waitUntil || charge < 0.95f);
        if (!waiting && !recovering && (!danger || inReach && charge >= 0.9f)) {
            lower();
            return false;
        }
        return raise();
    }

    boolean available() {
        if (!bot.getOffhandItem().isEmpty()) return usable(bot.getOffhandItem());
        for (ItemStack stack : bot.getInventory().items) if (usable(stack)) return true;
        if (bot.tickCount < checkPackAt) return false;
        checkPackAt = bot.tickCount + 20;
        for (var stack : dev.autisnautics.npc.compat.Packs.contents(bot))
            if (usable(stack) && dev.autisnautics.npc.compat.Packs.retrieve(bot, stack, 1) == 1) return true;
        return false;
    }

    boolean raise() {
        if (bot.getOffhandItem().isEmpty() && !bot.isUsingItem() && available()) {
            var inventory = bot.getInventory();
            for (int i = 0; i < inventory.items.size(); i++) {
                if (usable(inventory.getItem(i))) {
                    bot.setItemInHand(InteractionHand.OFF_HAND, inventory.removeItemNoUpdate(i));
                    break;
                }
            }
        }
        ItemStack shield = bot.getOffhandItem();
        if (!usable(shield)) {
            lower();
            return false;
        }
        if (!bot.isUsingItem()) bot.gameMode.useItem(bot, bot.serverLevel(), shield, InteractionHand.OFF_HAND);
        return bot.isUsingItem() && bot.getUsedItemHand() == InteractionHand.OFF_HAND;
    }
}
