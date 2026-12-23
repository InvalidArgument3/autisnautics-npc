package dev.autisnautics.npc.llm;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The spending limits: tokens per day (reset at midnight by the clock; 0 means unlimited), requests per minute overall
 * and per player (sliding one-minute windows). Acquisition is all-or-nothing: a refused request
 * consumes nothing.
 */
public final class LlmBudget {
    private static final long MINUTE_MS = 60_000;

    private int maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute;
    private final Clock clock;
    private final Deque<Long> global = new ArrayDeque<>();
    private final Map<UUID, Deque<Long>> perPlayer = new HashMap<>();
    private LocalDate tokenDate;
    private int tokensToday;

    public LlmBudget(int maxTokensPerDay, int maxRequestsPerMinute, int perPlayerPerMinute) {
        this(maxTokensPerDay, maxRequestsPerMinute, perPlayerPerMinute, Clock.systemUTC());
    }

    LlmBudget(int maxTokensPerDay, int maxRequestsPerMinute, int perPlayerPerMinute, Clock clock) {
        this.maxTokensPerDay = maxTokensPerDay;
        this.maxRequestsPerMinute = maxRequestsPerMinute;
        this.perPlayerPerMinute = perPlayerPerMinute;
        this.clock = clock;
    }

    /** True when a request from this player may go out now; records it when true. */
    public synchronized boolean tryAcquire(UUID player) {
        rollDay();
        if (maxTokensPerDay > 0 && tokensToday >= maxTokensPerDay) return false;
        long now = clock.millis();
        prune(global, now);
        if (global.size() >= maxRequestsPerMinute) return false;
        Deque<Long> mine = perPlayer.computeIfAbsent(player, p -> new ArrayDeque<>());
        prune(mine, now);
        if (mine.size() >= perPlayerPerMinute) return false;
        global.addLast(now);
        mine.addLast(now);
        return true;
    }

    /** New limits from here on. What was already spent today still counts. */
    synchronized void limits(int maxTokensPerDay, int maxRequestsPerMinute, int perPlayerPerMinute) {
        this.maxTokensPerDay = maxTokensPerDay;
        this.maxRequestsPerMinute = maxRequestsPerMinute;
        this.perPlayerPerMinute = perPlayerPerMinute;
    }

    public synchronized void addTokens(int tokens) {
        rollDay();
        tokensToday += Math.max(0, tokens);
    }

    synchronized int tokensToday() {
        rollDay();
        return tokensToday;
    }

    private void rollDay() {
        LocalDate today = LocalDate.now(clock);
        if (!today.equals(tokenDate)) {
            tokenDate = today;
            tokensToday = 0;
        }
    }

    private static void prune(Deque<Long> times, long now) {
        while (!times.isEmpty() && now - times.peekFirst() >= MINUTE_MS) times.pollFirst();
    }
}
