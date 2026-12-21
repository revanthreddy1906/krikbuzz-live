package com.krikbuzz.live.security;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window rate limiter for fan chat: max 5 messages per 10 seconds per user.
 */
@Service
public class RateLimiterService {

    private static final int MAX_MESSAGES = 5;
    private static final long WINDOW_MS = 10_000L;

    private final ConcurrentHashMap<Long, Deque<Long>> userTimestamps = new ConcurrentHashMap<>();

    public RateLimitResult checkAndConsume(Long userId) {
        long now = Instant.now().toEpochMilli();
        Deque<Long> deque = userTimestamps.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (deque) {
            long cutoff = now - WINDOW_MS;
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.pollFirst();
            }
            if (deque.size() >= MAX_MESSAGES) {
                long oldest = deque.peekFirst();
                long retryAfterMs = Math.max(100L, (oldest + WINDOW_MS) - now);
                int retryAfterSec = (int) Math.ceil(retryAfterMs / 1000.0);
                return new RateLimitResult(false, 0, retryAfterSec);
            }
            deque.addLast(now);
            int remaining = MAX_MESSAGES - deque.size();
            return new RateLimitResult(true, remaining, 0);
        }
    }

    public void resetUser(Long userId) {
        userTimestamps.remove(userId);
    }

    public record RateLimitResult(boolean allowed, int remaining, int retryAfterSeconds) {
    }
}
