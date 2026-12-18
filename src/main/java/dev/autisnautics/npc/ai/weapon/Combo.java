package dev.autisnautics.npc.ai.weapon;

import dev.autisnautics.npc.ai.Combat;
import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.ai.Look;
import dev.autisnautics.npc.ai.Navigator;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.ai.Shield;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Swings;
import dev.autisnautics.npc.compat.SwordAbilities;
import dev.autisnautics.npc.compat.Teams;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;

public final class Combo implements Weapon {
    public static Swings api;
    private final BotPlayer bot;
    private final Navigator nav;
    private final Combat combat;
    private final Shield shield;
    final SwordAbilities abilities = new SwordAbilities();
    private int scannedAt = -1;
    private int bestSlot;
    private Item plain;
    private Item weapon;
    private int combo;
    private int lastHit;
    private int releaseAt;
    private Swings.Swing pending;
    private LivingEntity windingUpAgainst;

    public boolean aboutToHit(Creeper creeper) {
        return pending != null && windingUpAgainst == creeper && releaseAt - bot.tickCount <= 4;
    }
    private ItemStack main, off;

    public Combo(BotPlayer bot, Navigator nav, Combat combat, Shield shield) {
        this.bot = bot;
        this.nav = nav;
        this.combat = combat;
        this.shield = shield;
    }

    int bestSlot() {
        if (scannedAt != bot.tickCount) {
            bestSlot = InventoryHelper.bestWeapon(bot);
            scannedAt = bot.tickCount;
        }
        if (bestSlot >= 0) return bestSlot;
        // A pack may fill the entire hotbar with starter books. Avoid using
        // them as weapons or invoking their attack handlers when unarmed.
        var inv = bot.getInventory();
        int free = inv.getFreeSlot();
        return bot.getMainHandItem().isEmpty() || free < 0 ? inv.selected : free;
    }

    @Override
    public int slot(LivingEntity target, double dist, boolean visible) {
        if (api == null) return -1;
        int slot = bestSlot();
        ItemStack stack = bot.getInventory().getItem(slot);
        return stack.isEmpty() || stack.getItem() == plain ? -1 : slot;
    }

    @Override
    public double score(LivingEntity target, double dist, boolean visible) {
        return 11;
    }

    boolean useAbility(LivingEntity target, double dist, boolean visible) {
        return abilities.tick(bot, target, dist, visible, nav, api);
    }

    boolean disabled() {
        return api != null && api.disabled(bot);
    }

    @Override
    public boolean busy() {
        return pending != null || abilities.busy();
    }

    @Override
    public void stop() {
        shield.lower();
        abilities.stop(bot);
        if (pending != null) api.cancel(bot);
        pending = null;
        windingUpAgainst = null;
        main = off = null;
    }

    @Override
    public void tick(LivingEntity target, double dist, boolean visible) {
        if (pending != null) {
            if (disabled() || main != bot.getMainHandItem() || main.isEmpty() || off != bot.getOffhandItem()) {
                stop();
                return;
            }
            nav.stop();
            if (bot.tickCount >= releaseAt) {
                strike(target);
                pending = null;
                windingUpAgainst = null;
                main = off = null;
                if (target instanceof Creeper c) combat.retreat(c);
            }
            return;
        }

        if (!(target instanceof Creeper) && useAbility(target, dist, visible)) return;
        Item item = bot.getMainHandItem().getItem();
        if (weapon != item || bot.tickCount - lastHit >= 30) combo = 0;
        weapon = item;
        var swing = api.prepare(bot, combo);
        if (swing == null) {
            if (combo == 0) plain = item;
            combo = 0;
            combat.reset();
            return;
        }
        boolean inReach = visible && target.getBoundingBox().distanceToSqr(bot.getEyePosition()) <= swing.range() * swing.range();
        if (swing.twoHanded()) shield.lower();
        boolean guarding = !swing.twoHanded() && shield.tick(target, dist, visible, inReach);
        if (inReach) nav.stop();
        else {
            combat.approach(target, visible, dist);
            if (!guarding) return;
        }
        Look.at(bot, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ());
        if (guarding) {
            bot.zza *= 0.2f;
            bot.setSprinting(false);
            return;
        }
        if (bot.getAttackStrengthScale(0.5f) < 0.95f || disabled()) return;
        int ticks = swing.start(bot);
        if (ticks == 0) {
            plain = item;
            combat.reset();
            return;
        }
        pending = swing;
        windingUpAgainst = target;
        releaseAt = bot.tickCount + ticks;
        main = bot.getMainHandItem();
        off = bot.getOffhandItem();
    }

    private boolean eligible(LivingEntity e) {
        if (e == bot || !e.isAlive() || bot.isAlliedTo(e) || e.getUUID().equals(bot.record.owner)
                || e instanceof BotPlayer other && other.record.owner.equals(bot.record.owner)
                || e instanceof AbstractHorse horse && horse.isTamed()
                || e instanceof TamableAnimal pet && pet.isTame()) return false;
        Order order = bot.record.order;
        if (order.type == Order.Type.ATTACK && e.getUUID().equals(order.target)) {
            return Protection.canAttack(bot, e) && (!(e instanceof Player p)
                    || !p.isSpectator() && !p.isCreative() && bot.canHarmPlayer(p) && !Teams.friends(bot, p));
        }
        return combat.isThreat(e, BotManager.get().onlineOwner(bot.record));
    }

    private void strike(LivingEntity target) {
        Vec3 eye = bot.getEyePosition();
        Vec3 look = bot.getLookAngle();
        double range = pending.range();
        Vec3 end = eye.add(look.scale(range));
        double cos = Math.cos(Math.toRadians(pending.angle() / 2));
        var hits = bot.level().getEntities(bot, new AABB(eye, eye).inflate(range), e -> {
            if (!(e instanceof LivingEntity living)) return false;
            AABB box = e.getBoundingBox();
            if (box.distanceToSqr(eye) > range * range || !eligible(living) || !bot.hasLineOfSight(e)) return false;
            return box.contains(eye) || box.clip(eye, end).isPresent()
                    || pending.angle() > 0 && look.dot(box.getCenter().subtract(eye).normalize()) >= cos;
        });
        hits.sort(Comparator.comparingDouble(e -> e.getBoundingBox().distanceToSqr(eye)));
        if (pending.angle() == 0 && hits.size() > 1) hits.subList(1, hits.size()).clear();
        if (api.hit(bot, combo, hits.contains(target) ? target : null, hits)) combo++;
        else plain = weapon;
        lastHit = bot.tickCount;
        bot.resetLastActionTime();
        // A miss or a server-side rejection must still spend the swing.
        bot.resetAttackStrengthTicker();
    }
}
