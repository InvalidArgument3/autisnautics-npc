package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class Formations {
    private Formations() {}

    @Nullable
    public static BlockPos ground(Level level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return null;
        for (int i = 0; i <= 8; i++) {
            BlockPos feet = pos.above(i % 2 == 0 ? -i / 2 : (i + 1) / 2);
            BlockPos floor = feet.below();
            if (level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                && free(level, feet) && free(level, feet.above())) return feet;
        }
        return null;
    }

    private static boolean free(Level level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos) && level.getFluidState(pos).isEmpty()
            && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    public static List<BlockPos> place(Level level, BlockPos center, Direction facing, Formation shape, int n) {
        List<BlockPos> spots = new ArrayList<>();
        // Bound the search on cliffs. A larger circle changes every original slot, so try a second ring separately.
        int budget = n + Math.max(32, n);
        if (shape == Formation.CIRCLE) {
            addSlots(level, center, facing, shape.offsets(n), spots, n);
            for (int size = n + 6; spots.size() < n && size <= budget; size += 6) {
                addSlots(level, center, facing, shape.offsets(size), spots, n);
            }
        } else {
            addSlots(level, center, facing, shape.offsets(budget), spots, n);
        }
        return spots;
    }

    private static void addSlots(Level level, BlockPos center, Direction facing, int[][] offsets,
                                 List<BlockPos> spots, int n) {
        var ship = Ships.at(level, center);
        for (int[] offset : offsets) {
            BlockPos pos = center.relative(facing.getClockWise(), offset[0]).relative(facing.getOpposite(), offset[1]);
            BlockPos feet = ground(level, pos);
            if (feet != null && Ships.at(level, feet) == ship && !spots.contains(feet)) spots.add(feet);
            if (spots.size() == n) return;
        }
    }

    public static int follow(ServerPlayer player, List<BotPlayer> bots, Formation shape) {
        var available = bots.stream().filter(b -> b.level() == player.level()).toList();
        if (available.isEmpty()) {
            player.displayClientMessage(Component.translatable("autisnautics_npc.staff.no_bots"), true);
            return 0;
        }
        // Freeze the offsets at issue time. Circle radius and the front of a block depend on group size.
        int[][] cells = shape.offsets(available.size());
        int front = 0;
        for (int[] cell : cells) front = Math.min(front, cell[1]);
        for (int i = 0; i < cells.length; i++) {
            BotPlayer bot = available.get(i);
            bot.brain.accept(Order.follow());
            bot.record.formation = shape;
            bot.record.place = i;
            bot.record.formationRight = cells[i][0];
            bot.record.formationBack = 3 + cells[i][1] - front;
        }
        player.displayClientMessage(Component.translatable("autisnautics_npc.staff.ordered",
            cells.length, Order.follow().describe()), true);
        return cells.length;
    }

    public static int issue(ServerPlayer player, List<BotPlayer> bots, BlockPos center, Formation shape, int guardRadius) {
        var level = player.level();
        var ship = Ships.at(level, center);
        Vec3 eye = player.getEyePosition();
        Vec3 look = Ships.toLocal(ship, eye.add(player.getLookAngle())).subtract(Ships.toLocal(ship, eye));
        Direction facing = Direction.getNearest(look.x, 0, look.z);
        if (!facing.getAxis().isHorizontal()) facing = player.getDirection();
        List<BotPlayer> available = new ArrayList<>();
        for (BotPlayer bot : bots) if (bot.level() == level) available.add(bot);
        if (available.isEmpty()) {
            player.displayClientMessage(Component.translatable("autisnautics_npc.staff.no_bots"), true);
            return 0;
        }
        List<BlockPos> spots = place(level, center, facing, shape, available.size());
        if (spots.size() < available.size()) {
            player.displayClientMessage(Component.translatable("autisnautics_npc.staff.no_ground"), true);
            return 0;
        }
        Order last = null;
        for (BlockPos spot : spots) {
            Vec3 target = Vec3.atBottomCenterOf(spot);
            BotPlayer nearest = available.stream().min(Comparator.comparingDouble(
                bot -> Ships.toLocal(ship, bot.position()).distanceToSqr(target))).orElseThrow();
            available.remove(nearest);
            last = guardRadius > 0 ? Order.guard(spot, guardRadius) : Order.goTo(spot);
            nearest.brain.accept(last);
        }
        player.displayClientMessage(Component.translatable("autisnautics_npc.staff.ordered", spots.size(), last.describe()), true);
        return spots.size();
    }
}
