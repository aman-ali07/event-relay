package dev.aman.eventrelay.outbox;

import dev.aman.eventrelay.config.RelayProperties;

public class RetryPolicy {

    private final int maxAttempts;
    private final long baseBackoffMs;
    private final long maxBackoffMs;

    public RetryPolicy(int maxAttempts, long baseBackoffMs, long maxBackoffMs) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        if (baseBackoffMs < 1 || maxBackoffMs < baseBackoffMs) {
            throw new IllegalArgumentException("backoff bounds are invalid");
        }
        this.maxAttempts = maxAttempts;
        this.baseBackoffMs = baseBackoffMs;
        this.maxBackoffMs = maxBackoffMs;
    }

    public static RetryPolicy from(RelayProperties.Outbox outbox) {
        return new RetryPolicy(outbox.getMaxAttempts(), outbox.getBaseBackoffMs(), outbox.getMaxBackoffMs());
    }

    /** Delay after the given failed attempt number (1-based): exponential, capped. */
    public long delayMs(int failedAttempt) {
        if (failedAttempt < 1) {
            throw new IllegalArgumentException("failedAttempt must be >= 1");
        }
        long delay = baseBackoffMs;
        for (int i = 1; i < failedAttempt && delay < maxBackoffMs; i++) {
            delay = delay > maxBackoffMs / 2 ? maxBackoffMs : delay * 2;
        }
        return Math.min(delay, maxBackoffMs);
    }

    public boolean exhausted(int failedAttempt) {
        return failedAttempt >= maxAttempts;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public long getBaseBackoffMs() {
        return baseBackoffMs;
    }

    public long getMaxBackoffMs() {
        return maxBackoffMs;
    }
}
