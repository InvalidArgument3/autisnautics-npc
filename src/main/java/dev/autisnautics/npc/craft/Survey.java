package dev.autisnautics.npc.craft;

import dev.autisnautics.npc.ai.Thinking;
import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.Job;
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

    private final Reference2IntOpenHashMap<BlockState> nearest=new Reference2IntOpenHashMap<>();
    public Reference2IntOpenHashMap<BlockState> nearestSquared() { return nearest; }

    public Survey(Thinking thinking, ServerLevel level, BlockPos around, int radius) {
        this.thinking = thinking;
        long[] keys=dev.autisnautics.npc.ai.Snapshots.loadedSections(level,around,radius,true);
        int terrain = thinking.snapshots.of(level).id;
        ask = thinking.dispatcher.ask(new Dispatcher.Question() {
            @Override public Job job(long[] sections, long[] chunks, boolean last) {
                return new Job.Count(terrain, keys, last,around.getX(),around.getY(),around.getZ(),radius);
            }

            @Override public boolean remote() {
                return false; // nothing here could tell whether the numbers are right
            }
        }, this::done, true);
    }

    private void done(Answer a) {
        counts = new Reference2IntOpenHashMap<>();
        if (!(a instanceof Answer.Counted c)) return;
        for (int k = 2; k < c.counts().length; k++) if (c.counts()[k] > 0) {
            var state=thinking.snapshots.state(k);
            counts.addTo(state,c.counts()[k]);
            nearest.put(state,Math.min(nearest.getOrDefault(state,Integer.MAX_VALUE),c.nearestSquared()[k]));
        }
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
