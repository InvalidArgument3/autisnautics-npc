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
    private int nextGearCheck;

    Breath(BotPlayer bot, Navigator nav) {
        this.bot = bot;
        this.nav = nav;
    }

    /** Before anything else the bot does. True if breathing is all it does this tick. */
    boolean tick() {
        if (bot.record.autoEquip && !bot.isPassenger() && bot.tickCount >= nextGearCheck
                && !bot.isUsingItem() && bot.containerMenu == bot.inventoryMenu) {
            // A finite Artifacts snorkel charges only while the wearer's eyes are above water.
            boolean diving = bot.isInWater() || approachingWater();
            nextGearCheck = bot.tickCount + (diving ? 40 : 10);
            if (diving) dev.autisnautics.npc.compat.Diving.prepare(bot);
        }
        if (bot.isPassenger()) {
            gasping=false;
            return false;
        }
        if (!bot.isInWater()) {
            dry=bot.blockPosition();
            // Surfacing can launch the player completely clear of the water.
            // Keep recovering instead of immediately following an underwater order.
            if (gasping && bot.getAirSupply()<Math.min(ENOUGH,bot.getMaxAirSupply())) {
                nav.stop();
                return true;
            }
            gasping=false;
            return false;
        }
        boolean under = bot.isEyeInFluid(FluidTags.WATER);
        if (!under) dry = bot.blockPosition();
        if ((under || !bot.onGround()) && nav.state() != Navigator.State.MOVING && !bot.brain.miner.busy()) bot.setJumping(true); // or it would sink
        int supply = bot.getAirSupply();
        if (!gasping) {
            if (!under || supply > Math.min(ENOUGH-20,reserve()+bot.brain.practice.style("AIR").choose(0,10,25)) || bot.canBreatheUnderwater() || net.minecraft.world.effect.MobEffectUtil.hasWaterBreathing(bot)) return false;
            gasping = true;
            dives++;
            look = 0;
        } else if (supply >= Math.min(ENOUGH,bot.getMaxAirSupply())) {
            gasping = false;
            return false;
        }
        if (!under || openAbove(bot.blockPosition())) {
            bot.setJumping(true);
            return true;
        }
        if (--look <= 0) { // under a roof: where is the nearest place to come up?
            look = bot.brain.practice.style("AIR").choose(40,30,24);
            air = nearestAir();
            if (air == null) air = dry; // back the way it came
        }
        if (air == null) return false; // getting on is the best it can do
        // A route to air must not break a tank wall or open a flooded ceiling.
        if (nav.scoutTo(Target.feet(air.getBottomCenter(), 0.9), air.asLong())==Navigator.State.FAILED) {
            nav.stop();
            if (dry!=null && !dry.equals(air)) air=dry;
            else look=0;
        }
        return true;
    }

    private boolean approachingWater() {
        var level = bot.level();
        var order = bot.record.order;
        if (order.pos != null && order.pos.closerThan(bot.blockPosition(),32) && level.isLoaded(order.pos)
                && level.getFluidState(order.pos.above()).is(FluidTags.WATER)) return true;
        if (!bot.onGround()) return false;
        var here = bot.blockPosition();
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            for (int i=1; i<=3; i++) {
                var edge = here.relative(dir,i).below();
                if (level.isLoaded(edge) && level.getFluidState(edge).is(FluidTags.WATER)
                        && level.getFluidState(edge.below()).is(FluidTags.WATER)) return true;
            }
        }
        return false;
    }

    /** How often it has had to break off for air. */
    int dives() {
        return dives;
    }

    /** With how much air left to turn back: enough for the way it came, if there is a roof over it. */
    private int reserve() {
        if (dry == null || openAbove(bot.blockPosition())) return LOW;
        // A ceiling often forces a horizontal swim followed by a separate
        // ascent. Include the turn and path search before retracing both legs.
        var delta = dry.getBottomCenter().subtract(bot.position());
        double ticks = 50 + 11 * delta.horizontalDistance() + 10 * Math.max(0, delta.y);
        return Math.min(ENOUGH - 20, Math.max(LOW, (int)Math.ceil(ticks)));
    }

    private boolean openAbove(BlockPos from) {
        if (!bot.level().isLoaded(from)) return false;
        BlockPos.MutableBlockPos p = from.mutable();
        for (int i = 0; i < LOOK_UP; i++) {
            BlockState s = bot.level().getBlockState(p.move(0, 1, 0));
            if (!s.getCollisionShape(bot.level(), p).isEmpty()) return false;
            if (s.getFluidState().isEmpty()) return true;
        }
        return false;
    }

    /** Search connected, player-height passages, ignoring air behind walls. */
    @Nullable
    private BlockPos nearestAir() {
        var level=bot.level();
        var origin=bot.blockPosition();
        var seen=new java.util.HashSet<BlockPos>();
        var queue=new java.util.ArrayDeque<BlockPos>();
        queue.add(origin);
        seen.add(origin);
        while (!queue.isEmpty()) {
            var p=queue.remove();
            for (var direction:net.minecraft.core.Direction.values()) {
                var next=p.relative(direction);
                if (!next.closerThan(origin,LOOK_AROUND+1) || !seen.add(next) || !level.isLoaded(next)) continue;
                var head=next.above();
                var feetState=level.getBlockState(next);
                var headState=level.getBlockState(head);
                if (!feetState.getCollisionShape(level,next).isEmpty() || !headState.getCollisionShape(level,head).isEmpty()) continue;
                boolean water=feetState.getFluidState().is(FluidTags.WATER);
                if (headState.isAir() && (water || feetState.isAir() && level.getBlockState(next.below())
                        .isFaceSturdy(level,next.below(),net.minecraft.core.Direction.UP))) return next;
                if (water && headState.getFluidState().is(FluidTags.WATER)) queue.add(next);
            }
        }
        return null;
    }
}
