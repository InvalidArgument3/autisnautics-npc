package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/**
 * Breaks a block the way a client does: START_DESTROY_BLOCK, hold for as long as the held tool needs, then
 * STOP_DESTROY_BLOCK. The server's game mode validates reach, claims (via events) and progress, exactly as
 * it does for a real player.
 */
public final class Miner {
    private static final int GIVE_UP_TICKS = 600;

    @Nullable private BlockPos pos;
    @Nullable private BlockState state;
    private float progress;
    private boolean started, failed;
    private int ticks;

    /** In the middle of breaking a block. */
    public boolean busy() {
        return started;
    }

    public boolean failed() {
        return failed;
    }

    public void reset(BotPlayer bot) {
        if (started && pos != null) {
            bot.gameMode.handleBlockBreakAction(pos, Action.ABORT_DESTROY_BLOCK, Direction.UP, bot.level().getMaxBuildHeight(), 0);
        }
        pos = null;
        state = null;
        started = false;
        failed = false;
        progress = 0;
        ticks = 0;
    }

    /** One tick of mining. True once the block is gone. */
    public boolean tick(BotPlayer bot, BlockPos target) {
        ServerLevel level = bot.serverLevel();
        BlockState st = level.getBlockState(target);
        if (st.isAir()) {
            reset(bot);
            return true;
        }
        if (!target.equals(pos) || st != state) {
            reset(bot);
            pos = target.immutable();
            state = st;
        }
        if (failed) return false;
        if (!bot.canInteractWithBlock(target, 0.5)) {
            failed = true;
            return false;
        }
        int tool = InventoryHelper.bestTool(bot, st);
        if (tool >= 0 && tool != bot.getInventory().selected) {
            InventoryHelper.select(bot, tool);
        }
        Vec3 c = Vec3.atCenterOf(target);
        SubLevelAccess ship = Ships.at(level, target);
        Vec3 w = Ships.toWorld(ship, c);
        Look.at(bot, w.x, w.y, w.z);
        Direction face = Direction.getNearest(Ships.toLocal(ship, bot.getEyePosition()).subtract(c));
        int maxY = level.getMaxBuildHeight();
        float perTick = st.getDestroyProgress(bot, level, target);
        if (!started) {
            if (perTick <= 0) {
                failed = true;
                return false;
            }
            started = true;
            bot.gameMode.handleBlockBreakAction(target, Action.START_DESTROY_BLOCK, face, maxY, 0);
            bot.swing(InteractionHand.MAIN_HAND, true);
            if (level.getBlockState(target) != st) { // instant break
                pos = null;
                started = false;
                return true;
            }
            progress = perTick;
            ticks = 0;
            return false;
        }
        progress += perTick;
        if (++ticks % 4 == 0) bot.swing(InteractionHand.MAIN_HAND, true);
        if (progress >= 1.0f) {
            bot.gameMode.handleBlockBreakAction(target, Action.STOP_DESTROY_BLOCK, face, maxY, 0);
            if (level.getBlockState(target) != st) {
                pos = null;
                started = false;
                return true;
            }
            if (progress > 2.5f) failed = true; // server keeps refusing (claim, protection)
        }
        if (ticks > GIVE_UP_TICKS) failed = true;
        return false;
    }
}
