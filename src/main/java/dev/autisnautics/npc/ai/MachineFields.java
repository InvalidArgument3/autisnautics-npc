package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

/** World-space exclusion zones for hot fan currents, Tesla coils and Sable-mounted submarine mines.
 * Keep the server-thread cache short lived and never load chunks to inspect a machine. */
public final class MachineFields {
    private static final ResourceLocation ID = ResourceLocation.parse("createaddition:tesla_coil");
    private static final ResourceLocation IE_COIL = ResourceLocation.parse("immersiveengineering:tesla_coil");
    private static final ResourceLocation BULB = ResourceLocation.parse("alexscaves:tesla_bulb");
    private static final ResourceLocation MINE = ResourceLocation.parse("create_submarine:underwater_mine");
    private static final WeakHashMap<BotPlayer, Scan> scans = new WeakHashMap<>();
    private record Scan(long expires, long tick, int x, int z, ResourceLocation dimension, List<AABB> fields) {}

    private static int range() {
        try {
            var setting = Class.forName("com.mrh0.createaddition.config.CommonConfig")
                    .getField("TESLA_COIL_HURT_RANGE").get(null);
            return ((net.neoforged.neoforge.common.ModConfigSpec.IntValue)setting).get();
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return 3;
        }
    }

    static List<AABB> nearby(BotPlayer bot) {
        return scan(bot,true);
    }

    /** Recheck the destination around the owner, even if the bot is in another chunk. */
    public static List<AABB> forRecall(ServerPlayer owner) {
        return scan(owner,false);
    }

    private static List<AABB> scan(ServerPlayer player, boolean cache) {
        var level = player.serverLevel();
        var fan = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("create:encased_fan")).orElse(null);
        var coil = BuiltInRegistries.BLOCK.getOptional(ID).orElse(null);
        var mine = BuiltInRegistries.BLOCK.getOptional(MINE).orElse(null);
        var ieCoil = BuiltInRegistries.BLOCK.getOptional(IE_COIL).orElse(null);
        var bulb = BuiltInRegistries.BLOCK.getOptional(BULB).orElse(null);
        if (fan == null && coil == null && ieCoil == null && bulb == null && mine == null) return List.of();
        long now = level.getGameTime();
        int x = player.getBlockX(), z = player.getBlockZ();
        var dim = level.dimension().location();
        Scan old = cache ? scans.get(player) : null;
        if (old != null && old.dimension.equals(dim) && now >= old.tick && now < old.expires
                && Math.abs(old.x - x) < 6 && Math.abs(old.z - z) < 6) return old.fields;
        List<AABB> fields = new ArrayList<>();
        int range = coil == null ? 0 : range();
        int radius = 36 + Math.max(6, Math.min(16, range));
        if (fan != null || coil != null || ieCoil != null || bulb != null) for (int cx = (x-radius)>>4; cx <= (x+radius)>>4; cx++) {
            for (int cz = (z-radius)>>4; cz <= (z+radius)>>4; cz++) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (var be : chunk.getBlockEntities().values()) {
                    var state = be.getBlockState();
                    if (be.isRemoved()) continue;
                    if (fan != null && state.is(fan)) {
                        FanWork.addHeatFields(be, fields);
                        continue;
                    }
                    // IE targets six blocks from center at full power. Alex's Caves
                    // lightning can land five blocks away with a one-block hitbox.
                    if ((bulb != null && state.is(bulb)) || (ieCoil != null && state.is(ieCoil))) {
                        fields.add(new AABB(be.getBlockPos()).inflate(7, 6, 7));
                        continue;
                    }
                    if (coil == null || !state.is(coil) || !state.hasProperty(BlockStateProperties.FACING)) continue;
                    var center = be.getBlockPos().relative(state.getValue(BlockStateProperties.FACING).getOpposite());
                    // Leave an extra cell for corner cutting and the player's width.
                    fields.add(new AABB(center).inflate(range + 1, range, range + 1));
                }
            }
        }
        boolean moving = false;
        if (mine != null) {
            List<SubLevelAccess> ships = new ArrayList<>();
            Ships.collect(level, player.getBoundingBox().inflate(40), ships);
            for (var ship : ships) {
                // The mod only arms mines on assembled structures. Inspect the nearby
                // part of each plot, then map the trigger center back to world space.
                var local = net.minecraft.core.BlockPos.containing(Ships.toLocal(ship, player.position()));
                for (int cx = (local.getX()-40)>>4; cx <= (local.getX()+40)>>4; cx++) {
                    for (int cz = (local.getZ()-40)>>4; cz <= (local.getZ()+40)>>4; cz++) {
                        var chunk = level.getChunkSource().getChunkNow(cx, cz);
                        if (chunk == null) continue;
                        for (var be : chunk.getBlockEntities().values()) {
                            if (be.isRemoved() || !be.getBlockState().is(mine)) continue;
                            var at = be.getBlockPos();
                            if (Ships.at(level, at) != ship) continue;
                            var center = Ships.toWorld(ship, Vec3.atCenterOf(at));
                            var drift = Ships.motion(ship, center).scale(6);
                            fields.add(new AABB(center, center.add(drift)).inflate(4));
                            moving = true;
                        }
                    }
                }
            }
        }
        if (cache && player instanceof BotPlayer bot) scans.put(bot, new Scan(now + (moving ? 1 : 10), now, x, z, dim, fields));
        return fields;
    }

    static boolean intersects(List<AABB> fields, int x, int y, int z) {
        for (var field : fields)
            if (field.intersects(x, y, z, x + 1, y + 1, z + 1)) return true;
        return false;
    }

    /** Check the swept body, including contact with the floor, without loading terrain. */
    static boolean unsafeVolume(BotPlayer bot, AABB box, List<AABB> fields) {
        return unsafeVolume(bot.serverLevel(),box,fields,false);
    }

    public static boolean unsafeRecall(ServerLevel level, AABB box, List<AABB> fields) {
        return unsafeVolume(level,box,fields,true);
    }

    private static boolean unsafeVolume(ServerLevel level, AABB box, List<AABB> fields, boolean recall) {
        for (var field : fields) if (field.intersects(box)) return true;
        var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int x=(int)Math.floor(box.minX); x<box.maxX; x++)
            for (int z=(int)Math.floor(box.minZ); z<box.maxZ; z++) {
                pos.set(x,(int)Math.floor(box.minY),z);
                if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)) return true;
                for (int y=(int)Math.floor(box.minY-0.01); y<box.maxY; y++) {
                    var state = level.getBlockState(pos.set(x,y,z));
                    if (Snapshots.isDanger(state) || recall && state.is(dev.autisnautics.npc.NpcTags.TELEPORT_AVOID)) return true;
                }
            }
        return false;
    }

    static boolean unsafeStep(BotPlayer bot, int x, int y, int z) {
        for (var field : nearby(bot)) {
            if (!field.intersects(bot.getBoundingBox()) && field.intersects(x, y, z, x+1, y+2, z+1)) return true;
        }
        return false;
    }
}
