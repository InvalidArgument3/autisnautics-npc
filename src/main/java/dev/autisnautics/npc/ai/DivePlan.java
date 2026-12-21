package dev.autisnautics.npc.ai;

/** Decisions only. Inputs come from the survival player and the loaded arena each tick. */
final class DivePlan {
    enum Step { DESCEND, MINE, PICKUP, RECHARGE, ASCEND, SURFACE, EXIT }
    static final int RESERVE = 100;
    private Step step = Step.DESCEND;

    Step update(int air, int max, boolean bottom, boolean oreGone, boolean diamond,
                boolean surface, boolean columnAvailable) {
        if (surface && (diamond || step == Step.SURFACE)) return step = Step.EXIT;
        if (air <= RESERVE || step == Step.RECHARGE && air < max) {
            return step = columnAvailable ? Step.RECHARGE : Step.SURFACE;
        }
        if (step == Step.SURFACE) return step;
        if (diamond) return step = Step.ASCEND;
        if (!bottom) return step = Step.DESCEND;
        return step = oreGone ? Step.PICKUP : Step.MINE;
    }

    // Distances squared. Infinity denotes an absent or broken column.
    static boolean useDown(double down, double up) {
        return Double.isFinite(down) && down < up;
    }
}
