package dev.autisnautics.npc.craft;

import dev.autisnautics.npc.craft.RecipeBook.Station;

import javax.annotation.Nullable;

/**
 * Unified station cost model expressed in estimated wall-clock seconds.
 * All stations (vanilla, Farmer's Delight, Create, etc.) plug into the same
 * scoring equation without per-mod magic numbers.
 *
 * @param setupSeconds          fixed interaction/setup overhead per visit (seconds)
 * @param parallelism           effective concurrent slots / speed factor (&gt;= 1.0)
 * @param burnRate              fuel burn-rate multiplier (0 = no fuel required)
 * @param defaultProcessSeconds fallback time per operation when recipe cookTicks is 0
 * @param requiresInstalled     true if the station must already be placed nearby
 */
public record StationProfile(
        double setupSeconds,
        double parallelism,
        int burnRate,
        double defaultProcessSeconds,
        boolean requiresInstalled
) {
    /** Penalty used for unknown/unsupported stations; well below MISSING (1e6) so real routes still beat imaginary inputs. */
    public static final double UNSUPPORTED_PENALTY_SECONDS = 10_000.0;

    public static final StationProfile HAND = new StationProfile(0.0, 1.0, 0, 0.2, false);
    public static final StationProfile TABLE = new StationProfile(0.2, 1.0, 0, 0.2, false);
    public static final StationProfile STONECUTTER = new StationProfile(0.2, 1.0, 0, 0.2, false);
    public static final StationProfile SMITHING = new StationProfile(0.5, 1.0, 0, 0.3, false);
    public static final StationProfile FURNACE = new StationProfile(0.5, 1.0, 1, 10.0, false);
    public static final StationProfile BLAST_FURNACE = new StationProfile(0.5, 2.0, 2, 5.0, false);
    public static final StationProfile SMOKER = new StationProfile(0.5, 2.0, 2, 5.0, false);
    public static final StationProfile STOVE = new StationProfile(0.5, 4.0, 0, 30.0, true);
    public static final StationProfile CUTTING_BOARD = new StationProfile(0.3, 1.0, 0, 0.4, false);
    public static final StationProfile COOKING_POT = new StationProfile(0.5, 1.0, 0, 10.0, true);
    public static final StationProfile MONSTER_POT = new StationProfile(0.5, 1.0, 0, 10.0, true);
    public static final StationProfile KEG = new StationProfile(0.5, 1.0, 0, 15.0, true);
    public static final StationProfile MACHINE = new StationProfile(UNSUPPORTED_PENALTY_SECONDS, 1.0, 0, 2.0, true);
    public static final StationProfile FAN = new StationProfile(UNSUPPORTED_PENALTY_SECONDS, 4.0, 0, 7.5, true);
    public static final StationProfile UNKNOWN = new StationProfile(UNSUPPORTED_PENALTY_SECONDS, 1.0, 0, 0.0, true);

    public static StationProfile of(@Nullable Station station) {
        if (station == null) return UNKNOWN;
        return switch (station) {
            case HAND -> HAND;
            case TABLE -> TABLE;
            case STONECUTTER -> STONECUTTER;
            case SMITHING -> SMITHING;
            case FURNACE -> FURNACE;
            case BLAST_FURNACE -> BLAST_FURNACE;
            case SMOKER -> SMOKER;
            case STOVE -> STOVE;
            case CUTTING_BOARD -> CUTTING_BOARD;
            case COOKING_POT -> COOKING_POT;
            case MONSTER_POT -> MONSTER_POT;
            case KEG -> KEG;
            case SMOKING, BLASTING, CHANCE_WASH, SPLASHING, HAUNTING -> FAN;
            case POLISH, PRESS, MILL, MIXER, DEPLOYER, DEPLOY_PRESS, SAW, COMPACTOR, SPOUT, GRID, DRAIN, CRUSHER -> MACHINE;
        };
    }

    /**
     * Estimated process time in wall-clock seconds for one operation of a recipe.
     * Uses recipe cookTicks when present, otherwise the station's default process time.
     * Divides by {@link #parallelism} to reflect concurrent batch throughput (e.g. stove 4x).
     */
    public double processSeconds(int cookTicks) {
        double base = cookTicks > 0 ? cookTicks / 20.0 : defaultProcessSeconds;
        return base / Math.max(1.0, parallelism);
    }

    /** Total station overhead in wall-clock seconds (setup + travel + active feedback penalty). */
    public double overheadSeconds(double distanceBlocks, double walkSpeed, double penaltySeconds) {
        double travel = walkSpeed > 0 && distanceBlocks > 0 ? distanceBlocks / walkSpeed : 0.0;
        return setupSeconds + travel + Math.max(0.0, penaltySeconds);
    }
}
