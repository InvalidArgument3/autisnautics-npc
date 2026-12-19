package dev.autisnautics.npc.ai.weapon;

import dev.autisnautics.npc.ai.Combat;
import dev.autisnautics.npc.ai.Look;
import dev.autisnautics.npc.ai.Navigator;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Teams;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Caster implements Weapon {
    public static SpellApi api;
    private static int generation;
    private final BotPlayer bot;
    private final Navigator nav;
    private final Combat combat;
    private final Map<ResourceLocation, Integer> refused = new HashMap<>();
    private List<SpellApi.Choice> choices = List.of();
    private SpellApi.Choice selected;
    private LivingEntity castingAt;
    private int nextScan, seenGeneration, hidden;

    public Caster(BotPlayer bot, Navigator nav, Combat combat) {
        this.bot = bot;
        this.nav = nav;
        this.combat = combat;
    }

    public static void reloaded() {
        generation++;
        if (api != null) api.reload();
    }

    @Override
    public int slot(LivingEntity target, double dist, boolean visible) {
        selected = null;
        if (api == null || !visible || dist > 24) return -1;
        if (bot.tickCount >= nextScan || generation != seenGeneration) {
            choices = api.available(bot);
            if (bot.record.autoEquip && allowed(target)) {
                java.util.function.Predicate<SpellApi.Choice> useful = c -> c.support()==null
                        && (c.near() && dist<=6 || c.far() && dist>=4) && (!c.area() || !bystander(target));
                if (choices.stream().noneMatch(useful) && api.equipBook(bot,useful)) choices = api.available(bot);
            }
            nextScan = bot.tickCount + 10;
            seenGeneration = generation;
        }
        if (choices.isEmpty() || !allowed(target)) return -1;
        int best = -1;
        var inv = bot.getInventory();
        for (var c : choices) {
            if (!(target instanceof Creeper) && !(c.near() && dist <= 6 || c.far() && dist >= 4)) continue;
            if (selected != null && selected.cost() >= c.cost()) continue;
            if (bot.tickCount < refused.getOrDefault(c.id(), 0)) continue;
            // InventoryHelper can swap a backpack slot into the hotbar. Track the actual stack.
            int slot = c.hand().isEmpty() ? inv.selected : inv.items.indexOf(c.hand());
            if (slot < 0 || c.area() && bystander(target)) continue;
            selected = c;
            best = slot;
        }
        return best;
    }

    private boolean allowed(LivingEntity target) {
        if (!Protection.canAttack(bot, target) || bot.isAlliedTo(target)) return false;
        if (!(target instanceof Player p)) return true;
        return !p.isSpectator() && !p.isCreative() && bot.canHarmPlayer(p)
                && !p.getUUID().equals(bot.record.owner) && !Teams.friends(bot, p)
                && !(p instanceof BotPlayer other && other.record.owner.equals(bot.record.owner));
    }

    // A clear ray alone cannot protect nearby players from cones, chains or splash.
    private boolean bystander(LivingEntity target) {
        var area = new AABB(bot.position(), target.position()).inflate(8);
        return !bot.level().getEntitiesOfClass(Player.class, area,
                p -> p != bot && p != target && !p.isSpectator()).isEmpty();
    }

    @Override
    public double score(LivingEntity target, double dist, boolean visible) {
        return slot(target, dist, visible) >= 0 ? 22 + Combat.creeperBonus(target) : 0;
    }

    @Override
    public boolean busy() {
        return castingAt != null && api.casting(bot);
    }

    @Override
    public void tick(LivingEntity target, double dist, boolean visible) {
        nav.stop();
        boolean active = busy();
        if (!active) castingAt = null;
        if (!target.isAlive() || active && castingAt != target || !allowed(target)
                || active && selected.area() && bystander(target)) {
            combat.reset();
            return;
        }
        var center = target.getBoundingBox().getCenter();
        Look.at(bot, center.x, center.y, center.z);
        if (!visible) {
            if (++hidden >= 20) combat.reset();
            return;
        }
        hidden = 0;
        if (!combat.clearShot(target, bot.getEyePosition(), center)) {
            if (active) combat.reset();
            return;
        }
        if (active || selected == null) return;
        if (api.cast(bot, selected)) {
            castingAt = target;
            choices = List.of(); // mana and cooldowns changed
        } else {
            refused.put(selected.id(), bot.tickCount + 40);
        }
    }

    @Override
    public void stop() {
        if (busy()) api.cancel(bot);
        castingAt = null;
        hidden = 0;
    }
}
