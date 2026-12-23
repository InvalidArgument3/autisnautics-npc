package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.bot.TodoList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * Client-to-server mutation request for a bot's TODO checklist.
 * Strictly validates owner/op permission and all input bounds on the server, then echoes back {@link TodoOpenPayload}.
 */
public record TodoActionPayload(
    UUID botId,
    String op,
    int index,
    String stepAction,
    String target,
    int count,
    int radius,
    int x,
    int y,
    int z,
    String note
) implements CustomPacketPayload {

    public static final Type<TodoActionPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "todo_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TodoActionPayload> STREAM_CODEC =
        StreamCodec.of((buf, p) -> {
            buf.writeUUID(p.botId);
            buf.writeUtf(p.op, 24);
            buf.writeVarInt(p.index);
            buf.writeUtf(p.stepAction, 16);
            buf.writeUtf(p.target, TodoList.MAX_TARGET_LENGTH);
            buf.writeVarInt(p.count);
            buf.writeVarInt(p.radius);
            buf.writeVarInt(p.x);
            buf.writeVarInt(p.y);
            buf.writeVarInt(p.z);
            buf.writeUtf(p.note, TodoList.MAX_NOTE_LENGTH);
        }, buf -> new TodoActionPayload(
            buf.readUUID(),
            buf.readUtf(24),
            buf.readVarInt(),
            buf.readUtf(16),
            buf.readUtf(TodoList.MAX_TARGET_LENGTH),
            buf.readVarInt(),
            buf.readVarInt(),
            buf.readVarInt(),
            buf.readVarInt(),
            buf.readVarInt(),
            buf.readUtf(TodoList.MAX_NOTE_LENGTH)
        ));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(TodoActionPayload p, ServerPlayer player) {
        BotManager m = BotManager.getOrNull();
        if (m == null) return;
        BotRecord rec = m.registry.get(p.botId);
        if (rec == null) {
            player.sendSystemMessage(Component.literal("[Todo] Bot not found."));
            return;
        }
        if (!rec.isOwner(player) && !player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("[Todo] You do not own " + rec.name + "."));
            return;
        }

        TodoList todo = rec.todo;
        String err = null;
        switch (p.op) {
            case "add" -> {
                TodoList.Action act = TodoList.Action.parse(p.stepAction);
                err = todo.add(act, p.target, p.count, p.radius, p.x, p.y, p.z, p.note);
            }
            case "edit" -> {
                TodoList.Action act = TodoList.Action.parse(p.stepAction);
                err = todo.edit(p.index, act, p.target, p.count, p.radius, p.x, p.y, p.z, p.note);
            }
            case "remove" -> {
                if (!todo.remove(p.index)) err = "Step #" + (p.index + 1) + " does not exist.";
            }
            case "up" -> {
                if (!todo.moveUp(p.index)) err = "Cannot move step up.";
            }
            case "down" -> {
                if (!todo.moveDown(p.index)) err = "Cannot move step down.";
            }
            case "toggle_done" -> {
                TodoList.Step s = todo.get(p.index);
                if (s == null) err = "Step #" + (p.index + 1) + " does not exist.";
                else {
                    TodoList.Status next = s.status == TodoList.Status.DONE ? TodoList.Status.PENDING : TodoList.Status.DONE;
                    todo.setStatus(p.index, next, "");
                }
            }
            case "clear" -> todo.clear();
            case "reset" -> todo.reset();
            case "run" -> {
                if (todo.isEmpty()) err = "Todo list is empty.";
                else todo.start();
            }
            case "stop" -> {
                todo.stop();
                if (rec.entity != null) rec.entity.brain.accept(Order.follow());
            }
            default -> err = "Unknown todo action: " + p.op;
        }

        if (err != null) {
            player.sendSystemMessage(Component.literal("[Todo] " + err));
        } else {
            m.registry.setDirty();
        }
        TodoOpenPayload.send(player, rec);
    }
}
