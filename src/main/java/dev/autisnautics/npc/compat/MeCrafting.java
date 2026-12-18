package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Proxy;
import java.util.concurrent.Future;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/** AE2 standalone jobs deliver into network storage, as in the crafting confirmation screen. */
public final class MeCrafting {
    public enum State { PLANNING, SUBMITTED, DISCONNECTED, NO_PATTERN, MISSING, BUSY, FAILED }
    private Future<?> pending;
    private AbstractContainerMenu terminal;
    private Object service;
    private int requested;
    private long deadline;

    public void reset() {
        if (pending != null) pending.cancel(true);
        pending = null;
        terminal = null;
        service = null;
    }

    private static Class<?> api(String type) throws ClassNotFoundException {
        return Class.forName("appeng.api." + type);
    }

    public State request(BotPlayer bot, ItemStack product, int count) {
        return request(bot, product, null, count);
    }

    public State requestFluid(BotPlayer bot, net.minecraft.world.level.material.Fluid fluid, int amount) {
        return request(bot, ItemStack.EMPTY, fluid, amount);
    }

    private State request(BotPlayer bot, ItemStack product, net.minecraft.world.level.material.Fluid fluid, int count) {
        return Compat.attempt("AE2 autocrafting", State.FAILED, () -> {
            var menu = bot.containerMenu;
            if (!MeTerminals.connected(bot)) return State.DISCONNECTED;
            var nodeType = api("networking.IGridNode");
            var node = menu.getClass().getMethod("getGridNode").invoke(menu);
            if (node == null || !(boolean)nodeType.getMethod("isActive").invoke(node)) return State.DISCONNECTED;
            var grid = nodeType.getMethod("getGrid").invoke(node);
            var current = api("networking.IGrid").getMethod("getCraftingService").invoke(grid);
            var crafting = api("networking.crafting.ICraftingService");
            var actor = menu.getClass().getMethod("getActionSource").invoke(menu);
            long now = bot.level().getGameTime();
            if (pending == null) {
                var key = fluid == null ? api("stacks.AEItemKey").getMethod("of", ItemStack.class).invoke(null, product)
                    : api("stacks.AEFluidKey").getMethod("of", net.minecraft.world.level.material.Fluid.class).invoke(null, fluid);
                var keyType = api("stacks.AEKey");
                if (!(boolean)crafting.getMethod("isCraftable", keyType).invoke(current, key)) return State.NO_PATTERN;
                var requester = api("networking.crafting.ICraftingSimulationRequester");
                var origin = Proxy.newProxyInstance(requester.getClassLoader(), new Class<?>[]{requester},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getActionSource" -> actor;
                        case "getGridNode" -> node;
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "toString" -> "NPC terminal";
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
                var strategy = api("networking.crafting.CalculationStrategy");
                pending = (Future<?>)crafting.getMethod("beginCraftingCalculation", net.minecraft.world.level.Level.class,
                    requester, keyType, long.class, strategy).invoke(current, bot.level(), origin, key, (long)count,
                    strategy.getField("REPORT_MISSING_ITEMS").get(null));
                terminal = menu;
                service = current;
                requested = count;
                deadline = now + 600;
                return State.PLANNING;
            }
            if (menu != terminal || service != current || count != requested || now >= deadline) return State.FAILED;
            if (!pending.isDone()) return State.PLANNING;
            var plan = pending.get();
            var planType = api("networking.crafting.ICraftingPlan");
            if ((boolean)planType.getMethod("simulation").invoke(plan)) return State.MISSING;
            var result = crafting.getMethod("submitJob", planType, api("networking.crafting.ICraftingRequester"),
                api("networking.crafting.ICraftingCPU"), boolean.class, api("networking.security.IActionSource"))
                .invoke(current, plan, null, null, true, actor);
            return (boolean)api("networking.crafting.ICraftingSubmitResult").getMethod("successful").invoke(result)
                ? State.SUBMITTED : State.BUSY;
        });
    }

}
