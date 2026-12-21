package dev.autisnautics.npc.ai;

/** Server-thread team goal. A slot may hold one batch until it reports a result. */
public final class TeamGoal {
    public interface Strategy { int preferredBatch(String item); }

    public final String item;
    private final int[] claims, preferences;
    private int remaining, reserved, failures;
    private final long[] retryAt;

    public TeamGoal(String item, int count, int workers, Strategy strategy) {
        if (workers < 1 || workers > 8 || count < 1 || count > 2304)
            throw new IllegalArgumentException();
        this.item = item;
        remaining = count;
        retryAt = new long[workers];
        claims = new int[workers];
        preferences = new int[workers];
        int hint = strategy == null ? 8 : strategy.preferredBatch(item);
        java.util.Arrays.fill(preferences, hint >= 1 && hint <= 32 ? hint : 8);
    }

    public int claim(int slot, long now) {
        if (exhausted() || finished() || claims[slot] != 0 || now < retryAt[slot]) return 0;
        int share = (remaining + claims.length - 1) / claims.length;
        int amount = Math.min(remaining - reserved, Math.min(share, preferences[slot]));
        reserved += amount;
        return claims[slot] = amount;
    }

    public void result(int slot, boolean success, long now) {
        int amount = claims[slot];
        if (amount == 0) return;
        reserved -= amount;
        claims[slot] = 0;
        if (success) {
            remaining -= amount;
            preferences[slot] = Math.min(32, preferences[slot] + 1);
        } else {
            failures++;
            retryAt[slot] = now + 200;
            preferences[slot] = Math.max(1, preferences[slot] / 2);
        }
    }

    public boolean finished() { return remaining == 0 || (failures >= 6 && reserved == 0); }
    public boolean exhausted() { return failures >= 6; }
    public int remaining() { return remaining; }
}
