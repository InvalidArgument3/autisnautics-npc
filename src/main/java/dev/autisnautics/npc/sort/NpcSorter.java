package dev.autisnautics.npc.sort;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ae2StorageCompat;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.*;

/**
 * Bounded Copper-Golem-style sorting worker.
 * Pulls unsorted stacks from owner-designated INBOX containers (no copper chest required),
 * resolves the highest-priority permitted destination via {@link SortFilter}, and moves items
 * with simulate-before-extract + insert-remainder handling so zero items are lost or duplicated.
 */
public final class NpcSorter {
    private static final int MAX_SLOTS_PER_PASS = 27;
    private static final int MAX_MOVED_STACKS_PER_PASS = 4;

    private NpcSorter() {}

    /**
     * Run a single bounded sort pass for {@code bot}.
     * Zero chunk scans, zero LLM calls. Respects OPAC {@link Protection#canUse}.
     *
     * @return number of items moved across all stacks in this pass
     */
    public static int runPass(BotPlayer bot) {
        ServerLevel level = bot.serverLevel();
        String dim = level.dimension().location().toString();
        UUID owner = bot.record != null ? bot.record.owner : bot.getUUID();
        SortRegistry reg = SortRegistry.get(level);

        List<SortFilter.ContainerEntry> inboxes = reg.inboxes(owner, dim);
        if (inboxes.isEmpty()) return 0;

        List<SortFilter.ContainerEntry> candidates = reg.forOwner(owner, dim);
        if (candidates.size() <= inboxes.size()) return 0;

        int totalMoved = 0;
        int stacksMoved = 0;
        int slotsChecked = 0;

        for (SortFilter.ContainerEntry inbox : inboxes) {
            if (stacksMoved >= MAX_MOVED_STACKS_PER_PASS || slotsChecked >= MAX_SLOTS_PER_PASS) break;
            BlockPos srcPos = BlockPos.of(inbox.posLong());
            if (!level.isLoaded(srcPos) || !Protection.canUse(bot, srcPos)) continue;

            IItemHandler src = level.getCapability(Capabilities.ItemHandler.BLOCK, srcPos, null);
            if (src == null) continue;

            for (int slot = 0; slot < src.getSlots() && slotsChecked < MAX_SLOTS_PER_PASS && stacksMoved < MAX_MOVED_STACKS_PER_PASS; slot++) {
                slotsChecked++;
                ItemStack stack = src.getStackInSlot(slot);
                if (stack.isEmpty()) continue;

                String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                List<String> tags = collectTags(stack);

                SortFilter.Destination dest = SortFilter.selectDestination(
                    itemId,
                    tags,
                    candidates,
                    posLong -> {
                        if (posLong == inbox.posLong()) return false;
                        BlockPos dp = BlockPos.of(posLong);
                        return level.isLoaded(dp) && Protection.canUse(bot, dp);
                    },
                    posLong -> containerHoldsItem(bot, level, BlockPos.of(posLong), stack)
                );

                if (dest == null) continue;
                BlockPos dstPos = BlockPos.of(dest.posLong());
                int moved = transferStack(bot, level, src, slot, dstPos, stack);
                if (moved > 0) {
                    totalMoved += moved;
                    stacksMoved++;
                }
            }
        }
        return totalMoved;
    }

    private static List<String> collectTags(ItemStack stack) {
        List<String> tags = new ArrayList<>();
        stack.getTags().forEach(t -> tags.add(t.location().toString()));
        return tags;
    }

    private static boolean containerHoldsItem(BotPlayer bot, ServerLevel level, BlockPos pos, ItemStack sample) {
        IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
        if (handler != null) {
            for (int i = 0; i < handler.getSlots(); i++) {
                ItemStack s = handler.getStackInSlot(i);
                if (!s.isEmpty() && s.is(sample.getItem())) return true;
            }
        }
        return Ae2StorageCompat.isAvailable() && Ae2StorageCompat.contains(bot, pos, sample);
    }

    /**
     * Simulate-before-extract + insert-remainder transfer from {@code src[slot]} to {@code dstPos}.
     * Falls back to optional AE2 ME insert if {@code dstPos} is an AE2 grid host.
     */
    private static int transferStack(BotPlayer bot, ServerLevel level, IItemHandler src, int slot, BlockPos dstPos, ItemStack snapshot) {
        IItemHandler dst = level.getCapability(Capabilities.ItemHandler.BLOCK, dstPos, null);
        if (dst != null) {
            int moved = transferToHandler(src, slot, dst, snapshot.getCount());
            if (moved > 0) return moved;
        }
        if (Ae2StorageCompat.isAvailable() && Ae2StorageCompat.isGridHost(level, dstPos)) {
            return transferToAe2(bot, src, slot, dstPos, snapshot.getCount());
        }
        return 0;
    }

    private static int transferToHandler(IItemHandler src, int slot, IItemHandler dst, int maxCount) {
        ItemStack simExtract = src.extractItem(slot, maxCount, true);
        if (simExtract.isEmpty()) return 0;

        ItemStack simRemainder = insertItem(dst, simExtract.copy(), true);
        int canInsert = simExtract.getCount() - simRemainder.getCount();
        if (canInsert <= 0) return 0;

        ItemStack extracted = src.extractItem(slot, canInsert, false);
        if (extracted.isEmpty()) return 0;

        ItemStack remainder = insertItem(dst, extracted, false);
        int inserted = extracted.getCount() - remainder.getCount();
        if (!remainder.isEmpty()) {
            src.insertItem(slot, remainder, false);
        }
        return inserted;
    }

    private static int transferToAe2(BotPlayer bot, IItemHandler src, int slot, BlockPos dstPos, int maxCount) {
        ItemStack simExtract = src.extractItem(slot, maxCount, true);
        if (simExtract.isEmpty()) return 0;
        int extractedCount = simExtract.getCount();
        ItemStack extracted = src.extractItem(slot, extractedCount, false);
        if (extracted.isEmpty()) return 0;

        int inserted = Ae2StorageCompat.insert(bot, dstPos, extracted);
        int remainder = extracted.getCount() - inserted;
        if (remainder > 0) {
            ItemStack back = extracted.copyWithCount(remainder);
            src.insertItem(slot, back, false);
        }
        return inserted;
    }

    private static ItemStack insertItem(IItemHandler handler, ItemStack stack, boolean simulate) {
        ItemStack remaining = stack;
        for (int i = 0; i < handler.getSlots() && !remaining.isEmpty(); i++) {
            remaining = handler.insertItem(i, remaining, simulate);
        }
        return remaining;
    }
}
