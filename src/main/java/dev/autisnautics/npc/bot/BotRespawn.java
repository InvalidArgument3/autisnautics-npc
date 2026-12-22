package dev.autisnautics.npc.bot;

/**
 * Pure-Java respawn policy and timer rules shared by {@link BotPlayer} and {@link BotManager}.
 */
public final class BotRespawn {
    public static final int RESTORED_FOOD = 20;
    public static final float RESTORED_SATURATION = 5.0f;
    public static final float RESTORED_EXHAUSTION = 0.0f;

    private BotRespawn() {}

    /**
     * Whether a dying bot keeps its inventory and experience across death.
     * {@code dropItemsOnDeath = false} always preserves everything; otherwise vanilla's
     * {@code keepInventory} gamerule governs.
     */
    public static boolean shouldKeepItemsAndXp(boolean dropItemsOnDeath, boolean keepInventoryGameRule) {
        return !dropItemsOnDeath || keepInventoryGameRule;
    }

    /** Whether a respawning bot's experience levels/progress should be cleared on respawn. */
    public static boolean shouldResetExperience(boolean dropItemsOnDeath, boolean keepInventoryGameRule) {
        return !shouldKeepItemsAndXp(dropItemsOnDeath, keepInventoryGameRule);
    }

    /** Advances a dead bot's respawn counter by one tick. */
    public static int nextDeadTicks(int currentDeadTicks) {
        return Math.max(0, currentDeadTicks) + 1;
    }

    /** Whether the configured respawn delay has elapsed. */
    public static boolean isDelayElapsed(int deadTicks, int respawnDelayTicks) {
        return deadTicks >= Math.max(1, respawnDelayTicks);
    }

    /** Whether the bot is allowed to remain awake and active given owner status and config. */
    public static boolean ownerAllowsAwake(boolean ownerOnline, boolean sleepWhenOwnerOffline,
                                           boolean alwaysActive, boolean gameTestServer) {
        return !sleepWhenOwnerOffline || ownerOnline || (alwaysActive && gameTestServer);
    }

    /** Whether a dead bot should be removed from the player list before its respawn runs. */
    public static boolean shouldRemoveFromPlayerListOnDeath(boolean ownerAllowsAwake) {
        return !ownerAllowsAwake;
    }

    /** Whether the bot is eligible to respawn on this tick. */
    public static boolean shouldAttemptRespawn(boolean ownerAllowsAwake, boolean entityDead,
                                               boolean pendingRespawn, int deadTicks, int respawnDelayTicks) {
        return ownerAllowsAwake && (entityDead || pendingRespawn) && isDelayElapsed(deadTicks, respawnDelayTicks);
    }
}
