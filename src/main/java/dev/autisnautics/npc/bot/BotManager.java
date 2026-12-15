package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.ai.PathService;
import dev.autisnautics.npc.ai.Thinking;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.craft.CraftPlanning;
import dev.autisnautics.npc.remote.RemoteRunner;
import dev.autisnautics.npc.think.Metrics;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Owns every bot's lifecycle. A bot is either awake (a {@link BotPlayer} in the player list, holding a small
 * chunk ticket) or asleep (only its {@link BotRecord} plus its playerdata file). Sleeping bots cost nothing.
 */
public final class BotManager {
    private static final Logger LOG = LogUtils.getLogger();
    public static final TicketType<UUID> TICKET = TicketType.create("autisnautics_npc_bot", Comparator.<UUID>naturalOrder());
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    @Nullable private static BotManager instance;

    public final MinecraftServer server;
    public final BotRegistry registry;
    public final Metrics metrics = new Metrics();
    public Thinking thinking = new Thinking(metrics);
    public PathService paths = thinking.paths;
    public final CraftPlanning crafting = new CraftPlanning();
    private int tickCount, lastCraft, realPlayersTick;
    @Nullable private List<ServerPlayer> realPlayers;

    private BotManager(MinecraftServer server) {
        this.server = server;
        this.registry = server.overworld().getDataStorage().computeIfAbsent(BotRegistry.FACTORY, BotRegistry.ID);
    }

    public static BotManager get() {
        if (instance == null) throw new IllegalStateException("BotManager used while no server is running");
        return instance;
    }

    @Nullable
    public static BotManager getOrNull() {
        return instance;
    }

    public static void start(MinecraftServer server) {
        instance = new BotManager(server);
        instance.crafting.prepare(server);
        LOG.info("[autisnautics_npc] {} bot(s) registered", instance.registry.all().size());
    }

    public static void stop() {
        if (instance == null) return;
        for (BotRecord r : new ArrayList<>(instance.registry.all())) instance.sleep(r);
        instance.crafting.stop();
        instance.thinking.stop();
        Teams.forget();
        instance = null;
    }

    /** Tags and with them what the workers were told about blocks may be different now: start over. */
    public void reloaded() {
        thinking.stop();
        thinking = new Thinking(metrics);
        paths = thinking.paths;
        for (BotRecord r : registry.all()) if (r.entity != null) r.entity.brain.rethink();
    }

    public static boolean isBot(@Nullable Player p) {
        return p instanceof BotPlayer;
    }

    // ------------------------------------------------------------------ queries

    public List<BotRecord> botsOf(UUID owner) {
        List<BotRecord> out = new ArrayList<>();
        for (BotRecord r : registry.all()) if (r.owner.equals(owner)) out.add(r);
        return out;
    }

    @Nullable
    public BotRecord byName(String name) {
        for (BotRecord r : registry.all()) if (r.name.equalsIgnoreCase(name)) return r;
        return null;
    }

    @Nullable
    public ServerPlayer onlineOwner(BotRecord r) {
        ServerPlayer p = server.getPlayerList().getPlayer(r.owner);
        return p instanceof BotPlayer ? null : p;
    }

    // ------------------------------------------------------------------ hiring

    /** Returns null on success, otherwise the reason it failed. */
    @Nullable
    public Component validateNewName(String name) {
        if (!NAME.matcher(name).matches()) return Component.translatable("autisnautics_npc.msg.bad_name", name);
        // (no profile-cache lookup: on an online-mode server that can block on a Mojang request)
        if (byName(name) != null || server.getPlayerList().getPlayerByName(name) != null) {
            return Component.translatable("autisnautics_npc.msg.name_taken", name);
        }
        return null;
    }

    public BotRecord hire(UUID owner, String ownerName, String name, ServerLevel level, Vec3 pos, @Nullable String skinFrom, boolean alwaysActive) {
        UUID id;
        do {
            id = UUID.randomUUID();
        } while (registry.get(id) != null || Files.exists(playerFile(id, ".dat")));
        BotRecord r = new BotRecord(id, name, owner, ownerName);
        r.alwaysActive = alwaysActive;
        r.dimension = level.dimension();
        r.lastPos = BlockPos.containing(pos);
        registry.add(r);
        if (skinFrom != null && !skinFrom.isBlank()) {
            r.pendingSpawn = true;
            SkullBlockEntity.fetchGameProfile(skinFrom).whenComplete((profile, err) -> server.execute(() -> {
                profile.flatMap(p -> p.getProperties().get("textures").stream().findFirst()).ifPresent(tex -> {
                    r.skinValue = tex.value();
                    r.skinSignature = tex.signature();
                });
                r.pendingSpawn = false;
                if (registry.get(r.id) == r) wake(r, level, pos);
            }));
        } else {
            wake(r, level, pos);
        }
        LOG.info("[autisnautics_npc] {} hired bot {} ({})", ownerName, name, id);
        return r;
    }

    /** Remove a bot for good. Its inventory drops where it stands. */
    public void dismiss(BotRecord r) {
        BotPlayer bot = r.entity;
        Teams.Parties parties = Teams.parties();
        if (bot != null && parties != null && parties.describe(r) != null) parties.leave(bot);
        if (bot != null && bot.isAlive()) {
            bot.getInventory().dropAll();
        }
        sleep(r);
        registry.remove(r.id);
        for (String ext : new String[]{".dat", ".dat_old"}) {
            try {
                Files.deleteIfExists(playerFile(r.id, ext));
            } catch (Exception e) {
                LOG.warn("Could not delete playerdata of dismissed bot {}", r.name, e);
            }
        }
        try {
            Files.deleteIfExists(server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(r.id + ".json"));
            Files.deleteIfExists(server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR).resolve(r.id + ".json"));
        } catch (Exception ignored) {
        }
        LOG.info("[autisnautics_npc] dismissed bot {}", r.name);
    }

    private Path playerFile(UUID id, String ext) {
        return server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ext);
    }

    // ------------------------------------------------------------------ awake / asleep

    /**
     * Put the bot into the world. Without a position it appears where it was saved (its playerdata), with one
     * it is moved there.
     */
    public BotPlayer wake(BotRecord r, @Nullable ServerLevel at, @Nullable Vec3 pos) {
        if (r.entity != null) return r.entity;
        ServerLevel savedLevel = server.getLevel(r.dimension);
        if (savedLevel == null) savedLevel = server.overworld();
        savedLevel.getChunk(r.lastPos); // load where the playerdata will put it
        GameProfile profile = r.profile();
        boolean firstTime = !Files.exists(playerFile(r.id, ".dat"));
        BotPlayer bot = new BotPlayer(server, savedLevel, profile, r);
        r.entity = bot;
        r.sleeping = false;
        r.deadTicks = 0;
        server.getPlayerList().placeNewPlayer(new BotConnection(), bot,
            new CommonListenerCookie(profile, 0, BotPlayer.CLIENT_INFO, false, ConnectionType.NEOFORGE));
        if (bot.isDeadOrDying()) revive(bot);
        if (firstTime) bot.setGameMode(net.minecraft.world.level.GameType.SURVIVAL); // bots play survival, whatever the server default
        if (at != null && pos != null) {
            at.getChunk(BlockPos.containing(pos));
            bot.teleportTo(at, pos.x, pos.y, pos.z, bot.getYRot(), 0);
        }
        r.dimension = bot.level().dimension();
        r.lastPos = bot.blockPosition();
        updateTicket(r, bot);
        bot.brain.onWake();
        return bot;
    }

    /** Save the bot (vanilla playerdata) and take it out of the world. */
    public void sleep(BotRecord r) {
        BotPlayer bot = r.entity;
        if (bot == null) return;
        removeTicket(r);
        paths.cancel(bot);
        if (!bot.isRemoved() || bot.isDeadOrDying()) {
            r.dimension = bot.level().dimension();
            r.lastPos = bot.blockPosition();
        }
        r.entity = null;
        r.sleeping = true;
        if (server.getPlayerList().getPlayer(bot.getUUID()) == bot) {
            server.getPlayerList().remove(bot);
        }
    }

    public void onKicked(BotPlayer bot) {
        server.execute(() -> sleep(bot.record));
    }

    private void revive(BotPlayer bot) {
        bot.setHealth(bot.getMaxHealth());
        bot.getFoodData().setFoodLevel(20);
        bot.getFoodData().setSaturation(5f);
        bot.clearFire();
        bot.removeAllEffects();
        bot.deathTime = 0;
        bot.fallDistance = 0;
    }

    /** A place to stand close by that no block and nobody else is in, so that a crowd does not pile up in one spot. */
    private static Vec3 freeSpot(ServerLevel level, Vec3 around) {
        List<dev.ryanhcode.sable.companion.SubLevelAccess> ships = new ArrayList<>();
        Ships.collect(level, new net.minecraft.world.phys.AABB(around, around).inflate(8), ships);
        if (!ships.isEmpty()) return around; // a deck is not where its blocks are
        BlockPos c = BlockPos.containing(around.x, around.y + 0.1, around.z);
        Vec3 fallback = null;
        for (BlockPos p : BlockPos.withinManhattan(c, 7, 3, 7)) {
            if (!level.isLoaded(p)) continue;
            double top = level.getBlockState(p.below()).getCollisionShape(level, p.below()).max(net.minecraft.core.Direction.Axis.Y);
            if (!(top > 0.4 && top <= 1) || !level.getFluidState(p).isEmpty() || level.getBlockState(p.below()).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)) continue;
            Vec3 at = new Vec3(p.getX() + 0.5, p.getY() - 1 + top, p.getZ() + 0.5);
            net.minecraft.world.phys.AABB body = net.minecraft.world.entity.EntityType.PLAYER.getDimensions().makeBoundingBox(at);
            if (!level.noBlockCollision(null, body)) continue;
            if (level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, body.inflate(0.1), e -> e.isAlive()).isEmpty()) return at;
            if (fallback == null) fallback = at;
        }
        return fallback != null ? fallback : around;
    }

    private void respawn(BotRecord r) {
        BotPlayer old = r.entity;
        if (old != null) {
            removeTicket(r);
            paths.cancel(old);
            r.entity = null;
            server.getPlayerList().remove(old);
        }
        ServerPlayer owner = onlineOwner(r);
        ServerLevel level;
        Vec3 pos;
        if (owner != null) {
            level = owner.serverLevel();
            pos = owner.position();
        } else {
            level = server.overworld();
            BlockPos s = level.getSharedSpawnPos();
            pos = Vec3.atBottomCenterOf(level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, s));
        }
        if (r.order.type == Order.Type.ATTACK) r.order = r.order.resume != null ? r.order.resume : Order.follow();
        BotPlayer bot = wake(r, level, freeSpot(level, pos));
        revive(bot);
        tell(r, Component.translatable("autisnautics_npc.msg.respawned"));
    }

    // ------------------------------------------------------------------ chunk tickets

    private void updateTicket(BotRecord r, BotPlayer bot) {
        ServerLevel level = bot.serverLevel();
        ChunkPos cp = bot.chunkPosition();
        int radius = NpcConfig.TICKET_RADIUS.get();
        if (r.ticketLevel == level && cp.equals(r.ticketPos) && r.ticketRadius == radius) return;
        removeTicket(r);
        level.getChunkSource().addRegionTicket(TICKET, cp, radius, r.id, true);
        r.ticketLevel = level;
        r.ticketPos = cp;
        r.ticketRadius = radius;
    }

    private void removeTicket(BotRecord r) {
        if (r.ticketLevel != null) {
            r.ticketLevel.getChunkSource().removeRegionTicket(TICKET, r.ticketPos, r.ticketRadius, r.id, true);
            r.ticketLevel = null;
            r.ticketPos = null;
        }
    }

    // ------------------------------------------------------------------ ticking

    public void tick() {
        tickCount++;
        metrics.tick(paths.queued());
        long t = System.nanoTime();
        thinking.tick();
        t = metrics.part(Metrics.Part.PATHS, t);
        boolean slow = tickCount % 20 == 0;
        for (BotRecord r : registry.all().toArray(new BotRecord[0])) {
            BotPlayer bot = r.entity;
            if (bot != null) {
                if (bot.isDeadOrDying()) {
                    if (++r.deadTicks >= NpcConfig.RESPAWN_DELAY_TICKS.get()) respawn(r);
                    continue;
                }
                if (bot.isRemoved()) { // changed dimension or removed by something else
                    if (server.getPlayerList().getPlayer(r.id) != bot) {
                        r.entity = null;
                        removeTicket(r);
                    }
                    continue;
                }
                updateTicket(r, bot);
                r.dimension = bot.level().dimension();
                r.lastPos = bot.blockPosition();
                if (slow && shouldSleep(r, bot)) sleep(r);
            } else if (slow && !r.pendingSpawn && shouldWake(r)) {
                try {
                    wake(r, null, null);
                } catch (RuntimeException e) {
                    LOG.error("[autisnautics_npc] could not wake bot {}", r.name, e);
                    r.entity = null;
                }
            }
        }
        metrics.part(Metrics.Part.MANAGER, t);
    }

    /** Everyone but the bots. Half a second old at most. */
    public List<ServerPlayer> realPlayers() {
        if (realPlayers == null || tickCount - realPlayersTick >= 10) {
            realPlayers = List.copyOf(HiddenBots.realPlayers(server.getPlayerList().getPlayers()));
            realPlayersTick = tickCount;
        }
        return realPlayers;
    }

    /** One bot may craft per tick. True if it is the caller's turn. */
    public boolean craftTurn() {
        if (lastCraft == tickCount) return false;
        lastCraft = tickCount;
        return true;
    }

    private boolean ownerAllowsAwake(BotRecord r) {
        if (r.alwaysActive) return true;
        return !NpcConfig.SLEEP_WHEN_OWNER_OFFLINE.get() || onlineOwner(r) != null;
    }

    private boolean hasWork(BotRecord r) {
        return switch (r.order.type) {
            case GOTO, GUARD, GATHER, ATTACK, CRAFT, DEPOSIT, WITHDRAW -> true;
            default -> false;
        };
    }

    private boolean shouldSleep(BotRecord r, BotPlayer bot) {
        if (!ownerAllowsAwake(r)) return true;
        if (r.alwaysActive || hasWork(r)) return false;
        int d = NpcConfig.IDLE_SLEEP_DISTANCE.get();
        return d > 0 && !realPlayerNear(bot.serverLevel(), bot.position(), d);
    }

    private boolean shouldWake(BotRecord r) {
        if (!ownerAllowsAwake(r)) return false;
        if (r.alwaysActive || hasWork(r)) return true;
        int d = NpcConfig.IDLE_SLEEP_DISTANCE.get();
        if (d <= 0) return true;
        ServerLevel level = server.getLevel(r.dimension);
        // wake a bit closer than we sleep, so a player on the border does not flip it every second
        if (level == null) return false;
        if (realPlayerNear(level, Vec3.atCenterOf(r.lastPos), d * 3 / 4)) return true;
        // told to stay on a ship: the ship may have moved on since the bot fell asleep
        return r.order.pos != null && Ships.at(level, r.order.pos) != null
            && realPlayerNear(level, Ships.toWorld(level, Vec3.atCenterOf(r.order.pos)), d * 3 / 4);
    }

    private static boolean realPlayerNear(ServerLevel level, Vec3 pos, double dist) {
        double d2 = dist * dist;
        for (ServerPlayer p : level.players()) {
            if (!(p instanceof BotPlayer) && !p.isSpectator() && p.distanceToSqr(pos) <= d2) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ figures

    /** What {@code /npc stats} shows: the last ten seconds. */
    public List<String> stats() {
        Metrics.Window w = metrics.recent();
        List<String> out = new ArrayList<>();
        long awake = registry.all().stream().filter(r -> r.entity != null).count();
        out.add(String.format("%d bots, %d awake. Server thread: %.2f ms per tick for bots", registry.all().size(), awake, w.botMillisPerTick()));
        StringBuilder parts = new StringBuilder();
        for (Metrics.Part p : Metrics.Part.values()) {
            if (parts.length() > 0) parts.append(", ");
            parts.append(String.format(p.nested() ? "(%s %.2f)" : "%s %.2f", p.label, w.perTickMillis(p)));
        }
        out.add(parts.toString());
        out.add(String.format("Paths: %d waiting (average %.1f, most %d), %.1f searches/s, %.1f%% partial, %.1f%% failed, %d cancelled",
            paths.queued(), w.ticks == 0 ? 0.0 : (double) w.queueSum / w.ticks, w.queueMax, w.finished() / w.seconds(),
            100.0 * w.ends[Metrics.End.PARTIAL.ordinal()] / Math.max(1, w.finished()), 100.0 * w.ends[Metrics.End.FAILED.ordinal()] / Math.max(1, w.finished()),
            w.ends[Metrics.End.CANCELLED.ordinal()]));
        out.add(String.format("Workers: %d threads %.0f%% busy, %d running, %.1f block scans/s, %.1f sections copied/s. %d paths shared, %d backed off, %d stale, %d from others rejected, %d taken over",
            thinking.workers(), w.busyNanos / 1e7 / w.seconds() / thinking.workers(), thinking.dispatcher.running(), w.scans / w.seconds(), w.snapshots / w.seconds(),
            w.shared, w.backedOff, w.stale, w.rejected, w.fallbacks));
        for (RemoteRunner r : thinking.brains()) {
            out.add(String.format("Brain %s: %d threads, %d running, %d answered, %.1f MB sent, %.1f MB received, %d s of processor time", r.name(), r.threads(),
                thinking.dispatcher.running(r), r.answered, r.bytesOut() / 1e6, r.bytesIn() / 1e6, r.cpuMillis / 1000));
        }
        out.add(String.format("Bodies: %.0f%% of the ticks were those of far bots", 100.0 * w.reducedTicks / Math.max(1, w.botTicks)));
        out.add(String.format("Wait: mean %.1f, 95%% %.1f, most %.1f ms. Search: mean %.2f, 95%% %.2f, most %.2f ms, %d nodes each", w.wait.meanMillis(),
            w.wait.millis(0.95), w.wait.maxMillis(), w.search.meanMillis(), w.search.millis(0.95), w.search.maxMillis(), w.nodes / Math.max(1, w.finished())));
        return out;
    }

    public String statsJson() {
        StringBuilder sb = new StringBuilder(",\"remotes\":[");
        for (RemoteRunner r : thinking.brains()) {
            if (sb.charAt(sb.length() - 1) != '[') sb.append(',');
            sb.append(String.format(java.util.Locale.ROOT, "{\"name\":\"%s\",\"threads\":%d,\"in\":%d,\"out\":%d,\"jobs\":%d,\"cpuMs\":%d}",
                r.name(), r.threads(), r.bytesIn(), r.bytesOut(), r.answered, r.cpuMillis));
        }
        return metrics.json(paths.queued(), sb.append(']').toString());
    }

    // ------------------------------------------------------------------ messages

    /** A line from the bot to its owner (if online), e.g. "[Bob] Inventory full, coming back." */
    public void tell(BotRecord r, Component msg) {
        LOG.info("[autisnautics_npc] <{}> {}", r.name, msg.getString());
        ServerPlayer owner = onlineOwner(r);
        if (owner != null) {
            owner.sendSystemMessage(Component.literal("[" + r.name + "] ").withStyle(ChatFormatting.AQUA).append(msg.copy().withStyle(ChatFormatting.WHITE)));
        }
    }
}
