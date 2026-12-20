package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.Path;

import javax.annotation.Nullable;

/** What a worker says. */
public sealed interface Answer {
    /** Cannot be answered well without these sections, and without knowing the land rights in these chunks. */
    record Need(long[] sections, long[] chunks) implements Answer {}

    /**
     * @param path   null if there is none
     * @param nodes  positions looked at
     * @param claims land rights kept the search from something: one that asks for exact rights might find more
     * @param keys   the sections the path runs through, and their stamps when they were looked at
     */
    record Routed(@Nullable Path path, int nodes, boolean claims, long[] keys, long[] stamps) implements Answer {}

    /**
     * @param found   the best blocks, best first, packed
     * @param tooHard a kind that was passed over because the bot's tools get nothing out of it, or -1
     * @param hidden  a kind that was passed over because it is buried, or ore that the bot cannot see, or -1
     * @param level   the height at which most of that is
     */
    record Found(long[] found, int tooHard, int hidden, int level) implements Answer {}

    /** @param counts by kind */
    record Counted(int[] counts,int[] nearestSquared) implements Answer {}

    /** The worker failed, or somebody else's answer is wrong. */
    record Broken(String why) implements Answer {}
}
