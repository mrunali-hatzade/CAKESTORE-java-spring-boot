package com.cakeplatform.api.security.ratelimit;

import io.github.bucket4j.distributed.proxy.ProxyManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * Central distributed rate-limiting service supporting Redis (Bucket4j ProxyManager)
 * and in-memory fallback for local/unit-test execution.
 * All rate-limit keys are HMAC-SHA256 hashed to prevent storing raw PII in Redis.
 */
@Service
@Slf4j
public class DistributedRateLimitService {

    private final RateLimitProperties properties;
    private final RateLimitBackend backend;

    @Autowired
    public DistributedRateLimitService(
            RateLimitProperties properties,
            ObjectProvider<ProxyManager<String>> proxyManagerProvider
    ) {
        this.properties = properties;
        ProxyManager<String> proxyManager = proxyManagerProvider != null ? proxyManagerProvider.getIfAvailable() : null;

        if ("in-memory".equalsIgnoreCase(properties.getMode())) {
            this.backend = new InMemoryRateLimitBackend();
        } else if (proxyManager != null) {
            this.backend = new RedisRateLimitBackend(proxyManager);
        } else if (properties.isRequireRedis() || "redis".equalsIgnoreCase(properties.getMode())) {
            throw new IllegalStateException("Distributed Redis rate limiting is required but ProxyManager is unavailable.");
        } else {
            this.backend = new InMemoryRateLimitBackend();
        }

        log.info("Initialized DistributedRateLimitService with backend={} (mode={}, enabled={})",
                this.backend.getClass().getSimpleName(), properties.getMode(), properties.isEnabled());
    }

    /**
     * Explicit constructor for unit tests and multi-instance simulation tests.
     */
    public DistributedRateLimitService(RateLimitProperties properties, RateLimitBackend backend) {
        this.properties = properties != null ? properties : new RateLimitProperties();
        this.backend = backend != null ? backend : new InMemoryRateLimitBackend();
    }

    public static DistributedRateLimitService inMemoryDefault() {
        return new DistributedRateLimitService(new RateLimitProperties(), new InMemoryRateLimitBackend());
    }

    public RateLimitDecision checkRateLimit(RateLimitPolicyType policy, String rawDimension) {
        if (!properties.isEnabled()) {
            return RateLimitDecision.allow(-1L);
        }
        RateLimitProperties.PolicyConfig cfg = properties.getPolicy(policy);
        String hashedKey = buildHashedKey(policy, rawDimension);
        boolean failClosed = properties.isFailClosed(policy);
        return backend.tryConsume(
                hashedKey,
                policy,
                cfg.getCapacity(),
                Duration.ofSeconds(cfg.getWindowSeconds()),
                failClosed
        );
    }

    public String buildHashedKey(RateLimitPolicyType policy, String rawDimension) {
        String normalized = normalizeDimension(rawDimension);
        String digest = hmacSha256Short(properties.getKeyHashSalt(), policy.getKeyName() + ":" + normalized);
        return properties.getKeyPrefix() + policy.getKeyName() + ":" + digest;
    }

    public void resetForTesting() {
        backend.reset();
    }

    public boolean isDistributedActive() {
        return backend.isDistributed();
    }

    private static String normalizeDimension(String raw) {
        if (raw == null || raw.isBlank()) {
            return "unknown";
        }
        String trimmed = raw.trim().toLowerCase();
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
    }

    private static String hmacSha256Short(String salt, String value) {
        try {
            String effectiveSalt = (salt != null && !salt.isBlank()) ? salt : "cakestore-rl-default";
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(effectiveSalt.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] rawHmac = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(rawHmac);
            return encoded.length() > 24 ? encoded.substring(0, 24) : encoded;
        } catch (Exception ex) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
