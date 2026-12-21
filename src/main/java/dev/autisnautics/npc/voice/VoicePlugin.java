package dev.autisnautics.npc.voice;

import com.mojang.logging.LogUtils;
import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

@ForgeVoicechatPlugin
public final class VoicePlugin implements VoicechatPlugin {
    private Session session;

    @Override public String getPluginId() { return "autisnautics_npc"; }

    @Override public void registerEvents(EventRegistration events) {
        events.registerEvent(VoicechatServerStartedEvent.class, event -> {
            int port = Integer.getInteger("autisnautics_npc.ttsPort", 0);
            if (port > 0 && port <= 65535) Dialogue.speaker = session = new Session(event.getVoicechat(), port);
        });
        events.registerEvent(VoicechatServerStoppedEvent.class, event -> {
            Dialogue.speaker = null;
            if (session != null) session.close();
            session = null;
        });
    }

    private static final class Session implements Dialogue.Speaker {
        private final VoicechatServerApi api;
        private final int port;
        private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofPlatform().daemon().name("NPC speech").factory(),
            new ThreadPoolExecutor.DiscardPolicy());
        private final Map<UUID, AudioPlayer> playing = new ConcurrentHashMap<>();
        private long retryAfter;

        Session(VoicechatServerApi api, int port) {
            this.api = api;
            this.port = port;
        }

        @Override public void speak(BotPlayer bot, ServerPlayer owner, String line) {
            var server = owner.server;
            String name = bot.record.name;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            worker.execute(() -> {
                if (System.nanoTime() > deadline || System.nanoTime() < retryAfter) return;
                try {
                    short[] pcm = Synthesis.request(port, name, line);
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
            UUID listener = owner.getUUID();
            if (Dialogue.speaker != this || bot.record.entity != bot || !bot.isAlive()
                    || owner.isRemoved() || bot.level() != owner.level() || playing.containsKey(listener)
                    || playing.size() >= 8) return;
            try {
                var connection = api.getConnectionOf(listener);
                if (connection == null || !connection.isConnected() || connection.isDisabled()) return;
                var channel = api.createEntityAudioChannel(UUID.randomUUID(), api.fromEntity(bot));
                if (channel == null) return;
                channel.setFilter(player -> listener.equals(player.getUuid()));
                var encoder = api.createEncoder();
                try {
                    var player = api.createAudioPlayer(channel, encoder, pcm);
                    player.setOnStopped(() -> {
                        if (playing.remove(listener, player)) encoder.close();
                    });
                    playing.put(listener, player);
                    player.startPlaying();
                } catch (RuntimeException e) {
                    playing.remove(listener);
                    encoder.close();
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
}
