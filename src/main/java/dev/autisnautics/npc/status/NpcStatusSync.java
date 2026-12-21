package dev.autisnautics.npc.status;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.network.BotStatusPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Optional;
import java.util.UUID;

/**
 * Server-side sync helper around {@link NpcStatus.Tracker}.
 * Only sends {@link BotStatusPayload} when status actually changes or a player starts tracking a bot.
 */
public final class NpcStatusSync {
    public static final NpcStatus.Tracker TRACKER = new NpcStatus.Tracker();

    private NpcStatusSync() {
    }

    public static void set(BotPlayer bot, NpcStatus.Mode mode, String label) {
        if (bot == null) return;
        Optional<NpcStatus.Entry> changed = TRACKER.set(bot.getUUID(), bot.getId(), mode, mode == NpcStatus.Mode.THINKING, label);
        changed.ifPresent(entry -> sendToTrackers(bot, entry));
    }

    public static void beginThinking(BotPlayer bot) {
        if (bot == null) return;
        TRACKER.beginThinking(bot.getUUID(), bot.getId()).ifPresent(entry -> sendToTrackers(bot, entry));
    }

    public static void endThinking(BotPlayer bot) {
        if (bot == null) return;
        TRACKER.endThinking(bot.getUUID()).ifPresent(entry -> sendToTrackers(bot, entry));
    }

    /**
     * Thread-safe tracker-only update when only UUID/entityId are available (e.g. async LLM completion).
     */
    public static Optional<NpcStatus.Entry> beginThinking(UUID botId, int entityId) {
        return TRACKER.beginThinking(botId, entityId);
    }

    public static Optional<NpcStatus.Entry> endThinking(UUID botId) {
        return TRACKER.endThinking(botId);
    }

    public static void clear(UUID botId) {
        TRACKER.remove(botId);
    }

    public static void syncTo(ServerPlayer viewer, BotPlayer bot) {
        if (viewer == null || bot == null) return;
        NpcStatus.Entry entry = TRACKER.get(bot.getUUID());
        if (entry != null && entry.isActive()) {
            PacketDistributor.sendToPlayer(viewer, BotStatusPayload.fromEntry(entry));
        }
    }

    private static void sendToTrackers(BotPlayer bot, NpcStatus.Entry entry) {
        PacketDistributor.sendToPlayersTrackingEntity(bot, BotStatusPayload.fromEntry(entry));
    }
}
