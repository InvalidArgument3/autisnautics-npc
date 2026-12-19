package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.ai.weapon.Gun;
import dev.autisnautics.npc.ai.weapon.GunApi;
import dev.autisnautics.npc.bot.BotPlayer;
import io.redspace.irons_artifice.data.ShotComponents;
import io.redspace.irons_artifice.item.FireDelayState;
import io.redspace.irons_artifice.item.FireOutcome;
import io.redspace.irons_artifice.item.GunItem;
import io.redspace.irons_artifice.item.BulletContainerItem;
import io.redspace.irons_artifice.item.GunplayManager;
import io.redspace.irons_artifice.registry.ItemRegistry;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

final class Guns implements GunApi {
    private static final String MOD = "irons_artifice";

    static void init() {
        Gun.api = new Guns();
    }

    @Override
    public Profile profile(BotPlayer bot, ItemStack stack) {
        return Compat.attempt(MOD, null, () -> {
            if (!(stack.getItem() instanceof GunItem item)) return null;
            var shot = GunplayManager.compose(bot, item.getGun(), stack);
            if (Boolean.TRUE.equals(shot.peek(ShotComponents.BREAKS_BLOCKS))) return null;
            return new Profile(shot.value(ShotComponents.BULLET_SPEED), shot.value(ShotComponents.GRAVITY),
                    stack.is(ItemRegistry.BLUNDERBUSS.get()) ? 12 : 32);
        });
    }

    @Override
    public boolean isGun(ItemStack stack) {
        return stack.getItem() instanceof GunItem;
    }

    @Override
    public boolean loaded(ItemStack stack) {
        return Compat.attempt(MOD, false, () -> !GunItem.getMagazine(stack).isEmpty());
    }

    @Override
    public boolean reloading(ItemStack stack) {
        return Compat.attempt(MOD, false, () -> stack.getItem() instanceof GunItem && GunItem.isReloading(stack));
    }

    @Override
    public boolean waiting(BotPlayer bot, ItemStack stack) {
        return Compat.attempt(MOD, true, () -> FireDelayState.isActive(bot, stack));
    }

    @Override
    public int bullets(BotPlayer bot) {
        return Compat.attempt(MOD, 0, () -> GunplayManager.countBullets(bot));
    }

    @Override
    public boolean prepare(BotPlayer bot, java.util.List<ItemStack> packed) {
        return Compat.attempt(MOD,false,() -> {
            var inv = bot.getInventory();
            ItemStack gun = ItemStack.EMPTY;
            for (var s : inv.items) {
                if (!(s.getItem() instanceof GunItem) || profile(bot,s)==null) continue;
                if (loaded(s) || reloading(s) || bullets(bot)>0) return true;
                if (gun.isEmpty()) gun = s;
            }
            var ammo = packed.stream().filter(s -> s.is(ItemRegistry.BULLET.get())
                    && s.getComponentsPatch().isEmpty()).findFirst().orElse(ItemStack.EMPTY);
            if (ammo.isEmpty()) ammo = packed.stream().filter(s -> s.getItem() instanceof BulletContainerItem
                    && BulletContainerItem.count(s)>0).findFirst().orElse(ItemStack.EMPTY);
            if (gun.isEmpty()) {
                for (var s : packed) {
                    if (!(s.getItem() instanceof GunItem) || profile(bot,s)==null || reloading(s)) continue;
                    if (loaded(s)) return Packs.retrieve(bot,s,1)==1;
                    if (gun.isEmpty()) gun = s;
                }
                if (gun.isEmpty() || ammo.isEmpty() && bullets(bot)==0) return false;
                gun = gun.copyWithCount(1);
                if (Packs.retrieve(bot,gun,1)!=1) return false;
                if (bullets(bot)>0) return true;
            }
            if (ammo.isEmpty()) return false;
            int amount = ammo.getItem() instanceof BulletContainerItem ? 1 : ((GunItem)gun.getItem()).magazineCapacity();
            return Packs.retrieve(bot,ammo,amount)>0 && bullets(bot)>0;
        });
    }

    @Override
    public void reload(BotPlayer bot, ItemStack stack) {
        Compat.attempt(MOD, null, () -> GunplayManager.attemptStartReload(bot, stack));
    }

    @Override
    public boolean fire(BotPlayer bot, Vec3 direction) {
        return Compat.attempt(MOD, false, () -> GunplayManager.tryFire(bot, direction) == FireOutcome.FIRED);
    }
}
