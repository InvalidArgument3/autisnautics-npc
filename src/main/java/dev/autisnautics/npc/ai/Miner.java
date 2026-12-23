package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.TreeChop;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Breaks a block the way a client does: START_DESTROY_BLOCK, hold for as long as the held tool needs, then
 * STOP_DESTROY_BLOCK. The server's game mode validates reach, claims (via events) and progress, exactly as
 * it does for a real player.
 */
public final class Miner {
    private static final int GIVE_UP_TICKS = 600;
    private static final int MAX_CHOPS = 1100; // more than TreeChop asks of its largest tree

    @Nullable private BlockPos pos;
    @Nullable private BlockState state;
    private float progress;
    private boolean started, failed, drilling;
    private final dev.autisnautics.npc.compat.HarnessDrill drill = new dev.autisnautics.npc.compat.HarnessDrill();

    boolean drilling(BlockPos at) { return drilling && at.equals(pos); }

    void releaseFinished(BotPlayer bot) {
        if (drilling && !drill.running(bot)) reset(bot);
    }
    private int ticks;
    @Nullable private BlockPos chopping;
    private int chops;
    private Map<BlockPos, BlockState> tree = Map.of(), fell = Map.of();
    private ItemStack held = ItemStack.EMPTY;
    private String reason = "";
    private int reasonUntil;

    @Nullable public Vec3 debugTarget(BotPlayer bot) {
        return busy() && pos != null ? Ships.toWorld(bot.level(), Vec3.atCenterOf(pos)) : null;
    }

    public String debugReason(BotPlayer bot) {
        return bot.tickCount < reasonUntil ? reason : "";
    }

    public void note(BotPlayer bot, String message) {
        reason = message;
        reasonUntil = bot.tickCount + 80;
    }

    private boolean refuse(BotPlayer bot, String why) {
        reset(bot);
        failed = true;
        note(bot, why);
        return false;
    }

    // The block hook (including HarvestCheck) reads the actual main hand. Probe each
    // candidate once at the start of a dig, restoring the inventory even on exceptions.
    private static int choose(BotPlayer bot, BlockState state, BlockPos target, java.util.function.Predicate<ItemStack> allowed) {
        var inv = bot.getInventory();
        int selected = inv.selected;
        int best = -1;
        ToolChoice bestChoice = null;
        boolean instant = state.getDestroySpeed(bot.level(), target) == 0; // wears nothing: keep what is in hand
        boolean triedEmpty = false;
        for (int n = 0; n < 36; n++) {
            int slot = (selected + n) % 36;
            ItemStack candidate = inv.getItem(slot);
            if (!allowed.test(candidate) || !InventoryHelper.usable(bot, candidate) || candidate.isEmpty() && triedEmpty) continue;
            triedEmpty |= candidate.isEmpty();
            ItemStack original = inv.getItem(selected);
            if (slot != selected) {
                inv.setItem(selected, candidate);
                inv.setItem(slot, original);
            }
            try {
                if (!state.canHarvestBlock(bot.level(), target, bot)) continue;
                float speed = state.getDestroyProgress(bot, bot.level(), target);
                if (!(speed > 0)) continue;
                var choice = InventoryHelper.rate(candidate, state, speed);
                if (bestChoice == null || !instant && choice.betterThan(bestChoice)) {
                    best = slot;
                    bestChoice = choice;
                }
            } finally {
                if (slot != selected) {
                    inv.setItem(slot, candidate);
                    inv.setItem(selected, original);
                }
            }
        }
        return best;
    }

    /** The logs TreeChop would bring down through this one, looked up once for each log that is worked on. */
    Map<BlockPos, BlockState> tree(BotPlayer bot, BlockPos target) {
        if (!target.equals(chopping)) {
            tree = TreeChop.tree(bot, target);
            chopping = target.immutable();
            chops = 0;
        }
        return tree;
    }

    /** What came down, when the block just broken took a tree with it; otherwise empty. */
    Map<BlockPos, BlockState> fell() {
        return fell;
    }

    private boolean gone(ServerLevel level) {
        var down = new java.util.LinkedHashMap<BlockPos, BlockState>(tree);
        down.keySet().removeIf(p -> !level.getBlockState(p).isAir());
        fell = down;
        chopping = null;
        tree = Map.of();
        pos = null;
        started = false;
        return true;
    }

    // TreeChop answered with a chop, so the log still stands: strike it again.
    private boolean strikeAgain() {
        pos = null;
        started = false;
        if (++chops > MAX_CHOPS) failed = true;
        return false;
    }

    /** In the middle of breaking a block. */
    public boolean busy() {
        return started || drilling;
    }

    public boolean failed() {
        return failed;
    }

    public void reset(BotPlayer bot) {
        drill.stop(bot);
        drilling = false;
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
        return tick(bot, target, stack -> true);
    }

    boolean tick(BotPlayer bot, BlockPos target, java.util.function.Predicate<ItemStack> allowed) {
        ServerLevel level = bot.serverLevel();
        fell = Map.of();
        if (!level.isLoaded(target)) return refuse(bot, "unloaded");
        if (dev.autisnautics.npc.compat.Protection.protectedTerrain(bot,target)) return refuse(bot,"protected terrain");
        if (bot.record.order.reservedForBuild(target)) return refuse(bot,"schematic target");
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
        if (!bot.canInteractWithBlock(target, 0.5)) return refuse(bot,"out of reach");
        if (st.getDestroySpeed(level, target) < 0) return refuse(bot, "unbreakable");
        if (drilling) {
            if (++ticks > GIVE_UP_TICKS+40 || !drill.running(bot)) return refuse(bot,"drill stopped");
            return false;
        }
        var logs = tree(bot, target);
        if (!started) for (var log : logs.entrySet()) {
            if (!Protection.canBreak(bot, log.getKey()) || log.getValue().is(dev.autisnautics.npc.NpcTags.NEVER_BREAK))
                return refuse(bot, "protected tree");
        }
        if (!started && logs.isEmpty() && drill.start(bot,target,st,allowed)) {
            drilling = true;
            return false;
        }
        // A drop picked up into the empty hand digs no slower.
        if (started && held.isEmpty() && !bot.getMainHandItem().isDamageableItem()) held = bot.getMainHandItem().copy();
        if (started && !ItemStack.isSameItemSameComponents(held, bot.getMainHandItem()))
            return refuse(bot, "mining tool changed");
        if (!started) {
            int tool = choose(bot, st, target, allowed);
            if (tool < 0) return refuse(bot, "no eligible tool or zero progress");
            InventoryHelper.select(bot, tool);
            held = bot.getMainHandItem().copy();
        }
        if (!st.canHarvestBlock(level, target, bot)) return refuse(bot, "cannot harvest");
        Vec3 c = Vec3.atCenterOf(target);
        SubLevelAccess ship = Ships.at(level, target);
        Vec3 w = Ships.toWorld(ship, c);
        Look.at(bot, w.x, w.y, w.z);
        Direction face = Direction.getNearest(Ships.toLocal(ship, bot.getEyePosition()).subtract(c));
        int maxY = level.getMaxBuildHeight();
        float perTick = st.getDestroyProgress(bot, level, target);
        if (!(perTick > 0)) return refuse(bot, "no break progress");
        if (!started) {
            started = true;
            bot.gameMode.handleBlockBreakAction(target, Action.START_DESTROY_BLOCK, face, maxY, 0);
            bot.swing(InteractionHand.MAIN_HAND, true);
            if (perTick >= 1 && TreeChop.chopped(level, target)) return strikeAgain(); // instant chop
            if (level.getBlockState(target) != st) return gone(level); // instant break
            progress = perTick;
            ticks = 0;
            return false;
        }
        progress += perTick;
        if (++ticks % 4 == 0) bot.swing(InteractionHand.MAIN_HAND, true);
        if (progress >= 1.0f) {
            if (level.getBlockState(target) != st || !st.canHarvestBlock(level, target, bot))
                return refuse(bot, "harvest changed");
            bot.gameMode.handleBlockBreakAction(target, Action.STOP_DESTROY_BLOCK, face, maxY, 0);
            if (TreeChop.chopped(level, target)) return strikeAgain();
            if (level.getBlockState(target) != st) return gone(level);
            if (progress > 2.5f) failed = true; // server keeps refusing (claim, protection)
        }
        if (ticks > GIVE_UP_TICKS) failed = true;
        return false;
    }
}
