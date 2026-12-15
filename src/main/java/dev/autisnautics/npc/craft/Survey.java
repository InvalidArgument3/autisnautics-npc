package dev.autisnautics.npc.craft;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Counts which blocks there are around a place, from the bottom of the world up. One look per craft order, a few
 * chunk sections per tick, loaded chunks only. The result is a table of counts that a planner thread can have.
 */
public final class Survey {
    private static final int SECTIONS_PER_TICK = 16;

    private final ServerLevel level;
    private final int x0, x1, z0, z1, top;
    private int x, z, index;
    private final Reference2IntOpenHashMap<BlockState> counts = new Reference2IntOpenHashMap<>();

    public Survey(ServerLevel level, BlockPos around, int radius) {
        this.level = level;
        x0 = SectionPos.blockToSectionCoord(around.getX() - radius);
        x1 = SectionPos.blockToSectionCoord(around.getX() + radius);
        z0 = SectionPos.blockToSectionCoord(around.getZ() - radius);
        z1 = SectionPos.blockToSectionCoord(around.getZ() + radius);
        top = SectionPos.blockToSectionCoord(around.getY() + radius);
        x = x0;
        z = z0;
    }

    /** True when done. */
    public boolean step() {
        int work = SECTIONS_PER_TICK;
        while (work > 0) {
            if (x > x1) return true;
            LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
            if (chunk == null || index >= chunk.getSectionsCount() || chunk.getSectionYFromSectionIndex(index) > top) {
                index = 0;
                work--;
                if (++z > z1) {
                    z = z0;
                    x++;
                }
                continue;
            }
            LevelChunkSection s = chunk.getSection(index++);
            if (s.hasOnlyAir()) continue;
            s.getStates().count((st, n) -> {
                if (!st.isAir()) counts.addTo(st, n);
            });
            work--;
        }
        return false;
    }

    /** Only after {@link #step} returned true; not touched again after that. */
    public Reference2IntOpenHashMap<BlockState> counts() {
        return counts;
    }
}
