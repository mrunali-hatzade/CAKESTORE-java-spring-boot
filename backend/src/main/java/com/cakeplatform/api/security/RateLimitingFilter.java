package com.cakeplatform.api.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Proxy-aware, Token-Bucket Rate Limiting Filter.
 * <p>
 * Registered with {@link Order} set to {@code HIGHEST_PRECEDENCE + 10} to ensure execution
 * immediately after Spring's {@code ForwardedHeaderFilter} (which runs at {@code HIGHEST_PRECEDENCE})
 * and before Spring Security filter chains (which run at order -100).
 * <p>
 * Client IP Resolution Strategy:
 * Relies on Spring's {@code ForwardedHeaderFilter} (enabled via {@code server.forward-headers-strategy: framework})
 * to securely parse, validate, and unwrap {@code X-Forwarded-For} / {@code Forwarded} headers from trusted upstream
 * reverse proxies (Azure Container Apps Envoy, Application Gateway, Cloudflare, NGINX).
 * The rate limiter consumes the resolved client address via {@link HttpServletRequest#getRemoteAddr()},
 * with port stripping and length normalization to prevent bucket proliferation.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitingFilter implements Filter {

    // Tier 1: Auth endpoints (10 requests per minute per IP)
    private final Map<String, Bucket> authBuckets = new ConcurrentHashMap<>();

    // Tier 2: Abuse-sensitive public actions (20 requests per minute per IP)
    private final Map<String, Bucket> sensitiveBuckets = new ConcurrentHashMap<>();

    // Tier 3: General storefront browsing (120 requests per minute per IP)
    private final Map<String, Bucket> storefrontBuckets = new ConcurrentHashMap<>();

    private Bucket createBucket(int capacity, Duration refillDuration) {
        Refill refill = Refill.greedy(capacity, refillDuration);
        Bandwidth limit = Bandwidth.classic(capacity, refill);
        return Bucket.builder().addLimit(limit).build();
    }

    /**
     * Resolves the client IP key for rate limiting.
     * When Spring's ForwardedHeaderFilter is active, request.getRemoteAddr() returns
     * the validated client IP extracted from trusted forwarded headers.
     */
    public String getClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return "unknown";
        }
        return sanitizeIpKey(stripPort(remoteAddr));
    }

    /**
     * Strips optional port suffix from IPv4 (e.g. 1.2.3.4:5678) or bracketed IPv6 (e.g. [2001:db8::1]:8080).
     */
    public static String stripPort(String ip) {
        if (ip == null) return null;
        String trimmed = ip.trim();
        // IPv4 with port: 192.168.1.1:8080
        if (trimmed.contains(".") && trimmed.contains(":") && !trimmed.contains("::")) {
            return trimmed.split(":")[0].trim();
        }
        // Bracketed IPv6 with port: [2001:db8::1]:8080
        if (trimmed.startsWith("[") && trimmed.contains("]")) {
            int closeIdx = trimmed.indexOf("]");
            return trimmed.substring(1, closeIdx).trim();
        }
        return trimmed;
    }

    /**
     * Normalizes and bounds the IP string to prevent memory exhaustion in ConcurrentHashMap.
     */
    public static String sanitizeIpKey(String ip) {
        if (ip == null || ip.isBlank()) {
            return "unknown";
        }
        String clean = ip.trim().toLowerCase();
        if (clean.length() > 64) {
            return clean.substring(0, 64);
        }
        return clean;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest httpRequest = (HttpServletRequest) request;
        String uri = httpRequest.getRequestURI();

        // 1. Explicitly exempt server-to-server webhooks, health checks, and static uploads
        if (uri.startsWith("/api/webhooks/") || uri.equals("/api/health") || uri.startsWith("/uploads/")) {
            chain.doFilter(request, response);
            return;
        }

        // 2. Auth Endpoints: Strict 10 req/min (includes customer guest OTP request & verification)
        if (uri.startsWith("/api/auth/") || (uri.startsWith("/api/customer/storefront/tracking/") && !uri.contains("/orders"))) {
            String ip = getClientIp(httpRequest);
            Bucket bucket = authBuckets.computeIfAbsent(ip, k -> createBucket(10, Duration.ofMinutes(1)));
            if (!bucket.tryConsume(1)) {
                sendRateLimitResponse((HttpServletResponse) response);
                return;
            }
        }
        // 3. Sensitive Public Endpoints: 20 req/min (coupons, payment verification, order checkout, enquiries)
        else if (isSensitiveEndpoint(uri)) {
            String ip = getClientIp(httpRequest);
            Bucket bucket = sensitiveBuckets.computeIfAbsent(ip, k -> createBucket(20, Duration.ofMinutes(1)));
            if (!bucket.tryConsume(1)) {
                sendRateLimitResponse((HttpServletResponse) response);
                return;
            }
        }
        // 4. Storefront General Browsing: Generous 120 req/min
        else if (uri.startsWith("/api/storefront/") || uri.startsWith("/api/customer/storefront/")) {
            String ip = getClientIp(httpRequest);
            Bucket bucket = storefrontBuckets.computeIfAbsent(ip, k -> createBucket(120, Duration.ofMinutes(1)));
            if (!bucket.tryConsume(1)) {
                sendRateLimitResponse((HttpServletResponse) response);
                return;
            }
        }

        chain.doFilter(request, response);
    }

    private boolean isSensitiveEndpoint(String uri) {
        return uri.contains("/verify-payment")
                || uri.contains("/create-payment-order")
                || uri.contains("/coupons/validate")
                || uri.contains("/quote")
                || uri.endsWith("/enquiry")
                || uri.startsWith("/api/contact/enquiries")
                || uri.startsWith("/api/owner/feedback")
                || uri.startsWith("/api/owner/media/upload")
                || isGuestOrderTrackingEndpoint(uri);
    }

    private boolean isGuestOrderTrackingEndpoint(String uri) {
        return (uri.startsWith("/api/storefront/shops/orders/") || uri.startsWith("/api/customer/storefront/orders/"))
                && uri.contains("ORD-");
    }

    private void sendRateLimitResponse(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", "60");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"Too Many Requests\",\"message\":\"Rate limit exceeded. Please try again later.\",\"retryAfter\":60}");
    }
}
