package com.cakeplatform.api.security.ratelimit;

import java.time.Duration;

public interface RateLimitBackend {
    RateLimitDecision tryConsume(String key, RateLimitPolicyType policy, int capacity, Duration window, boolean failClosed);

    void reset();

    boolean isDistributed();
}
