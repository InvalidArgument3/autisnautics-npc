package dev.autisnautics.npc.bot;

import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Server-thread NeoForge adapter around {@link AreaCore}.
 */
public final class WorkAreas {
    private final Map<String, ServerLevel> byDimension = new HashMap<>();
    private final AreaCore core = new AreaCore(new ServerBackend());

    // Only remote ticket holders count. Natural-area admission happens for every
    // active worker and must not scan the world roster.
    private final Map<UUID,java.util.Set<UUID>> remote=new HashMap<>();

    private void forget(BotRecord bot){
        var ids=remote.get(bot.owner);
        if(ids!=null && ids.remove(bot.id) && ids.isEmpty())remote.remove(bot.owner);
    }

    public void tick(int tick) {
        core.tick(tick);
        if(NpcConfig.REMOTE_CHUNKS.get()<=0)remote.clear();
    }

    /** Record newly loaded live full chunks so terrain safety checks avoid redundant disk reads. */
    public void onChunkLoaded(ServerLevel level, int cx, int cz) {
        String dim = register(level);
        core.onChunkLoaded(new AreaCore.Cell(dim, cx, cz));
    }

    private String register(ServerLevel level) {
        String dim = level.dimension().location().toString();
        byDimension.put(dim, level);
        return dim;
    }

    public boolean admit(BotRecord r, ServerLevel level, ChunkPos pos, @Nullable ChunkPos lookaheadPos, boolean active, boolean allowExistingGrace) {
        String dim = register(level);
        AreaCore.Cell current = new AreaCore.Cell(dim, pos.x, pos.z);
        AreaCore.Cell next = lookaheadPos == null ? null : new AreaCore.Cell(dim, lookaheadPos.x, lookaheadPos.z);
        boolean held=core.holdsRemote(r.id);
        if(active && !held){
            int cap=Settlement.OWNER.equals(r.owner)?NpcConfig.FACTION_AREAS.get():NpcConfig.OWNER_AREAS.get();
            int inUse=remote.getOrDefault(r.owner,java.util.Set.of()).size();
            if(inUse>=cap) active=false;
        }
        boolean scout = active && r.order.scouting() && NpcConfig.GENERATE_WHILE_SCOUTING.get()
            && NpcConfig.EXPLORE_RADIUS.get() > 0 && BotManager.get().onlineOwner(r) != null;
        boolean generate = scout && withinSearch(level, r, pos);
        AreaCore.Outcome out = core.admit(r.id, current, next, active, allowExistingGrace, generate,
            generate && lookaheadPos != null && withinSearch(level, r, lookaheadPos));
        boolean holding=core.holdsRemote(r.id);
        if(!held && holding)remote.computeIfAbsent(r.owner,k->new java.util.HashSet<>()).add(r.id);
        if(held && !holding)forget(r);
        r.areaState = out.state();
        r.lookaheadBlocked = out.lookaheadBlocked();
        return out.ready();
    }

    private static boolean withinSearch(ServerLevel level, BotRecord r, ChunkPos chunk) {
        // Distance to the nearest block in the ticket center chunk. Gathering can extend past a waypoint.
        int x = r.order.pos.getX(), z = r.order.pos.getZ();
        int dx = x - Math.clamp(x, chunk.getMinBlockX(), chunk.getMaxBlockX());
        int dz = z - Math.clamp(z, chunk.getMinBlockZ(), chunk.getMaxBlockZ());
        int range = NpcConfig.EXPLORE_RADIUS.get() + 32;
        return level.getWorldBorder().isWithinBounds(chunk) && (long)dx * dx + (long)dz * dz <= range * range;
    }

    public void release(BotRecord r) {
        core.release(r.id);
        forget(r);
        r.areaState = "dormant";
        r.checkedArea = null;
        r.retryArea = 0;
        r.lookaheadBlocked = false;
    }

    public void clearAll() {
        core.clearAll();
        remote.clear();
    }

    public boolean holdsRemote(BotRecord r) {
        return core.holdsRemote(r.id);
    }

    @Nullable
    public ChunkPos primaryChunk(BotRecord r) {
        AreaCore.Cell c = core.primaryCell(r.id);
        return c == null ? null : new ChunkPos(c.x(), c.z());
    }

    @Nullable
    public ChunkPos lookaheadChunk(BotRecord r) {
        AreaCore.Cell c = core.lookaheadCell(r.id);
        return c == null ? null : new ChunkPos(c.x(), c.z());
    }

    public boolean isQueued(BotRecord r) {
        return core.isQueued(r.id);
    }

    public int queuePosition(BotRecord r) {
        return core.queuePosition(r.id);
    }

    public AreaCore.Stats snapshot() {
        return core.snapshot();
    }

    public String stats() {
        return core.snapshot().summary();
    }

    public String statsJson() {
        return core.snapshot().json();
    }

    private final class ServerBackend implements AreaCore.Backend {
        @Nullable
        private ServerLevel level(AreaCore.Cell c) {
            return byDimension.get(c.dimension());
        }

        @Override public int budget() { return NpcConfig.REMOTE_CHUNKS.get(); }
        @Override public int fringeRadius() { return ChunkLevel.RADIUS_AROUND_FULL_CHUNK; }
        @Override public int fullStatusRank() { return ChunkStatus.FULL.getIndex(); }
        @Override public int neededStatusRank(int distance) {
            return ChunkLevel.generationStatus(31 + distance).getIndex();
        }

        @Override public boolean isLiveFull(AreaCore.Cell c) {
            ServerLevel l = level(c);
            return l != null && l.getChunkSource().getChunkNow(c.x(), c.z()) != null;
        }

        @Override public int liveStatusRank(AreaCore.Cell c) {
            ServerLevel l = level(c);
            if (l == null) return AreaCore.STATUS_ABSENT;
            if (l.getChunkSource().getChunkNow(c.x(), c.z()) != null) return ChunkStatus.FULL.getIndex();
            var holder = l.getChunkSource().chunkMap.getVisibleChunkIfPresent(ChunkPos.asLong(c.x(), c.z()));
            if (holder == null) return AreaCore.STATUS_ABSENT;
            ChunkStatus st = holder.getPersistedStatus();
            return st == null ? AreaCore.STATUS_ABSENT : st.getIndex();
        }

        @Override public boolean isBlockTicking(AreaCore.Cell c) {
            ServerLevel l = level(c);
            return l != null && l.getChunkSource().isPositionTicking(ChunkPos.asLong(c.x(), c.z()));
        }

        @Override public boolean isEntityTicking(AreaCore.Cell c) {
            ServerLevel l = level(c);
            if (l == null) return false;
            ChunkPos pos = new ChunkPos(c.x(), c.z());
            return l.isNaturalSpawningAllowed(pos)
                && l.getChunkSource().chunkMap.getDistanceManager().inEntityTickingRange(pos.toLong());
        }

        @Override public boolean isNaturallyTicking(AreaCore.Cell c, boolean coveredByRemote) {
            ServerLevel l = level(c);
            if (l == null || !isBlockTicking(c) || !isEntityTicking(c)) return false;
            if (!coveredByRemote) return true;
            ChunkPos pos = new ChunkPos(c.x(), c.z());
            int sim = l.getServer().getPlayerList().getSimulationDistance();
            for (ServerPlayer p : l.players()) {
                if (!(p instanceof BotPlayer) && !p.isSpectator() && p.chunkPosition().getChessboardDistance(pos) <= sim) {
                    return true;
                }
            }
            if (l.getForcedChunks().contains(pos.toLong())) return true;
            if (l == l.getServer().overworld()) {
                int spawnRadius = l.getGameRules().getInt(GameRules.RULE_SPAWN_CHUNK_RADIUS);
                if (spawnRadius >= 2 && new ChunkPos(l.getSharedSpawnPos()).getChessboardDistance(pos) <= spawnRadius - 2) {
                    return true;
                }
            }
            return false;
        }

        @Override public CompletableFuture<Integer> readSavedStatusRank(AreaCore.Cell c) {
            ServerLevel l = level(c);
            if (l == null) return CompletableFuture.completedFuture(AreaCore.STATUS_ABSENT);
            ChunkPos pos = new ChunkPos(c.x(), c.z());
            return l.getChunkSource().chunkMap.read(pos)
                .thenApply(opt -> opt.flatMap(tag -> parseStatus(tag, pos)).map(ChunkStatus::getIndex).orElse(AreaCore.STATUS_ABSENT))
                .exceptionally(err -> AreaCore.STATUS_ABSENT);
        }

        private static Optional<ChunkStatus> parseStatus(CompoundTag tag, ChunkPos pos) {
            if (tag.getInt("xPos") != pos.x || tag.getInt("zPos") != pos.z) return Optional.empty();
            String raw = tag.getString("Status");
            if (raw.isEmpty()) return Optional.empty();
            ResourceLocation id = ResourceLocation.tryParse(raw);
            if (id == null) return Optional.empty();
            return BuiltInRegistries.CHUNK_STATUS.getOptional(id);
        }

        @Override public void addTicket(AreaCore.Cell center, UUID id) {
            ServerLevel l = level(center);
            if (l != null) l.getChunkSource().addRegionTicket(BotManager.TICKET, new ChunkPos(center.x(), center.z()), AreaCore.TICKET_RADIUS, id, true);
        }

        @Override public void removeTicket(AreaCore.Cell center, UUID id) {
            ServerLevel l = level(center);
            if (l != null) l.getChunkSource().removeRegionTicket(BotManager.TICKET, new ChunkPos(center.x(), center.z()), AreaCore.TICKET_RADIUS, id, true);
        }
    }
}
