package dev.autisnautics.npc.ai;

/**
 * How well one carried stack suits one block. Free of Minecraft types, so that the ranking can be tested alone.
 *
 * @param speed    the stack's own destroy speed on the block; above 1 it is the right type of tool
 * @param progress share of the block broken per tick, everything included
 * @param wears    using it costs durability
 * @param weapon   a sword or the like, which cuts some blocks but is not meant for it
 * @param used     durability already gone
 */
public record ToolChoice(float speed, float progress, boolean wears, boolean weapon, boolean enchanted, boolean shears,
                  int maxDamage, int used) {
    /** Longer than this and the faster tool wins, however valuable. Well below {@link Miner}'s own limit. */
    static final int PATIENCE_TICKS = 300;

    private boolean suits() { return speed > 1 && !weapon; }

    private boolean quick() { return progress * PATIENCE_TICKS >= 1; }

    /** Right tool, then whatever does not wear (such as the bare hand), then a tool that is no help here. */
    private int rank() {
        if (suits()) return quick() ? 3 : 2;
        return wears ? 0 : 1;
    }

    /** False for equals, so that the first one asked, the held one, stays in the hand. */
    public boolean betterThan(ToolChoice other) {
        if (rank() != other.rank()) return rank() > other.rank();
        if (rank() == 2 && progress != other.progress) return progress > other.progress;
        boolean precious = wears && enchanted, otherPrecious = other.wears && other.enchanted;
        if (precious != otherPrecious) return otherPrecious;
        if (suits() && shears != other.shears) return shears;
        int value = wears ? maxDamage : 0, otherValue = other.wears ? other.maxDamage : 0;
        if (value != otherValue) return value < otherValue;
        return wears && used > other.used; // finish the worn one first
    }
}
