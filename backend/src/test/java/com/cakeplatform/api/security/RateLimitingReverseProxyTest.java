package com.cakeplatform.api.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.ForwardedHeaderFilter;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

public class RateLimitingReverseProxyTest {

    private RateLimitingFilter rateLimitingFilter;
    private ForwardedHeaderFilter forwardedHeaderFilter;

    @BeforeEach
    void setUp() {
        rateLimitingFilter = new RateLimitingFilter();
        forwardedHeaderFilter = new ForwardedHeaderFilter();
    }

    private MockHttpServletResponse executeFilterChain(MockHttpServletRequest request) throws ServletException, IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();

        // Simulate Spring's filter chain: ForwardedHeaderFilter (HIGHEST_PRECEDENCE) -> RateLimitingFilter (HIGHEST_PRECEDENCE + 10)
        FilterChain chain = new FilterChain() {
            @Override
            public void doFilter(ServletRequest req, ServletResponse res) throws IOException, ServletException {
                rateLimitingFilter.doFilter(req, res, new MockFilterChain());
            }
        };

        forwardedHeaderFilter.doFilter(request, response, chain);
        return response;
    }

    @Test
    @DisplayName("1. Direct request without proxy header resolves the underlying connection remote address")
    void testDirectRequest_UsesRemoteAddress() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setRemoteAddr("192.168.1.50");

        MockHttpServletResponse res = executeFilterChain(request);
        assertEquals(200, res.getStatus());
        assertEquals("192.168.1.50", rateLimitingFilter.getClientIp(request));
    }

    @Test
    @DisplayName("2. Request passing through configured ForwardedHeaderFilter resolves expected client IP from X-Forwarded-For")
    void testForwardedRequest_ResolvesClientIp() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setRemoteAddr("10.0.0.1"); // Reverse proxy internal address
        request.addHeader("X-Forwarded-For", "203.0.113.195");

        AtomicReference<String> capturedIp = new AtomicReference<>();
        forwardedHeaderFilter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            capturedIp.set(rateLimitingFilter.getClientIp((HttpServletRequest) req));
        });

        assertEquals("203.0.113.195", capturedIp.get(), "ForwardedHeaderFilter must extract true client IP from X-Forwarded-For");
    }

    @Test
    @DisplayName("3. Multi-proxy chain in X-Forwarded-For resolves the originating client IP")
    void testMultiProxyChain_ResolvesOriginClientIp() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setRemoteAddr("10.0.0.1"); // Immediate upstream reverse proxy
        request.addHeader("X-Forwarded-For", "198.51.100.42, 172.16.0.5");

        AtomicReference<String> capturedIp = new AtomicReference<>();
        forwardedHeaderFilter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            capturedIp.set(rateLimitingFilter.getClientIp((HttpServletRequest) req));
        });

        assertEquals("198.51.100.42", capturedIp.get(), "Must resolve the first (originating) client IP in proxy chain");
    }

    @Test
    @DisplayName("4. Distinct client IPs behind reverse proxy do NOT share rate limit buckets")
    void testDistinctClientsBehindProxy_DoNotShareBuckets() throws Exception {
        String clientA_Ip = "203.0.113.10";
        String clientB_Ip = "203.0.113.20";

        // Client A makes 10 requests (reaches auth endpoint capacity)
        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest reqA = new MockHttpServletRequest("POST", "/api/auth/login");
            reqA.setRemoteAddr("10.0.0.1"); // Same reverse proxy IP
            reqA.addHeader("X-Forwarded-For", clientA_Ip);
            MockHttpServletResponse resA = executeFilterChain(reqA);
            assertEquals(200, resA.getStatus(), "Client A request " + (i + 1) + " should succeed");
        }

        // Client A 11th request is blocked with HTTP 429
        MockHttpServletRequest reqA11 = new MockHttpServletRequest("POST", "/api/auth/login");
        reqA11.setRemoteAddr("10.0.0.1");
        reqA11.addHeader("X-Forwarded-For", clientA_Ip);
        MockHttpServletResponse resA11 = executeFilterChain(reqA11);
        assertEquals(429, resA11.getStatus(), "Client A should be rate-limited at 10 req/min");

        // Client B behind the SAME reverse proxy makes request 1 -> MUST SUCCEED (separate bucket)
        MockHttpServletRequest reqB = new MockHttpServletRequest("POST", "/api/auth/login");
        reqB.setRemoteAddr("10.0.0.1"); // Same reverse proxy IP!
        reqB.addHeader("X-Forwarded-For", clientB_Ip);
        MockHttpServletResponse resB = executeFilterChain(reqB);
        assertEquals(200, resB.getStatus(), "Client B must not be affected by Client A's rate-limiting");
    }

    @Test
    @DisplayName("5. Authentication rate limit (10 req/min) enforced per forwarded client IP")
    void testRateLimitEnforcedPerForwardedIp() throws Exception {
        String clientIp = "198.51.100.99";

        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setRemoteAddr("10.0.0.1");
            req.addHeader("X-Forwarded-For", clientIp);
            MockHttpServletResponse res = executeFilterChain(req);
            assertEquals(200, res.getStatus());
        }

        // 11th request
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
        req.setRemoteAddr("10.0.0.1");
        req.addHeader("X-Forwarded-For", clientIp);
        MockHttpServletResponse res = executeFilterChain(req);
        assertEquals(429, res.getStatus());
        assertEquals("60", res.getHeader("Retry-After"));
    }

    @Test
    @DisplayName("6. Customer OTP request endpoint enforces 10 req/min per forwarded client IP behind proxy")
    void testCustomerOtpEndpoint_RateLimitedPerForwardedClientIp() throws Exception {
        String clientIp1 = "203.0.113.88";
        String clientIp2 = "203.0.113.99";

        // Client 1 sends 10 OTP requests to /api/customer/storefront/tracking/request-otp (passes)
        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/customer/storefront/tracking/request-otp");
            req.setRemoteAddr("10.0.0.1");
            req.addHeader("X-Forwarded-For", clientIp1);
            MockHttpServletResponse res = executeFilterChain(req);
            assertEquals(200, res.getStatus(), "OTP request " + (i + 1) + " for Client 1 must pass");
        }

        // Client 1 sends 11th OTP request -> 429 Too Many Requests
        MockHttpServletRequest req11 = new MockHttpServletRequest("POST", "/api/customer/storefront/tracking/request-otp");
        req11.setRemoteAddr("10.0.0.1");
        req11.addHeader("X-Forwarded-For", clientIp1);
        MockHttpServletResponse res11 = executeFilterChain(req11);
        assertEquals(429, res11.getStatus(), "11th OTP request for Client 1 must be rate limited");
        assertTrue(res11.getContentAsString().contains("Rate limit exceeded"));

        // Client 2 sends 1st OTP request behind the same proxy -> MUST PASS (isolated bucket)
        MockHttpServletRequest reqClient2 = new MockHttpServletRequest("POST", "/api/customer/storefront/tracking/request-otp");
        reqClient2.setRemoteAddr("10.0.0.1");
        reqClient2.addHeader("X-Forwarded-For", clientIp2);
        MockHttpServletResponse resClient2 = executeFilterChain(reqClient2);
        assertEquals(200, resClient2.getStatus(), "Client 2 must have an independent rate limit bucket");
    }

    @Test
    @DisplayName("7. Ephemeral port numbers are stripped to prevent bucket proliferation across TCP connections")
    void testStripPort_RemovesPortFromIpv4AndIpv6() {
        assertEquals("192.168.1.1", RateLimitingFilter.stripPort("192.168.1.1:8080"));
        assertEquals("192.168.1.1", RateLimitingFilter.stripPort("192.168.1.1"));
        assertEquals("2001:db8::1", RateLimitingFilter.stripPort("[2001:db8::1]:8080"));
        assertEquals("2001:db8::1", RateLimitingFilter.stripPort("2001:db8::1"));
        assertNull(RateLimitingFilter.stripPort(null));
    }

    @Test
    @DisplayName("8. Sanitize IP key bounds string length and normalizes casing to prevent map pollution")
    void testSanitizeIpKey() {
        assertEquals("unknown", RateLimitingFilter.sanitizeIpKey(null));
        assertEquals("unknown", RateLimitingFilter.sanitizeIpKey(""));
        assertEquals("192.168.1.1", RateLimitingFilter.sanitizeIpKey("  192.168.1.1  "));
        assertEquals("2001:db8::1", RateLimitingFilter.sanitizeIpKey("2001:DB8::1"));

        String veryLongIp = "a".repeat(100);
        assertEquals(64, RateLimitingFilter.sanitizeIpKey(veryLongIp).length());
    }

    @Test
    @DisplayName("9. RateLimitingFilter has explicit @Order annotation ensuring precedence before Spring Security")
    void testFilterOrderAnnotation() {
        Order order = RateLimitingFilter.class.getAnnotation(Order.class);
        assertNotNull(order, "RateLimitingFilter must have @Order annotation");
        assertTrue(order.value() < -100,
                "RateLimitingFilter order (" + order.value() + ") must run before Spring Security (-100)");
        assertTrue(order.value() > Ordered.HIGHEST_PRECEDENCE,
                "RateLimitingFilter order (" + order.value() + ") must run after ForwardedHeaderFilter (HIGHEST_PRECEDENCE)");
    }
}
