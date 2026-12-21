package dev.autisnautics.npc.ai;

import java.util.HashMap;
import java.util.UUID;
import java.util.function.LongSupplier;

/** One per server. Only the server thread judges candidates and renews leases. */
public final class BlockClaims {
    private record Key(Object dimension, long pos) {}
    private record Lease(UUID owner, long until) {}
    private final HashMap<Key, Lease> leases = new HashMap<>();
    private final LongSupplier clock;
    private long cleanup;

    public BlockClaims(LongSupplier clock) {
        this.clock = clock;
    }

    boolean isClaimedByOther(UUID bot, Object dimension, long pos) {
        Lease lease = leases.get(new Key(dimension, pos));
        return lease != null && lease.until > clock.getAsLong() && !lease.owner.equals(bot);
    }

    boolean claim(UUID bot, Object dimension, long pos, int ttl) {
        long now = clock.getAsLong();
        if (now >= cleanup) {
            leases.values().removeIf(l -> l.until <= now);
            cleanup = now + 200;
        }
        if (isClaimedByOther(bot, dimension, pos)) return false;
        leases.put(new Key(dimension, pos), new Lease(bot, now + ttl));
        return true;
    }

    void release(UUID bot, Object dimension, long pos) {
        leases.computeIfPresent(new Key(dimension, pos), (k, l) -> l.owner.equals(bot) ? null : l);
    }

    public void releaseAll(UUID bot) {
        leases.values().removeIf(l -> l.owner.equals(bot));
    }
}
