package dev.autisnautics.npc.skin;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Keeps skin look-ups slow enough for the services: one at a time and a pause per player, and a cap for all. */
public final class SkinLimits {
    private final long pause;
    private final int perMinute;
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private final Map<UUID, Long> ready = new HashMap<>();
    private final Set<UUID> running = new HashSet<>();

    public SkinLimits(long pauseMillis, int perMinute) {
        this.pause = pauseMillis;
        this.perMinute = perMinute;
    }

    /** @return 0 if the look-up may start now, -1 if one is still running, else the seconds to wait. */
    public synchronized long start(UUID who, long now) {
        if (running.contains(who)) return -1;
        while (!recent.isEmpty() && now - recent.peekFirst() >= 60_000) recent.removeFirst();
        long wait = ready.getOrDefault(who, 0L) - now;
        if (recent.size() >= perMinute) wait = Math.max(wait, 60_000 - (now - recent.peekFirst()));
        if (wait > 0) return (wait + 999) / 1000;
        recent.addLast(now);
        ready.put(who, now + pause);
        running.add(who);
        return 0;
    }

    public synchronized void done(UUID who) {
        running.remove(who);
    }
}
