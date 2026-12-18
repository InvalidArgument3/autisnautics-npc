package dev.autisnautics.npc.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.ai.PathService;
import dev.autisnautics.npc.bot.AreaCore;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.remote.RemoteRunner;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Opt-in cross-host offload and chunk-scaling verification test.
 * Registered only when {@code -Dautisnautics_npc.crossHostTest=true} is passed.
 */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class CrossHostVerifyTests {
    private static final Logger LOG = LogUtils.getLogger();
    private static int seq;
    private static volatile boolean active;

    static {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.ServerTickEvent.Post e) -> {
            if (!active) return;
            BotManager m = BotManager.getOrNull();
            if (m == null) return;
            if (m.thinking.brains().isEmpty() && m.areas.snapshot().centers() == 0) {
                java.util.concurrent.locks.LockSupport.parkNanos(25_000_000L);
            } else {
                for (int i = 0; i < 40 && m.thinking.dispatcher.running() > 0 && m.thinking.dispatcher.inboxEmpty(); i++) {
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L);
                }
            }
        });
    }

    private CrossHostVerifyTests() {}

    private static ServerPlayer mockOwner(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "CrossOwn" + (++seq));
        ClientInformation info = ClientInformation.createDefault();
        ServerPlayer p = new ServerPlayer(server, h.getLevel(), profile, info) {
            @Override public boolean isCreative() { return true; }
        };
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        NetworkRegistry.configureMockConnection(conn);
        server.getPlayerList().placeNewPlayer(conn, p,
            new CommonListenerCookie(profile, 0, info, false, ConnectionType.NEOFORGE));
        Vec3 at = h.absoluteVec(new Vec3(4.5, 1, 4.5));
        p.teleportTo(at.x, at.y, at.z);
        p.setOnGround(true);
        return p;
    }

    private static BotRecord remoteRecord(ServerPlayer owner, ServerLevel level, BlockPos pos) {
        BotManager m = BotManager.get();
        BotRecord r = new BotRecord(UUID.randomUUID(), "XBot" + (++seq), owner.getUUID(), owner.getGameProfile().getName());
        r.dimension = level.dimension();
        r.lastPos = pos.immutable();
        r.order = Order.guard(pos, 4);
        r.alwaysActive = false;
        m.registry.add(r);
        return r;
    }

    private static void pregenSite(ServerLevel level, ChunkPos center, int extraX, int extraZ) {
        int fringe = AreaCore.TICKET_RADIUS + ChunkLevel.RADIUS_AROUND_FULL_CHUNK;
        for (int dx = -fringe; dx <= fringe + extraX; dx++) {
            for (int dz = -fringe; dz <= fringe + extraZ; dz++) {
                level.getChunk(center.x + dx, center.z + dz);
            }
        }
        for (int cx = center.x - 1; cx <= center.x + extraX + 1; cx++) {
            for (int cz = center.z - 1; cz <= center.z + extraZ + 1; cz++) {
                int bx = cx << 4, bz = cz << 4;
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        level.setBlock(new BlockPos(bx + x, 0, bz + z), Blocks.STONE.defaultBlockState(), 2);
                        level.setBlock(new BlockPos(bx + x, 1, bz + z), Blocks.AIR.defaultBlockState(), 2);
                        level.setBlock(new BlockPos(bx + x, 2, bz + z), Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
        }
        // Small obstacle wall with a doorway so A* expands real nodes instead of trivial straight line.
        int bx = center.x << 4, bz = center.z << 4;
        for (int z = 1; z < 15; z++) {
            if (z == 13 || z == 14) continue;
            level.setBlock(new BlockPos(bx + 8, 1, bz + z), Blocks.BEDROCK.defaultBlockState(), 2);
            level.setBlock(new BlockPos(bx + 8, 2, bz + z), Blocks.BEDROCK.defaultBlockState(), 2);
        }
    }

    private static void dismissAll(List<BotRecord> list) {
        BotManager m = BotManager.get();
        for (BotRecord r : list) if (m.byId(r.id) != null) m.dismiss(r);
        list.clear();
    }

    private static long remoteAnswered(BotManager m) {
        long sum = 0;
        for (RemoteRunner r : m.thinking.brains()) sum += r.answered;
        return sum;
    }

    private static List<PathService.Request> burstPaths(BotManager m, List<BotRecord> bots, int rounds, int seedOffset) {
        List<PathService.Request> out = new ArrayList<>();
        for (int i = 0; i < bots.size(); i++) {
            BotPlayer bot = bots.get(i).entity;
            if (bot == null) continue;
            BlockPos b = bot.blockPosition();
            int gx = b.getX() + 10 + ((seedOffset + i + rounds) % 5);
            int gz = b.getZ() + ((seedOffset + i * 3 + rounds) % 9) - 4;
            out.add(m.paths.submit(bot, Goal.block(gx, b.getY(), gz), null, new Vec3(gx + 0.5, b.getY(), gz + 0.5),
                b.getX(), b.getY(), b.getZ(), false, false));
        }
        return out;
    }

    @GameTest(template = "arena", timeoutTicks = 6000, batch = "npc_crosshost")
    public static void crossHostOffloadAndChunkScenarios(GameTestHelper h) {
        if (!Boolean.getBoolean("autisnautics_npc.crossHostTest")) {
            h.succeed();
            return;
        }
        active = true;
        ServerLevel level = h.getLevel();
        BotManager m = BotManager.get();
        for (BotRecord old : new ArrayList<>(m.registry.all())) m.dismiss(old);
        m.areas.clearAll();
        ServerPlayer owner = mockOwner(h);
        ChunkPos origin = owner.chunkPosition();

        // 12 scattered remote sites (30 chunks apart so 5x5 borders and 3x3 areas never touch) + 1 grouped 3x3 cluster.
        ChunkPos[] scattered = new ChunkPos[12];
        for (int i = 0; i < 12; i++) scattered[i] = new ChunkPos(origin.x + 250 + i * 30, origin.z + 250);
        ChunkPos clusterBase = new ChunkPos(origin.x + 250, origin.z + 320);

        List<BotRecord> activeBots = new ArrayList<>();
        List<PathService.Request> inflight = new ArrayList<>();
        long[] markAnswered = {0};
        long[] markFallbacks = {0};
        int[] outageBurstRound = {0};
        String markerFile = System.getProperty("autisnautics_npc.outageMarker", "");

        h.startSequence()
            // 0. Wait for remote brain connection over SSH tunnel.
            .thenWaitUntil(() -> {
                boolean ready = !m.thinking.brains().isEmpty() && m.thinking.brains().stream().anyMatch(r -> r.threads() > 0);
                h.assertTrue(ready, "waiting for remote brain connection over loopback SSH tunnel");
            })
            .thenExecute(() -> {
                LOG.info("[crosshost] CONNECTED brain(s): {}", m.stats());
                for (ChunkPos site : scattered) pregenSite(level, site, 0, 0);
                pregenSite(level, clusterBase, 2, 2);
                level.save(null, true, false);
            })
            .thenWaitUntil(() -> {
                for (ChunkPos site : scattered) {
                    h.assertTrue(level.getChunkSource().getChunkNow(site.x, site.z) == null, "waiting for site unload " + site);
                }
                h.assertTrue(level.getChunkSource().getChunkNow(clusterBase.x, clusterBase.z) == null, "waiting for cluster unload");
            })

            // 1. SOLO (1 remote bot)
            .thenExecute(() -> {
                markAnswered[0] = remoteAnswered(m);
                BlockPos p = new BlockPos((scattered[0].x << 4) + 3, 1, (scattered[0].z << 4) + 3);
                activeBots.add(remoteRecord(owner, level, p));
            })
            .thenWaitUntil(() -> h.assertTrue(activeBots.get(0).entity != null && m.areas.snapshot().actualFull() == 25,
                "waiting solo wake: " + m.areas.stats()))
            .thenExecute(() -> {
                inflight.clear();
                inflight.addAll(burstPaths(m, activeBots, 1, 1));
            })
            .thenWaitUntil(() -> h.assertTrue(inflight.stream().allMatch(PathService.Request::done), "waiting solo path 1"))
            .thenExecute(() -> {
                inflight.clear();
                inflight.addAll(burstPaths(m, activeBots, 2, 7));
            })
            .thenWaitUntil(() -> h.assertTrue(inflight.stream().allMatch(PathService.Request::done), "waiting solo path 2"))
            .thenExecute(() -> {
                AreaCore.Stats s = m.areas.snapshot();
                long answered = remoteAnswered(m) - markAnswered[0];
                LOG.info("[crosshost] SOLO stats={} remoteAnsweredDelta={} planSource={} json={}",
                    s.summary(), answered, activeBots.get(0).planSource, m.statsJson());
                h.assertTrue(s.centers() == 1 && s.requestedBlockTicking() == 9 && s.actualBlockTicking() == 9
                    && s.actualEntityTicking() == 1 && s.actualFull() == 25, "solo mismatch: " + s.summary());
                h.assertTrue(answered > 0, "solo search did not offload to remote brain");
                dismissAll(activeBots);
                h.assertTrue(m.areas.snapshot().centers() == 0, "solo cleanup failed");
            })

            // 2a. GROUPED SAME CHUNK (9 bots in 1 chunk)
            .thenExecute(() -> {
                markAnswered[0] = remoteAnswered(m);
                for (int i = 0; i < 9; i++) {
                    BlockPos p = new BlockPos((scattered[0].x << 4) + 2 + (i % 3), 1, (scattered[0].z << 4) + 2 + (i / 3));
                    activeBots.add(remoteRecord(owner, level, p));
                }
            })
            .thenWaitUntil(() -> h.assertTrue(activeBots.stream().allMatch(r -> r.entity != null),
                "waiting grouped-same wake: " + m.areas.stats()))
            .thenExecute(() -> {
                inflight.clear();
                inflight.addAll(burstPaths(m, activeBots, 3, 13));
            })
            .thenWaitUntil(() -> h.assertTrue(inflight.stream().allMatch(PathService.Request::done), "waiting grouped-same paths"))
            .thenExecute(() -> {
                AreaCore.Stats s = m.areas.snapshot();
                long answered = remoteAnswered(m) - markAnswered[0];
                LOG.info("[crosshost] GROUPED_SAME_CHUNK stats={} remoteAnsweredDelta={} json={}",
                    s.summary(), answered, m.statsJson());
                h.assertTrue(s.centers() == 1 && s.remoteBots() == 9 && s.requestedBlockTicking() == 9 && s.actualBlockTicking() == 9,
                    "grouped-same mismatch: " + s.summary());
                h.assertTrue(answered > 0, "grouped-same did not offload");
                dismissAll(activeBots);
            })

            // 2b. GROUPED 3x3 ADJACENT CLUSTER (9 bots across 3x3 chunks -> 25 unique ticking chunks)
            .thenExecute(() -> {
                markAnswered[0] = remoteAnswered(m);
                for (int dx = 0; dx < 3; dx++) {
                    for (int dz = 0; dz < 3; dz++) {
                        BlockPos p = new BlockPos(((clusterBase.x + dx) << 4) + 4, 1, ((clusterBase.z + dz) << 4) + 4);
                        activeBots.add(remoteRecord(owner, level, p));
                    }
                }
            })
            .thenWaitUntil(() -> h.assertTrue(activeBots.stream().allMatch(r -> r.entity != null) && m.areas.snapshot().actualBlockTicking() == 25,
                "waiting grouped-3x3 wake: " + m.areas.stats()))
            .thenExecute(() -> {
                inflight.clear();
                inflight.addAll(burstPaths(m, activeBots, 4, 29));
            })
            .thenWaitUntil(() -> h.assertTrue(inflight.stream().allMatch(PathService.Request::done), "waiting grouped-3x3 paths"))
            .thenExecute(() -> {
                AreaCore.Stats s = m.areas.snapshot();
                long answered = remoteAnswered(m) - markAnswered[0];
                LOG.info("[crosshost] GROUPED_3X3 stats={} remoteAnsweredDelta={} json={}",
                    s.summary(), answered, m.statsJson());
                h.assertTrue(s.centers() == 9 && s.remoteBots() == 9 && s.requestedBlockTicking() == 25 && s.actualBlockTicking() == 25
                    && s.actualEntityTicking() == 9, "grouped-3x3 mismatch: " + s.summary());
                h.assertTrue(answered > 0, "grouped-3x3 did not offload");
                dismissAll(activeBots);
            })

            // 3. SCATTERED (9 scattered bots = 81 unique remote ticking chunks)
            .thenExecute(() -> {
                markAnswered[0] = remoteAnswered(m);
                for (int i = 0; i < 9; i++) {
                    BlockPos p = new BlockPos((scattered[i].x << 4) + 3, 1, (scattered[i].z << 4) + 3);
                    activeBots.add(remoteRecord(owner, level, p));
                }
            })
            .thenWaitUntil(() -> h.assertTrue(activeBots.stream().allMatch(r -> r.entity != null) && m.areas.snapshot().actualBlockTicking() == 81,
                "waiting scattered-9 wake: " + m.areas.stats()))
            .thenExecute(() -> {
                inflight.clear();
                inflight.addAll(burstPaths(m, activeBots, 5, 41));
            })
            .thenWaitUntil(() -> h.assertTrue(inflight.stream().allMatch(PathService.Request::done), "waiting scattered-9 paths"))
            .thenExecute(() -> {
                AreaCore.Stats s = m.areas.snapshot();
                long answered = remoteAnswered(m) - markAnswered[0];
                LOG.info("[crosshost] SCATTERED_9 stats={} remoteAnsweredDelta={} json={}",
                    s.summary(), answered, m.statsJson());
                h.assertTrue(s.centers() == 9 && s.requestedBlockTicking() == 81 && s.actualBlockTicking() == 81
                    && s.actualEntityTicking() == 9 && s.actualFull() == 225, "scattered-9 mismatch: " + s.summary());
                h.assertTrue(answered > 0, "scattered-9 did not offload");
            })

            // 4. SATURATION (add 3 more scattered bots -> 9 admitted at 81/81, 3 fairly queued; release 2 -> FIFO promotes #1 and #2!)
            .thenExecute(() -> {
                for (int i = 9; i < 12; i++) {
                    BlockPos p = new BlockPos((scattered[i].x << 4) + 3, 1, (scattered[i].z << 4) + 3);
                    activeBots.add(remoteRecord(owner, level, p));
                }
            })
            .thenWaitUntil(() -> h.assertTrue(m.areas.snapshot().queued() == 3,
                "waiting saturation queue=3: " + m.areas.stats()))
            .thenExecute(() -> {
                AreaCore.Stats s = m.areas.snapshot();
                LOG.info("[crosshost] SATURATION_12 stats={} q0={} q1={} q2={}",
                    s.summary(), activeBots.get(9).areaState, activeBots.get(10).areaState, activeBots.get(11).areaState);
                h.assertTrue(s.centers() == 9 && s.requestedBlockTicking() == 81 && s.queued() == 3,
                    "saturation mismatch: " + s.summary());
                // Dismiss first 2 admitted bots -> queued #1 (idx 9) and #2 (idx 10) must promote while idx 11 stays queued!
                m.dismiss(activeBots.get(0));
                m.dismiss(activeBots.get(1));
            })
            .thenWaitUntil(() -> h.assertTrue(
                activeBots.get(9).entity != null && activeBots.get(10).entity != null
                    && activeBots.get(11).entity == null && m.areas.snapshot().queued() == 1,
                "waiting FIFO promotion: " + m.areas.stats()))
            .thenExecute(() -> {
                LOG.info("[crosshost] SATURATION_FIFO_PROMOTED stats={} idx11={}", m.areas.stats(), activeBots.get(11).areaState);
                // Keep 9 awake bots (idx 2..10) for outage test, dismiss idx 11.
                m.dismiss(activeBots.get(11));
                activeBots.removeIf(r -> m.byId(r.id) == null);
            })

            // 5. WORKER OUTAGE (signal orchestrator to kill remote brain mid-workload; verify local fallback completes everything!)
            .thenExecute(() -> {
                markFallbacks[0] = m.metrics.total.fallbacks;
                LOG.info("[crosshost] CROSSHOST_PHASE:OUTAGE_TRIGGER");
                if (!markerFile.isEmpty()) {
                    try {
                        Files.writeString(Path.of(markerFile), "kill-now\n");
                    } catch (Exception e) {
                        LOG.error("Could not write outage marker", e);
                    }
                }
                inflight.clear();
                inflight.addAll(burstPaths(m, activeBots, 10, 101));
            })
            .thenWaitUntil(() -> {
                if (inflight.stream().allMatch(PathService.Request::done) && !m.thinking.brains().isEmpty() && outageBurstRound[0] < 40) {
                    outageBurstRound[0]++;
                    inflight.clear();
                    inflight.addAll(burstPaths(m, activeBots, 10 + outageBurstRound[0], 101 + outageBurstRound[0] * 7));
                }
                h.assertTrue(m.thinking.brains().isEmpty(), "waiting for remote brain disconnect during outage test");
            })
            .thenWaitUntil(() -> h.assertTrue(inflight.stream().allMatch(PathService.Request::done),
                "waiting for in-flight jobs to finish via local fallback after outage"))
            .thenExecute(() -> {
                // Submit one more post-outage burst to prove bounded local workers seamlessly handle all work.
                inflight.clear();
                inflight.addAll(burstPaths(m, activeBots, 99, 503));
            })
            .thenWaitUntil(() -> h.assertTrue(inflight.stream().allMatch(PathService.Request::done),
                "waiting for post-outage local burst"))
            .thenExecute(() -> {
                boolean allFound = inflight.stream().allMatch(r -> r.result() != null && r.result().complete);
                LOG.info("[crosshost] OUTAGE_VERIFIED allFound={} fallbacksDelta={} totalFallbacks={} rejected={} json={}",
                    allFound, m.metrics.total.fallbacks - markFallbacks[0], m.metrics.total.fallbacks,
                    m.metrics.total.rejected, m.statsJson());
                h.assertTrue(allFound, "post-outage local fallback failed to produce complete paths");
            })

            // 6. CLEANUP (owner logout -> immediate sleep + 0 tickets; dismiss all)
            .thenExecute(() -> owner.server.getPlayerList().remove(owner))
            .thenIdle(10)
            .thenExecute(() -> {
                AreaCore.Stats afterLogout = m.areas.snapshot();
                LOG.info("[crosshost] CLEANUP_AFTER_LOGOUT stats={}", afterLogout.summary());
                dismissAll(activeBots);
                AreaCore.Stats finalStats = m.areas.snapshot();
                LOG.info("[crosshost] FINAL_STATS areas={} json={}", finalStats.summary(), m.statsJson());
                active = false;
                h.assertTrue(afterLogout.centers() == 0 && afterLogout.requestedBlockTicking() == 0 && afterLogout.queued() == 0,
                    "logout cleanup leaked tickets: " + afterLogout.summary());
                h.assertTrue(finalStats.centers() == 0 && finalStats.requestedBlockTicking() == 0,
                    "final cleanup leaked tickets: " + finalStats.summary());
            })
            .thenSucceed();
    }
}
