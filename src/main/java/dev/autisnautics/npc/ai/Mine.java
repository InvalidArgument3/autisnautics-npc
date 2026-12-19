package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/**
 * Looks for ore the way a player does when there is none in sight: down to a level where that ore is common, then
 * tunnels back and forth within the area, taking whatever comes to light. The level is where most of the ore around
 * here is, which a player knows from experience; where exactly it lies has no bearing on where the tunnel goes.
 */
final class Mine {
    enum State { DIGGING, FOUND, NO_TOOL, EXHAUSTED }

    /** Waypoints this far apart keep the searches short. Tunnels this far apart show all that lies between them. */
    private static final int STEP = 8, SPACING = 4;
    private static final int LOOK_RADIUS = 10, MAX_FAILED = 5;
    /** The caves of the lowest levels are full of lava up to here, counted from the bottom of the world. */
    private static final int LAVA_LEVEL = 11;

    private final BotPlayer bot;
    private final Navigator nav;
    private final BlockFinder finder;
    private boolean open;
    @Nullable private BlockState ore;
    private BlockPos anchor = BlockPos.ZERO, at = BlockPos.ZERO, next = BlockPos.ZERO;
    private int radius, level, length, failed, legs;
    private Direction ahead = Direction.NORTH, aside = Direction.EAST;
    @Nullable private BlockPos lookedFrom, found;

    Mine(BotPlayer bot, Navigator nav, BlockFinder of) {
        this.bot = bot;
        this.nav = nav;
        this.finder = new BlockFinder(bot, of.blacklist);
        finder.allowDrill = of.allowDrill;
    }

    void reset() {
        open = false;
        finder.stop();
    }

    boolean open() {
        return open;
    }

    int level() {
        return level;
    }

    /** Blocks of tunnel so far. */
    int length() {
        return length;
    }

    @Nullable
    BlockPos found() {
        return found;
    }

    BlockState ore() {
        return ore;
    }

    void start(BlockPos anchor, int radius, int level, BlockState ore) {
        this.anchor = anchor;
        this.radius = Math.max(STEP + 1, radius - 2);
        this.ore = ore;
        at = bot.blockPosition();
        int lava = bot.level().getMinBuildHeight() + LAVA_LEVEL;
        int ground = Math.max(at.getY(), bot.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ()));
        this.level = level < lava && at.getY() > lava + STEP ? lava : Mth.clamp(level, bot.level().getMinBuildHeight() + 1, ground); // no tunnels in the air
        ahead = Direction.from2DDataValue(Math.floorMod(bot.getUUID().hashCode(), 4));
        aside = ahead.getClockWise();
        length = failed = legs = 0;
        lookedFrom = null;
        open = true;
        advance();
    }

    private boolean inside(BlockPos p) {
        return Math.abs(p.getX() - anchor.getX()) <= radius && Math.abs(p.getZ() - anchor.getZ()) <= radius;
    }

    /** How far from {@link #at} it is in this direction to the edge of the area, at most one step. */
    private int room(Direction d, int most) {
        int n = 0;
        while (n < most && inside(at.relative(d, n + 1))) n++;
        return n;
    }

    /** Where the tunnel goes from {@link #at}. */
    private void advance() {
        int up = Mth.clamp(level - at.getY(), -STEP, STEP);
        int n = room(ahead, STEP);
        if (n < 2) {
            ahead = ahead.getOpposite();
            if (up == 0) { // at the end: over to the next tunnel
                int side = room(aside, SPACING);
                if (side < 2) {
                    aside = aside.getOpposite();
                    side = Math.min(SPACING / 2, room(aside, SPACING));
                }
                next = at.relative(aside, side);
                legs++;
                return;
            }
            n = room(ahead, STEP);
        }
        next = at.relative(ahead, n).above(up);
        legs++;
    }

    State tick(Predicate<BlockState> wanted) {
        if (finder.running()) {
            if (finder.step() && finder.result() != null) {
                found = finder.result();
                lookedFrom = null; // look again once that is taken
                nav.stop();
                return State.FOUND;
            }
        } else if (lookedFrom == null || lookedFrom.distManhattan(bot.blockPosition()) >= 2) {
            boolean first = lookedFrom == null;
            lookedFrom = bot.blockPosition();
            finder.start(wanted, lookedFrom, LOOK_RADIUS, BlockFinder.Mode.ORDER);
            if (first) return State.DIGGING;
        }
        Navigator.State s = nav.moveTo(Target.feet(Vec3.atBottomCenterOf(next), next.getY() != level ? 2.5 : 1.1), next.asLong());
        if (s != Navigator.State.ARRIVED && s != Navigator.State.FAILED) {
            nav.tick();
            return State.DIGGING;
        }
        nav.stop();
        if (s == Navigator.State.ARRIVED) {
            length += at.distManhattan(next);
            failed = 0;
        } else {
            failed++;
        }
        if (failed > MAX_FAILED || length >= NpcConfig.MINE_LENGTH.get() || legs > NpcConfig.MINE_LENGTH.get()) return State.EXHAUSTED;
        if (!finder.harvestable(ore) && !dev.autisnautics.npc.compat.Packs.retrieveTool(bot, ore)) return State.NO_TOOL;
        at = next;
        advance();
        return State.DIGGING;
    }
}
