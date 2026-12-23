package dev.autisnautics.npc.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.bot.TodoList;
import dev.autisnautics.npc.network.TodoOpenPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.List;
import java.util.stream.Stream;

/**
 * {@code /npc todo <bot> ...} commands for owner-editable per-bot TODO checklists.
 */
public final class TodoCommands {
    private static final SuggestionProvider<CommandSourceStack> BOT_NAMES = (ctx, b) -> {
        BotManager m = BotManager.getOrNull();
        if (m == null) return b.buildFuture();
        ServerPlayer p = ctx.getSource().getPlayer();
        boolean op = p == null && ctx.getSource().hasPermission(2);
        Stream<String> names = m.registry.all().stream()
            .filter(r -> op || (p != null && r.isOwner(p)))
            .map(r -> r.name);
        return SharedSuggestionProvider.suggest(names, b);
    };

    private static final SuggestionProvider<CommandSourceStack> ITEM_IDS = (ctx, b) ->
        SharedSuggestionProvider.suggestResource(BuiltInRegistries.ITEM.keySet(), b);

    private static final SuggestionProvider<CommandSourceStack> BLOCK_IDS = (ctx, b) ->
        SharedSuggestionProvider.suggestResource(BuiltInRegistries.BLOCK.keySet(), b);

    private TodoCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("todo")
            .then(Commands.argument("bot", StringArgumentType.word()).suggests(BOT_NAMES)
                .executes(TodoCommands::openOrList)
                .then(Commands.literal("list").executes(c -> showList(c.getSource(), findBot(c))))
                .then(Commands.literal("add")
                    .then(Commands.literal("gather")
                        .then(Commands.argument("block", StringArgumentType.word()).suggests(BLOCK_IDS)
                            .then(Commands.argument("count", IntegerArgumentType.integer(TodoList.MIN_COUNT, TodoList.MAX_COUNT))
                                .executes(c -> addGather(c, TodoList.DEFAULT_RADIUS))
                                .then(Commands.argument("radius", IntegerArgumentType.integer(TodoList.MIN_RADIUS, TodoList.MAX_RADIUS))
                                    .executes(c -> addGather(c, IntegerArgumentType.getInteger(c, "radius")))))))
                    .then(Commands.literal("craft")
                        .then(Commands.argument("item", StringArgumentType.word()).suggests(ITEM_IDS)
                            .then(Commands.argument("count", IntegerArgumentType.integer(TodoList.MIN_COUNT, TodoList.MAX_COUNT))
                                .executes(TodoCommands::addCraft))))
                    .then(Commands.literal("goto")
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                            .executes(TodoCommands::addGoto)))
                    .then(Commands.literal("withdraw")
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                            .then(Commands.argument("item", StringArgumentType.word()).suggests(ITEM_IDS)
                                .then(Commands.argument("count", IntegerArgumentType.integer(TodoList.MIN_COUNT, TodoList.MAX_COUNT))
                                    .executes(TodoCommands::addWithdraw)))))
                    .then(Commands.literal("deposit")
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                            .then(Commands.argument("item", StringArgumentType.word()).suggests(ITEM_IDS)
                                .then(Commands.argument("count", IntegerArgumentType.integer(0, TodoList.MAX_COUNT))
                                    .executes(TodoCommands::addDeposit))))))
                .then(Commands.literal("remove")
                    .then(Commands.argument("index", IntegerArgumentType.integer(1, TodoList.MAX_STEPS))
                        .executes(c -> removeStep(c, IntegerArgumentType.getInteger(c, "index") - 1))))
                .then(Commands.literal("up")
                    .then(Commands.argument("index", IntegerArgumentType.integer(1, TodoList.MAX_STEPS))
                        .executes(c -> moveStep(c, IntegerArgumentType.getInteger(c, "index") - 1, true))))
                .then(Commands.literal("down")
                    .then(Commands.argument("index", IntegerArgumentType.integer(1, TodoList.MAX_STEPS))
                        .executes(c -> moveStep(c, IntegerArgumentType.getInteger(c, "index") - 1, false))))
                .then(Commands.literal("done")
                    .then(Commands.argument("index", IntegerArgumentType.integer(1, TodoList.MAX_STEPS))
                        .executes(c -> setStatus(c, IntegerArgumentType.getInteger(c, "index") - 1, TodoList.Status.DONE))))
                .then(Commands.literal("undo")
                    .then(Commands.argument("index", IntegerArgumentType.integer(1, TodoList.MAX_STEPS))
                        .executes(c -> setStatus(c, IntegerArgumentType.getInteger(c, "index") - 1, TodoList.Status.PENDING))))
                .then(Commands.literal("skip")
                    .then(Commands.argument("index", IntegerArgumentType.integer(1, TodoList.MAX_STEPS))
                        .executes(c -> setStatus(c, IntegerArgumentType.getInteger(c, "index") - 1, TodoList.Status.SKIPPED))))
                .then(Commands.literal("clear").executes(TodoCommands::clearList))
                .then(Commands.literal("reset").executes(TodoCommands::resetList))
                .then(Commands.literal("run").executes(TodoCommands::startList))
                .then(Commands.literal("start").executes(TodoCommands::startList))
                .then(Commands.literal("stop").executes(TodoCommands::stopList))
                .then(Commands.literal("pause").executes(TodoCommands::stopList)));
    }

    @Nullable
    private static BotRecord findBot(CommandContext<CommandSourceStack> c) {
        BotManager m = BotManager.getOrNull();
        if (m == null) return null;
        String name = StringArgumentType.getString(c, "bot");
        ServerPlayer player = c.getSource().getPlayer();
        boolean op = c.getSource().hasPermission(2);
        for (BotRecord r : m.registry.all()) {
            if (r.name.equalsIgnoreCase(name)) {
                if (op || (player != null && r.isOwner(player))) return r;
                c.getSource().sendFailure(Component.literal("[Todo] You do not own " + r.name + "."));
                return null;
            }
        }
        c.getSource().sendFailure(Component.literal("[Todo] No bot named " + name + "."));
        return null;
    }

    private static int openOrList(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        ServerPlayer player = c.getSource().getPlayer();
        if (player != null && TodoOpenPayload.send(player, rec)) {
            return 1;
        }
        return showList(c.getSource(), rec);
    }

    private static int showList(CommandSourceStack src, @Nullable BotRecord rec) {
        if (rec == null) return 0;
        TodoList todo = rec.todo;
        String state = todo.running ? "RUNNING" : "PAUSED";
        src.sendSuccess(() -> Component.literal("[Todo] " + rec.name + " (" + state + ", " + todo.size() + " steps):"), false);
        List<TodoList.Step> steps = todo.steps();
        if (steps.isEmpty()) {
            src.sendSuccess(() -> Component.literal("  (empty) Add steps with /npc todo " + rec.name + " add ..."), false);
            return 1;
        }
        for (int i = 0; i < steps.size(); i++) {
            TodoList.Step s = steps.get(i);
            int num = i + 1;
            src.sendSuccess(() -> Component.literal("  " + num + ". " + s.status.mark + " " + s.describe()), false);
        }
        return 1;
    }

    private static int addGather(CommandContext<CommandSourceStack> c, int radius) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        String block = StringArgumentType.getString(c, "block");
        int count = IntegerArgumentType.getInteger(c, "count");
        String err = rec.todo.add(TodoList.Action.GATHER, block, count, radius, 0, 0, 0, "");
        return finishAdd(c.getSource(), rec, err);
    }

    private static int addCraft(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        String item = StringArgumentType.getString(c, "item");
        int count = IntegerArgumentType.getInteger(c, "count");
        String err = rec.todo.add(TodoList.Action.CRAFT, item, count, TodoList.DEFAULT_RADIUS, 0, 0, 0, "");
        return finishAdd(c.getSource(), rec, err);
    }

    private static int addGoto(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
        String err = rec.todo.add(TodoList.Action.GOTO, "", 0, TodoList.DEFAULT_RADIUS, pos.getX(), pos.getY(), pos.getZ(), "");
        return finishAdd(c.getSource(), rec, err);
    }

    private static int addWithdraw(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
        String item = StringArgumentType.getString(c, "item");
        int count = IntegerArgumentType.getInteger(c, "count");
        String err = rec.todo.add(TodoList.Action.WITHDRAW, item, count, TodoList.DEFAULT_RADIUS, pos.getX(), pos.getY(), pos.getZ(), "");
        return finishAdd(c.getSource(), rec, err);
    }

    private static int addDeposit(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
        String item = StringArgumentType.getString(c, "item");
        int count = IntegerArgumentType.getInteger(c, "count");
        String err = rec.todo.add(TodoList.Action.DEPOSIT, item, count, TodoList.DEFAULT_RADIUS, pos.getX(), pos.getY(), pos.getZ(), "");
        return finishAdd(c.getSource(), rec, err);
    }

    private static int finishAdd(CommandSourceStack src, BotRecord rec, @Nullable String err) {
        if (err != null) {
            src.sendFailure(Component.literal("[Todo] " + err));
            return 0;
        }
        BotManager.get().registry.setDirty();
        int idx = rec.todo.size();
        TodoList.Step s = rec.todo.get(idx - 1);
        src.sendSuccess(() -> Component.literal("[Todo] Added #" + idx + ": " + (s == null ? "" : s.describe())), false);
        return 1;
    }

    private static int removeStep(CommandContext<CommandSourceStack> c, int index) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        if (!rec.todo.remove(index)) {
            c.getSource().sendFailure(Component.literal("[Todo] Step #" + (index + 1) + " does not exist."));
            return 0;
        }
        BotManager.get().registry.setDirty();
        c.getSource().sendSuccess(() -> Component.literal("[Todo] Removed step #" + (index + 1) + "."), false);
        return 1;
    }

    private static int moveStep(CommandContext<CommandSourceStack> c, int index, boolean up) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        boolean ok = up ? rec.todo.moveUp(index) : rec.todo.moveDown(index);
        if (!ok) {
            c.getSource().sendFailure(Component.literal("[Todo] Cannot move step #" + (index + 1) + (up ? " up." : " down.")));
            return 0;
        }
        BotManager.get().registry.setDirty();
        c.getSource().sendSuccess(() -> Component.literal("[Todo] Moved step #" + (index + 1) + (up ? " up." : " down.")), false);
        return 1;
    }

    private static int setStatus(CommandContext<CommandSourceStack> c, int index, TodoList.Status status) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        if (!rec.todo.setStatus(index, status, "")) {
            c.getSource().sendFailure(Component.literal("[Todo] Step #" + (index + 1) + " does not exist."));
            return 0;
        }
        BotManager.get().registry.setDirty();
        c.getSource().sendSuccess(() -> Component.literal("[Todo] Step #" + (index + 1) + " -> " + status.name().toLowerCase() + "."), false);
        return 1;
    }

    private static int clearList(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        rec.todo.clear();
        BotManager.get().registry.setDirty();
        c.getSource().sendSuccess(() -> Component.literal("[Todo] Cleared " + rec.name + "'s todo list."), false);
        return 1;
    }

    private static int resetList(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        rec.todo.reset();
        BotManager.get().registry.setDirty();
        c.getSource().sendSuccess(() -> Component.literal("[Todo] Reset all steps for " + rec.name + " to pending."), false);
        return 1;
    }

    private static int startList(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        if (rec.todo.isEmpty()) {
            c.getSource().sendFailure(Component.literal("[Todo] Todo list is empty."));
            return 0;
        }
        rec.todo.start();
        BotManager.get().registry.setDirty();
        c.getSource().sendSuccess(() -> Component.literal("[Todo] Started " + rec.name + "'s todo list (" + rec.todo.size() + " steps)."), false);
        return 1;
    }

    private static int stopList(CommandContext<CommandSourceStack> c) {
        BotRecord rec = findBot(c);
        if (rec == null) return 0;
        rec.todo.stop();
        if (rec.entity != null) rec.entity.brain.accept(Order.follow());
        BotManager.get().registry.setDirty();
        c.getSource().sendSuccess(() -> Component.literal("[Todo] Paused " + rec.name + "'s todo list."), false);
        return 1;
    }
}
