package com.securepay.payment.service;

import java.time.Duration;

/** Bounded exponential backoff: delay = min(base * 2^(attempt-1), max). Pure, no framework dependencies. */
public record RetryPolicy(int maxAttempts, Duration base, Duration max) {

    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        if (base.isNegative() || base.isZero() || max.compareTo(base) < 0) {
            throw new IllegalArgumentException("need 0 < base <= max");
        }
    }

    /** Delay before the next attempt, given how many attempts have already failed (>= 1). */
    public Duration delayAfter(int failedAttempts) {
        int exponent = Math.max(0, Math.min(failedAttempts - 1, 30));
        long millis = base.toMillis() * (1L << exponent);
        return millis >= max.toMillis() || millis < 0 ? max : Duration.ofMillis(millis);
    }

    public boolean exhausted(int failedAttempts) {
        return failedAttempts >= maxAttempts;
    }
}
