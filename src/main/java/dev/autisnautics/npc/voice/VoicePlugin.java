package dev.autisnautics.npc.voice;

import com.mojang.logging.LogUtils;
import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import de.maxhenkel.voicechat.api.opus.OpusDecoder;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@ForgeVoicechatPlugin
public final class VoicePlugin implements VoicechatPlugin {
    private Session session;
    private volatile Listener listener;

    @Override public String getPluginId() { return "autisnautics_npc"; }

    @Override public void registerEvents(EventRegistration events) {
        events.registerEvent(VoicechatServerStartedEvent.class, event -> {
            int ttsPort = Integer.getInteger("autisnautics_npc.ttsPort", 0);
            if (ttsPort > 0 && ttsPort <= 65535) Dialogue.speaker = session = new Session(event.getVoicechat(), ttsPort);
            int sttPort = Integer.getInteger("autisnautics_npc.sttPort", 0);
            if (sttPort > 0 && sttPort <= 65535) listener = new Listener(event.getVoicechat(), sttPort);
        });
        events.registerEvent(VoicechatServerStoppedEvent.class, event -> {
            Dialogue.speaker = null;
            if (session != null) session.close();
            session = null;
            Listener active = listener;
            listener = null;
            if (active != null) active.close();
        });
        events.registerEvent(MicrophonePacketEvent.class, event -> {
            Listener active = listener;
            if (active != null) active.onPacket(event);
        });
        events.registerEvent(PlayerDisconnectedEvent.class, event -> {
            Listener active = listener;
            if (active != null) active.remove(event.getPlayerUuid());
        });
    }

    private static final class Session implements Dialogue.Speaker {
        private static final double DEFAULT_HEARING_RANGE = 48.0;
        private static final int MAX_CONCURRENT = 8;

        private final VoicechatServerApi api;
        private final int port;
        private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofPlatform().daemon().name("NPC speech").factory(),
            new ThreadPoolExecutor.DiscardPolicy());
        private final Map<UUID, AudioPlayer> playing = new ConcurrentHashMap<>();
        private final Map<UUID, Long> skipWarnAfter = new ConcurrentHashMap<>();
        private long retryAfter;

        Session(VoicechatServerApi api, int port) {
            this.api = api;
            this.port = port;
        }

        private boolean isConnected(UUID listener) {
            var connection = api.getConnectionOf(listener);
            if (connection != null && connection.isConnected() && !connection.isDisabled()) return true;
            long now = System.nanoTime();
            Long after = skipWarnAfter.get(listener);
            if (after == null || now >= after) {
                skipWarnAfter.put(listener, now + TimeUnit.SECONDS.toNanos(30));
                String reason = connection == null ? "no voice connection"
                    : !connection.isConnected() ? "not connected" : "voice disabled";
                LogUtils.getLogger().warn("Skipping NPC TTS for {}: {}", listener, reason);
            }
            return false;
        }

        private double hearingRange() {
            double range = api.getBroadcastRange();
            return range > 0 ? range : DEFAULT_HEARING_RANGE;
        }

        private Set<UUID> nearbyListeners(BotPlayer bot, double radius) {
            String botDim = bot.level().dimension().location().toString();
            double radiusSqr = radius * radius;
            List<VoiceTarget.ListenerCandidate> candidates = new ArrayList<>();
            for (ServerPlayer player : bot.server.getPlayerList().getPlayers()) {
                if (player.isRemoved()) continue;
                String dim = player.level().dimension().location().toString();
                double distSqr = dim.equals(botDim) ? player.distanceToSqr(bot) : Double.POSITIVE_INFINITY;
                if (dim.equals(botDim) && distSqr <= radiusSqr) {
                    candidates.add(new VoiceTarget.ListenerCandidate(
                        player.getUUID(), dim, distSqr, isConnected(player.getUUID()), playing.containsKey(player.getUUID())));
                }
            }
            return VoiceTarget.selectListeners(candidates, botDim, radius, Math.max(0, MAX_CONCURRENT - playing.size()));
        }

        @Override public void speak(BotPlayer bot, ServerPlayer owner, String line) {
            String spoken = Synthesis.sanitize(line);
            if (spoken == null) return;
            if (nearbyListeners(bot, hearingRange()).isEmpty()) return;
            var server = owner.server;
            String name = bot.record.name;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            worker.execute(() -> {
                if (System.nanoTime() > deadline || System.nanoTime() < retryAfter) return;
                try {
                    short[] pcm = Synthesis.request(port, name, spoken);
                    server.execute(() -> {
                        if (System.nanoTime() < deadline) play(bot, owner, pcm);
                    });
                } catch (Exception e) {
                    retryAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    LogUtils.getLogger().warn("NPC speech unavailable for 30 seconds", e);
                }
            });
        }

        private synchronized void play(BotPlayer bot, ServerPlayer owner, short[] pcm) {
            if (Dialogue.speaker != this || bot.record.entity != bot || !bot.isAlive()
                    || owner.isRemoved() || bot.level() != owner.level() || playing.size() >= MAX_CONCURRENT) return;
            try {
                double range = hearingRange();
                Set<UUID> targets = nearbyListeners(bot, range);
                if (targets.isEmpty()) return;
                var channel = api.createEntityAudioChannel(UUID.randomUUID(), api.fromEntity(bot));
                if (channel == null) return;
                channel.setDistance((float) range);
                channel.setFilter(player -> targets.contains(player.getUuid()));
                var encoder = api.createEncoder();
                var closed = new AtomicBoolean();
                try {
                    var player = api.createAudioPlayer(channel, encoder, pcm);
                    player.setOnStopped(() -> {
                        for (UUID id : targets) playing.remove(id, player);
                        if (closed.compareAndSet(false, true)) encoder.close();
                    });
                    for (UUID id : targets) playing.put(id, player);
                    player.startPlaying();
                } catch (RuntimeException e) {
                    for (UUID id : targets) playing.remove(id);
                    if (closed.compareAndSet(false, true)) encoder.close();
                    throw e;
                }
            } catch (RuntimeException e) {
                LogUtils.getLogger().warn("NPC voice playback failed", e);
            }
        }

        synchronized void close() {
            worker.shutdownNow();
            playing.values().forEach(AudioPlayer::stopPlaying);
        }
    }

    private static final class Listener {
        private static final int MAX_PLAYERS = 8;
        private static final long IDLE_FLUSH_NS = TimeUnit.MILLISECONDS.toNanos(600);
        private static final double LOOK_RANGE = 24.0;

        private final VoicechatServerApi api;
        private final int port;
        private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), Thread.ofPlatform().daemon().name("NPC listen").factory(),
            new ThreadPoolExecutor.DiscardPolicy());
        private final ScheduledExecutorService reaper = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("NPC listen flush").factory());
        private final Map<UUID, Capture> captures = new ConcurrentHashMap<>();
        private volatile long retryAfter;
        private volatile boolean closed;

        Listener(VoicechatServerApi api, int port) {
            this.api = api;
            this.port = port;
            reaper.scheduleAtFixedRate(this::flushIdle, 250, 250, TimeUnit.MILLISECONDS);
        }

        void onPacket(MicrophonePacketEvent event) {
            if (closed) return;
            VoicechatConnection sender = event.getSenderConnection();
            if (sender == null || sender.getPlayer() == null
                    || !(sender.getPlayer().getPlayer() instanceof ServerPlayer player)) return;
            UUID playerId = sender.getPlayer().getUuid();
            Capture capture = captureFor(playerId);
            if (capture == null) return;
            short[] ready = null;
            MinecraftServer server;
            synchronized (capture) {
                if (closed || capture.decoder.isClosed()) return;
                capture.server = server = player.server;
                try {
                    byte[] opus = event.getPacket().getOpusEncodedData();
                    if (opus == null || opus.length == 0) {
                        capture.decoder.resetState();
                        ready = capture.buffer.flush();
                    } else {
                        short[] pcm48 = capture.decoder.decode(opus);
                        if (pcm48 != null && pcm48.length >= 3) {
                            ready = capture.buffer.push(Transcription.downsample48to16(pcm48), System.nanoTime());
                        }
                    }
                } catch (RuntimeException e) {
                    LogUtils.getLogger().debug("NPC voice decode failed", e);
                }
            }
            if (ready != null) submit(server, playerId, ready);
        }

        private Capture captureFor(UUID playerId) {
            Capture existing = captures.get(playerId);
            if (existing != null) return existing;
            if (captures.size() >= MAX_PLAYERS) return null;
            OpusDecoder decoder = api.createDecoder();
            Capture created = new Capture(playerId, decoder);
            Capture prev = captures.putIfAbsent(playerId, created);
            if (prev == null) return created;
            decoder.close();
            return prev;
        }

        private void flushIdle() {
            if (closed) return;
            long now = System.nanoTime();
            for (Capture capture : captures.values()) {
                short[] ready;
                MinecraftServer server;
                synchronized (capture) {
                    if (closed || capture.decoder.isClosed()) continue;
                    ready = capture.buffer.flushIfIdle(now, IDLE_FLUSH_NS);
                    server = capture.server;
                }
                if (ready != null) submit(server, capture.playerId, ready);
            }
        }

        private void submit(MinecraftServer server, UUID playerId, short[] pcm16) {
            if (closed || server == null || pcm16.length == 0 || System.nanoTime() < retryAfter) return;
            worker.execute(() -> {
                if (closed || System.nanoTime() < retryAfter) return;
                try {
                    String clean = VoiceTarget.clean(Transcription.request(port, pcm16));
                    if (clean == null || closed) return;
                    server.execute(() -> route(server, playerId, clean));
                } catch (Exception e) {
                    retryAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    LogUtils.getLogger().warn("NPC speech recognition unavailable for 30 seconds", e);
                }
            });
        }

        private void route(MinecraftServer server, UUID playerId, String clean) {
            if (closed) return;
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player == null || player.isRemoved()) return;
            BotManager manager = BotManager.getOrNull();
            if (manager == null) return;
            List<BotRecord> owned = manager.botsOf(playerId);
            if (owned.isEmpty()) return;

            VoiceTarget.Named named = VoiceTarget.matchNamed(clean, owned.stream().map(r -> r.name).toList());
            BotRecord target = null;
            String message = clean;
            if (named != null) {
                if (named.message().isEmpty()) return;
                for (BotRecord r : owned) {
                    if (r.name.equalsIgnoreCase(named.name())) {
                        target = r;
                        break;
                    }
                }
                if (target == null) return;
                if (target.entity == null || !target.entity.isAlive()) {
                    player.sendSystemMessage(Component.literal(target.name + " is unavailable."));
                    return;
                }
                message = named.message();
            } else {
                target = findLookedAt(player);
                if (target == null) target = findNearest(player, owned);
                if (target == null) return;
            }

            switch (manager.ask(target.entity, player, message)) {
                case ASKED -> player.sendSystemMessage(Component.translatable("autisnautics_npc.msg.llm_asked", target.name, message));
                case MODE_OFF -> player.sendSystemMessage(Component.translatable("autisnautics_npc.msg.llm_mode_off_one", target.name, target.name));
                case DOWN -> player.sendSystemMessage(Component.literal(dev.autisnautics.npc.llm.LlmService.downReason()));
                case NOT_YOURS -> player.sendSystemMessage(Component.translatable("autisnautics_npc.msg.not_yours", target.name, target.ownerName));
            }
        }

        private static BotRecord findLookedAt(ServerPlayer player) {
            Vec3 eye = player.getEyePosition();
            Vec3 end = eye.add(player.getViewVector(1f).scale(LOOK_RANGE));
            BlockHitResult block = player.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            Vec3 stop = block.getType() == HitResult.Type.MISS ? end : block.getLocation();
            EntityHitResult hit = ProjectileUtil.getEntityHitResult(player, eye, stop, new AABB(eye, stop).inflate(1),
                e -> e instanceof BotPlayer b && b.isAlive() && b.record.isOwner(player), eye.distanceToSqr(stop));
            return hit != null && hit.getEntity() instanceof BotPlayer bot ? bot.record : null;
        }

        private static BotRecord findNearest(ServerPlayer player, List<BotRecord> owned) {
            BotRecord best = null;
            double bestDist = Double.MAX_VALUE;
            for (BotRecord r : owned) {
                if (r.entity == null || !r.entity.isAlive() || r.entity.level() != player.level()) continue;
                double d = r.entity.distanceToSqr(player);
                if (d < bestDist) {
                    bestDist = d;
                    best = r;
                }
            }
            return best;
        }

        void remove(UUID playerId) {
            Capture capture = captures.remove(playerId);
            if (capture != null) {
                synchronized (capture) {
                    if (!capture.decoder.isClosed()) capture.decoder.close();
                }
            }
        }

        void close() {
            closed = true;
            reaper.shutdownNow();
            worker.shutdownNow();
            for (UUID id : captures.keySet()) remove(id);
        }

        private static final class Capture {
            final UUID playerId;
            final OpusDecoder decoder;
            final UtteranceBuffer buffer = new UtteranceBuffer();
            MinecraftServer server;

            Capture(UUID playerId, OpusDecoder decoder) {
                this.playerId = playerId;
                this.decoder = decoder;
            }
        }
    }
}
