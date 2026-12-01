package com.cakeplatform.api.security.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * In-memory Bucket4j backend used for local unit tests and explicit in-memory mode.
 * Not suitable for multi-replica production deployments.
 */
public class InMemoryRateLimitBackend implements RateLimitBackend {

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    @Override
    public RateLimitDecision tryConsume(String key, RateLimitPolicyType policy, int capacity, Duration window, boolean failClosed) {
        Bucket bucket = buckets.computeIfAbsent(key, k -> createBucket(capacity, window));
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return RateLimitDecision.allow(probe.getRemainingTokens());
        }
        return RateLimitDecision.reject(window.toSeconds());
    }

    private Bucket createBucket(int capacity, Duration window) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(capacity)
                .refillGreedy(capacity, window)
                .build();
        return Bucket.builder().addLimit(limit).build();
    }

    @Override
    public void reset() {
        buckets.clear();
    }

    @Override
    public boolean isDistributed() {
        return false;
    }
}
