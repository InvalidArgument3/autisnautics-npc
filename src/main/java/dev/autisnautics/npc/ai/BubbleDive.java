package dev.autisnautics.npc.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.phys.Vec3;
import dev.autisnautics.npc.bot.BotPlayer;

/** Experiment F. Navigate to the lip, then swim using normal player inputs. */
final class BubbleDive {
    private final BotPlayer bot;
    private final DivePlan plan = new DivePlan();
    private boolean launched, landed;
    private DivePlan.Step last;
    private int minimum = Integer.MAX_VALUE;

    BubbleDive(BotPlayer bot) { this.bot = bot; }

    private double distance(BlockPos p) {
        return distance(p, 0);
    }

    private double distance(BlockPos p, double offsetZ) {
        double x = p.getX() + .5 - bot.getX(), z = p.getZ() + .5 + offsetZ - bot.getZ();
        return x*x + z*z;
    }

    private void swim(BlockPos p) {
        swim(p, 0);
    }

    private void swim(BlockPos p, double offsetZ) {
        double d = distance(p, offsetZ);
        if (d < .025) return;
        Look.face(bot, p.getX() + .5, p.getZ() + .5 + offsetZ);
        bot.zza = (float)Math.min(1, Math.sqrt(d) * (bot.isInWater() ? 1.4 : .75));
    }

    private double column(BlockPos p, boolean down) {
        var state = bot.level().getBlockState(p);
        return state.is(Blocks.BUBBLE_COLUMN) && state.getValue(BubbleColumnBlock.DRAG_DOWN) == down
                ? distance(p) : Double.POSITIVE_INFINITY;
    }

    boolean tick(BlockPos goal, int deck) {
        var entry = goal.west(2).south().atY(deck + 1);
        var nav = bot.brain.nav;
        if (!launched) {
            if (!bot.isInWater() && !bot.position().closerThan(Vec3.atBottomCenterOf(entry), .72)) {
                nav.moveTo(Target.feet(Vec3.atBottomCenterOf(entry), .6), entry.asLong());
                nav.tick();
                return false;
            }
            nav.stop();
            launched = true;
        }
        int air = bot.getAirSupply();
        minimum = Math.min(minimum, air);
        int y = Math.clamp(bot.getBlockY(), goal.getY()+2, deck-4);
        var down = goal.west(2).north(3).atY(y);
        var up = goal.east(2).north(2).atY(y);
        double drag = column(down, true), lift = column(up, false);
        var level = bot.level();
        boolean diamond = bot.getInventory().countItem(Items.DIAMOND) > 0;
        var step = plan.update(air, bot.getMaxAirSupply(), bot.getY() < goal.getY()+4,
                !level.getBlockState(goal).is(Blocks.DIAMOND_ORE), diamond,
                bot.getY() >= deck-4.5, Double.isFinite(Math.min(drag, lift)));
        if (step != last || bot.tickCount % 20 == 0) {
            System.out.println("DIVE " + bot.tickCount + " " + step + " " + bot.position()
                    + " air=" + air + " min=" + minimum + " hp=" + bot.getHealth()
                    + " bubbles=" + level.getBlockState(bot.blockPosition()).is(Blocks.BUBBLE_COLUMN) + " diamond=" + diamond
                    + " cap=" + level.getBlockState(goal.above()).is(Blocks.STONE));
            last = step;
        }
        var miner = bot.brain.miner;
        if (step != DivePlan.Step.MINE && miner.busy()) miner.reset(bot);
        switch (step) {
            case DESCEND -> {
                swim(down);
                if (bot.isInWater() && drag > .6) bot.setShiftKeyDown(true);
            }
            case RECHARGE -> {
                boolean useDown = DivePlan.useDown(drag, lift);
                swim(useDown ? down : up);
                bot.setJumping(!useDown || !level.getBlockState(bot.blockPosition()).is(Blocks.BUBBLE_COLUMN));
                bot.setShiftKeyDown(useDown && bot.onGround());
            }
            case MINE -> {
                // Stand across the north seam with sight of the ore and solid footing.
                if (drag < 1.5) bot.setShiftKeyDown(true);
                swim(goal, -.44);
                if (bot.onGround() && distance(goal, -.44) < .05) {
                    var target = level.getBlockState(goal.above()).is(Blocks.STONE) ? goal.above() : goal;
                    if (miner.failed()) miner.reset(bot);
                    miner.tick(bot, target);
                }
            }
            case PICKUP -> {
                swim(goal);
                // Sneak prevents stepping off the rim into the drop.
                if (drag < 1.5) bot.setShiftKeyDown(true);
            }
            case ASCEND -> {
                swim(up);
                bot.setJumping(true);
            }
            case SURFACE -> bot.setJumping(true);
            case EXIT -> {
                var home = goal.east(6).south(2).atY(deck+1);
                if (bot.onGround() && bot.getY() >= deck+1 && distance(home) < 1) {
                    nav.stop();
                    return true;
                }
                if (!landed && bot.onGround() && bot.getY() >= deck-3) landed = true;
                if (landed) {
                    nav.moveTo(Target.feet(Vec3.atBottomCenterOf(home), .6), home.asLong());
                    nav.tick();
                } else {
                    swim(up.east(2));
                    bot.setJumping(true);
                }
            }
        }
        return false;
    }
}
