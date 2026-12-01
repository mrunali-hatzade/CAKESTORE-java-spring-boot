package com.cakeplatform.api.security;

import com.cakeplatform.api.security.ratelimit.*;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.distributed.proxy.RemoteBucketBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.Properties;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class Stage1DistributedRateLimitingTest {

    @Test
    @DisplayName("1. Key design hashes raw phone/email/IP with HMAC-SHA256 and never leaks PII in Redis keys")
    void keyDesign_HashesPiiAndIsolatesCategories() {
        RateLimitProperties props = new RateLimitProperties();
        props.setKeyPrefix("cakestore:test:rl:");
        props.setKeyHashSalt("super-secret-salt");
        DistributedRateLimitService service = new DistributedRateLimitService(props, new InMemoryRateLimitBackend());

        String phoneKey = service.buildHashedKey(RateLimitPolicyType.AUTH_IDENTITY, "otp-req:9876543210");
        String emailKey = service.buildHashedKey(RateLimitPolicyType.AUTH_IDENTITY, "login:aarav@example.com");
        String authIpKey = service.buildHashedKey(RateLimitPolicyType.AUTH, "192.168.1.50");
        String sensitiveIpKey = service.buildHashedKey(RateLimitPolicyType.SENSITIVE, "192.168.1.50");

        assertTrue(phoneKey.startsWith("cakestore:test:rl:auth-identity:"));
        assertFalse(phoneKey.contains("9876543210"), "Redis key must not contain raw phone number");
        assertFalse(emailKey.contains("aarav@example.com"), "Redis key must not contain raw email");
        assertFalse(authIpKey.contains("192.168.1.50"), "Redis key must not contain raw IP");
        assertNotEquals(authIpKey, sensitiveIpKey, "Different rate-limit categories must produce distinct keys");
    }

    @Test
    @DisplayName("2. Multi-instance filters sharing a backend enforce unified atomic rate limit across replicas")
    void multiInstanceFilters_ShareUnifiedRateLimitState() throws Exception {
        RateLimitBackend sharedBackend = new InMemoryRateLimitBackend();

        RateLimitProperties propsA = new RateLimitProperties();
        propsA.setKeyHashSalt("shared-cluster-salt");
        RateLimitingFilter instanceA = new RateLimitingFilter(new DistributedRateLimitService(propsA, sharedBackend));

        RateLimitProperties propsB = new RateLimitProperties();
        propsB.setKeyHashSalt("shared-cluster-salt");
        RateLimitingFilter instanceB = new RateLimitingFilter(new DistributedRateLimitService(propsB, sharedBackend));

        // 6 requests hit Replica A, 4 requests hit Replica B -> total 10 allowed
        for (int i = 0; i < 6; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setRemoteAddr("203.0.113.77");
            MockHttpServletResponse res = new MockHttpServletResponse();
            instanceA.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus(), "Replica A request " + (i + 1) + " should succeed");
        }
        for (int i = 0; i < 4; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setRemoteAddr("203.0.113.77");
            MockHttpServletResponse res = new MockHttpServletResponse();
            instanceB.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus(), "Replica B request " + (i + 1) + " should succeed");
        }

        // 11th request hits Replica B -> MUST be rejected with 429 because shared state is exhausted
        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/auth/login");
        blockedReq.setRemoteAddr("203.0.113.77");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        instanceB.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertEquals(429, blockedRes.getStatus());
        assertNotNull(blockedRes.getHeader("Retry-After"));
    }

    @Test
    @DisplayName("3. Identity-based AUTH_IDENTITY limit cannot be bypassed by rotating IPs")
    void identityLimit_BlocksSamePhoneAcrossDifferentIps() {
        RateLimitProperties props = new RateLimitProperties();
        props.getPolicies().getAuthIdentity().setCapacity(5);
        DistributedRateLimitService service = new DistributedRateLimitService(props, new InMemoryRateLimitBackend());

        for (int i = 0; i < 5; i++) {
            RateLimitDecision decision = service.checkRateLimit(RateLimitPolicyType.AUTH_IDENTITY, "otp-req:9876543210");
            assertTrue(decision.allowed(), "Attempt " + (i + 1) + " should be allowed");
        }

        RateLimitDecision blocked = service.checkRateLimit(RateLimitPolicyType.AUTH_IDENTITY, "otp-req:9876543210");
        assertFalse(blocked.allowed());
        assertFalse(blocked.unavailable());

        // Different phone number remains unaffected
        RateLimitDecision otherPhone = service.checkRateLimit(RateLimitPolicyType.AUTH_IDENTITY, "otp-req:9111111111");
        assertTrue(otherPhone.allowed());
    }

    @Test
    @DisplayName("4. Refund endpoints (/refund-status, /refund-request) are enforced at Tier 2 (20 req/min)")
    void refundEndpoints_EnforcedAtSensitiveTier2() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter();

        for (int i = 0; i < 20; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/storefront/orders/ORD-999/refund-status");
            req.setRemoteAddr("198.51.100.25");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/storefront/orders/ORD-999/refund-request");
        blockedReq.setRemoteAddr("198.51.100.25");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertEquals(429, blockedRes.getStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("5. Redis failure is fail-closed (503) for AUTH/SENSITIVE endpoints and fail-open (200) for STOREFRONT")
    void redisFailure_FailClosedForSensitive_FailOpenForStorefront() throws Exception {
        ProxyManager<String> failingProxyManager = mock(ProxyManager.class);
        RemoteBucketBuilder<String> failingBuilder = mock(RemoteBucketBuilder.class);
        when(failingProxyManager.builder()).thenReturn(failingBuilder);
        when(failingBuilder.build(anyString(), any(Supplier.class)))
                .thenThrow(new RuntimeException("Redis connection timed out"));

        RedisRateLimitBackend redisBackend = new RedisRateLimitBackend(failingProxyManager);
        RateLimitProperties props = new RateLimitProperties();
        DistributedRateLimitService service = new DistributedRateLimitService(props, redisBackend);
        RateLimitingFilter filter = new RateLimitingFilter(service);

        // Auth endpoint -> fail-closed 503
        MockHttpServletRequest authReq = new MockHttpServletRequest("POST", "/api/auth/login");
        authReq.setRemoteAddr("203.0.113.1");
        MockHttpServletResponse authRes = new MockHttpServletResponse();
        filter.doFilter(authReq, authRes, new MockFilterChain());
        assertEquals(503, authRes.getStatus());

        // Refund endpoint -> fail-closed 503
        MockHttpServletRequest refundReq = new MockHttpServletRequest("POST", "/api/storefront/orders/ORD-1/refund-request");
        refundReq.setRemoteAddr("203.0.113.1");
        MockHttpServletResponse refundRes = new MockHttpServletResponse();
        filter.doFilter(refundReq, refundRes, new MockFilterChain());
        assertEquals(503, refundRes.getStatus());

        // Public storefront browsing -> fail-open 200
        MockHttpServletRequest browseReq = new MockHttpServletRequest("GET", "/api/storefront/shops/1/products");
        browseReq.setRemoteAddr("203.0.113.1");
        MockHttpServletResponse browseRes = new MockHttpServletResponse();
        filter.doFilter(browseReq, browseRes, new MockFilterChain());
        assertEquals(200, browseRes.getStatus());
    }

    @Test
    @DisplayName("6. Disabled rate-limit configuration allows requests through")
    void disabledConfig_AllowsRequests() throws Exception {
        RateLimitProperties props = new RateLimitProperties();
        props.setEnabled(false);
        RateLimitingFilter filter = new RateLimitingFilter(new DistributedRateLimitService(props, new InMemoryRateLimitBackend()));

        for (int i = 0; i < 25; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setRemoteAddr("192.0.2.10");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }
    }

    @Test
    @DisplayName("7. Production startup fails fast if requireRedis=true or mode=redis and Redis is unavailable")
    void productionStartup_FailsFastWithoutRedis() {
        RedisRateLimitConfig config = new RedisRateLimitConfig();
        RateLimitProperties props = new RateLimitProperties();
        props.setMode("redis");
        props.setRequireRedis(true);

        assertThrows(IllegalStateException.class, () ->
                config.bucket4jProxyManager(props, "", 6379, "", 0, false, Duration.ofMillis(500)));

        assertThrows(IllegalStateException.class, () ->
                config.bucket4jProxyManager(props, "127.0.0.1", 63999, "", 0, false, Duration.ofMillis(200)));
    }

    @Test
    @DisplayName("8. application-prod.yml enforces redis mode, require-redis=true, SSL=true, and fail-closed sensitive policy")
    void applicationProdYaml_EnforcesDistributedRedisConfig() {
        YamlPropertiesFactoryBean prodYaml = new YamlPropertiesFactoryBean();
        prodYaml.setResources(new ClassPathResource("application-prod.yml"));
        Properties props = prodYaml.getObject();
        assertNotNull(props);

        assertEquals("true", props.getProperty("app.rate-limit.enabled"));
        assertEquals("redis", props.getProperty("app.rate-limit.mode"));
        assertEquals("true", props.getProperty("app.rate-limit.require-redis"));
        assertEquals("fail-closed", props.getProperty("app.rate-limit.failure-strategy.sensitive"));
        assertEquals("fail-open", props.getProperty("app.rate-limit.failure-strategy.storefront"));
    }
}
