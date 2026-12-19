package dev.autisnautics.npc.ai.weapon;

import dev.autisnautics.npc.ai.Combat;
import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.ai.Look;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public final class Bow implements Weapon {
    private final BotPlayer bot;
    private final Combat combat;
    private int scannedAt = -1;
    private int slot;
    private int targetId = -1;
    private float previousHealth;
    private int shots;
    private int retryAt;

    public Bow(BotPlayer bot, Combat combat) {
        this.bot = bot;
        this.combat = combat;
    }

    private static boolean ranged(ItemStack stack) {
        return stack.getItem() instanceof BowItem || stack.getItem() instanceof CrossbowItem;
    }

    @Override
    public int slot(LivingEntity target, double dist, boolean visible) {
        if (scannedAt == bot.tickCount) return slot;
        scannedAt = bot.tickCount;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = bot.getInventory().getItem(i);
            if (!ranged(stack) || InventoryHelper.nearlyBroken(stack)) continue;
            if (stack.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(stack)
                    || !bot.getProjectile(stack).isEmpty()) return slot = i;
        }
        return slot = -1;
    }

    @Override
    public double score(LivingEntity target, double dist, boolean visible) {
        if (target.getId() != targetId || target.getHealth() < previousHealth) {
            targetId = target.getId();
            previousHealth = target.getHealth();
            shots = retryAt = 0;
        }
        double minDist = target instanceof Creeper ? 3 : 4;
        if (bot.tickCount < retryAt || !visible || dist < minDist || dist > 40 || target instanceof EnderMan) return 0;
        return (dist >= 6 ? 20 : 12) + Combat.creeperBonus(target);
    }

    @Override
    public boolean busy() {
        return bot.isUsingItem() && ranged(bot.getUseItem());
    }

    @Override
    public void stop() {
        if (busy()) bot.stopUsingItem();
    }

    @Override
    public void tick(LivingEntity target, double dist, boolean visible) {
        if (score(target, dist, visible) == 0 || slot(target, dist, visible) < 0) {
            combat.reset();
            return;
        }
        combat.keepDistance(target, 8, 30, visible, dist);
        ItemStack stack = bot.getMainHandItem();
        boolean crossbow = stack.getItem() instanceof CrossbowItem;
        Vec3 eye = bot.getEyePosition();
        Vec3 center = target.getBoundingBox().getCenter();
        Vec3 d = center.subtract(eye);
        Vec3 v = target.getDeltaMovement();
        double[] a = Ballistics.aim(d.x, d.y, d.z, v.x, target.onGround() ? 0 : v.y, v.z,
                crossbow ? 3.15 : 3, 0.05, 0.99);
        if (a == null) {
            combat.reset();
            return;
        }
        Look.at(bot, eye.x + a[0] * 10, eye.y + a[1] * 10, eye.z + a[2] * 10);
        if (!crossbow || !CrossbowItem.isCharged(stack)) {
            if (!bot.isUsingItem()) {
                bot.gameMode.useItem(bot, bot.serverLevel(), stack, InteractionHand.MAIN_HAND);
                return;
            }
            if (crossbow) {
                if (bot.getTicksUsingItem() >= CrossbowItem.getChargeDuration(stack, bot)) bot.releaseUsingItem();
                return;
            }
            if (bot.getTicksUsingItem() < 20) return;
        }
        if (!combat.clearShot(target, eye, center)) {
            combat.sidestep();
            return;
        }
        // Evaluate the last shot only once the next one is ready, allowing time for flight.
        if (shots >= 5) {
            retryAt = bot.tickCount + 100;
            shots = 0;
            combat.reset();
            return;
        }
        previousHealth = target.getHealth();
        shots++;
        if (crossbow) bot.gameMode.useItem(bot, bot.serverLevel(), stack, InteractionHand.MAIN_HAND);
        else bot.releaseUsingItem();
    }
}
