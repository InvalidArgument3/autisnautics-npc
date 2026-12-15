package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Yo Hooks: throw the hook (right click), reel in (hold the climb key), and jump off at the end. The hauling
 * itself is done by the mod in {@code Player.travel}; a client would send the climb and jump packets, here
 * their server-side handlers are called. Reflection only, so the mod stays optional.
 */
final class YoHooksGrapple implements GrappleTool {
    private static final String ROOT = "com.yori3o.yo_hooks.common.";
    private static final int FLIGHT_TICKS = 25;
    private static final double EYES = 1.62;

    private final Class<?> itemClass;
    private final Method getHook, setClimbing, isInBlock, agility, basicLength, length, climb, jump;
    private final Constructor<?> climbPacket, jumpPacket;

    YoHooksGrapple() throws ReflectiveOperationException {
        itemClass = Class.forName(ROOT + "item.HookItem");
        basicLength = itemClass.getMethod("getBasicLength");
        Class<?> data = Class.forName(ROOT + "util.interfaces.PlayerWithHookData");
        getHook = data.getMethod("yo_hooks$getHook");
        setClimbing = data.getMethod("yo_hooks$setClimbing", boolean.class, int.class);
        Class<?> hook = Class.forName(ROOT + "entity.HookEntity");
        isInBlock = hook.getMethod("isInBlock");
        agility = hook.getMethod("getAgilityLevel");
        length = hook.getMethod("getLength");
        Class<?> climbClass = Class.forName(ROOT + "network.PlayerClimbPayload"), jumpClass = Class.forName(ROOT + "network.PlayerJumpPayload");
        climbPacket = climbClass.getConstructor(UUID.class, boolean.class, boolean.class);
        jumpPacket = jumpClass.getConstructor(UUID.class, boolean.class);
        Class<?> receiver = Class.forName(ROOT + "network.ServerReceiver");
        climb = receiver.getDeclaredMethod("climb", Player.class, climbClass);
        jump = receiver.getDeclaredMethod("jump", Player.class, jumpClass);
        climb.setAccessible(true);
        jump.setAccessible(true);
    }

    private int slot(BotPlayer bot) {
        for (int i = 0; i < 36; i++) {
            if (itemClass.isInstance(bot.getInventory().getItem(i).getItem())) return i;
        }
        return -1;
    }

    @Override
    public boolean ready(BotPlayer bot) {
        return bot.getFoodData().getFoodLevel() > 2 && slot(bot) >= 0;
    }

    @Override
    public double range(BotPlayer bot) {
        ItemStack s = bot.getInventory().getItem(Math.max(0, slot(bot)));
        if (!itemClass.isInstance(s.getItem())) return 0;
        return Compat.attempt("Yo Hooks", 0, () -> (Integer) basicLength.invoke(s.getItem())) - 1.8; // the mod measures from the feet
    }

    @Override
    public double flingSpeed() {
        return 0;
    }

    @Override
    public Vec3 aim(Vec3 eyes, Vec3 anchor) {
        double flight = eyes.distanceTo(anchor) / 2.0; // the hook flies 2 blocks per tick and drops like a snowball
        return anchor.add(0, 0.015 * flight * flight, 0);
    }

    @Override
    public boolean fire(BotPlayer bot) {
        int slot = slot(bot);
        if (slot < 0) return false;
        InventoryHelper.select(bot, slot);
        bot.gameMode.useItem(bot, bot.serverLevel(), bot.getMainHandItem(), InteractionHand.MAIN_HAND);
        bot.swing(InteractionHand.MAIN_HAND, true);
        return hook(bot) != null;
    }

    private Entity hook(BotPlayer bot) {
        return Compat.attempt("Yo Hooks", null, () -> (Entity) getHook.invoke(bot));
    }

    @Override
    public boolean tick(BotPlayer bot, Vec3 landing) {
        return Compat.attempt("Yo Hooks", false, () -> {
            Entity hook = hook(bot);
            if (hook == null || hook.isRemoved()) return false;
            if (!(Boolean) isInBlock.invoke(hook)) {
                if (hook.tickCount <= FLIGHT_TICKS) return true;
                hook.discard();
                return false;
            }
            int agile = (Integer) agility.invoke(hook);
            Vec3 at = Ships.toWorld(bot.level(), hook.position());
            double dx = landing.x - bot.getX(), dz = landing.z - bot.getZ(), dist = Math.sqrt(dx * dx + dz * dz);
            boolean over = dist < 0.9 && bot.getY() > landing.y - 0.1;
            boolean top = (Float) length.invoke(hook) <= 0.5f && at.distanceTo(bot.getEyePosition()) < 1.1
                || bot.getY() > landing.y + 0.3 && bot.getY() > at.y - EYES - 0.8;
            // under the edge of a ledge the cable only pulls against the wall: jump up from there
            boolean edge = bot.horizontalCollision && bot.getY() > landing.y - 1.05 && bot.getY() < landing.y;
            if (over || top || edge) {
                jump.invoke(null, bot, jumpPacket.newInstance(hook.getUUID(), false));
                if (!over) { // the push-off a client gives itself with the jump key
                    double forward = Math.min(0.47 + 0.09 * agile, 0.1 + dist * 0.12);
                    bot.setDeltaMovement(dx / dist * forward, 0.41 + 0.04 * agile, dz / dist * forward);
                }
                return false;
            }
            setClimbing.invoke(bot, true, agile);
            climb.invoke(null, bot, climbPacket.newInstance(hook.getUUID(), true, true));
            return true;
        });
    }

    @Override
    public void release(BotPlayer bot) {
        Entity hook = hook(bot);
        if (hook != null && !hook.isRemoved()) hook.discard();
    }
}
