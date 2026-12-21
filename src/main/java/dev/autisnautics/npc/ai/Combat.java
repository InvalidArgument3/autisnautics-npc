package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.ai.weapon.Bow;
import dev.autisnautics.npc.ai.weapon.Caster;
import dev.autisnautics.npc.ai.weapon.Combo;
import dev.autisnautics.npc.ai.weapon.Gun;
import dev.autisnautics.npc.ai.weapon.Melee;
import dev.autisnautics.npc.ai.weapon.Weapon;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Contraptions;
import dev.autisnautics.npc.compat.Teams;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;

/** Chooses threats and weapons and handles pursuit. */
public final class Combat {
    private static final int RECENT_HURT_TICKS = 100;

    private final BotPlayer bot;
    private final Navigator nav;
    private final Shield shield;
    private final List<Weapon> weapons;
    private Weapon current;
    private int chooseAt;
    private int nextDangerScan;
    @Nullable private Creeper retreatFrom;
    @Nullable private Mob archer;
    @Nullable private Mob aggressor;
    private int arrowUntil;
    private int checkPackAt, checkStoneAt;
    private int turnAt;
    private int dodgeSign = 1;

    public void arrowHit() {
        arrowUntil = bot.tickCount + 40;
        turnAt = 0;
    }

    private int guardUntil;
    private boolean guardingShot;
    private int repathCooldown;
    private int sidestepUntil;
    private float side = 0.7f;

    Combat(BotPlayer bot, Navigator nav) {
        this.bot = bot;
        this.nav = nav;
        shield = new Shield(bot);
        Combo combo = new Combo(bot, nav, this, shield);
        weapons = List.of(new Melee(bot, nav, this, shield, combo), combo, new Bow(bot, this), new Gun(bot, this),
                new Caster(bot, nav, this));
    }

    public void reset() {
        retreatFrom = null;
        archer = null;
        guardingShot = false;
        shield.lower();
        stopWeapon();
    }

    private void stopWeapon() {
        if (current != null) current.stop();
        current = null;
        sidestepUntil = 0;
    }

    public void rest() {
        if (current != null) reset();
    }

    public boolean busy() {
        return current != null && current.busy();
    }

    public boolean defending() {
        return retreatFrom != null || guardingShot;
    }

    private static boolean primed(Creeper c) {
        return c.isIgnited() || c.getSwellDir() > 0 || c.getSwelling(1) > 0;
    }

    private boolean needsRetreat(Creeper c) {
        // Finish only an imminent strike at the very start of a normal fuse.
        return primed(c) && (c.isPowered() || c.isIgnited() || c.getSwelling(1) >= 0.2f
                || !(current instanceof Combo combo && combo.aboutToHit(c)));
    }

    private static double clearance(Creeper c) {
        return c.isPowered() ? 14 : 8;
    }

    private boolean aimingAtUs(Mob mob) {
        return mob.getTarget() == bot && mob.isUsingItem() && mob.getUseItem().getItem() instanceof BowItem
                && bot.hasLineOfSight(mob);
    }

    /** Defensive movement takes precedence over the current order, even when another mob is targeted. */
    public boolean defend() {
        if (bot.tickCount >= nextDangerScan) {
            nextDangerScan = bot.tickCount + 4;
            aggressor = null;
            Mob drawing = null;
            for (Mob mob : bot.level().getEntitiesOfClass(Mob.class, bot.getBoundingBox().inflate(18, 8, 18),
                    m -> m.isAlive() && (m instanceof Creeper || m.getTarget() == bot))) {
                if (mob.getTarget() == bot && bot.distanceToSqr(mob) <= 18 * 18
                        && (aggressor == null || bot.distanceToSqr(mob) < bot.distanceToSqr(aggressor))
                        && bot.hasLineOfSight(mob) && isThreat(mob, null)) aggressor = mob;
                if (mob instanceof Creeper c && needsRetreat(c) && bot.distanceTo(c) < clearance(c)) {
                    if (retreatFrom == null || bot.distanceTo(c) < bot.distanceTo(retreatFrom)) retreatFrom = c;
                } else if (aimingAtUs(mob) && (drawing == null || mob.getTicksUsingItem() > drawing.getTicksUsingItem())) {
                    drawing = mob;
                }
            }
            if (drawing != null && shield.available()) archer = drawing;
        }
        if (retreatFrom != null) {
            Creeper c = retreatFrom;
            if (c.isAlive() && c.level() == bot.level() && (bot.distanceTo(c) < clearance(c) || primed(c))) {
                retreat(c);
                return true;
            }
            retreatFrom = null;
            shield.lower();
        }
        if (archer != null) {
            boolean drawing = archer.isAlive() && archer.level() == bot.level() && aimingAtUs(archer);
            // Vanilla bows release after 20 ticks. Include shield startup and arrow flight.
            if (drawing && archer.getTicksUsingItem() >= bot.brain.practice.style("RANGED").choose(8,7,5))
                guardUntil = bot.tickCount + 4 + (int)Math.ceil(bot.distanceTo(archer) / 1.5);
            if (bot.tickCount < guardUntil && archer.level() == bot.level() && shield.available()) {
                stopWeapon();
                if (shield.raise()) {
                    guardingShot = true;
                    nav.stop();
                    Look.face(bot, archer.getX(), archer.getZ());
                    dodge(archer, bot.distanceTo(archer), 0.2f);
                    return true;
                }
            }
            if (!drawing) archer = null;
        }
        if (guardingShot) {
            guardingShot = false;
            shield.lower();
        }
        return false;
    }

    public void retreat(Creeper c) {
        retreatFrom = c;
        stopWeapon();
        nav.stop();
        bot.zza = bot.xxa = 0;
        bot.setSprinting(false);
        double distance = bot.distanceTo(c);
        if (distance >= clearance(c)) {
            shield.lower();
            Look.face(bot, c.getX(), c.getZ());
            return;
        }
        Vec3 away = bot.position().subtract(c.position()).multiply(1, 0, 1).normalize();
        if (away.lengthSqr() == 0) away = new Vec3(1, 0, 0);
        if (Ships.under(bot) == null) {
            for (int turn : ESCAPE_ANGLES) {
                Vec3 dir = away.yRot((float)Math.toRadians(turn));
                if (!safeStep(dir.x, dir.z)) continue;
                shield.lower();
                Look.face(bot, bot.getX() + dir.x, bot.getZ() + dir.z);
                bot.zza = 1;
                bot.setSprinting(bot.getFoodData().getFoodLevel() > 6);
                return;
            }
        }
        Look.face(bot, c.getX(), c.getZ());
        shield.raise();
    }

    private static final int[] ESCAPE_ANGLES = {0, 45, -45, 90, -90};

    /** Score bonus for ranged weapons against creepers so they beat melee. */
    public static double creeperBonus(LivingEntity target) {
        return target instanceof Creeper ? 10 : 0;
    }

    // Spawn Animations buries mobs temporarily. Chasing them underground can pull
    // the bot into pits, and attacks during the protected animation waste ammunition.
    private static boolean emerging(LivingEntity e) {
        var tags = e.getTags();
        return tags.contains("ts.sa.hidden") || tags.contains("ts.sa.protected")
            || tags.contains("ts.sa.verify") || tags.contains("ts.sa.to_verify");
    }

    /** Whether the bot should fight this entity without being told to. */
    public boolean isThreat(LivingEntity e, @Nullable ServerPlayer owner) {
        if (e == bot || emerging(e) || !e.isAlive() || e == owner || e instanceof ArmorStand || !Protection.canAttack(bot, e)) return false;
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

    @Nullable LivingEntity urgent(@Nullable ServerPlayer owner) {
        LivingEntity hit = bot.getLastHurtByMob();
        if (hit != null && hit.level() == bot.level() && recentlyHurtBy(bot, hit)
                && hit.distanceToSqr(bot) <= 32 * 32 && isThreat(hit, owner)
                && (aggressor == null || aggressor.distanceToSqr(bot) > 16 || hit.distanceToSqr(bot) <= 16)) return hit;
        return aggressor != null && aggressor.level() == bot.level() && aggressor.getTarget() == bot
                && isThreat(aggressor, owner) ? aggressor : null;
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
        if (emerging(target)) {
            nav.stop();
            rest();
            return;
        }
        double dist = bot.distanceTo(target);
        boolean visible = bot.hasLineOfSight(target);
        if (target instanceof Creeper c && (needsRetreat(c) || c.isPowered()) && dist < clearance(c)) {
            retreat(c);
            return;
        }
        if (visible && dist<=12 && bot.tickCount>=checkStoneAt && (current==null || !current.busy())) {
            checkStoneAt = bot.tickCount+10;
            if (dev.autisnautics.npc.compat.Spellstones.defend(bot,target,e -> isThreat(e,null))) return;
        }
        if (current == null || !current.busy() && (bot.tickCount >= chooseAt || current.slot(target, dist, visible) < 0)) {
            if (bot.tickCount >= checkPackAt && !bot.isUsingItem()) {
                checkPackAt = bot.tickCount + 20;
                CombatGear.prepare(bot, visible && dist >= (target instanceof Creeper ? 3 : 4)
                    && dist <= 40 && !(target instanceof net.minecraft.world.entity.monster.EnderMan),target.chunkPosition());
            }
            Weapon best = null;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (Weapon weapon : weapons) {
                if (weapon.slot(target, dist, visible) < 0) continue;
                double score = weapon.score(target, dist, visible) + (weapon == current ? 3 : 0);
                if (score > bestScore) {
                    best = weapon;
                    bestScore = score;
                }
            }
            if (current != best) {
                reset();
                current = best; // Melee covers anything Combo declines, including empty hands.
            }
            chooseAt = bot.tickCount + bot.brain.practice.fighting().choose(10,6,8);
        }
        if (!current.busy()) {
            int slot = current.slot(target, dist, visible);
            if (slot != bot.getInventory().selected) InventoryHelper.select(bot, slot);
        }
        if (target instanceof Creeper c && (current instanceof Melee || current instanceof Combo)) {
            if (c.isPowered() || needsRetreat(c) || !current.busy() && bot.getAttackStrengthScale(0.5f) < 0.95f) {
                double safe=clearance(c)+bot.brain.practice.fighting().choose(0,0,1);
                keepDistance(c, safe, safe + 4, visible, dist);
                return;
            }
        }
        current.tick(target, dist, visible);
    }

    /** Check the live world only when ready to release. */
    public boolean clearShot(LivingEntity target, Vec3 from, Vec3 to) {
        var level = bot.level();
        if (level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot))
                .getType() != HitResult.Type.MISS) return false;
        ServerPlayer owner = BotManager.get().onlineOwner(bot.record);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, new AABB(from, to).inflate(1))) {
            if (e == bot || e == target) continue;
            AABB box = e.getBoundingBox().inflate(0.4);
            if ((box.contains(from) || box.clip(from, to).isPresent()) && !isThreat(e, owner)) return false;
        }
        return true;
    }

    public void sidestep() {
        if (bot.tickCount < sidestepUntil) return;
        sidestepUntil = bot.tickCount + 10;
        side = -side;
    }

    public void keepDistance(LivingEntity target, double min, double max, boolean visible, double dist) {
        if (!visible || dist > max) {
            approach(target, visible, dist);
            return;
        }
        nav.stop();
        Look.face(bot, target.getX(), target.getZ());
        if (dist > min && underFire(target) && dodge(target, dist, bot.isUsingItem() ? 0.2f : 1f)) return;
        boolean stepping = bot.tickCount < sidestepUntil;
        if ((!stepping && dist >= min) || Ships.under(bot) != null) return;
        Vec3 forward = new Vec3(target.getX() - bot.getX(), 0, target.getZ() - bot.getZ()).normalize();
        if (forward.lengthSqr() == 0) return;
        if (stepping) {
            double sign = Math.signum(side);
            if (safeStep(sign * forward.z, -sign * forward.x)) bot.xxa = side;
        } else if (safeStep(-forward.x, -forward.z)) {
            bot.zza = -1;
        }
    }

    /** Interrupt navigation while a moving cutter crosses our route. Preserve the standing order. */
    boolean evadeMachinery() {
        if (!Contraptions.active() || !bot.onGround() || bot.isPassenger()
                || Ships.under(bot) != null) return false;
        var machines = new java.util.ArrayList<net.minecraft.world.entity.Entity>();
        Contraptions.collect(bot.level(), bot.getBoundingBox().inflate(4), machines);
        machines.removeIf(m -> !Contraptions.moving(m));
        for (var m : machines) {
            Vec3 here = bot.position();
            if (!Contraptions.threatens(m, here, bot.getDeltaMovement())) continue;
            nav.stop();
            Vec3 flow = Contraptions.motion(m, here).multiply(1, 0, 1).normalize();
            if (flow.lengthSqr() == 0) flow = new Vec3(1,0,0);
            for (int angle : new int[]{90,-90,0,180}) {
                Vec3 step = flow.yRot((float)Math.toRadians(angle));
                if (!safeStep(step.x, step.z) || !safeStep(2*step.x, 2*step.z)) continue;
                if (machines.stream().anyMatch(other -> Contraptions.threatens(other,
                        here.add(step), step.scale(0.2)))) continue;
                Look.face(bot, here.x + step.x, here.z + step.z);
                bot.zza = 1;
                bot.setSprinting(bot.getFoodData().getFoodLevel() > 6);
                break;
            }
            return true;
        }
        return false;
    }

    boolean safeStep(double dx, double dz) {
        var level = bot.level();
        BlockPos feet = BlockPos.containing(bot.getX() + dx, bot.getY(), bot.getZ() + dz);
        if (!level.isLoaded(feet) || MachineFields.unsafeStep(bot, feet.getX(), feet.getY(), feet.getZ())) return false;
        for (int drop = 0; drop <= 1; drop++, feet = feet.below()) {
            if (Snapshots.isDanger(level.getBlockState(feet)) || Snapshots.isDanger(level.getBlockState(feet.below()))
                    || !level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()
                    || !level.noCollision(bot, bot.getBoundingBox().move(dx, -drop, dz))) return false;
            BlockPos floor = feet.below();
            if (level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP))
                return level.getFluidState(floor).isEmpty();
        }
        return false;
    }

    private boolean underFire(LivingEntity target) {
        return target instanceof net.minecraft.world.entity.monster.AbstractSkeleton
                || bot.tickCount < arrowUntil || target == archer;
    }

    private boolean dodge(LivingEntity target, double dist, float speed) {
        if (dist < 3 || bot.isPassenger() || Ships.under(bot) != null || bot.horizontalCollision) return false;
        Vec3 f = target.position().subtract(bot.position()).multiply(1, 0, 1).normalize();
        if (f.lengthSqr() == 0) return false;
        if (bot.tickCount >= turnAt) {
            dodgeSign *= -1;
            turnAt = bot.tickCount + bot.brain.practice.fighting().choose(9,6,12);
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            int sign = attempt == 0 ? dodgeSign : -dodgeSign;
            float lateral=bot.brain.practice.fighting().choose(75,65,95)/100f;
            double forward=1/Math.sqrt(1+lateral*lateral);
            double dx=forward*(f.x+sign*lateral*f.z);
            double dz=forward*(f.z-sign*lateral*f.x);
            if (!safeStep(dx, dz) || !safeStep(dx * 2, dz * 2)) continue;
            nav.stop();
            Look.face(bot, target.getX(), target.getZ());
            bot.zza = speed;
            bot.xxa = sign * speed * lateral;
            bot.setSprinting(speed == 1 && bot.getFoodData().getFoodLevel() > 6);
            dodgeSign = sign;
            return true;
        }
        return false;
    }

    public void approach(LivingEntity target, boolean visible, double dist) {
        if (visible && underFire(target) && dodge(target, dist, 1)) return;
        double aimY = target.getY() + target.getBbHeight() * 0.6;
        if (visible && dist < 5 && Math.abs(target.getY() - bot.getY()) < 1.5) {
            // close and in the open: just run at it
            nav.stop();
            Look.at(bot, target.getX(), aimY, target.getZ());
            bot.zza = 1f;
            bot.setSprinting(bot.getFoodData().getFoodLevel() > 6);
            if (bot.horizontalCollision && bot.onGround()) bot.setJumping(true);
        } else {
            if (repathCooldown-- <= 0) {
                repathCooldown = bot.brain.practice.fighting().choose(10,6,12);
                nav.moveTo(Target.near(Ships.nativePos(target).add(0, 0.5, 0), 2.0), target.getId());
            }
            nav.tick();
        }
    }
}
