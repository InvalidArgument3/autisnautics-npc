package dev.autisnautics.npc.craft;

import java.util.List;

/**
 * What to do, in order, to make something. Plain data: ids and counts only.
 *
 * @param missing what stands in the way; empty when the plan can be carried out
 */
public record Plan(Status status, String goal, List<Step> steps, List<Missing> missing, long micros, List<Material> materials, double estimatedSeconds) {
    public Plan(Status status, String goal, List<Step> steps, List<Missing> missing, long micros, List<Material> materials) {
        this(status, goal, steps, missing, micros, materials, 0.0);
    }
    public Plan(Status status, String goal, List<Step> steps, List<Missing> missing, long micros) {
        this(status, goal, steps, missing, micros, List.of(), 0.0);
    }
    public record Material(String item,int count) {}
    public enum Status { OK, MISSING, TOO_COMPLEX, PREPARING }

    public sealed interface Step permits Gather, Farm, Craft, Smelt, Supply {
        /** What the step is for. */
        String item();
    }

    /** Probe an explicitly enabled storage source, then replan with actual inventory. */
    public record Supply(String item, int count) implements Step {}

    /** Break any of these blocks until {@code count} more of the item are in the inventory. */
    public record Gather(String item, int count, List<String> blocks) implements Step {}

    /** Obtain renewable ingredients through harvesting or animal interactions. */
    public record Farm(String item, int count) implements Step {}

    /** Make the recipe {@code times} times. */
    public record Craft(String recipe, RecipeBook.Station station, int times, String item, int made) implements Step {}

    /** Smelt {@code times} of the input, burning {@code fuelCount} of {@code fuel}. */
    public record Smelt(String recipe, RecipeBook.Station station, int times, String item, int made, String fuel, int fuelCount) implements Step {}

    public enum Why {
        /** Drops from blocks (listed), none of which are near. */
        NOT_NEARBY,
        /** Only made by machines (listed) that bots cannot work. */
        MACHINE,
        /** No recipe and no block gives it: from mobs, trading, loot or not at all. */
        UNKNOWN
    }

    public record Missing(String item, int count, Why why, List<String> from) {}

    public boolean ok() {
        return status == Status.OK;
    }
}
