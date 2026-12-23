package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.bot.TodoList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Sends a bot's current TODO checklist from server to client so the owner can view and edit it.
 */
public record TodoOpenPayload(
    UUID botId,
    String botName,
    boolean running,
    List<StepData> steps
) implements CustomPacketPayload {

    public record StepData(
        String id,
        String action,
        String target,
        int count,
        int radius,
        int x,
        int y,
        int z,
        String note,
        String status,
        String statusNote
    ) {}

    public static final Type<TodoOpenPayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "todo_open"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TodoOpenPayload> STREAM_CODEC =
        StreamCodec.of((buf, p) -> {
            buf.writeUUID(p.botId);
            buf.writeUtf(p.botName, 64);
            buf.writeBoolean(p.running);
            int n = Math.min(p.steps.size(), TodoList.MAX_STEPS);
            buf.writeVarInt(n);
            for (int i = 0; i < n; i++) {
                StepData s = p.steps.get(i);
                buf.writeUtf(s.id, 24);
                buf.writeUtf(s.action, 16);
                buf.writeUtf(s.target, TodoList.MAX_TARGET_LENGTH);
                buf.writeVarInt(s.count);
                buf.writeVarInt(s.radius);
                buf.writeVarInt(s.x);
                buf.writeVarInt(s.y);
                buf.writeVarInt(s.z);
                buf.writeUtf(s.note, TodoList.MAX_NOTE_LENGTH);
                buf.writeUtf(s.status, 16);
                buf.writeUtf(s.statusNote, TodoList.MAX_STATUS_NOTE_LENGTH);
            }
        }, buf -> {
            UUID id = buf.readUUID();
            String name = buf.readUtf(64);
            boolean running = buf.readBoolean();
            int n = Math.min(Math.max(0, buf.readVarInt()), TodoList.MAX_STEPS);
            List<StepData> steps = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                steps.add(new StepData(
                    buf.readUtf(24),
                    buf.readUtf(16),
                    buf.readUtf(TodoList.MAX_TARGET_LENGTH),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readUtf(TodoList.MAX_NOTE_LENGTH),
                    buf.readUtf(16),
                    buf.readUtf(TodoList.MAX_STATUS_NOTE_LENGTH)
                ));
            }
            return new TodoOpenPayload(id, name, running, steps);
        });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static TodoOpenPayload of(BotRecord rec) {
        List<StepData> list = new ArrayList<>();
        for (TodoList.Step s : rec.todo.steps()) {
            list.add(new StepData(
                s.id, s.action.key, s.target, s.count, s.radius,
                s.x, s.y, s.z, s.note, s.status.name(), s.statusNote
            ));
        }
        return new TodoOpenPayload(rec.id, rec.name, rec.todo.running, list);
    }

    public static boolean send(ServerPlayer player, BotRecord rec) {
        if (!NetworkRegistry.hasChannel(player.connection, TYPE.id())) return false;
        PacketDistributor.sendToPlayer(player, of(player, rec));
        return true;
    }

    private static TodoOpenPayload of(ServerPlayer ignored, BotRecord rec) {
        return of(rec);
    }
}
