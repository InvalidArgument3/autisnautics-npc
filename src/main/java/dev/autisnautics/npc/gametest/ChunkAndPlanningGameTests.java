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
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Wearables;
import dev.autisnautics.npc.compat.DiggingClaws;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Path;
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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * In-world NeoForge GameTests for chunk admission, ticket propagation, lookahead/release-behind,
 * saturation/fair queue, dormancy/offline/cleanup, no-terrain-gen, strategic routing, and debug state.
 */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class ChunkAndPlanningGameTests {
    private static final Logger LOG = LogUtils.getLogger();
    private static int seq;

    private ChunkAndPlanningGameTests() {}

    static ServerPlayer mockOwner(GameTestHelper h, int x, int y, int z) {
        MinecraftServer server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "ChunkOwn" + (++seq));
        ClientInformation info = ClientInformation.createDefault();
        ServerPlayer p = new ServerPlayer(server, h.getLevel(), profile, info) {
            @Override public boolean isCreative() { return true; }
        };
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        NetworkRegistry.configureMockConnection(conn);
        server.getPlayerList().placeNewPlayer(conn, p,
            new CommonListenerCookie(profile, 0, info, false, ConnectionType.NEOFORGE));
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        p.teleportTo(at.x, at.y, at.z);
        p.setOnGround(true);
        return p;
    }

    private static BotRecord remoteRecord(ServerPlayer owner, ServerLevel level, BlockPos pos, Order order) {
        BotManager m = BotManager.get();
        UUID id = UUID.randomUUID();
        BotRecord r = new BotRecord(id, "Rem" + (++seq), owner.getUUID(), owner.getGameProfile().getName());
        r.dimension = level.dimension();
        r.lastPos = pos.immutable();
        r.order = order;
        r.alwaysActive = false;
        m.registry.add(r);
        return r;
    }

    /** Pre-generates a remote region (including ticket propagation fringe) with a stone floor and flushes to disk. */
    private static void pregenerate(ServerLevel level, ChunkPos center, int extraX, int extraZ) {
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
        level.save(null, true, false);
    }

    /** Dismiss any leftover bots from a previous crashed GameTest run saved in run/world. */
    private static void resetForBatch() {
        BotManager m = BotManager.get();
        for (BotRecord r : new ArrayList<>(m.registry.all())) {
            m.dismiss(r);
        }
        m.areas.clearAll();
    }

    static void releaseOwners(ServerPlayer... players) {
        for (var owner : players) {
            var bots = BotManager.get().botsOf(owner.getUUID());
            cleanup(owner,bots.toArray(new BotRecord[0]));
        }
    }

    private static void cleanup(ServerPlayer owner, BotRecord... records) {
        BotManager m = BotManager.get();
        for (BotRecord r : records) {
            if (r != null && m.byId(r.id) != null) m.dismiss(r);
        }
        if (owner != null && owner.server.getPlayerList().getPlayer(owner.getUUID()) == owner) {
            owner.server.getPlayerList().remove(owner);
        }
    }

    @GameTest(template = "arena", timeoutTicks = 200, batch = "npc_chunk_natural")
    public static void naturalChunksReusedWithoutRemoteTickets(GameTestHelper h) {
        resetForBatch();
        for (int x = 0; x <= 14; x++) for (int z = 0; z <= 10; z++) h.setBlock(x, 0, z, Blocks.STONE);
        ServerPlayer owner = mockOwner(h, 4, 1, 5);
        BotManager m = BotManager.get();
        BotRecord r = m.hire(owner.getUUID(), owner.getGameProfile().getName(), "Nat" + (++seq),
            h.getLevel(), h.absoluteVec(new Vec3(6.5, 1, 5.5)), null, false);
        r.entity.brain.accept(Order.goTo(h.absolutePos(new BlockPos(12, 1, 5))));
        h.runAfterDelay(30, () -> {
            AreaCore.Stats stats = m.areas.snapshot();
            String areaState = r.areaState;
            String debugLabel = "";
            m.debug.set(owner, true);
            var rows = m.debug.snapshot(m, owner);
            if (!rows.isEmpty()) debugLabel = rows.get(0).label();
            m.debug.set(owner, false);
            String json = m.statsJson();
            cleanup(owner, r);
            h.assertTrue("natural".equals(areaState), "expected natural area, got " + areaState);
            h.assertTrue(stats.centers() == 0 && stats.requestedBlockTicking() == 0, "unexpected remote tickets: " + stats.summary());
            h.assertTrue(debugLabel.contains("natural"), "debug overlay missing areaState: " + debugLabel);
            h.assertTrue(json.contains("\"areas\":") && json.contains("\"liveSections\":"), "statsJson missing area metrics: " + json);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 450, batch = "npc_chunk_propagation")
    public static void actualTickingMatchesRequestedAndSharesGroupedAreas(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos base = new ChunkPos(owner.chunkPosition().x + 220, owner.chunkPosition().z + 220);
        pregenerate(level, base, 1, 0);

        BotManager m = BotManager.get();
        BlockPos p1 = new BlockPos((base.x << 4) + 8, 1, (base.z << 4) + 8);
        BlockPos p2 = new BlockPos((base.x << 4) + 9, 1, (base.z << 4) + 8);
        BlockPos p3 = new BlockPos(((base.x + 1) << 4) + 8, 1, (base.z << 4) + 8);

        List<BotRecord> created = new ArrayList<>();
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(
                level.getChunkSource().getChunkNow(base.x, base.z) == null && !level.getChunkSource().isPositionTicking(base.toLong()),
                "waiting for pregenerated chunk to unload"))
            .thenExecute(() -> created.add(remoteRecord(owner, level, p1, Order.guard(p1, 4))))
            .thenWaitUntil(() -> {
                BotRecord b1 = created.get(0);
                AreaCore.Stats solo = m.areas.snapshot();
                h.assertTrue(b1.entity != null && solo.centers() == 1 && solo.actualFull() == 25,
                    "waiting for solo remote wake: state=" + b1.areaState + " " + solo.summary());
            })
            .thenExecute(() -> {
                AreaCore.Stats solo = m.areas.snapshot();
                LOG.info("[npc-chunk-test] solo: {}", solo.summary());
                if (solo.requestedBlockTicking() != 9 || solo.actualBlockTicking() != 9
                    || solo.requestedEntityTicking() != 1 || solo.actualEntityTicking() != 1
                    || solo.requestedFull() != 25 || solo.actualFull() != 25) {
                    cleanup(owner, created.toArray(new BotRecord[0]));
                    h.fail("solo propagation mismatch: " + solo.summary());
                }
                created.add(remoteRecord(owner, level, p2, Order.guard(p2, 4)));
            })
            .thenWaitUntil(() -> h.assertTrue(created.size() > 1 && created.get(1).entity != null, "waiting for shared bot wake"))
            .thenExecute(() -> {
                AreaCore.Stats shared = m.areas.snapshot();
                LOG.info("[npc-chunk-test] shared-same-chunk: {}", shared.summary());
                if (shared.centers() != 1 || shared.remoteBots() != 2
                    || shared.requestedBlockTicking() != 9 || shared.actualBlockTicking() != 9) {
                    cleanup(owner, created.toArray(new BotRecord[0]));
                    h.fail("shared-same-chunk mismatch: " + shared.summary());
                }
                created.add(remoteRecord(owner, level, p3, Order.guard(p3, 4)));
            })
            .thenWaitUntil(() -> {
                AreaCore.Stats adj = m.areas.snapshot();
                h.assertTrue(created.size() > 2 && created.get(2).entity != null && adj.actualBlockTicking() == 12 && adj.actualEntityTicking() == 2,
                    "waiting for adjacent bot: state=" + created.get(2).areaState + " " + adj.summary());
            })
            .thenExecute(() -> {
                AreaCore.Stats adj = m.areas.snapshot();
                LOG.info("[npc-chunk-test] adjacent-overlap: {}", adj.summary());
                cleanup(owner, created.toArray(new BotRecord[0]));
                AreaCore.Stats clean = m.areas.snapshot();
                h.assertTrue(adj.centers() == 2 && adj.remoteBots() == 3 && adj.requestedBlockTicking() == 12,
                    "adjacent mismatch: " + adj.summary());
                h.assertTrue(clean.centers() == 0 && clean.requestedBlockTicking() == 0,
                    "tickets leaked after dismiss: " + clean.summary());
            })
            .thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 450, batch = "npc_chunk_lookahead")
    public static void movingBotUsesLookaheadAndReleasesBehind(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos base = new ChunkPos(owner.chunkPosition().x + 260, owner.chunkPosition().z + 220);
        pregenerate(level, base, 2, 0);

        BotManager m = BotManager.get();
        BlockPos start = new BlockPos((base.x << 4) + 10, 1, (base.z << 4) + 8);
        BlockPos dest = new BlockPos(((base.x + 2) << 4) + 8, 1, (base.z << 4) + 8);
        BotRecord[] holder = new BotRecord[1];
        boolean[] sawLookahead = {false};

        h.onEachTick(() -> {
            if (holder[0] != null && m.areas.lookaheadChunk(holder[0]) != null) {
                sawLookahead[0] = true;
            }
        });

        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(
                level.getChunkSource().getChunkNow(base.x, base.z) == null && !level.getChunkSource().isPositionTicking(base.toLong()),
                "waiting for corridor unload"))
            .thenExecute(() -> holder[0] = remoteRecord(owner, level, start, Order.goTo(dest)))
            .thenWaitUntil(() -> {
                BotRecord r = holder[0];
                h.assertTrue(r != null && r.entity != null, "bot not awake yet: " + (r == null ? "null" : r.areaState));
                h.assertTrue(r.entity.blockPosition().distManhattan(dest) <= 2 && r.order.type == Order.Type.STAY,
                    "still walking: at " + r.entity.blockPosition() + " state=" + r.areaState);
            })
            .thenExecute(() -> {
                BotRecord r = holder[0];
                AreaCore.Stats s = m.areas.snapshot();
                ChunkPos primary = m.areas.primaryChunk(r);
                ChunkPos la = m.areas.lookaheadChunk(r);
                cleanup(owner, r);
                h.assertTrue(sawLookahead[0], "never engaged bounded lookahead while crossing chunks");
                h.assertTrue(new ChunkPos(dest).equals(primary), "primary chunk did not advance to destination: " + primary);
                h.assertTrue(la == null, "lookahead not cleared after arrival: " + la);
                h.assertTrue(s.centers() == 1 && s.requestedBlockTicking() == 9, "old chunks not released behind: " + s.summary());
            })
            .thenSucceed();
    }

    @GameTest(template="arena",timeoutTicks=1000,batch="npc_remote_flight")
    public static void remoteIslandFlight(GameTestHelper h) throws Exception { remoteFlight(h,false); }

    @GameTest(template="arena",timeoutTicks=1600,batch="npc_remote_chain")
    public static void remoteIslandChain(GameTestHelper h) throws Exception { remoteFlight(h,true); }

    @GameTest(template="arena",timeoutTicks=1400,batch="npc_remote_delivery")
    public static void flyPackedOresHome(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        remoteFlight(h,false,true);
    }

    private static void remoteFlight(GameTestHelper h,boolean chain) throws Exception {
        remoteFlight(h,chain,false);
    }

    private static void remoteFlight(GameTestHelper h,boolean chain,boolean delivery) throws Exception {
        remoteFlight(h,chain,delivery,false);
    }

    @GameTest(template="arena",timeoutTicks=1600,batch="npc_gap_flight")
    public static void remoteGapFlight(GameTestHelper h) throws Exception { remoteFlight(h,false,false,true); }

    private static void remoteFlight(GameTestHelper h,boolean chain,boolean delivery,boolean gap) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("cobblemon")) { h.succeed(); return; }
        resetForBatch();
        var level=h.getLevel();
        var owner=mockOwner(h,4,1,4);
        var base=new ChunkPos(owner.chunkPosition().x+(gap?570:delivery?510:chain?440:380),owner.chunkPosition().z+340);
        pregenerate(level,base,gap?9:chain?6:2,0);
        var start=new BlockPos(base.getMinBlockX()+8,36,base.getMinBlockZ()+8);
        var dest=start.offset(gap?144:chain?96:32,4,0);
        var stops=chain ? List.of(start,start.offset(32,5,4),start.offset(64,1,0),dest) : List.of(start,dest);
        for(var pad:stops) for(int x=-3;x<=3;x++) for(int z=-3;z<=3;z++)
            level.setBlock(pad.offset(x,-1,z),Blocks.STONE.defaultBlockState(),2);
        if(delivery) level.setBlock(dest,Blocks.BARREL.defaultBlockState(),2);
        var finish=delivery?start:dest;
        level.save(null,true,false);
        var cls=Class.forName("com.cobblemon.mod.common.api.pokemon.PokemonProperties");
        var parser=cls.getField("Companion").get(null);
        var spec=parser.getClass().getMethod("parse",String.class).invoke(parser,"charizard level=60");
        var mon=cls.getMethod("create").invoke(spec);
        var areas=BotManager.get().areas;
        BotRecord[] record={null};
        boolean[] requested={false}, landed={false}, delivered={false}, returning={false};
        h.onEachTick(()->{
            var r=record[0];
            if(delivery && r!=null && r.entity!=null && r.entity.blockPosition().closerThan(dest,5)
                    && level.getBlockEntity(dest) instanceof net.minecraft.world.Container barrel
                    && barrel.countItem(Items.IRON_ORE)==13 && barrel.countItem(Items.OAK_SAPLING)==0) delivered[0]=true;
            if(delivered[0] && r.entity!=null && r.entity.isPassenger() && r.order.type==Order.Type.STAY) returning[0]=true;
            if(chain && r!=null && r.entity!=null && !r.entity.isPassenger() && r.entity.onGround()
                && r.entity.blockPosition().closerThan(stops.get(1),6)) landed[0]=true;
            if(r!=null && r.entity!=null && r.entity.isPassenger()
                && new ChunkPos(base.x+1,base.z).equals(areas.lookaheadChunk(r))) requested[0]=true;
        });
        h.startSequence().thenWaitUntil(()->h.assertTrue(level.getChunkSource().getChunkNow(base.x,base.z)==null,"waiting for unload"))
            .thenExecute(()->{
                record[0]=remoteRecord(owner,level,start,Order.guard(start,2));
            }).thenWaitUntil(()->h.assertTrue(record[0].entity!=null && record[0].entity.onGround(),"waiting for remote bot "+record[0].areaState+" "+record[0].lastPos))
            .thenExecute(()->{
                var bot=record[0].entity;
                try {
                    var party=dev.autisnautics.npc.compat.Cobble.team(bot);
                    party.getClass().getMethod("add",mon.getClass()).invoke(party,mon);
                } catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
                if(delivery) {
                    bot.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("sophisticatedbackpacks:backpack"))));
                    bot.getInventory().add(new ItemStack(Items.IRON_ORE,13));
                    bot.getInventory().add(new ItemStack(Items.OAK_SAPLING,3));
                    h.assertTrue(Packs.stow(bot,s->s.is(Items.IRON_ORE) || s.is(Items.OAK_SAPLING))==16,"packing cargo");
                    bot.record.routes.set(level.dimension().location(),dest,"#c:ores");
                    bot.brain.accept(Order.stay(start));
                } else bot.brain.accept(Order.goTo(dest));
            }).thenWaitUntil(()->{
                var r=record[0];
                var b=r.entity;
                h.assertTrue(b!=null && !b.isPassenger() && b.onGround() && b.blockPosition().closerThan(finish,2)
                    && (!delivery || returning[0] && Packs.contents(b).stream().filter(s->s.is(Items.OAK_SAPLING))
                        .mapToInt(ItemStack::getCount).sum()==3 && Packs.contents(b).stream().noneMatch(s->s.is(Items.IRON_ORE))
                        && b.getInventory().countItem(Items.IRON_ORE)==0)
                    && r.order.type==Order.Type.STAY && b.getHealth()==b.getMaxHealth()
                    && new ChunkPos(finish).equals(areas.primaryChunk(r)) && areas.lookaheadChunk(r)==null
                    && areas.snapshot().centers()==1,"remote flight "+r.areaState+" "+r.lastPos+" ticket "+requested[0]+" delivered "+delivered[0]+" returning "+returning[0]+" "+(b==null?"asleep":b.brain.debugAction()));
            }).thenExecute(()->{
                cleanup(owner,record[0]);
                h.assertTrue(!chain || landed[0],"did not land on the intermediate island");
                h.assertTrue(requested[0],"no ticket ahead of mounted bot");
            }).thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 1200, batch = "npc_chunk_lifecycle")
    public static void dormancyOfflineOwnerDeathAndSaveResumeCleanly(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos base = new ChunkPos(owner.chunkPosition().x + 300, owner.chunkPosition().z + 220);
        pregenerate(level, base, 0, 0);

        BotManager m = BotManager.get();
        int origDormancy = NpcConfig.IDLE_DORMANCY_TICKS.get();
        h.assertTrue(origDormancy == 600, "default dormancy must be 600 ticks (30s), got " + origDormancy);
        BlockPos spot = new BlockPos((base.x << 4) + 8, 1, (base.z << 4) + 8);
        BotRecord[] holder = new BotRecord[1];

        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(
                level.getChunkSource().getChunkNow(base.x, base.z) == null && !level.getChunkSource().isPositionTicking(base.toLong()),
                "waiting for spot unload"))
            .thenExecute(() -> {
                holder[0] = remoteRecord(owner, level, spot, Order.guard(spot, 4));
            })
            .thenWaitUntil(() -> {
                BotRecord r = holder[0];
                h.assertTrue(r.entity != null && m.areas.holdsRemote(r), "waiting for remote wake: " + r.areaState);
            })
            .thenExecute(() -> holder[0].entity.brain.accept(Order.stay(spot)))
            .thenWaitUntil(() -> {
                BotRecord r = holder[0];
                h.assertTrue(r.entity == null && !m.areas.holdsRemote(r) && m.areas.snapshot().centers() == 0,
                    "waiting for idle dormancy: state=" + r.areaState);
            })
            .thenExecute(() -> {
                BotRecord r = holder[0];
                BotRecord reloaded = BotRecord.load(r.save());
                if (!reloaded.lastPos.equals(r.lastPos) || !reloaded.dimension.equals(r.dimension)) {
                    cleanup(owner, r);
                    h.fail("BotRecord save/load mismatch");
                }
            })
            // Ticket removal is asynchronous. Test a cold resume only after the old area unloads.
            .thenWaitUntil(() -> h.assertTrue(level.getChunkSource().getChunkNow(base.x, base.z) == null
                && !level.getChunkSource().isPositionTicking(base.toLong()), "waiting for idle area to unload"))
            .thenExecute(() -> {
                holder[0].order = Order.guard(spot, 4);
            })
            .thenWaitUntil(() -> {
                BotRecord r = holder[0];
                h.assertTrue(r.entity != null && m.areas.holdsRemote(r), "waiting for remote resume: " + r.areaState);
            })
            .thenExecute(() -> {
                // Death immediately releases remote area.
                holder[0].entity.hurt(holder[0].entity.damageSources().genericKill(), 1000);
            })
            .thenIdle(5)
            .thenExecute(() -> {
                if (m.areas.holdsRemote(holder[0])) {
                    cleanup(owner, holder[0]);
                    h.fail("death did not release remote area");
                }
                // Owner logs out -> bot stays asleep and holds zero tickets.
                owner.server.getPlayerList().remove(owner);
            })
            .thenIdle(10)
            .thenExecute(() -> {
                BotRecord r = holder[0];
                AreaCore.Stats s = m.areas.snapshot();
                cleanup(null, r);
                h.assertTrue(r.entity == null && !m.areas.holdsRemote(r), "bot awake with offline owner");
                h.assertTrue(s.centers() == 0 && s.requestedBlockTicking() == 0, "offline owner leaked tickets: " + s.summary());
            })
            .thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 200, batch = "npc_chunk_nogen")
    public static void blocksUngeneratedTerrainWithoutCreatingChunks(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos ungen = new ChunkPos(owner.chunkPosition().x + 5000, owner.chunkPosition().z + 5000);
        h.assertTrue(level.getChunkSource().getChunkNow(ungen.x, ungen.z) == null, "test chunk already loaded");
        h.assertTrue(level.getChunkSource().chunkMap.read(ungen).join().isEmpty(), "test chunk already exists on disk");

        BotManager m = BotManager.get();
        long beforeDenied = m.areas.snapshot().deniedUngenerated();
        BlockPos far = new BlockPos((ungen.x << 4) + 8, 1, (ungen.z << 4) + 8);
        BotRecord r = remoteRecord(owner, level, far, Order.guard(far, 4));

        h.runAfterDelay(60, () -> {
            boolean stillUnloaded = level.getChunkSource().getChunkNow(ungen.x, ungen.z) == null;
            boolean stillAbsent = level.getChunkSource().chunkMap.read(ungen).join().isEmpty();
            String state = r.areaState;
            AreaCore.Stats stats = m.areas.snapshot();
            boolean woke = r.entity != null;
            cleanup(owner, r);
            h.assertFalse(woke, "bot woke in ungenerated terrain");
            h.assertTrue("blocked: ungenerated".equals(state), "expected blocked: ungenerated, got " + state);
            h.assertTrue(stats.centers() == 0, "ticket placed on ungenerated chunk");
            h.assertTrue(stats.deniedUngenerated() > beforeDenied, "deniedUngenerated counter did not increment");
            h.assertTrue(stillUnloaded && stillAbsent, "terrain generation occurred!");
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 450, batch = "npc_strategic")
    public static void strategicRoutingOverRememberedTerrainWithLiveValidation(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos base = new ChunkPos(owner.chunkPosition().x + 340, owner.chunkPosition().z + 220);
        // Pregenerate 6 chunks east (base..base+5) so base+3 is outside base's 5x5 FULL border and unloads cleanly!
        pregenerate(level, base, 5, 0);

        BotManager m = BotManager.get();
        BlockPos start = new BlockPos((base.x << 4) + 8, 1, (base.z << 4) + 8);
        BlockPos farGoal = new BlockPos(((base.x + 4) << 4) + 8, 1, (base.z << 4) + 8);
        ChunkPos unloadedMid = new ChunkPos(base.x + 3, base.z);
        BotRecord[] holder = new BotRecord[1];
        PathService.Request[] req = new PathService.Request[2];

        h.startSequence()
            // 1. Capture live snapshots of base..base+4 while they are still loaded from pregenerate().
            .thenExecute(() -> {
                var terrain = m.thinking.snapshots.of(level);
                long[] keys = new long[10];
                int k = 0;
                for (int dx = 0; dx < 5; dx++) {
                    keys[k++] = dev.autisnautics.npc.think.Section.key(base.x + dx, 0, base.z);
                    keys[k++] = dev.autisnautics.npc.think.Section.key(base.x + dx, -1, base.z);
                }
                for (int at = 0; at < keys.length; ) {
                    m.thinking.snapshots.update();
                    at = m.thinking.snapshots.fetch(terrain.id, keys, at);
                }
            })
            // 2. Wait for all pregenerated chunks (including base+3) to actually unload -> Snapshots remembers them!
            .thenWaitUntil(() -> h.assertTrue(
                level.getChunkSource().getChunkNow(base.x, base.z) == null
                    && level.getChunkSource().getChunkNow(unloadedMid.x, unloadedMid.z) == null
                    && m.thinking.snapshots.rememberedSections() > 0,
                "waiting for corridor unload & remembered sections"))
            // 3. Wake a bot at base (its 5x5 covers base-2..base+2, leaving base+3 and base+4 UNLOADED-REMEMBERED!).
            .thenExecute(() -> holder[0] = remoteRecord(owner, level, start, Order.guard(start, 4)))
            .thenWaitUntil(() -> h.assertTrue(holder[0].entity != null, "waiting for strat bot wake"))
            .thenExecute(() -> {
                BotPlayer bot = holder[0].entity;
                if (level.getChunkSource().getChunkNow(unloadedMid.x, unloadedMid.z) != null) {
                    cleanup(owner, holder[0]);
                    h.fail("unloadedMid unexpectedly loaded");
                    return;
                }
                req[0] = m.paths.submit(bot, Goal.block(farGoal.getX(), farGoal.getY(), farGoal.getZ()), null,
                    Vec3.atCenterOf(farGoal), bot.getBlockX(), bot.getBlockY(), bot.getBlockZ(), false, false);
            })
            .thenWaitUntil(() -> h.assertTrue(req[0] != null && req[0].done(), "waiting for strategic path"))
            .thenExecute(() -> {
                Path p = req[0].result();
                boolean strat = req[0].strategic();
                if (p == null || !p.complete || !strat) {
                    cleanup(owner, holder[0]);
                    h.fail("expected complete strategic route over unloaded remembered terrain: p=" + p + " strategic=" + strat);
                    return;
                }
                // 4. Now load base+3 live and build a live bedrock wall across it -> Snapshots refreshes live!
                level.getChunk(unloadedMid.x, unloadedMid.z);
                int bx = (unloadedMid.x << 4) + 8;
                int bz0 = (unloadedMid.z - 1) << 4;
                for (int z = bz0; z < bz0 + 48; z++) {
                    for (int y = 1; y <= 4; y++) {
                        level.setBlock(new BlockPos(bx, y, z), Blocks.BEDROCK.defaultBlockState(), 2);
                    }
                }
                m.thinking.snapshots.chunk(level, unloadedMid.x, unloadedMid.z, true);
                m.thinking.snapshots.update();
                BotPlayer bot = holder[0].entity;
                req[1] = m.paths.submit(bot, Goal.block(farGoal.getX(), farGoal.getY(), farGoal.getZ()), null,
                    Vec3.atCenterOf(farGoal), bot.getBlockX(), bot.getBlockY(), bot.getBlockZ(), false, false);
            })
            .thenWaitUntil(() -> h.assertTrue(req[1] != null && req[1].done(), "waiting for live-validated replan"))
            .thenExecute(() -> {
                Path validated = req[1].result();
                cleanup(owner, holder[0]);
                // Live wall is 48 blocks wide across the corridor; route must no longer walk straight through bx!
                if (validated != null && validated.complete) {
                    int bx = (unloadedMid.x << 4) + 8;
                    for (int i = 0; i < validated.length(); i++) {
                        if (validated.x[i] == bx && validated.y[i] >= 1 && validated.y[i] <= 4
                            && validated.z[i] >= ((unloadedMid.z - 1) << 4) && validated.z[i] < ((unloadedMid.z - 1) << 4) + 48) {
                            h.fail("replan walked through live bedrock wall at " + bx);
                        }
                    }
                }
            })
            .thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 6000, batch = "npc_scout_generation")
    public static void resourceTripGeneratesFreshTerrain(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos center = new ChunkPos(owner.chunkPosition().x + 5100, owner.chunkPosition().z + 5100);
        BlockPos home = center.getBlockAt(8, -60, 8);
        // Resume a saved search at the edge of the generated world.
        ChunkPos edge = new ChunkPos(center.x + 2, center.z);
        h.assertTrue(level.getChunkSource().chunkMap.read(edge).join().isEmpty(), "edge exists on disk");
        level.getChunk(center.x, center.z);
        h.assertTrue(level.getChunkSource().getChunkNow(edge.x, edge.z) == null, "edge already full");
        var saved = Order.craft("minecraft:sandstone", 1, home, 10, Order.stay(home)).save();
        saved.putBoolean("scoutAway", true);
        BotRecord r = remoteRecord(owner, level, home, Order.load(saved));
        h.succeedWhen(() -> {
            h.assertTrue(r.entity != null && BotManager.get().areas.holdsRemote(r), "scout asleep: " + r.areaState);
            h.assertTrue(level.getChunkSource().getChunkNow(edge.x, edge.z) != null, "no new full chunk");
            cleanup(owner, r);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 2200, batch = "npc_scout_remote")
    public static void exploresForSandThenCraftsAtHome(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        BlockPos home = scoutCourse(level,owner,38);
        sandTrip(h,level,owner,home);
    }

    @GameTest(template="arena",timeoutTicks=3000,batch="npc_compass_sand")
    public static void compassSandTrip(GameTestHelper h) { compassTrip(h,false); }

    @GameTest(template="arena",timeoutTicks=3000,batch="npc_compass_maple")
    public static void compassMapleTrip(GameTestHelper h) { compassTrip(h,true); }

    @GameTest(template="arena",timeoutTicks=12000,batch="npc_compass_boundary")
    public static void compassBoundaryTrip(GameTestHelper h) { compassTrip(h,false,512); }

    private static void compassTrip(GameTestHelper h,boolean maple) { compassTrip(h,maple,87); }

    private static void compassTrip(GameTestHelper h,boolean maple,int distance) {
        var mods=net.neoforged.fml.ModList.get();
        if(!mods.isLoaded("naturescompass") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        resetForBatch();
        var level=h.getLevel();
        var owner=mockOwner(h,4,1,4);
        var home=scoutCourse(level,owner,distance>100?180:maple?112:75,distance+13);
        var material=maple?BuiltInRegistries.BLOCK.get(ResourceLocation.parse("regions_unexplored:maple_log")):Blocks.SAND;
        var product=maple?BuiltInRegistries.ITEM.get(ResourceLocation.parse("regions_unexplored:maple_planks")):Items.SANDSTONE;
        h.assertTrue(material!=Blocks.AIR && product!=Items.AIR,"missing scouting material");
        var site=home.offset(distance,0,0);
        if(maple) {
            var leaves=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("regions_unexplored:maple_leaves")).defaultBlockState()
                .setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1);
            for(int y=0;y<3;y++) level.setBlock(site.above(y),material.defaultBlockState(),2);
            for(int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) if(x!=0 || z!=0)
                level.setBlock(site.offset(x,2,z),leaves,2);
        } else for(int i=0;i<5;i++) level.setBlock(site.offset(0,0,i),material.defaultBlockState(),2);
        var manager=BotManager.get();
        var r=remoteRecord(owner,level,home,Order.guard(home,2));
        boolean[] guided={false}, visited={false};
        h.onEachTick(()->{
            if(r.entity==null) return;
            if(r.entity.brain.debugAction().contains("toward "+site.toShortString())) guided[0]=true;
            if(r.entity.blockPosition().closerThan(site,6)) visited[0]=true;
        });
        h.startSequence().thenWaitUntil(()->h.assertTrue(r.entity!=null,"remote spawn"))
            .thenExecute(()->{
                var bot=r.entity;
                var inv=bot.getInventory();
                if(maple) inv.add(new ItemStack(Items.IRON_AXE));
                inv.add(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("sophisticatedbackpacks:backpack"))));
                var compass=BuiltInRegistries.ITEM.get(ResourceLocation.parse("naturescompass:naturescompass"));
                try {
                    for(var point:List.of(home.offset(25,0,0),home.offset(distance+33,0,0),site)) {
                        var stack=new ItemStack(compass);
                        var biome=ResourceLocation.parse(point==site?(maple?"regions_unexplored:autumnal_maple_forest":"regions_unexplored:joshua_desert"):point.getX()>site.getX()?"minecraft:beach":"minecraft:taiga");
                        compass.getClass().getMethod("setBiomeKey",ItemStack.class,ResourceLocation.class,net.minecraft.world.entity.player.Player.class)
                            .invoke(compass,stack,biome,bot);
                        compass.getClass().getMethod("setFound",ItemStack.class,int.class,int.class,int.class,net.minecraft.world.entity.player.Player.class)
                            .invoke(compass,stack,point.getX(),point.getZ(),1,bot);
                        inv.add(stack);
                    }
                } catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
                h.assertTrue(Packs.stow(bot,s->s.is(compass))==3,"pack compasses");
                h.assertTrue(dev.autisnautics.npc.compat.BiomeCompass.lead(bot,Items.SAND,home,80)==null,"ignored range or biome");
                h.assertTrue(site.equals(dev.autisnautics.npc.compat.BiomeCompass.lead(bot,material.asItem(),home,distance)),"missing modded biome lead");
                manager.issueOrder(r,Order.craft(BuiltInRegistries.ITEM.getKey(product).toString(),maple?4:1,home,10,Order.stay(home)));
            }).thenWaitUntil(()->h.assertTrue(guided[0] && visited[0] && r.entity!=null && r.entity.getInventory().countItem(product)==(maple?4:1)
                && r.order.type==Order.Type.STAY && r.entity.blockPosition().closerThan(home,4),
                "compass "+guided[0]+" visited "+visited[0]+" "+r.lastPos+" "+(r.entity==null?r.areaState:r.entity.brain.debugAction())))
            .thenExecute(()->cleanup(owner,r)).thenSucceed();
    }

    private static BlockPos scoutCourse(ServerLevel level, ServerPlayer owner, int offset) {
        return scoutCourse(level,owner,offset,60);
    }

    private static BlockPos scoutCourse(ServerLevel level, ServerPlayer owner, int offset,int length) {
        ChunkPos remote = new ChunkPos(owner.chunkPosition().x + offset, owner.chunkPosition().z + offset);
        pregenerate(level, remote, length/16, 0);
        BlockPos home = remote.getBlockAt(8, 1, 8);
        // Generated pack chunks can have aquifers directly over our y=1
        // course. Seal the roof and sides before clearing residual water.
        for (int x = -12; x <= length; x++) {
            for (int z = -12; z <= 12; z++) {
                boolean edge = x == -12 || x == length || Math.abs(z) == 12;
                level.setBlock(home.offset(x, 3, z), Blocks.GLASS.defaultBlockState(), 2);
                for (int y = 0; y < 3; y++) {
                    level.setBlock(home.offset(x, y, z), (edge ? Blocks.GLASS : Blocks.AIR).defaultBlockState(), 2);
                }
            }
        }
        // Persist the sealed course before remote tickets begin moving. The earlier
        // pregeneration save contains open aquifers above the unsealed corridor.
        level.save(null,true,false);
        return home;
    }

    @GameTest(template="arena", timeoutTicks=2600, batch="npc_scout_claws")
    public static void remoteClawsSmeltIron(GameTestHelper h) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("artifacts") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        resetForBatch();
        var level = h.getLevel();
        var owner = mockOwner(h,4,1,4);
        var home = scoutCourse(level,owner,54);
        var ore = home.offset(47,0,0);
        level.setBlock(ore,Blocks.IRON_ORE.defaultBlockState(),2);
        var m = BotManager.get();
        var r = remoteRecord(owner,level,home,Order.stay(home));
        m.issueOrder(r,Order.guard(home,4));
        boolean[] mined = {false};
        h.onEachTick(() -> {
            if (r.entity != null && r.entity.blockPosition().closerThan(ore,6) && m.areas.holdsRemote(r)
                    && level.isEmptyBlock(ore) && DiggingClaws.snapshot(r.entity).harvests(Blocks.IRON_ORE.defaultBlockState()))
                mined[0] = true;
        });
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(r.entity != null && m.areas.holdsRemote(r),"remote worker asleep"))
            .thenExecute(() -> {
                var bot = r.entity;
                var inv = bot.getInventory();
                inv.clearContent();
                inv.add(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("sophisticatedbackpacks:backpack"))));
                Wearables.equip(bot,Packs::isPack);
                var claws = BuiltInRegistries.ITEM.get(ResourceLocation.parse("artifacts:digging_claws"));
                inv.add(new ItemStack(claws));
                h.assertTrue(Packs.stow(bot,s -> s.is(claws))==1,"packing claws");
                inv.add(new ItemStack(Items.FURNACE));
                inv.add(new ItemStack(Items.COAL,2));
                r.autoEquip = true;
                m.issueOrder(r,Order.craft("minecraft:iron_ingot",1,home,6,Order.stay(home)));
            })
            .thenWaitUntil(() -> h.assertTrue(r.entity != null && mined[0] && r.order.type==Order.Type.STAY
                    && r.entity.blockPosition().closerThan(home,4) && r.entity.getInventory().countItem(Items.IRON_INGOT)==1
                    && r.entity.getInventory().countItem(Items.FURNACE)==1,
                    "mined="+mined[0]+" "+(r.entity==null ? r.areaState : r.entity.brain.debugAction()+" "+r.entity.blockPosition().subtract(home))))
            .thenExecute(() -> cleanup(owner,r))
            .thenSucceed();
    }

    private static void sandTrip(GameTestHelper h, ServerLevel level, ServerPlayer owner, BlockPos home) {
        for (int i = 0; i < 5; i++) level.setBlock(home.offset(47, 0, i), Blocks.SAND.defaultBlockState(), 2);
        BotManager m = BotManager.get();
        BotRecord r = remoteRecord(owner, level, home, Order.stay(home));
        m.issueOrder(r, Order.craft("minecraft:sandstone", 1, home, 10, Order.stay(home)));
        boolean[] left = {false};
        h.onEachTick(() -> {
            if (r.entity != null && r.entity.getX() > home.getX() + 39 && m.areas.holdsRemote(r)) left[0] = true;
        });
        h.succeedWhen(() -> {
            h.assertTrue(r.entity != null && left[0], "did not explore: " + r.areaState + " " + (r.entity == null ? "" : r.entity.brain.debugAction()));
            h.assertTrue(r.entity.getInventory().countItem(net.minecraft.world.item.Items.SANDSTONE) == 1,
                "no sandstone: " + r.entity.brain.debugAction());
            h.assertTrue(r.order.type == Order.Type.STAY && r.entity.blockPosition().closerThan(home,4), "not back at post");
            cleanup(owner, r);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 1600, batch = "npc_remote_crop")
    public static void remoteWorkerHarvestsNaturallyGrowingCane(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos remote = new ChunkPos(owner.chunkPosition().x + 45, owner.chunkPosition().z + 45);
        pregenerate(level, remote, 0, 0);
        BlockPos far = remote.getBlockAt(8, 1, 8);
        // No harvestable cane yet. Each stalk needs at least one real random tick.
        for (int x = -6; x <= 6; x++) {
            for (int z : new int[]{-3, 3}) {
                BlockPos root = far.offset(x, 0, z);
                level.setBlock(root.below(), Blocks.DIRT.defaultBlockState(), 2);
                level.setBlock(root.below().offset(0,0,Integer.signum(z)), Blocks.WATER.defaultBlockState(), 2);
                level.setBlock(root, Blocks.SUGAR_CANE.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.SugarCaneBlock.AGE, 15), 2);
            }
        }
        BotManager m = BotManager.get();
        BotRecord r = remoteRecord(owner, level, far, Order.stay(far));
        // GameTestServer sets randomTickSpeed to zero, unlike an ordinary survival world.
        var speed = level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_RANDOMTICKING);
        int previous = speed.get();
        h.runAtTickTime(1590, () -> speed.set(previous, level.getServer()));
        m.issueOrder(r, Order.craft("minecraft:sugar_cane", 1, far, 7, Order.stay(far)));
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(r.entity != null && m.areas.holdsRemote(r), "waiting for remote work area"))
            .thenExecute(() -> speed.set(3, level.getServer()))
            .thenWaitUntil(() -> h.assertTrue(r.entity != null && r.entity.distanceTo(owner) > 500
                && r.entity.getInventory().countItem(net.minecraft.world.item.Items.SUGAR_CANE) > 0,
                "no remote cane harvest: " + r.areaState + " " + r.order.describe().getString()))
            .thenExecute(() -> {
                speed.set(previous, level.getServer());
                cleanup(owner, r);
            })
            .thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 250, batch = "npc_chunks")
    public static void orderDormantRemoteBotWakesAndExecutes(GameTestHelper h) {
        resetForBatch();
        ServerLevel level = h.getLevel();
        ServerPlayer owner = mockOwner(h, 4, 1, 4);
        ChunkPos remote = new ChunkPos(owner.chunkPosition().x + 40, owner.chunkPosition().z + 40);
        pregenerate(level, remote, 0, 0);
        BlockPos far = new BlockPos((remote.x << 4) + 8, 1, (remote.z << 4) + 8);

        BotManager m = BotManager.get();
        BotRecord r = remoteRecord(owner, level, far, Order.stay(far));
        h.assertTrue(r.entity == null, "bot should start dormant");

        m.issueOrder(r, Order.follow());

        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(r.entity != null && r.entity.distanceTo(owner) <= 8,
                "waiting for dormant remote bot to wake on follow order and reach its owner: state=" + r.areaState))
            .thenExecute(() -> {
                Order.Type orderType = r.order.type;
                cleanup(owner, r);
                h.assertTrue(orderType == Order.Type.FOLLOW, "expected FOLLOW order, got " + orderType);
            })
            .thenSucceed();
    }

    @GameTest(template="arena",timeoutTicks=1600,batch="npc_wide_search")
    public static void wideResourceSearch(GameTestHelper h) throws Exception {
        var level=h.getLevel();
        h.setBlock(5,0,5,Blocks.STONE);
        var bot=NpcGameTests.spawn(h,5,1,5);
        var home=bot.blockPosition();
        var site=home.east(512);
        var chunk=new ChunkPos(site);
        boolean forced=level.setChunkForced(chunk.x,chunk.z,true);
        level.getChunk(chunk.x,chunk.z);
        level.setBlock(site,Blocks.MAGENTA_WOOL.defaultBlockState(),2);
        level.setBlock(site.above(),Blocks.AIR.defaultBlockState(),2);
        var source=level.getServer().createCommandSourceStack().withLevel(level).withPermission(2);
        var commands=level.getServer().getCommands().getDispatcher();
        String prefix="npc gather "+bot.record.name+" minecraft:magenta_wool";
        h.assertTrue(commands.execute(prefix+" 512 1",source)==1 && bot.record.order.radius==512,"explicit range");
        h.assertTrue(commands.execute(prefix,source)==1 && bot.record.order.radius==512,"default gather range");
        h.assertTrue(NpcConfig.EXPLORE_RADIUS.get()==512,"scouting range");
        var survey=new dev.autisnautics.npc.craft.Survey(BotManager.get().thinking,level,home,512);
        var found=new boolean[1];
        h.onEachTick(()->{
            var dest=bot.brain.nav.debugDestination();
            if(dest!=null && dest.distanceTo(Vec3.atCenterOf(site))<1) found[0]=true;
        });
        h.succeedWhen(()->{
            h.assertTrue(survey.step() && survey.counts().getInt(Blocks.MAGENTA_WOOL.defaultBlockState())>0,"missing distant material in survey");
            h.assertTrue(found[0],"distant target "+bot.brain.debugAction()+" "+bot.brain.nav.debugDestination());
            if(forced) level.setChunkForced(chunk.x,chunk.z,false);
            NpcGameTests.done(bot);
        });
    }
}
