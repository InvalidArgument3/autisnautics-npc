package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Pulse Flight Lib's climb input during a fall. The mod owns thrust and air consumption. */
public final class Jetpacks {
    private static Object api, press, release;
    private static Method active, handle;
    private static Method tanks, air;
    private boolean held, climbing;

    public void climb(boolean on) { climbing = on; }

    public boolean ready(BotPlayer bot, int reserve) {
        if (air == null) return false;
        return Compat.attempt("Create Jetpack air", false, () -> {
            if (active.invoke(api, bot) == null) return false;
            for (Object stack : (Iterable<?>)tanks.invoke(null, bot))
                if ((int)air.invoke(null, stack) >= reserve) return true;
            return false;
        });
    }

    static boolean jetpack(ItemStack stack) {
        return switch (BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()) {
            case "create_jetpack:jetpack", "create_jetpack:netherite_jetpack" -> true;
            default -> false;
        };
    }

    private static boolean canChange(BotPlayer bot) {
        if (air==null || !bot.record.autoEquip || !bot.onGround() || bot.isPassenger()
                || bot.isInWater() || bot.isUsingItem() || bot.containerMenu!=bot.inventoryMenu) return false;
        var chest=bot.getItemBySlot(EquipmentSlot.CHEST);
        return !jetpack(chest) || Wearables.automatic(chest);
    }

    private static boolean usable(BotPlayer bot,ItemStack s,int reserve) {
        if (s.getCount()!=1 || !jetpack(s) || !Wearables.automatic(s)
                || !Compat.attempt("Create Jetpack reserve",false,()->(int)air.invoke(null,s)>=reserve)) return false;
        var chest=bot.getItemBySlot(EquipmentSlot.CHEST);
        return chest.isEmpty() || jetpack(chest) ? s.canEquip(EquipmentSlot.CHEST,bot) : backSlot(bot,s,reserve)!=null;
    }

    private static Wearables.Slot backSlot(BotPlayer bot,ItemStack spare,int reserve) {
        Wearables.Slot empty=null;
        for (var slot:Wearables.slots(bot)) {
            if (!slot.name().equals("back")) continue;
            var worn=slot.get();
            if (jetpack(worn)) {
                // Flight Lib may keep selecting the first pack if we equip a second one.
                if (!Wearables.automatic(worn) || !slot.removable() || !slot.fits(spare)) return null;
                return Compat.attempt("Create Jetpack low reserve",false,()->(int)air.invoke(null,worn)<reserve) ? slot : null;
            }
            if (worn.isEmpty() && slot.fits(spare)) empty=slot;
        }
        return empty;
    }

    public boolean hasSpare(BotPlayer bot,int reserve) {
        return canChange(bot) && (bot.getInventory().items.stream().anyMatch(s->usable(bot,s,reserve))
            || Packs.contents(bot).stream().anyMatch(s->usable(bot,s,reserve)));
    }

    /** Called only after checking the takeoff, flight corridor and landing. */
    public boolean equipSpare(BotPlayer bot,int reserve) {
        if (!canChange(bot)) return false;
        var inv=bot.getInventory();
        if (inv.items.stream().noneMatch(s->usable(bot,s,reserve))) {
            for (var s:Packs.contents(bot)) if (usable(bot,s,reserve) && Packs.retrieve(bot,s,1)==1) break;
        }
        for (int i=0;i<inv.items.size();i++) {
            var spare=inv.getItem(i);
            if (!usable(bot,spare,reserve)) continue;
            var old=bot.getItemBySlot(EquipmentSlot.CHEST);
            if (!old.isEmpty() && !jetpack(old)) {
                var back=backSlot(bot,spare,reserve);
                if (back==null) return false;
                var previous=back.get().copy();
                back.set(spare.copy());
                if (!ItemStack.matches(back.get(),spare)) {
                    if (!ItemStack.matches(back.get(),previous)) back.set(previous);
                    return false;
                }
                inv.setItem(i,previous);
                inv.setChanged();
                if (ready(bot,reserve)) return true;
                if (back.removable()) {
                    back.set(previous.copy());
                    if (ItemStack.matches(back.get(),previous)) inv.setItem(i,spare);
                }
                return false;
            }
            inv.setItem(i,old);
            bot.setItemSlot(EquipmentSlot.CHEST,spare);
            inv.setChanged();
            if (ready(bot,reserve)) return true;
            bot.setItemSlot(EquipmentSlot.CHEST,old);
            inv.setItem(i,spare);
            inv.setChanged();
            return false;
        }
        return false;
    }

    static void init() throws ReflectiveOperationException {
        String root = "com.possible_triangle.flightlib.";
        var type = Class.forName(root + "api.IFlightApi");
        var companion = type.getField("Companion").get(null);
        api = companion.getClass().getMethod("getINSTANCE").invoke(companion);
        active = type.getMethod("findActiveJetpack", LivingEntity.class);
        var key = Class.forName(root + "api.FlightKey");
        var event = Class.forName(root + "logic.network.KeyPressedEvent");
        var constructor = event.getConstructor(key, boolean.class, boolean.class);
        var up = key.getField("UP").get(null);
        press = constructor.newInstance(up, true, false);
        release = constructor.newInstance(up, false, false);
        handle = event.getMethod("access$handle", event, ServerPlayer.class);
        var util = Class.forName("com.simibubi.create.content.equipment.armor.BacktankUtil");
        tanks = util.getMethod("getAllWithAir", LivingEntity.class);
        air = util.getMethod("getAir", net.minecraft.world.item.ItemStack.class);
    }

    public void tick(BotPlayer bot) {
        if (handle == null) return;
        boolean brake = bot.getDeltaMovement().y < (held ? -0.12 : -0.55)
            && !bot.onGround() && !bot.isInWater() && !bot.isPassenger() && !bot.isFallFlying()
            && !bot.onClimbable();
        boolean thrust = climbing || brake;
        climbing = false;
        if (!held && !thrust) return;
        Compat.attempt("Create Jetpack", false, () -> {
            boolean up = thrust && active.invoke(api, bot) != null;
            if (held != up) {
                handle.invoke(null, up ? press : release, bot);
                held = up;
            }
            return true;
        });
    }
}
