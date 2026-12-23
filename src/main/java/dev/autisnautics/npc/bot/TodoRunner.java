package dev.autisnautics.npc.bot;

import dev.autisnautics.npc.ai.Order;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

/**
 * Deterministic tick runner for a bot's {@link TodoList}.
 * Works without an LLM by dispatching standard {@link Order} objects via {@code bot.brain.accept(...)}.
 */
public final class TodoRunner {
    private static final int CHECK_INTERVAL_TICKS = 10;
    private static final double GOTO_ARRIVAL_DIST_SQ = 9.0; // 3 blocks

    private TodoRunner() {}

    public static void tick(BotPlayer bot, int elapsed) {
        TodoList todo = bot.record.todo;
        if (!todo.running) return;

        if (!bot.isAlive()) {
            todo.stop();
            notifyOwner(bot, "[Todo] Stopped because " + bot.record.name + " died.");
            return;
        }

        todo.dispatchedOrderTicks += Math.max(1, elapsed);
        if (todo.dispatchedOrderTicks % CHECK_INTERVAL_TICKS != 0) return;

        TodoList.Step step = todo.activeOrNext();
        if (step == null) {
            todo.running = false;
            todo.dispatchedStepId = null;
            notifyOwner(bot, "[Todo] All steps complete!");
            return;
        }

        int stepIdx = todo.indexOfId(step.id);
        int stepNum = stepIdx + 1;

        // Check if this step is already satisfied by current inventory / position.
        if (isSatisfied(bot, step)) {
            step.status = TodoList.Status.DONE;
            step.statusNote = "";
            todo.dispatchedStepId = null;
            notifyOwner(bot, "[Todo] Done #" + stepNum + ": " + step.describe());
            // Advance immediately to next step on the next tick.
            return;
        }

        // If we haven't dispatched this step yet, build and accept its Order.
        if (!step.id.equals(todo.dispatchedStepId)) {
            Order order = buildOrder(bot, step);
            // After a restart the saved order carries on; a new one would lose its progress and anchor.
            if (step.status == TodoList.Status.ACTIVE && order != null && continues(bot.record.order, order)) {
                todo.dispatchedStepId = step.id;
                todo.dispatchedOrderTicks = 0;
                return;
            }
            if (order == null) {
                step.status = TodoList.Status.BLOCKED;
                step.statusNote = "cannot build order";
                todo.running = false;
                todo.dispatchedStepId = null;
                notifyOwner(bot, "[Todo] Blocked #" + stepNum + ": " + step.describe() + " (invalid order). Paused.");
                return;
            }
            step.status = TodoList.Status.ACTIVE;
            step.statusNote = "";
            todo.dispatchedStepId = step.id;
            todo.dispatchedOrderTicks = 0;
            bot.brain.accept(order);
            notifyOwner(bot, "[Todo] Starting #" + stepNum + ": " + step.describe());
            return;
        }

        // The step is currently dispatched. Check if the bot's standing order finished or was cleared.
        Order current = bot.record.order;
        boolean expectedType = isMatchingOrder(current, step);
        if (!expectedType) {
            // Order finished and returned to FOLLOW/STAY (or was interrupted).
            // For DEPOSIT and tag/pattern GATHER, completing the order counts as done.
            if (step.action == TodoList.Action.DEPOSIT
                || (step.action == TodoList.Action.GATHER && !TodoList.validId(step.target))) {
                step.status = TodoList.Status.DONE;
                step.statusNote = "";
                todo.dispatchedStepId = null;
                notifyOwner(bot, "[Todo] Done #" + stepNum + ": " + step.describe());
            } else if (isSatisfied(bot, step)) {
                step.status = TodoList.Status.DONE;
                step.statusNote = "";
                todo.dispatchedStepId = null;
                notifyOwner(bot, "[Todo] Done #" + stepNum + ": " + step.describe());
            } else {
                step.status = TodoList.Status.BLOCKED;
                step.statusNote = "stopped before target";
                todo.running = false;
                todo.dispatchedStepId = null;
                notifyOwner(bot, "[Todo] Blocked #" + stepNum + ": " + step.describe() + " (stopped before target). Paused.");
            }
        }
    }

    public static boolean isSatisfied(BotPlayer bot, TodoList.Step step) {
        return switch (step.action) {
            case CRAFT, WITHDRAW -> countItem(bot, step.target) >= step.count;
            case GATHER -> TodoList.validId(step.target) && countItem(bot, step.target) >= step.count;
            case GOTO -> {
                BlockPos target = new BlockPos(step.x, step.y, step.z);
                yield bot.blockPosition().distSqr(target) <= GOTO_ARRIVAL_DIST_SQ;
            }
            case DEPOSIT -> false;
        };
    }

    public static int countItem(BotPlayer bot, String itemId) {
        if (itemId == null || itemId.isEmpty() || !TodoList.validId(itemId)) return 0;
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) return 0;
        Item item = BuiltInRegistries.ITEM.get(rl);
        int total = 0;
        var inv = bot.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static Order buildOrder(BotPlayer bot, TodoList.Step step) {
        return switch (step.action) {
            case GATHER -> {
                int remaining = step.count;
                if (TodoList.validId(step.target)) {
                    remaining = Math.max(1, step.count - countItem(bot, step.target));
                }
                yield Order.gather(step.target, bot.blockPosition(), step.radius, remaining);
            }
            case CRAFT -> {
                int remaining = Math.max(1, step.count - countItem(bot, step.target));
                yield Order.craft(step.target, remaining, bot.blockPosition(), 32, null);
            }
            case WITHDRAW -> {
                int remaining = Math.max(1, step.count - countItem(bot, step.target));
                yield Order.withdraw(new BlockPos(step.x, step.y, step.z), step.target, remaining, null);
            }
            case GOTO -> Order.goTo(new BlockPos(step.x, step.y, step.z));
            case DEPOSIT -> Order.deposit(
                new BlockPos(step.x, step.y, step.z),
                step.target.isEmpty() ? null : step.target,
                step.count,
                null
            );
        };
    }

    /** Is the current order, or the one it is an errand for, the same job as {@code wanted}? */
    private static boolean continues(Order current, Order wanted) {
        while (current.resume != null) current = current.resume;
        boolean anchored = wanted.type == Order.Type.GATHER || wanted.type == Order.Type.CRAFT; // wherever it was started
        return current.type == wanted.type && java.util.Objects.equals(current.blocks, wanted.blocks)
            && (anchored || java.util.Objects.equals(current.pos, wanted.pos));
    }

    private static boolean isMatchingOrder(Order current, TodoList.Step step) {
        if (current == null) return false;
        return switch (step.action) {
            case GATHER -> current.type == Order.Type.GATHER || current.type == Order.Type.CRAFT || current.type == Order.Type.GOTO;
            case CRAFT -> current.type == Order.Type.CRAFT || current.type == Order.Type.GATHER || current.type == Order.Type.WITHDRAW || current.type == Order.Type.GOTO;
            case WITHDRAW -> current.type == Order.Type.WITHDRAW || current.type == Order.Type.GOTO;
            case GOTO -> current.type == Order.Type.GOTO;
            case DEPOSIT -> current.type == Order.Type.DEPOSIT || current.type == Order.Type.GOTO;
        };
    }

    public static void notifyOwner(BotPlayer bot, String message) {
        if (bot.record.owner == null) return;
        ServerPlayer owner = bot.server.getPlayerList().getPlayer(bot.record.owner);
        if (owner != null) {
            owner.sendSystemMessage(Component.literal(message));
        }
    }
}
