package dev.autisnautics.npc.bot;

import dev.autisnautics.npc.network.DebugPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.*;

public final class DebugViewers {
    private final Set<UUID> viewers = new HashSet<>();

    public void set(ServerPlayer player, boolean enabled) {
        if (enabled) viewers.add(player.getUUID());
        else if (viewers.remove(player.getUUID())) send(player, List.of());
    }

    public void remove(UUID id) { viewers.remove(id); }

    private void send(ServerPlayer viewer, List<DebugPayload.Row> rows) {
        if (!net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(viewer.connection,DebugPayload.TYPE.id())) return;
        PacketDistributor.sendToPlayer(viewer, new DebugPayload(rows));
    }

    public void tick(BotManager manager) {
        if (viewers.isEmpty() || manager.server.getTickCount() % 5 != 0) return;
        for (UUID id : viewers) {
            ServerPlayer viewer = manager.server.getPlayerList().getPlayer(id);
            if (viewer == null) continue;
            send(viewer, snapshot(manager, viewer));
        }
    }

    public List<DebugPayload.Row> snapshot(BotManager manager, ServerPlayer viewer) {
        UUID id = viewer.getUUID();
        if (!viewers.contains(id)) return List.of();
        boolean op = viewer.hasPermissions(2);
        return manager.registry.all().stream()
                .filter(r -> (op || id.equals(r.owner)) && r.entity != null && r.entity.isAlive()
                    && r.entity.level() == viewer.level() && viewer.distanceToSqr(r.entity) <= 64 * 64)
                .sorted(Comparator.comparingDouble(r -> viewer.distanceToSqr(r.entity)))
                .limit(64).map(DebugViewers::snapshot).toList();
    }

    static DebugPayload.Row snapshot(BotRecord r) {
        var bot = r.entity;
        var brain = bot.brain;
        var nav = brain.nav;
        var destination = nav.debugDestination();
        var entity = brain.debugTarget();
        var mining = brain.miner.debugTarget(bot);
        String target = entity != null ? entity.getName().getString()
            : mining != null ? "mine " + BlockPos.containing(mining).toShortString()
            : destination != null ? BlockPos.containing(destination).toShortString() : "-";
        target = target.replaceAll("\\p{Cntrl}", " ");
        String plan = r.planSource == null || r.planSource.isEmpty() ? "" : " | " + r.planSource;
        String label = r.name + "  " + Math.ceil(bot.getHealth() * 10) / 10 + " HP  " + r.order.type
            + "\n" + (r.llmMode ? "LLM" : "script") + " | " + brain.debugAction()
            + "\ntarget " + target.substring(0, Math.min(36, target.length()))
            + "\npath " + nav.debugProgress() + " | " + r.areaState + plan;
        String reason = brain.miner.debugReason(bot);
        if (!reason.isEmpty()) label += "\nrecent: " + reason;
        label = label.replace("minecraft:", "");
        return new DebugPayload.Row(bot.getUUID(), label, destination,
            entity == null ? mining : entity.getBoundingBox().getCenter(), nav.debugPath());
    }
}
