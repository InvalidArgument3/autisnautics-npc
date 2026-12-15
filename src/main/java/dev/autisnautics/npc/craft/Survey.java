package dev.autisnautics.npc.craft;

import dev.autisnautics.npc.ai.Thinking;
import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Job;
import dev.autisnautics.npc.think.Section;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * Counts which blocks there are around a place, from the bottom of the world up, in loaded chunks only. One look per
 * craft order, on a worker thread. The result is a table of counts that a planner thread can have.
 */
public final class Survey {
    private final Thinking thinking;
    private final Dispatcher.Ask ask;
    @Nullable private Reference2IntOpenHashMap<BlockState> counts;

    public Survey(Thinking thinking, ServerLevel level, BlockPos around, int radius) {
        this.thinking = thinking;
        LongArrayList keys = new LongArrayList();
        int top = Math.min(level.getMaxSection() - 1, around.getY() + radius >> 4);
        for (int x = around.getX() - radius >> 4; x <= around.getX() + radius >> 4; x++) {
            for (int z = around.getZ() - radius >> 4; z <= around.getZ() + radius >> 4; z++) {
                for (int y = level.getMinSection(); y <= top; y++) keys.add(Section.key(x, y, z));
            }
        }
        int terrain = thinking.snapshots.of(level).id;
        ask = thinking.dispatcher.ask(new Dispatcher.Question() {
            @Override public Job job(long[] sections, long[] chunks, boolean last) {
                return new Job.Count(terrain, keys.toLongArray(), last);
            }

            @Override public boolean remote() {
                return false; // nothing here could tell whether the numbers are right
            }
        }, this::done, true);
    }

    private void done(Answer a) {
        counts = new Reference2IntOpenHashMap<>();
        if (!(a instanceof Answer.Counted c)) return;
        for (int k = 2; k < c.counts().length; k++) if (c.counts()[k] > 0) counts.addTo(thinking.snapshots.state(k), c.counts()[k]);
    }

    /** True when done. */
    public boolean step() {
        return counts != null;
    }

    public void cancel() {
        thinking.dispatcher.cancel(ask);
    }

    /** Only after {@link #step} returned true; not touched again after that. */
    public Reference2IntOpenHashMap<BlockState> counts() {
        return counts;
    }
}
