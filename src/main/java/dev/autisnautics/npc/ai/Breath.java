package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/** Keeps a bot from drowning: it floats when it has nowhere to go, and goes up for air before it runs out. */
final class Breath {
    private static final int LOW = 110, ENOUGH = 280, LOOK_UP = 32, LOOK_AROUND = 8;

    private final BotPlayer bot;
    private final Navigator nav;
    private boolean gasping;
    private int look;
    @Nullable private BlockPos air;
    @Nullable private BlockPos dry; // where it last had its head out of the water
    private int dives;

    Breath(BotPlayer bot, Navigator nav) {
        this.bot = bot;
        this.nav = nav;
    }

    /** Before anything else the bot does. True if breathing is all it does this tick. */
    boolean tick() {
        if (!bot.isInWater() || bot.isPassenger()) {
            gasping = false;
            dry = bot.blockPosition();
            return false;
        }
        boolean under = bot.isEyeInFluid(FluidTags.WATER);
        if (!under) dry = bot.blockPosition();
        if ((under || !bot.onGround()) && nav.state() != Navigator.State.MOVING && !bot.brain.miner.busy()) bot.setJumping(true); // or it would sink
        int supply = bot.getAirSupply();
        if (!gasping) {
            if (!under || supply > reserve() || bot.canBreatheUnderwater() || net.minecraft.world.effect.MobEffectUtil.hasWaterBreathing(bot)) return false;
            gasping = true;
            dives++;
            look = 0;
        } else if (supply >= ENOUGH) {
            gasping = false;
            return false;
        }
        if (!under || openAbove(bot.blockPosition())) {
            bot.setJumping(true);
            return true;
        }
        if (--look <= 0) { // under a roof: where is the nearest place to come up?
            look = 40;
            air = nearestAir();
            if (air == null) air = dry; // back the way it came
        }
        if (air == null) return false; // getting on is the best it can do
        nav.moveTo(Target.feet(air.getBottomCenter(), 0.9), air.asLong());
        nav.tick();
        return true;
    }

    /** How often it has had to break off for air. */
    int dives() {
        return dives;
    }

    /** With how much air left to turn back: enough for the way it came, if there is a roof over it. */
    private int reserve() {
        if (dry == null || openAbove(bot.blockPosition())) return LOW;
        double way = Math.sqrt(dry.distToCenterSqr(bot.position()));
        return way > 40 ? LOW : Math.min(ENOUGH - 20, Math.max(LOW, 40 + (int) (way * 10)));
    }

    private boolean openAbove(BlockPos from) {
        BlockPos.MutableBlockPos p = from.mutable();
        for (int i = 0; i < LOOK_UP; i++) {
            BlockState s = bot.level().getBlockState(p.move(0, 1, 0));
            if (!s.getCollisionShape(bot.level(), p).isEmpty()) return false;
            if (s.getFluidState().isEmpty()) return true;
        }
        return false;
    }

    /** The nearest water cell with air over it. */
    @Nullable
    private BlockPos nearestAir() {
        for (BlockPos p : BlockPos.withinManhattan(bot.blockPosition(), LOOK_AROUND, LOOK_AROUND, LOOK_AROUND)) {
            if (bot.level().getFluidState(p).is(FluidTags.WATER) && bot.level().isEmptyBlock(p.above())) return p.immutable();
        }
        return null;
    }
}
