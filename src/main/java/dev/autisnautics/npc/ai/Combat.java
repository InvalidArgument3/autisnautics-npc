package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Melee like a player: hold the best weapon, wait for the attack cooldown, jump for critical hits, and hit
 * through {@link Player#attack}, which is what a client's attack packet calls.
 */
public final class Combat {
    private static final int RECENT_HURT_TICKS = 100;

    private final BotPlayer bot;
    private final Navigator nav;
    private boolean waitingCrit;
    private int critWait;
    private int repathCooldown;

    Combat(BotPlayer bot, Navigator nav) {
        this.bot = bot;
        this.nav = nav;
    }

    public void reset() {
        waitingCrit = false;
        critWait = 0;
    }

    /** Whether the bot should fight this entity without being told to. */
    public boolean isThreat(LivingEntity e, @Nullable ServerPlayer owner) {
        if (e == bot || !e.isAlive() || e == owner || e instanceof ArmorStand || !Protection.canAttack(bot, e)) return false;
        if (e instanceof BotPlayer other && other.record.owner.equals(bot.record.owner)) return false;
        if (e instanceof Player p) {
            // only players who just hurt the bot or someone it defends, and whom it can hurt
            return !p.isCreative() && !p.isSpectator() && hurtOneOfUs(p, owner) && bot.canHarmPlayer(p)
                && !Teams.friends(bot, p); // a party member's stray hit is no reason to fight
        }
        if (e instanceof TamableAnimal t && t.isTame()) return false;
        if (e instanceof Mob m) {
            LivingEntity target = m.getTarget();
            if (target != null && (target == bot || target == owner || target instanceof ServerPlayer p && Teams.party(bot).contains(p))) return true;
            if (e instanceof NeutralMob) return false; // endermen, piglins, wolves: leave them be
        }
        return e instanceof Enemy;
    }

    private boolean hurtOneOfUs(Player attacker, @Nullable ServerPlayer owner) {
        if (recentlyHurtBy(bot, attacker) || owner != null && recentlyHurtBy(owner, attacker)) return true;
        for (ServerPlayer p : Teams.party(bot)) if (p.level() == bot.level() && recentlyHurtBy(p, attacker)) return true;
        return false;
    }

    private static boolean recentlyHurtBy(LivingEntity victim, LivingEntity attacker) {
        return victim.getLastHurtByMob() == attacker && victim.tickCount - victim.getLastHurtByMobTimestamp() < RECENT_HURT_TICKS;
    }

    /** Nearest threat within {@code radius} of {@code center}. */
    @Nullable
    public LivingEntity findThreat(Vec3 center, double radius, @Nullable ServerPlayer owner) {
        // whoever just hit us comes first
        LivingEntity attacker = bot.getLastHurtByMob();
        if (attacker != null && recentlyHurtBy(bot, attacker) && attacker.distanceToSqr(bot) < 16 * 16 && isThreat(attacker, owner)) {
            return attacker;
        }
        if (owner != null) {
            attacker = attackerOf(owner, owner);
            if (attacker != null) return attacker;
        }
        LivingEntity nearest = null;
        for (ServerPlayer p : Teams.party(bot)) { // the owner's party: the same range and rules
            if (p == owner || p == bot || p.level() != bot.level()) continue;
            attacker = attackerOf(p, owner);
            if (attacker != null && (nearest == null || attacker.distanceToSqr(bot) < nearest.distanceToSqr(bot))) nearest = attacker;
        }
        if (nearest != null) return nearest;
        List<LivingEntity> list = bot.level().getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(radius), e -> isThreat(e, owner));
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (LivingEntity e : list) {
            double d = e.distanceToSqr(bot);
            if (d < bestD && e.distanceToSqr(center) <= radius * radius) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    /** Who just hurt this player, if the bot is near enough to do something about it and should. */
    @Nullable
    private LivingEntity attackerOf(ServerPlayer victim, @Nullable ServerPlayer owner) {
        LivingEntity a = victim.getLastHurtByMob();
        return a != null && recentlyHurtBy(victim, a) && a.level() == bot.level() && a.distanceToSqr(bot) < 24 * 24 && isThreat(a, owner) ? a : null;
    }

    /** One tick of fighting {@code target}. */
    public void tick(LivingEntity target) {
        int weapon = InventoryHelper.bestWeapon(bot);
        if (weapon >= 0 && weapon != bot.getInventory().selected) InventoryHelper.select(bot, weapon);

        double aimY = target.getY() + target.getBbHeight() * 0.6;
        boolean inReach = bot.canInteractWithEntity(target, 0.0);
        boolean visible = bot.hasLineOfSight(target);
        double dist = bot.distanceTo(target);

        if (!inReach || !visible) {
            if (visible && dist < 5 && Math.abs(target.getY() - bot.getY()) < 1.5) {
                // close and in the open: just run at it
                nav.stop();
                Look.at(bot, target.getX(), aimY, target.getZ());
                bot.zza = 1f;
                bot.setSprinting(bot.getFoodData().getFoodLevel() > 6);
                if (bot.horizontalCollision && bot.onGround()) bot.setJumping(true);
            } else {
                if (repathCooldown-- <= 0) {
                    repathCooldown = 10;
                    nav.moveTo(Target.near(Ships.nativePos(target).add(0, 0.5, 0), 2.0), target.getId());
                }
                nav.tick();
            }
            waitingCrit = false;
            return;
        }

        nav.stop();
        Look.at(bot, target.getX(), aimY, target.getZ());
        bot.zza = dist > 2.2 ? 0.6f : 0f;
        float charge = bot.getAttackStrengthScale(0.5f);
        boolean canCrit = !bot.isInWater() && !bot.onClimbable() && !bot.isPassenger();
        if (charge >= 0.95f) {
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
