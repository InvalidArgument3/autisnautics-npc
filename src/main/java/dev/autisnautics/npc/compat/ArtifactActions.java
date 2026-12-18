package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Use Artifacts' equipment checks, fall damage calculation and jump impulse. */
public final class ArtifactActions {
    private static Supplier<?> cloud;
    private static Supplier<DataComponentType<net.minecraft.util.Unit>> off;
    private static Supplier<DataComponentType<?>> key;
    private static Method equipment;
    private static Method active, jump;
    private boolean jumped;

    @SuppressWarnings("unchecked")
    static void init() throws ReflectiveOperationException {
        active = Class.forName("artifacts.equipment.EquipmentHelper").getMethod("hasAbilityActive",
            DataComponentType.class, LivingEntity.class, boolean.class);
        jump = Class.forName("artifacts.component.ability.DoubleJump").getMethod("jump", Player.class);
        Class<?> data = Class.forName("artifacts.registry.ModDataComponents");
        key = (Supplier<DataComponentType<?>>)data.getField("TOGGLE_KEY").get(null);
        off = (Supplier<DataComponentType<net.minecraft.util.Unit>>)data.getField("DISABLED_BY_TOGGLE").get(null);
        equipment = Class.forName("artifacts.equipment.EquipmentHelper").getMethod("iterateEquipment", LivingEntity.class, java.util.function.Consumer.class);
        cloud = (Supplier<?>)Class.forName("artifacts.registry.ModDataComponents").getField("DOUBLE_JUMP").get(null);
    }

    public static boolean disabled(net.minecraft.world.item.ItemStack stack) {
        return off != null && stack.has(off.get());
    }

    public static String toggle(BotPlayer bot, java.util.function.Predicate<net.minecraft.world.item.ItemStack> which) {
        String none = "No matching toggleable artifact equipped.";
        if (which == null) return none;
        String harness = HarnessStorage.toggleCombat(bot,which);
        if (harness != null) return harness;
        String sigil = Sigils.toggle(bot,which);
        if (sigil != null) return sigil;
        for (var slot : Wearables.slots(bot)) {
            var item = slot.get();
            if (MagneticRing.matches(item) && which.test(item)) return MagneticRing.activate(bot,true);
        }
        if (equipment == null) return none;
        return Compat.attempt("Artifacts toggle", none, () -> {
            var set = new java.util.ArrayList<net.minecraft.world.item.ItemStack>();
            java.util.function.Consumer<net.minecraft.world.item.ItemStack> collect = s -> {
                if (s.has(key.get()) && which.test(s)) set.add(s);
            };
            equipment.invoke(null, bot, collect);
            if (set.isEmpty()) return none;
            boolean enable = disabled(set.getFirst());
            for (var s : set) {
                if (enable) s.remove(off.get());
                else s.set(off.get(), net.minecraft.util.Unit.INSTANCE);
            }
            return (enable ? "Enabled " : "Disabled ") + set.getFirst().getHoverName().getString();
        });
    }

    public void tick(BotPlayer bot) {
        if (cloud == null) return;
        if (bot.onGround() || bot.isInWater()) { jumped = false; return; }
        if (jumped || bot.isPassenger() || bot.isFallFlying() || bot.onClimbable() || bot.isInLava()
                || bot.getDeltaMovement().y > -0.68) return;
        var box = bot.getBoundingBox();
        if (bot.level().noCollision(bot, box.expandTowards(0, -2.5, 0))
                || !bot.level().noCollision(bot, box.expandTowards(0, 1.5, 0))) return;
        doubleJump(bot);
    }

    public boolean ready(BotPlayer bot) {
        return cloud!=null && !jumped && Compat.attempt("Artifacts jump check",false,
                () -> (boolean)active.invoke(null,cloud.get(),bot,true));
    }

    public boolean doubleJump(BotPlayer bot) {
        if (bot.onGround() || !ready(bot)) return false;
        jumped = Compat.attempt("Artifacts double jump", false, () -> {
            jump.invoke(null, bot);
            return true;
        });
        return jumped;
    }
}
