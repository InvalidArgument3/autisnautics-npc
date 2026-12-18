package dev.autisnautics.npc.ai.weapon;

import dev.autisnautics.npc.ai.Combat;
import dev.autisnautics.npc.ai.Look;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public final class Gun implements Weapon {
    public static GunApi api;
    private final BotPlayer bot;
    private final Combat combat;

    public Gun(BotPlayer bot, Combat combat) {
        this.bot = bot;
        this.combat = combat;
    }

    @Override
    public int slot(LivingEntity target, double dist, boolean visible) {
        if (api == null) return -1;
        var inventory = bot.getInventory();
        for (int i = 0; i < 36; i++) {
            int slot = (inventory.selected + i) % 36;
            ItemStack stack = inventory.getItem(slot);
            if (!stack.isEmpty() && api.profile(bot, stack) != null
                    && (api.loaded(stack) || api.reloading(stack) || api.bullets(bot) > 0)) return slot;
        }
        return -1;
    }

    @Override
    public double score(LivingEntity target, double dist, boolean visible) {
        var chunk = target.chunkPosition();
        double minDist = target instanceof Creeper ? 0 : 4;
        return visible && dist >= minDist && dist <= 48 && Protection.fullAccess(bot, chunk.x, chunk.z)
                ? 25 + Combat.creeperBonus(target) : 0;
    }

    @Override
    public boolean busy() {
        return api != null && api.reloading(bot.getMainHandItem());
    }

    @Override
    public void tick(LivingEntity target, double dist, boolean visible) {
        ItemStack stack = bot.getMainHandItem();
        var profile = api.profile(bot, stack);
        if (profile == null || !busy() && score(target, dist, visible) == 0) {
            combat.reset();
            return;
        }
        combat.keepDistance(target, 8, profile.maxDistance(), visible, dist);
        Vec3 eye = bot.getEyePosition();
        Vec3 center = target.getBoundingBox().getCenter();
        Vec3 d = center.subtract(eye);
        Vec3 v = target.getDeltaMovement();
        double[] a = Ballistics.aim(d.x, d.y, d.z, v.x, target.onGround() ? 0 : v.y, v.z,
                profile.speed(), profile.gravity(), 1);
        if (a != null) Look.at(bot, eye.x + a[0] * 10, eye.y + a[1] * 10, eye.z + a[2] * 10);
        if (busy() || api.waiting(bot, stack)) return;
        if (!api.loaded(stack)) {
            api.reload(bot, stack);
        } else if (a != null && combat.clearShot(target, eye, center)) {
            api.fire(bot, new Vec3(a[0], a[1], a[2]));
        }
    }
}
