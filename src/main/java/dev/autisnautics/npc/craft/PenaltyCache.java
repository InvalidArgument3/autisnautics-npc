package dev.autisnautics.npc.craft;

import dev.autisnautics.npc.craft.RecipeBook.Station;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Short-lived per-bot cache of station and source penalties (in estimated wall-clock seconds)
 * with TTL expiry. Used for closed-loop planning: when execution fails or takes far longer
 * than estimated, the bot records a penalty so the next replan avoids or penalizes the bad choice.
 */
public final class PenaltyCache {
    public static final long DEFAULT_TTL_MS = 60_000L;
    public static final double UNREACHABLE_PENALTY = Double.POSITIVE_INFINITY;

    private record Entry(double penaltySeconds, long expiresAtMs) {
        boolean expired(long nowMs) {
            return nowMs >= expiresAtMs;
        }
    }

    private final LongSupplier clockMs;
    private final Map<Station, Entry> stationPenalties = new ConcurrentHashMap<>();
    private final Map<String, Entry> keyPenalties = new ConcurrentHashMap<>();

    public PenaltyCache() {
        this(System::currentTimeMillis);
    }

    public PenaltyCache(LongSupplier clockMs) {
        this.clockMs = clockMs;
    }

    /** Record a temporary penalty (seconds) for a station kind. */
    public void penalize(Station station, double penaltySeconds, long ttlMs) {
        if (penaltySeconds <= 0 || ttlMs <= 0) return;
        long expires = clockMs.getAsLong() + ttlMs;
        stationPenalties.compute(station, (k, prev) -> {
            if (prev == null || prev.expired(clockMs.getAsLong())) return new Entry(penaltySeconds, expires);
            return new Entry(Math.max(prev.penaltySeconds, penaltySeconds), Math.max(prev.expiresAtMs, expires));
        });
    }

    /** Mark a station kind as temporarily unreachable/skipped. */
    public void markUnreachable(Station station, long ttlMs) {
        penalize(station, UNREACHABLE_PENALTY, ttlMs);
    }

    /** Record a temporary penalty (seconds) for an arbitrary source/position key (e.g. "x,y,z" or block id). */
    public void penalize(String key, double penaltySeconds, long ttlMs) {
        if (key == null || penaltySeconds <= 0 || ttlMs <= 0) return;
        long now = clockMs.getAsLong();
        long expires = now + ttlMs;
        keyPenalties.compute(key, (k, prev) -> {
            if (prev == null || prev.expired(now)) return new Entry(penaltySeconds, expires);
            return new Entry(Math.max(prev.penaltySeconds, penaltySeconds), Math.max(prev.expiresAtMs, expires));
        });
    }

    /** Record that executing a station took longer than estimated; penalizes by the excess seconds. */
    public void recordSlow(Station station, double estimatedSeconds, double actualSeconds, long ttlMs) {
        double excess = actualSeconds - estimatedSeconds;
        if (excess > 1.0) {
            penalize(station, excess, ttlMs);
        }
    }

    /** Current penalty in seconds for a station kind (0 if none or expired). */
    public double penalty(Station station) {
        Entry e = stationPenalties.get(station);
        if (e == null) return 0;
        if (e.expired(clockMs.getAsLong())) {
            stationPenalties.remove(station, e);
            return 0;
        }
        return e.penaltySeconds;
    }

    /** Current penalty in seconds for a source/position key (0 if none or expired). */
    public double penalty(String key) {
        if (key == null) return 0;
        Entry e = keyPenalties.get(key);
        if (e == null) return 0;
        if (e.expired(clockMs.getAsLong())) {
            keyPenalties.remove(key, e);
            return 0;
        }
        return e.penaltySeconds;
    }

    /** True if the station kind is currently marked unreachable. */
    public boolean isSkipped(Station station) {
        return Double.isInfinite(penalty(station));
    }

    /** Snapshot all active (non-expired) station penalties for passing into {@link Planner.Request}. */
    public Map<Station, Double> activeStationPenalties() {
        long now = clockMs.getAsLong();
        Map<Station, Double> out = new EnumMap<>(Station.class);
        stationPenalties.forEach((st, e) -> {
            if (e.expired(now)) {
                stationPenalties.remove(st, e);
            } else {
                out.put(st, e.penaltySeconds);
            }
        });
        return out;
    }

    /** Remove expired entries. */
    public void prune() {
        long now = clockMs.getAsLong();
        stationPenalties.entrySet().removeIf(en -> en.getValue().expired(now));
        keyPenalties.entrySet().removeIf(en -> en.getValue().expired(now));
    }

    public void clear() {
        stationPenalties.clear();
        keyPenalties.clear();
    }
}
