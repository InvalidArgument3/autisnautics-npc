package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Finds and mounts seats (Create seats, Sable sublevel seats, or other sit-able blocks/entities).
 */
public final class Seating {
    private static final int SEARCH_RADIUS = 24;
    private static final double SIT_REACH_SQR = 3.2 * 3.2;

    private final BotPlayer bot;
    private final Navigator nav;
    @Nullable private BlockPos targetSeat;
    private int interactCooldown;

    Seating(BotPlayer bot, Navigator nav) {
        this.bot = bot;
        this.nav = nav;
    }

    void reset() {
        targetSeat = null;
        interactCooldown = 0;
    }

    void tick(Order o) {
        if (bot.isPassenger()) {
            nav.stop();
            return;
        }
        if (interactCooldown > 0) interactCooldown--;

        BlockPos seat = o.pos != null ? o.pos : targetSeat;
        if (seat == null || !canSit(seat)) {
            if (o.pos != null) {
                bot.brain.finish(Component.translatable("autisnautics_npc.order.sit_unavailable", o.pos.toShortString()), true);
                return;
            }
            seat = findNearestSeat();
            if (seat == null) {
                bot.brain.finish(Component.translatable("autisnautics_npc.order.sit_none"), true);
                return;
            }
            targetSeat = seat;
        }

        Vec3 seatWorld = Ships.toWorld(bot.level(), Vec3.atCenterOf(seat));
        if (bot.position().distanceToSqr(seatWorld) > SIT_REACH_SQR) {
            nav.moveTo(Target.near(Vec3.atCenterOf(seat), 1.5), 0L);
            return;
        }

        nav.stop();
        if (interactCooldown > 0) return;
        interactCooldown = 10;
        mountSeat(seat, seatWorld);
    }

    private boolean canSit(BlockPos pos) {
        return isAvailableSeat(bot.level(), pos) && Protection.canUse(bot, pos);
    }

    private void mountSeat(BlockPos seat, Vec3 seatWorld) {
        Level level = bot.level();
        // Check for an existing rideable seat entity at this position first.
        List<Entity> entities = level.getEntities(bot, new AABB(seatWorld.x - 0.6, seatWorld.y - 0.6, seatWorld.z - 0.6,
                seatWorld.x + 0.6, seatWorld.y + 0.8, seatWorld.z + 0.6),
            e -> e.isAlive() && isSeatEntity(e) && !e.isVehicle());
        if (!entities.isEmpty()) {
            bot.startRiding(entities.get(0), false);
            return;
        }

        // Otherwise right-click the seat block (e.g. Create SeatBlock).
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(seat), Direction.UP, seat, false);
        bot.gameMode.useItemOn(bot, level, bot.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
    }

    @Nullable
    private BlockPos findNearestSeat() {
        Level level = bot.level();
        BlockPos origin = Ships.nativeBlock(bot);
        Vec3 botPos = bot.position();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;

        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (!canSit(p)) continue;
                    double d = Ships.toWorld(level, Vec3.atCenterOf(p)).distanceToSqr(botPos);
                    if (d < bestDist) {
                        bestDist = d;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    static final class SeatNames {
        static boolean matches(String path) {
            return path.contains("seat") || path.contains("chair") || path.contains("stool")
                || path.equals("bench") || path.startsWith("bench_") || path.endsWith("_bench") || path.contains("_bench_");
        }
    }

    public static boolean isSeatBlock(BlockState state) {
        if (state.isAir()) return false;
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (SeatNames.matches(path)) {
            return true;
        }
        return state.getBlock().getClass().getSimpleName().toLowerCase().contains("seat");
    }

    public static boolean isSeatEntity(Entity e) {
        String name = e.getClass().getSimpleName().toLowerCase();
        return name.contains("seat") || name.contains("chair");
    }

    public static boolean isAvailableSeat(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!isSeatBlock(state)) return false;
        Vec3 w = Ships.toWorld(level, Vec3.atCenterOf(pos));
        List<Entity> riders = level.getEntities((Entity) null,
            new AABB(w.x - 0.5, w.y - 0.2, w.z - 0.5, w.x + 0.5, w.y + 1.2, w.z + 0.5),
            e -> e.isAlive() && e.isVehicle());
        return riders.isEmpty();
    }
}
