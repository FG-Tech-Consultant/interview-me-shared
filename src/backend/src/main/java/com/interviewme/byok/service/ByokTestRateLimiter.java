package com.interviewme.byok.service;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-user soft (10/h) + hard (30/day) rate limit on the BYOK
 * test-connection endpoint. Soft limit returns 429 to discourage UI spam
 * (sticky-button bug etc.); hard limit blocks for the day.
 *
 * <p>In-memory only — rate-limit state is acceptably lossy across process
 * restarts (a restart would only let a user retry the test a bit sooner,
 * not bypass the daily cap meaningfully). Sized for low cardinality
 * (only authenticated users hitting BYOK settings).
 */
@Component
public class ByokTestRateLimiter {

    static final int SOFT_LIMIT_PER_HOUR = 10;
    static final int HARD_LIMIT_PER_DAY = 30;

    private final Map<Long, Deque<Instant>> hits = new ConcurrentHashMap<>();

    public enum Decision { ALLOW, SOFT_LIMIT, HARD_LIMIT }

    public synchronized Decision check(Long userId) {
        Instant now = Instant.now();
        Deque<Instant> queue = hits.computeIfAbsent(userId, k -> new ArrayDeque<>());

        // Drop stale entries (>24h old)
        Instant dayAgo = now.minus(Duration.ofDays(1));
        Iterator<Instant> it = queue.iterator();
        while (it.hasNext()) {
            if (it.next().isBefore(dayAgo)) it.remove();
        }

        long hourCount = queue.stream()
            .filter(t -> t.isAfter(now.minus(Duration.ofHours(1))))
            .count();
        long dayCount = queue.size();

        if (dayCount >= HARD_LIMIT_PER_DAY) return Decision.HARD_LIMIT;
        if (hourCount >= SOFT_LIMIT_PER_HOUR) return Decision.SOFT_LIMIT;

        queue.addLast(now);
        return Decision.ALLOW;
    }

    /** Test-only: clear state for a user. */
    public void reset(Long userId) {
        hits.remove(userId);
    }
}
