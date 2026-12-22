package dev.autisnautics.npc.ai.weapon;

import dev.autisnautics.npc.ai.Combat;
import dev.autisnautics.npc.ai.Look;
import dev.autisnautics.npc.ai.Navigator;
import dev.autisnautics.npc.ai.Shield;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;

public final class Melee implements Weapon {
    private final BotPlayer bot;
    private final Navigator nav;
    private final Combat combat;
    private final Shield shield;
    private final Combo combo;
    private boolean waitingCrit;
    private int critWait;

    public Melee(BotPlayer bot, Navigator nav, Combat combat, Shield shield, Combo combo) {
        this.bot = bot;
        this.nav = nav;
        this.combat = combat;
        this.shield = shield;
        this.combo = combo;
    }

    @Override
    public int slot(LivingEntity target, double dist, boolean visible) {
        // The current-weapon bonus must not keep us on vanilla hits after equipping a combo weapon.
        return combo.slot(target, dist, visible) < 0 ? combo.bestSlot() : -1;
    }

    @Override
    public double score(LivingEntity target, double dist, boolean visible) {
        return 10;
    }

    @Override
    public boolean busy() {
        return combo.abilities.busy();
    }

    @Override
    public void stop() {
        combo.abilities.stop(bot);
        shield.lower();
        waitingCrit = false;
        critWait = 0;
    }

    @Override
    public void tick(LivingEntity target, double dist, boolean visible) {
        if (target instanceof Creeper creeper) {
            waitingCrit = false;
            shield.lower();
            if (!visible || !bot.canInteractWithEntity(target, 0.0)) {
                combat.approach(target, visible, dist);
            } else {
                Look.face(bot, target.getX(), target.getZ());
                if (!combo.disabled()) {
                    bot.attack(target);
                    bot.swing(InteractionHand.MAIN_HAND, true);
                    bot.resetLastActionTime();
                }
                combat.retreat(creeper);
            }
            return;
        }
        if (combo.useAbility(target, dist, visible)) {
            waitingCrit = false;
            return;
        }
        boolean inReach = visible && bot.canInteractWithEntity(target, 0.0);
        boolean wasBlocking = bot.isBlocking();
        boolean guarding = shield.tick(target, dist, visible, inReach);
        if (inReach) {
            nav.stop();
            bot.zza = dist > bot.brain.practice.fighting().choose(22,20,25) / 10.0 ? 0.6f : 0f;
        } else {
            waitingCrit = false;
            combat.approach(target, visible, dist);
            if (!guarding) return;
        }
        Look.at(bot, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ());
        if (guarding) {
            waitingCrit = false;
            bot.zza *= 0.2f;
            bot.setSprinting(false);
            return;
        }

        float charge = bot.getAttackStrengthScale(0.5f);
        boolean canCrit = !wasBlocking && !bot.isInWater() && !bot.onClimbable() && !bot.isPassenger();
        if (charge >= 0.95f && !combo.disabled()) {
            if (canCrit && bot.onGround() && !waitingCrit) {
                bot.setJumping(true);
                waitingCrit = true;
                critWait = 0;
                return;
            }
            if (!waitingCrit || (!bot.onGround() && bot.getDeltaMovement().y < 0) || ++critWait > 12) {
                bot.attack(target);
                bot.swing(InteractionHand.MAIN_HAND, true);
                bot.resetLastActionTime();
                waitingCrit = false;
            }
        }
    }
}
