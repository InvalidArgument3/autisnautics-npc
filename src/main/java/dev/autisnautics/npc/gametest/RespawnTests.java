package dev.autisnautics.npc.gametest;

import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.AreaCore;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.config.NpcConfig;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.UUID;

/**
 * In-world NeoForge GameTests verifying that dead NPCs respawn at their bed, respawn anchor,
 * or world spawn with cleanly reset death/vital state and preserved keep-inventory rules.
 */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class RespawnTests {
    private static boolean fullXpPenalty() {
        if (!net.neoforged.fml.ModList.get().isLoaded("keepinventorypenalty")) return false;
        try {
            Object cfg = Class.forName("com.fabforreal.keepinventorypenalty.config.ConfigManager")
                .getMethod("GetConfig").invoke(null);
            var type = cfg.getClass();
            return type.getField("penaltyEnabled").getBoolean(cfg)
                && !type.getField("randomPenaltyEnabled").getBoolean(cfg)
                && type.getField("penaltyPercentage").getFloat(cfg) >= 0.9999f;
        } catch (ReflectiveOperationException err) { throw new IllegalStateException(err); }
    }
    private static int seq;

    private RespawnTests() {}

    private static void floor(GameTestHelper h, int maxX, int maxZ) {
        for (int x = 0; x <= maxX; x++) {
            for (int z = 0; z <= maxZ; z++) {
                h.setBlock(x, 0, z, Blocks.STONE);
            }
        }
    }

    private static ServerPlayer mockOwner(GameTestHelper h, int x, int y, int z) {
        MinecraftServer server = h.getLevel().getServer();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "RespOwn" + (++seq));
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

    private static BotPlayer spawnFor(GameTestHelper h, ServerPlayer owner, int x, int y, int z) {
        String name = "R" + (++seq) + "_" + (System.nanoTime() % 10000);
        Vec3 at = h.absoluteVec(new Vec3(x + 0.5, y, z + 0.5));
        BotRecord r = BotManager.get().hire(owner.getUUID(), owner.getGameProfile().getName(), name, h.getLevel(), at, null, true);
        if (r.entity == null) throw new IllegalStateException("bot did not spawn");
        return r.entity;
    }

    private static BlockPos placeBed(GameTestHelper h, int headX, int y, int headZ) {
        BlockPos head = new BlockPos(headX, y, headZ);
        BlockPos foot = head.relative(Direction.WEST);
        BlockState base = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
        h.setBlock(foot, base.setValue(BedBlock.PART, BedPart.FOOT));
        h.setBlock(head, base.setValue(BedBlock.PART, BedPart.HEAD));
        return h.absolutePos(head);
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

    @GameTest(template = "arena", timeoutTicks = 120, batch = "npc_respawn_bed")
    public static void respawnsAtBedAndResetsDeathState(GameTestHelper h) {
        floor(h, 18, 12);
        ServerPlayer owner = mockOwner(h, 2, 1, 9);
        BotPlayer old = spawnFor(h, owner, 3, 1, 3);
        BotRecord r = old.record;
        BlockPos bedHead = placeBed(h, 15, 1, 6);
        old.setRespawnPosition(h.getLevel().dimension(), bedHead, 90f, false, false);
        old.brain.accept(Order.stay(bedHead));

        int origDelay = NpcConfig.RESPAWN_DELAY_TICKS.get();
        boolean origDrop = NpcConfig.DROP_ITEMS_ON_DEATH.get();
        GameRules.BooleanValue keepRule = h.getLevel().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean origKeep = keepRule.get();
        NpcConfig.RESPAWN_DELAY_TICKS.set(25);
        NpcConfig.DROP_ITEMS_ON_DEATH.set(true);
        keepRule.set(false, h.getLevel().getServer());

        old.getFoodData().setFoodLevel(3);
        old.getFoodData().setSaturation(0f);
        old.getFoodData().setExhaustion(3.5f);
        old.setAirSupply(15);
        old.addEffect(new MobEffectInstance(MobEffects.POISON, 200, 1));
        old.addEffect(new MobEffectInstance(MobEffects.HEALTH_BOOST, 200, 0));
        old.setRemainingFireTicks(100);
        old.setTicksFrozen(120);
        old.setAbsorptionAmount(4f);
        old.giveExperienceLevels(5);

        old.hurt(old.damageSources().genericKill(), 1000);
        h.assertTrue(old.isDeadOrDying() && r.pendingRespawn, "bot should be dead and pending respawn");

        h.runAfterDelay(32, () -> {
            try {
                BotPlayer next = r.entity;
                h.assertTrue(next != null && next != old, "bot did not respawn");
                h.assertTrue(next.isAlive() && !next.isDeadOrDying(), "respawned bot still dead");
                h.assertTrue(!r.pendingRespawn, "pendingRespawn not cleared");
                h.assertTrue(next.deathTime == 0 && next.hurtTime == 0, "death/hurt timers not reset");
                h.assertTrue(next.getHealth() == next.getMaxHealth() && next.getMaxHealth() == 20f,
                    "health not restored cleanly: " + next.getHealth() + "/" + next.getMaxHealth());
                h.assertTrue(next.getFoodData().getFoodLevel() == 20
                    && next.getFoodData().getSaturationLevel() == 5.0f
                    && next.getFoodData().getExhaustionLevel() == 0.0f,
                    "food not restored: " + next.getFoodData().getFoodLevel() + " saturation=" + next.getFoodData().getSaturationLevel() + " exhaustion=" + next.getFoodData().getExhaustionLevel());
                h.assertTrue(next.getAirSupply() == next.getMaxAirSupply(),
                    "air not restored: " + next.getAirSupply() + "/" + next.getMaxAirSupply());
                h.assertTrue(!next.isOnFire() && next.getTicksFrozen() == 0, "fire/freeze not cleared");
                h.assertTrue(next.getActiveEffects().isEmpty(), "effects survived death: " + next.getActiveEffects());
                h.assertTrue(next.getAbsorptionAmount() == 0f && next.fallDistance == 0f && next.getPose() == Pose.STANDING,
                    "pose/absorption/fall not reset");
                h.assertTrue(next.experienceLevel == 0 && next.totalExperience == 0, "xp not cleared when dropping loot");
                double bedDist = next.position().distanceTo(Vec3.atBottomCenterOf(bedHead));
                double ownerDist = next.position().distanceTo(owner.position());
                h.assertTrue(bedDist < 3.0, "did not respawn at bed: dist=" + bedDist + " pos=" + next.position());
                h.assertTrue(ownerDist > 6.0, "respawned at owner instead of bed: ownerDist=" + ownerDist);
                h.assertTrue(bedHead.equals(next.getRespawnPosition()), "bed spawn point lost after respawn");
                // Verify deathHandled was reset so a second death works normally.
                next.hurt(next.damageSources().genericKill(), 1000);
                h.assertTrue(next.isDeadOrDying() && r.pendingRespawn, "second death did not trigger");
            } finally {
                NpcConfig.RESPAWN_DELAY_TICKS.set(origDelay);
                NpcConfig.DROP_ITEMS_ON_DEATH.set(origDrop);
                keepRule.set(origKeep, h.getLevel().getServer());
                cleanup(owner, r);
            }
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 120, batch = "npc_respawn_anchor")
    public static void respawnsAtNetherAnchorAndConsumesCharge(GameTestHelper h) {
        floor(h, 12, 12);
        MinecraftServer server = h.getLevel().getServer();
        ServerLevel nether = server.getLevel(Level.NETHER);
        h.assertTrue(nether != null, "nether dimension unavailable");

        BlockPos anchorPos = new BlockPos(72, 65, 72);
        ChunkPos anchorChunk = new ChunkPos(anchorPos);
        int fringe = AreaCore.TICKET_RADIUS + ChunkLevel.RADIUS_AROUND_FULL_CHUNK;
        for (int dx = -fringe; dx <= fringe; dx++) {
            for (int dz = -fringe; dz <= fringe; dz++) {
                nether.getChunk(anchorChunk.x + dx, anchorChunk.z + dz);
            }
        }
        nether.setChunkForced(anchorChunk.x, anchorChunk.z, true);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                nether.setBlockAndUpdate(anchorPos.offset(dx, -1, dz), Blocks.OBSIDIAN.defaultBlockState());
                for (int dy = 0; dy <= 2; dy++) {
                    nether.setBlockAndUpdate(anchorPos.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        nether.setBlockAndUpdate(anchorPos, Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(RespawnAnchorBlock.CHARGE, 2));

        ServerPlayer owner = mockOwner(h, 3, 1, 8);
        BotPlayer old = spawnFor(h, owner, 3, 1, 3);
        BotRecord r = old.record;
        old.setRespawnPosition(Level.NETHER, anchorPos, 0f, false, false);

        int origDelay = NpcConfig.RESPAWN_DELAY_TICKS.get();
        NpcConfig.RESPAWN_DELAY_TICKS.set(25);
        old.hurt(old.damageSources().genericKill(), 1000);

        h.runAfterDelay(32, () -> {
            try {
                BotPlayer next = r.entity;
                h.assertTrue(next != null && next != old && next.isAlive(), "bot did not respawn at anchor");
                h.assertTrue(next.level().dimension().equals(Level.NETHER),
                    "expected Nether dimension, got " + next.level().dimension());
                double dist = next.position().distanceTo(Vec3.atBottomCenterOf(anchorPos));
                h.assertTrue(dist < 3.0, "not near respawn anchor: dist=" + dist + " pos=" + next.position());
                int charge = nether.getBlockState(anchorPos).getValue(RespawnAnchorBlock.CHARGE);
                h.assertTrue(charge == 1, "respawn anchor charge not decremented: " + charge);
            } finally {
                NpcConfig.RESPAWN_DELAY_TICKS.set(origDelay);
                cleanup(owner, r);
                nether.setBlockAndUpdate(anchorPos, Blocks.AIR.defaultBlockState());
                nether.setChunkForced(anchorChunk.x, anchorChunk.z, false);
            }
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 120, batch = "npc_respawn_world")
    public static void fallsBackToWorldSpawnWhenNoValidRespawnBlock(GameTestHelper h) {
        floor(h, 16, 12);
        ServerPlayer owner = mockOwner(h, 3, 1, 9);
        BotPlayer brokenBedBot = spawnFor(h, owner, 3, 1, 3);
        BotPlayer noBedBot = spawnFor(h, owner, 5, 1, 3);
        BotRecord r1 = brokenBedBot.record;
        BotRecord r2 = noBedBot.record;

        BlockPos bedHead = placeBed(h, 13, 1, 6);
        brokenBedBot.setRespawnPosition(h.getLevel().dimension(), bedHead, 0f, false, false);
        // Stay order: a following bot would be leashed to its owner far away instead of world spawn.
        brokenBedBot.brain.accept(Order.stay(brokenBedBot.blockPosition()));
        noBedBot.brain.accept(Order.stay(noBedBot.blockPosition()));
        // Destroy the bed so brokenBedBot must fall back to world spawn.
        h.getLevel().setBlockAndUpdate(bedHead, Blocks.AIR.defaultBlockState());
        h.getLevel().setBlockAndUpdate(bedHead.relative(Direction.WEST), Blocks.AIR.defaultBlockState());

        int origDelay = NpcConfig.RESPAWN_DELAY_TICKS.get();
        NpcConfig.RESPAWN_DELAY_TICKS.set(25);
        brokenBedBot.hurt(brokenBedBot.damageSources().genericKill(), 1000);
        noBedBot.hurt(noBedBot.damageSources().genericKill(), 1000);

        h.runAfterDelay(32, () -> {
            try {
                ServerLevel overworld = h.getLevel().getServer().overworld();
                BlockPos worldSpawn = overworld.getSharedSpawnPos();
                int allowedRadius = h.getLevel().getServer().getSpawnRadius(overworld) + 4;
                for (BotRecord r : new BotRecord[]{r1, r2}) {
                    BotPlayer next = r.entity;
                    h.assertTrue(next != null && next.isAlive() && next.deathTime == 0, "bot did not respawn: " + r.name);
                    h.assertTrue(next.level() == overworld, "expected overworld spawn");
                    double dx = Math.abs(next.getX() - (worldSpawn.getX() + 0.5));
                    double dz = Math.abs(next.getZ() - (worldSpawn.getZ() + 0.5));
                    h.assertTrue(dx <= allowedRadius && dz <= allowedRadius,
                        "expected world spawn near " + worldSpawn + " (radius " + allowedRadius + "), got " + next.position());
                }
            } finally {
                NpcConfig.RESPAWN_DELAY_TICKS.set(origDelay);
                cleanup(owner, r1, r2);
            }
            h.succeed();
        });
    }

    // Vanilla scatters drops randomly. Keep the diamonds in the counting area until
    // the delayed assertion, without changing the number or contents of the stacks.
    static void holdDiamondDrops(GameTestHelper h, Vec3 deathSpot) {
        for (ItemEntity drop : h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(deathSpot, deathSpot).inflate(2), e -> e.getItem().is(Items.DIAMOND))) {
            drop.setDeltaMovement(Vec3.ZERO);
            drop.setPickUpDelay(100);
        }
    }

    @GameTest(template = "arena", timeoutTicks = 180, batch = "npc_respawn_keep_inv")
    public static void preservesKeepInventoryConfigAcrossRespawn(GameTestHelper h) {
        floor(h, 18, 12);
        ServerPlayer owner = mockOwner(h, 2, 1, 9);
        BlockPos bedHead = placeBed(h, 15, 1, 6);

        int origDelay = NpcConfig.RESPAWN_DELAY_TICKS.get();
        boolean origDrop = NpcConfig.DROP_ITEMS_ON_DEATH.get();
        GameRules.BooleanValue keepRule = h.getLevel().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean origKeep = keepRule.get();
        NpcConfig.RESPAWN_DELAY_TICKS.set(25);

        // Case 0: dropItemsOnDeath=true, keepInventory=false -> drops items & clears XP
        // Case 1: dropItemsOnDeath=false, keepInventory=false -> keeps items & XP
        // Case 2: dropItemsOnDeath=true, keepInventory=true -> keeps items & XP
        boolean[][] modes = {{true, false}, {false, false}, {true, true}};
        BotRecord[] active = new BotRecord[1];
        Vec3 deathSpot = h.absoluteVec(new Vec3(3.5, 1, 3.5));

        Runnable restore = () -> {
            NpcConfig.RESPAWN_DELAY_TICKS.set(origDelay);
            NpcConfig.DROP_ITEMS_ON_DEATH.set(origDrop);
            keepRule.set(origKeep, h.getLevel().getServer());
            h.killAllEntitiesOfClass(ItemEntity.class);
            cleanup(owner, active[0]);
            active[0] = null;
        };

        Runnable[] startCase = new Runnable[3];
        Runnable[] verifyCase = new Runnable[3];
        for (int idx = 0; idx < 3; idx++) {
            final int i = idx;
            final boolean dropCfg = modes[i][0];
            final boolean keepGameRule = modes[i][1];
            final boolean expectKept = !dropCfg || keepGameRule;
            startCase[i] = () -> {
                h.killAllEntitiesOfClass(ItemEntity.class);
                // A later bot must not pick up XP from the previous case.
                h.killAllEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class);
                NpcConfig.DROP_ITEMS_ON_DEATH.set(dropCfg);
                keepRule.set(keepGameRule, h.getLevel().getServer());
                BotPlayer bot = spawnFor(h, owner, 3, 1, 3);
                bot.setRespawnPosition(h.getLevel().dimension(), bedHead, 0f, false, false);
                bot.getInventory().add(new ItemStack(Items.DIAMOND, 5));
                bot.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                bot.giveExperienceLevels(4);
                active[0] = bot.record;
                bot.hurt(bot.damageSources().genericKill(), 1000);
                // Remove XP spawned by this death before the respawned bot can collect it.
                h.killAllEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class);
                holdDiamondDrops(h, deathSpot);
            };
            verifyCase[i] = () -> {
                BotRecord rec = active[0];
                try {
                    BotPlayer next = rec.entity;
                    h.assertTrue(next != null && next.isAlive(), "case " + i + " did not respawn");
                    int diamonds = next.getInventory().countItem(Items.DIAMOND);
                    boolean hasArmor = next.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE);
                    int dropped = h.getLevel().getEntitiesOfClass(ItemEntity.class,
                        new AABB(deathSpot, deathSpot).inflate(4), e -> e.getItem().is(Items.DIAMOND))
                        .stream().mapToInt(e -> e.getItem().getCount()).sum();
                    dropped += NpcGameTests.storedDiamonds(h, rec.id, new AABB(deathSpot, deathSpot).inflate(4));
                    if (expectKept) {
                        h.assertTrue(diamonds == 5 && hasArmor, "case " + i + " lost gear: diamonds=" + diamonds + " armor=" + hasArmor);
                        h.assertTrue(next.experienceLevel == (keepGameRule && fullXpPenalty() ? 0 : 4), "case " + i + " lost xp: " + next.experienceLevel);
                        h.assertTrue(dropped == 0, "case " + i + " unexpectedly dropped " + dropped);
                    } else {
                        h.assertTrue(diamonds == 0 && !hasArmor, "case " + i + " kept gear unexpectedly");
                        h.assertTrue(next.experienceLevel == 0, "case " + i + " kept xp unexpectedly: " + next.experienceLevel);
                        h.assertTrue(dropped == 5, "case " + i + " expected 5 dropped diamonds, got " + dropped);
                    }
                    BotManager.get().dismiss(rec);
                    active[0] = null;
                } catch (RuntimeException e) {
                    restore.run();
                    throw e;
                }
            };
        }

        h.startSequence()
            .thenExecute(startCase[0])
            .thenIdle(32)
            .thenExecute(verifyCase[0])
            .thenExecute(startCase[1])
            .thenIdle(32)
            .thenExecute(verifyCase[1])
            .thenExecute(startCase[2])
            .thenIdle(32)
            .thenExecute(() -> {
                try {
                    verifyCase[2].run();
                } finally {
                    restore.run();
                }
            })
            .thenSucceed();
    }

    @GameTest(template = "arena", timeoutTicks = 120, batch = "npc_respawn_pending_sleep")
    public static void respawnsAtBedAfterSleepWhileDead(GameTestHelper h) {
        floor(h, 18, 12);
        ServerPlayer owner = mockOwner(h, 2, 1, 9);
        BotPlayer old = spawnFor(h, owner, 3, 1, 3);
        BotRecord r = old.record;
        BlockPos bedHead = placeBed(h, 15, 1, 6);
        old.setRespawnPosition(h.getLevel().dimension(), bedHead, 0f, false, false);
        old.brain.accept(Order.stay(bedHead));

        int origDelay = NpcConfig.RESPAWN_DELAY_TICKS.get();
        NpcConfig.RESPAWN_DELAY_TICKS.set(25);
        old.hurt(old.damageSources().genericKill(), 1000);
        h.assertTrue(r.pendingRespawn && BotRecord.load(r.save()).pendingRespawn, "pendingRespawn did not persist in NBT");

        // Simulate owner logout / server restart while the bot is still dead.
        BotManager.get().sleep(r);
        h.assertTrue(r.entity == null && r.pendingRespawn, "sleep cleared pendingRespawn");

        h.runAfterDelay(32, () -> {
            try {
                BotPlayer next = r.entity;
                h.assertTrue(next != null && next.isAlive() && !r.pendingRespawn, "sleeping dead bot did not respawn");
                double bedDist = next.position().distanceTo(Vec3.atBottomCenterOf(bedHead));
                h.assertTrue(bedDist < 3.0, "woke in place instead of respawning at bed: dist=" + bedDist + " pos=" + next.position());
                h.assertTrue(next.getHealth() == next.getMaxHealth()
                    && next.getFoodData().getFoodLevel() == 20
                    && next.getAirSupply() == next.getMaxAirSupply(), "vitals not restored after pending respawn");
            } finally {
                NpcConfig.RESPAWN_DELAY_TICKS.set(origDelay);
                cleanup(owner, r);
            }
            h.succeed();
        });
    }
}
