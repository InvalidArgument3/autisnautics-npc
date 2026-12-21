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
        return claim(slot, now, 1);
    }

    int claim(int slot, long now, int yield) {
        if (exhausted() || finished() || claims[slot] != 0 || now < retryAt[slot]) return 0;
        int share = (remaining + claims.length - 1) / claims.length;
        int wanted = Math.min(share, preferences[slot]);
        if (yield > 1 && yield <= 32) wanted = Math.min(32, ((wanted + yield - 1) / yield) * yield);
        int amount = Math.min(Math.max(0, remaining - reserved), wanted);
        reserved += amount;
        return claims[slot] = amount;
    }

    public void result(int slot, boolean success, long now) {
        result(slot, success, now, success ? claims[slot] : 0);
    }

    void result(int slot, boolean success, long now, int produced) {
        int amount = claims[slot];
        if (amount == 0) return;
        reserved -= amount;
        claims[slot] = 0;
        remaining -= Math.clamp(produced, 0, remaining);
        if (success && produced >= amount) {
            preferences[slot] = Math.min(32, preferences[slot] + 1);
        } else {
            failures = Math.min(6, failures + 1);
            retryAt[slot] = now + 200;
            preferences[slot] = Math.max(1, preferences[slot] / 2);
        }
    }

    /** Retire a claim without penalizing an unloaded worker. */
    public void release(int slot, int produced) {
        if (claims[slot] != 0) remaining -= Math.clamp(produced, 0, remaining);
        reserved -= claims[slot];
        claims[slot] = 0;
    }

    public int size() { return claims.length; }

    // A checkpoint has no live leases. Strip their orders in the same registry snapshot.
    public record Snapshot(String item, int left, int failures, int[] preferences, long[] retry) {}

    public Snapshot checkpoint(int[] produced) {
        int left = remaining;
        for (int i = 0; i < claims.length; i++)
            if (claims[i] != 0) left -= Math.clamp(produced[i], 0, left);
        return new Snapshot(item, left, failures, preferences.clone(), retryAt.clone());
    }

    public static TeamGoal restore(Snapshot tag) {
        int[] prefs = tag.preferences();
        long[] retries = tag.retry();
        int left = tag.left();
        if (left <= 0 || left > 2304 || prefs.length < 1 || prefs.length > 8
                || retries.length != prefs.length || tag.item().isBlank()) return null;
        var goal = new TeamGoal(tag.item(), left, prefs.length, null);
        goal.failures = Math.clamp(tag.failures(), 0, 6);
        for (int i = 0; i < prefs.length; i++) {
            goal.preferences[i] = Math.clamp(prefs[i], 1, 32);
            goal.retryAt[i] = retries[i];
        }
        return goal;
    }

    public boolean finished() { return remaining == 0 || (failures >= 6 && reserved == 0); }
    public boolean exhausted() { return failures >= 6; }
    public int remaining() { return remaining; }
}
