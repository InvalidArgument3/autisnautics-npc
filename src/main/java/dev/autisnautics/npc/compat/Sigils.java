package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Use NeoVitae's air-use action and its own EV account and cost data. */
public final class Sigils {
    private static Class<?> sigil;
    private static Method interval, toggleable, binding, uuid, active, use, cost, account, balance, set;
    private static Object activeContext;

    static void init() throws ReflectiveOperationException {
        String root = "com.breakinblocks.neovitae.";
        var type = Class.forName(root+"common.item.sigil.SigilItem");
        var context = Class.forName(root+"api.sigil.SigilType$UseContext");
        activeContext = context.getField("ACTIVE").get(null);
        interval = type.getMethod("getDrainInterval",ItemStack.class,Level.class);
        toggleable = type.getMethod("isToggleable",ItemStack.class,Level.class);
        binding = type.getMethod("getBinding",ItemStack.class);
        uuid = binding.getReturnType().getMethod("uuid");
        active = type.getMethod("getActivated",ItemStack.class);
        set = type.getMethod("setActivatedState",ItemStack.class,boolean.class);
        use = type.getMethod("use",Level.class,Player.class,InteractionHand.class,ItemStack.class);
        cost = type.getMethod("getLpCost",ItemStack.class,Level.class,context);
        account = Class.forName(root+"util.helper.AnimaHelper").getMethod("getAnima",UUID.class);
        balance = account.getReturnType().getMethod("getCurrentEV");
        sigil = type;
    }

    public static String status(BotPlayer bot) {
        if (sigil==null) return "NeoVitae sigils unavailable.";
        return Compat.attempt("NeoVitae status","Could not read sigils.",() -> {
            var lines = new java.util.LinkedHashSet<String>();
            for (var slot : Wearables.slots(bot)) describe(bot,slot.get(),"worn",lines);
            for (var stack : bot.getInventory().items) describe(bot,stack,"carried",lines);
            for (var stack : Packs.contents(bot)) describe(bot,stack,"packed",lines);
            return lines.isEmpty() ? "No toggleable sigils." : String.join("\n",lines);
        });
    }

    private static void describe(BotPlayer bot,ItemStack stack,String location,java.util.Set<String> lines)
            throws ReflectiveOperationException {
        var item = stack.getItem();
        if (!sigil.isInstance(item) || !(boolean)toggleable.invoke(item,stack,bot.level())) return;
        var bound = binding.invoke(item,stack);
        UUID id = bound==null ? bot.getUUID() : (UUID)uuid.invoke(bound);
        String name = stack.getHoverName().getString()+" ("+location+")";
        if (!bot.getUUID().equals(id) && !bot.record.owner.equals(id)) {
            lines.add(name+" bound to another player");
            return;
        }
        var network = account.invoke(null,id);
        String payer = bound==null ? "unbound, would use bot" : bot.getUUID().equals(id) ? "bot" : "owner";
        String state = (boolean)active.invoke(item,stack) ? (location.equals("packed") ? "paused" : "on") : "off";
        lines.add(name+" "+state+" · "+payer+" · "+(network==null ? 0 : balance.invoke(network))+" EV available · "
            +cost.invoke(item,stack,bot.level(),activeContext)+" EV base every "+interval.invoke(item,stack,bot.level())+" ticks");
    }

    private static String check(BotPlayer bot,ItemStack stack) throws ReflectiveOperationException {
        var item = stack.getItem();
        var bound = binding.invoke(item,stack);
        UUID id = bound == null ? bot.getUUID() : (UUID)uuid.invoke(bound);
        if (!bot.getUUID().equals(id) && !bot.record.owner.equals(id)) return "That sigil belongs to someone else.";
        int price = (int)cost.invoke(item,stack,bot.level(),activeContext);
        var network = account.invoke(null,id);
        if (price>0 && (network==null || (int)balance.invoke(network)<price)) return "I need at least "+price+" EV on the bound account.";
        return null;
    }

    public static boolean mayTick(BotPlayer bot,ItemStack stack) {
        if (sigil==null) return false;
        return Compat.attempt("NeoVitae charge",false,() -> {
            var item = stack.getItem();
            if (!(boolean)active.invoke(item,stack) || !(boolean)toggleable.invoke(item,stack,bot.level())) return true;
            if (check(bot,stack)==null) return true;
            set.invoke(item,stack,false);
            return false;
        });
    }

    static String toggle(BotPlayer bot,Predicate<ItemStack> which) {
        if (sigil==null) return null;
        Predicate<ItemStack> selected = s -> !s.isEmpty() && sigil.isInstance(s.getItem()) && which.test(s);
        for (var slot : Wearables.slots(bot)) {
            var stack = slot.get();
            if (selected.test(stack)) return switchState(bot,stack);
        }
        for (var stack : bot.getInventory().items) if (selected.test(stack)) return switchState(bot,stack);
        if (Packs.fetch(bot,selected,1)>0)
            for (var stack : bot.getInventory().items) if (selected.test(stack)) return switchState(bot,stack);
        return null;
    }

    private static String switchState(BotPlayer bot,ItemStack stack) {
        return Compat.attempt("NeoVitae toggle","Could not switch sigil.",() -> {
            var item = stack.getItem();
            if (!(boolean)toggleable.invoke(item,stack,bot.level())) return "This sigil has no toggle.";
            boolean on = (boolean)active.invoke(item,stack);
            if (!on) {
                var error = check(bot,stack);
                if (error!=null) return error;
            }
            boolean sneak = bot.isShiftKeyDown();
            try {
                bot.setShiftKeyDown(true);
                if (binding.invoke(item,stack)==null) {
                    use.invoke(item,bot.level(),bot,InteractionHand.MAIN_HAND,stack);
                    if (binding.invoke(item,stack)==null) return "Unable to bind sigil.";
                }
                use.invoke(item,bot.level(),bot,InteractionHand.MAIN_HAND,stack);
            } finally {
                bot.setShiftKeyDown(sneak);
            }
            bot.getInventory().setChanged();
            if ((boolean)active.invoke(item,stack)==on) return "Sigil did not switch.";
            return (on ? "Disabled " : "Enabled ")+stack.getHoverName().getString();
        });
    }
}
