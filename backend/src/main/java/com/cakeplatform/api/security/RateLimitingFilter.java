package com.cakeplatform.api.security;

import com.cakeplatform.api.security.ratelimit.DistributedRateLimitService;
import com.cakeplatform.api.security.ratelimit.RateLimitDecision;
import com.cakeplatform.api.security.ratelimit.RateLimitPolicyType;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Proxy-aware, Distributed Token-Bucket Rate Limiting Filter.
 * <p>
 * Registered with {@link Order} set to {@code HIGHEST_PRECEDENCE + 10} to ensure execution
 * immediately after Spring's {@code ForwardedHeaderFilter} (which runs at {@code HIGHEST_PRECEDENCE})
 * and before Spring Security filter chains (which run at order -100).
 * <p>
 * Delegates rate-limit enforcement to {@link DistributedRateLimitService} (Redis-backed in
 * production/multi-replica environments, in-memory fallback in standalone unit tests).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitingFilter implements Filter {

    private final DistributedRateLimitService rateLimitService;

    public RateLimitingFilter() {
        this.rateLimitService = DistributedRateLimitService.inMemoryDefault();
    }

    @Autowired
    public RateLimitingFilter(DistributedRateLimitService rateLimitService) {
        this.rateLimitService = rateLimitService;
    }

    public void resetBucketsForTesting() {
        rateLimitService.resetForTesting();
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
            RateLimitDecision decision = rateLimitService.checkRateLimit(RateLimitPolicyType.AUTH, ip);
            if (!handleDecision(decision, (HttpServletResponse) response)) {
                return;
            }
        }
        // 3. Sensitive Public Endpoints: 20 req/min (coupons, payment, refunds, order checkout, enquiries, tracking)
        else if (isSensitiveEndpoint(uri)) {
            String ip = getClientIp(httpRequest);
            RateLimitDecision decision = rateLimitService.checkRateLimit(RateLimitPolicyType.SENSITIVE, ip);
            if (!handleDecision(decision, (HttpServletResponse) response)) {
                return;
            }
        }
        // 4. Storefront General Browsing: Generous 120 req/min
        else if (uri.startsWith("/api/storefront/") || uri.startsWith("/api/customer/storefront/")) {
            String ip = getClientIp(httpRequest);
            RateLimitDecision decision = rateLimitService.checkRateLimit(RateLimitPolicyType.STOREFRONT, ip);
            if (!handleDecision(decision, (HttpServletResponse) response)) {
                return;
            }
        }

        chain.doFilter(request, response);
    }

    private boolean handleDecision(RateLimitDecision decision, HttpServletResponse response) throws IOException {
        if (decision.allowed()) {
            return true;
        }
        if (decision.unavailable()) {
            sendUnavailableResponse(response, decision.retryAfterSeconds());
            return false;
        }
        sendRateLimitResponse(response, decision.retryAfterSeconds());
        return false;
    }

    private boolean isSensitiveEndpoint(String uri) {
        return uri.contains("/verify-payment")
                || uri.contains("/create-payment-order")
                || uri.contains("/cancel-payment")
                || uri.contains("/refund-status")
                || uri.contains("/refund-request")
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

    private void sendRateLimitResponse(HttpServletResponse response, long retryAfterSeconds) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"Too Many Requests\",\"message\":\"Rate limit exceeded. Please try again later.\",\"retryAfter\":" + retryAfterSeconds + "}");
    }

    private void sendUnavailableResponse(HttpServletResponse response, long retryAfterSeconds) throws IOException {
        response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"Service Unavailable\",\"message\":\"Security rate-limiting service temporarily unavailable. Please try again shortly.\",\"retryAfter\":" + retryAfterSeconds + "}");
    }
}
