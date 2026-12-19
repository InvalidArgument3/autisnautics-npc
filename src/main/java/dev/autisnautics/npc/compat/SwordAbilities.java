package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.ai.Look;
import dev.autisnautics.npc.ai.Navigator;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.sweenus.simplyswords.api.AwakeningApi;
import net.sweenus.simplyswords.item.UniqueSwordItem;
import net.sweenus.simplyswords.item.UniqueWeaponItem;
import net.sweenus.simplyswords.world.PlayerWeaponAbilityManager;

import java.util.IdentityHashMap;
import java.util.Map;

/** One input state per bot, shared across vanilla and Better Combat attacks. */
public final class SwordAbilities {
    private static boolean enabled;
    private int nextCheck;
    private Map<Item, Integer> retryAt;
    private ItemStack held;
    private int releaseAt;

    static void init() {
        enabled = true;
    }

    public boolean busy() {
        return held != null;
    }

    public void stop(BotPlayer bot) {
        if (!busy()) return;
        held = null;
        Compat.attempt("Simply Swords", false, () -> {
            PlayerWeaponAbilityManager.handleInput(bot, InteractionHand.MAIN_HAND, false);
            return true;
        });
    }

    public boolean tick(BotPlayer bot, LivingEntity target, double dist, boolean visible, Navigator nav, Swings swings) {
        if (!enabled) return false;
        if (busy()) {
            if (bot.tickCount >= releaseAt || !bot.isUsingItem() || held != bot.getMainHandItem()) {
                stop(bot);
                return true;
            }
        } else {
            if (!visible || dist > 5 || bot.tickCount < nextCheck || bot.isUsingItem()) return false;
            ItemStack stack = bot.getMainHandItem();
            Item item = stack.getItem();
            if (retryAt != null && bot.tickCount < retryAt.getOrDefault(item, 0)) return false;
            if (bot.getCooldowns().isOnCooldown(item)) return false;
            nextCheck = bot.tickCount + 20;
            if (!Compat.attempt("Simply Swords", false, () -> {
                if (!(item instanceof UniqueWeaponItem || item instanceof UniqueSwordItem)
                        || !AwakeningApi.isAbilityUnlocked(stack)) return false;
                if (swings != null && swings.disabled(bot)) return false;
                Look.at(bot, target.getX(), target.getEyeY(), target.getZ());
                PlayerWeaponAbilityManager.handleInput(bot, InteractionHand.MAIN_HAND, true);
                return true;
            })) return false;
            if (!bot.isUsingItem()) {
                if (bot.getCooldowns().isOnCooldown(item)) return true;
                if (retryAt == null) retryAt = new IdentityHashMap<>();
                retryAt.put(item, bot.tickCount + 200);
                return false;
            }
            held = stack;
            releaseAt = bot.tickCount + Math.min(stack.getUseDuration(bot), 60);
        }
        nav.stop();
        Look.at(bot, target.getX(), target.getEyeY(), target.getZ());
        return true;
    }
}
