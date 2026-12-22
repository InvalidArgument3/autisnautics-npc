package dev.autisnautics.npc.ai;

/** Server-thread team goal. A slot may hold one batch until it reports a result. */
public final class TeamGoal {
    public interface Strategy { int preferredBatch(String item); }

    public final String item;
    private final int[] claims, preferences;
    private int remaining, reserved, failures;
    private final long[] retryAt;
    private final int[] cargo;
    private int courier = -1, missed;
    private Destination destination;

    /** Server-selected coordinates never come from the model. */
    public record Destination(String dimension, long pos) {}
    public TeamGoal deliverTo(Destination target) {
        destination = target;
        return this;
    }
    public Destination destination() { return destination; }
    public int cargo(int slot) { return cargo[slot]; }
    public int missed() { return missed; }

    // Serialize visits to the same port. Never credit a delivery until the hauler confirms it.
    boolean beginDelivery(int slot) {
        if (cargo[slot] == 0 || courier != -1) return false;
        courier = slot;
        return true;
    }

    void delivered(int slot, int moved) {
        if (courier != slot) return;
        cargo[slot] -= Math.clamp(moved, 0, cargo[slot]);
        courier = -1;
    }

    public void abandon(int slot) {
        missed += cargo[slot];
        cargo[slot] = 0;
        if (courier == slot) courier = -1;
    }

    private void credit(int slot, int produced) {
        int gain = Math.clamp(produced, 0, remaining);
        remaining -= gain;
        if (destination != null) cargo[slot] += gain;
    }

    public TeamGoal(String item, int count, int workers, Strategy strategy) {
        if (workers < 1 || workers > 8 || count < 1 || count > 2304)
            throw new IllegalArgumentException();
        this.item = item;
        remaining = count;
        retryAt = new long[workers];
        claims = new int[workers];
        cargo = new int[workers];
        preferences = new int[workers];
        int hint = strategy == null ? 8 : strategy.preferredBatch(item);
        java.util.Arrays.fill(preferences, hint >= 1 && hint <= 32 ? hint : 8);
    }

    public int claim(int slot, long now) {
        return claim(slot, now, 1);
    }

    int claim(int slot, long now, int yield) {
        if (cargo[slot] > 0 || exhausted() || finished() || claims[slot] != 0 || now < retryAt[slot]) return 0;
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
        credit(slot, produced);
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
        if (courier == slot) delivered(slot, produced);
        else if (claims[slot] != 0) credit(slot, produced);
        reserved -= claims[slot];
        claims[slot] = 0;
    }

    public int size() { return claims.length; }

    // A checkpoint has no live leases. Strip their orders in the same registry snapshot.
    public record Snapshot(String item, int left, int failures, int[] preferences, long[] retry, Destination destination, int[] cargo, int missed) {}

    public Snapshot checkpoint(int[] produced) {
        int left = remaining;
        var pending = cargo.clone();
        for (int i = 0; i < claims.length; i++) {
            if (i == courier) pending[i] -= Math.clamp(produced[i], 0, pending[i]);
            if (claims[i] == 0) continue;
            int gain = Math.clamp(produced[i], 0, left);
            left -= gain;
            if (destination != null) pending[i] += gain;
        }
        return new Snapshot(item, left, failures, preferences.clone(), retryAt.clone(), destination, pending, missed);
    }

    public static TeamGoal restore(Snapshot tag) {
        int[] prefs = tag.preferences();
        long[] retries = tag.retry();
        int left = tag.left();
        if (left < 0 || left > 2304 || prefs.length < 1 || prefs.length > 8
                || retries.length != prefs.length || tag.item().isBlank()) return null;
        var goal = new TeamGoal(tag.item(), Math.max(1,left), prefs.length, null);
        goal.remaining = left;
        goal.destination = tag.destination();
        goal.missed = Math.clamp(tag.missed(),0,2304);
        if (goal.destination != null && tag.cargo().length == prefs.length)
            for (int i=0;i<prefs.length;i++) goal.cargo[i]=Math.clamp(tag.cargo()[i],0,2304);
        if (left == 0 && goal.finished()) return null;
        goal.failures = Math.clamp(tag.failures(), 0, 6);
        for (int i = 0; i < prefs.length; i++) {
            goal.preferences[i] = Math.clamp(prefs[i], 1, 32);
            goal.retryAt[i] = retries[i];
        }
        return goal;
    }

    public boolean finished() {
        if (reserved != 0 || (remaining != 0 && !exhausted())) return false;
        for (int n : cargo) if (n > 0) return false;
        return true;
    }
    public boolean exhausted() { return failures >= 6; }
    public int remaining() { return remaining; }
}
