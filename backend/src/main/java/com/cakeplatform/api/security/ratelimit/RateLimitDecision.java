package com.cakeplatform.api.security.ratelimit;

public record RateLimitDecision(
        boolean allowed,
        boolean unavailable,
        long remainingTokens,
        long retryAfterSeconds
) {
    public static RateLimitDecision allow(long remainingTokens) {
        return new RateLimitDecision(true, false, remainingTokens, 0);
    }

    public static RateLimitDecision reject(long retryAfterSeconds) {
        return new RateLimitDecision(false, false, 0, Math.max(1, retryAfterSeconds));
    }

    public static RateLimitDecision unavailable(long retryAfterSeconds) {
        return new RateLimitDecision(false, true, 0, Math.max(1, retryAfterSeconds));
    }
}
