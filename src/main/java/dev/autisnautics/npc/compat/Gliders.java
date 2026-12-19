package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Arm the equipped paraglider on a steep descent and leave physics, durability and upgrades to VC Gliders. */
public final class Gliders {
    private static Object slots;
    private static Class<?> glider;
    public static boolean isGlider(ItemStack s) { return glider != null && glider.isInstance(s.getItem()); }
    private static Method equipped, enabled, broken, deploy, blocked, set, sync;
    private ItemStack deployed = ItemStack.EMPTY;

    static void init() throws ReflectiveOperationException {
        String base = "net.venturecraft.gliders.";
        Class<?> finder = Class.forName(base + "common.compat.trinket.CuriosTrinketsUtil");
        Class<?> item = Class.forName(base + "common.item.GliderItem");
        Class<?> util = Class.forName(base + "util.GliderUtil");
        glider = item;
        equipped = finder.getMethod("getFirstFoundGlider", LivingEntity.class);
        enabled = item.getMethod("isGlidingEnabled", ItemStack.class);
        broken = item.getMethod("isTooBroken", ItemStack.class);
        deploy = util.getMethod("canDeployHere", LivingEntity.class);
        blocked = util.getMethod("isFlyingBlocked", LivingEntity.class);
        set = item.getMethod("setGlide", ItemStack.class, boolean.class);
        sync = Class.forName(base + "data.GliderData").getMethod("sync", LivingEntity.class);
        slots = finder.getMethod("getInstance").invoke(null);
    }

    public void tick(BotPlayer bot) {
        if (slots == null) return;
        boolean grounded = bot.onGround() || bot.isInWater() || bot.isPassenger() || bot.onClimbable() || bot.isFallFlying();
        if (deployed.isEmpty() && (grounded || bot.getDeltaMovement().y > -0.55)) return;
        Compat.attempt("VC Gliders", false, () -> {
            ItemStack stack = (ItemStack)equipped.invoke(slots, bot);
            if (!deployed.isEmpty()) {
                if (stack != deployed || grounded) {
                    set.invoke(null, deployed, false);
                    deployed = ItemStack.EMPTY;
                    sync.invoke(null, bot);
                }
            } else if (stack != null && !stack.isEmpty() && !(boolean)enabled.invoke(null, stack)
                    && !(boolean)broken.invoke(null, stack) && (boolean)deploy.invoke(null, bot)
                    && !(boolean)blocked.invoke(null, bot)) {
                set.invoke(null, stack, true);
                deployed = stack;
                sync.invoke(null, bot);
            }
            return true;
        });
    }
}
