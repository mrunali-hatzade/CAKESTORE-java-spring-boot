package com.cakeplatform.api.security.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Redis-backed distributed Bucket4j rate limiter using atomic CAS/Lua execution
 * via LettuceBasedProxyManager. Applies explicit fail-closed or fail-open behaviour
 * on Redis outages without flooding logs.
 */
@Slf4j
public class RedisRateLimitBackend implements RateLimitBackend {

    private static final long ERROR_LOG_THROTTLE_MS = 30_000L;

    private final ProxyManager<String> proxyManager;
    private final AtomicLong lastErrorLogMs = new AtomicLong(0);

    public RedisRateLimitBackend(ProxyManager<String> proxyManager) {
        this.proxyManager = proxyManager;
    }

    @Override
    public RateLimitDecision tryConsume(String key, RateLimitPolicyType policy, int capacity, Duration window, boolean failClosed) {
        try {
            BucketConfiguration config = BucketConfiguration.builder()
                    .addLimit(Bandwidth.builder()
                            .capacity(capacity)
                            .refillGreedy(capacity, window)
                            .build())
                    .build();

            Bucket bucket = proxyManager.builder().build(key, () -> config);
            
            ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
            if (probe.isConsumed()) {
                return RateLimitDecision.allow(probe.getRemainingTokens());
            }
            return RateLimitDecision.reject(window.toSeconds());
        } catch (RuntimeException ex) {
            logThrottledError(policy, failClosed, ex);
            if (failClosed) {
                return RateLimitDecision.unavailable(30L);
            }
            return RateLimitDecision.allow(-1L);
        }
    }

    private void logThrottledError(RateLimitPolicyType policy, boolean failClosed, RuntimeException ex) {
        long now = System.currentTimeMillis();
        long prev = lastErrorLogMs.get();
        if (now - prev >= ERROR_LOG_THROTTLE_MS && lastErrorLogMs.compareAndSet(prev, now)) {
            log.error("Redis rate-limit backend error for policy={} (strategy={}): {}",
                    policy.getKeyName(),
                    failClosed ? "fail-closed" : "fail-open",
                    ex.getMessage());
        }
    }

    @Override
    public void reset() {
        // Distributed Redis keys expire automatically via Bucket4j ExpirationAfterWriteStrategy.
    }

    @Override
    public boolean isDistributed() {
        return true;
    }
}
