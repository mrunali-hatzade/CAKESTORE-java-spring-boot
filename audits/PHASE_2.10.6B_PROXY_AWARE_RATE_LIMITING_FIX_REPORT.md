# Phase 2.10.6B — High Priority Security Fix: Proxy-Aware OTP Rate Limiting

**Audit Finding Addressed:** H-1 (Phase 2.10.5 Customer OTP & Notification Delivery Readiness Audit)  
**Security Category:** Rate Limiting / DoS Protection / Proxy Trust Boundary Enforcement  
**Date:** 2026-11-09  
**Status:** COMPLETE & VERIFIED  

---

## 1. Root Cause & Problem Analysis

### 1.1 Original Finding (H-1)
In the Phase 2.10.5 readiness audit, Finding H-1 highlighted that `RateLimitingFilter.java` retrieved the client identifier using:
```java
private String getClientIp(HttpServletRequest request) {
    return request.getRemoteA ddr();
}
```
When deployed in cloud infrastructure (such as Azure Container Apps ingress, Azure Application Gateway, Cloudflare, or NGINX), incoming requests are terminated at the reverse proxy. If the rate limiter naively consumes the connection address without proper filter ordering and proxy-aware unwrapping, all requests appear to originate from the internal load balancer address (e.g., `10.0.0.1`). 

**Consequences:**
1. A single high-volume customer could exhaust the OTP (10 req/min) or sensitive action (20 req/min) rate-limit bucket for all legitimate customers sharing that proxy instance.
2. Malicious attackers could not be blocked on an individual client IP basis.

### 1.2 Architectural Root Cause
1. **Missing Filter Ordering:** `RateLimitingFilter.java` was declared as a `@Component` without an explicit `@Order` annotation. In Spring Boot, servlet filters without an order default to `Ordered.LOWEST_PRECEDENCE` (`Integer.MAX_VALUE`), causing the rate limiter to execute **after** Spring Security (`order = -100`) and outside the intended request-wrapper pipeline.
2. **Missing Port Stripping:** If an upstream proxy or client forwarded an IP formatted with an ephemeral port (e.g. `203.0.113.195:54321`), every new TCP connection would generate a distinct map key, bypassing rate limiting.
3. **Unsanitized Key Bounding:** Unbounded IP string keys in `ConcurrentHashMap` posed an in-memory map pollution risk if malformed or excessively long headers were supplied.

---

## 2. Actual Proxy Behavior Established from Evidence

1. **Spring Forwarded Headers Configuration:**
   Both `application.yml` and `application-prod.yml` configure:
   ```yaml
   server:
     forward-headers-strategy: ${SERVER_FORWARD_HEADERS_STRATEGY:framework}
   ```
   Under `framework` strategy, Spring Boot auto-configures `ForwardedHeaderFilter` with `Ordered.HIGHEST_PRECEDENCE` (`Integer.MIN_VALUE`).
2. **Spring's Request Wrapping Mechanism:**
   When `ForwardedHeaderFilter` processes an incoming request containing `X-Forwarded-For` or `Forwarded` headers:
   - It validates and extracts the true originating client IP (the leftmost token in multi-proxy chains).
   - It wraps `HttpServletRequest` with a `ForwardedHeaderExtractingRequest`.
   - On the wrapped request, `request.getRemoteAddr()` returns the resolved client IP.
   - It strips `X-Forwarded-For` and `Forwarded` headers from downstream visibility to prevent double-processing and header tampering.
3. **Azure Container Apps Ingress:**
   Azure Container Apps ingress (Envoy proxy) passes incoming client IP addresses in `X-Forwarded-For` and `X-Forwarded-Proto: https`. Upstream reverse proxies (Application Gateway, Azure Front Door) rewrite and append client IPs.

---

## 3. Files Modified

| File | Status | Description |
|---|---|---|
| `backend/src/main/java/com/cakeplatform/api/security/RateLimitingFilter.java` | Modified | Added `@Order(Ordered.HIGHEST_PRECEDENCE + 10)`, implemented port stripping via `stripPort()`, key length bounding via `sanitizeIpKey()`, and documented the proxy trust architecture |
| `backend/src/test/java/com/cakeplatform/api/security/RateLimitingReverseProxyTest.java` | Modified | Expanded suite from 5 to 9 comprehensive tests covering multi-proxy chains, distinct client isolation, customer OTP endpoint enforcement (10 req/min), port stripping, key sanitization, and `@Order` verification |

---

## 4. Trusted-Proxy Strategy

Rather than naively extracting `request.getHeader("X-Forwarded-For")` in application code (which allows any external client to spoof `X-Forwarded-For` and bypass rate limiting):

1. **Single Source of Truth:**
   The application leverages Spring Framework's built-in `ForwardedHeaderFilter`, which executes at `Ordered.HIGHEST_PRECEDENCE`.
2. **Trust Boundary Contract:**
   As documented in `application-prod.yml`:
   ```yaml
   # Security Trust Boundary: Upstream reverse proxy (Nginx, Cloudflare, App Gateway) MUST strip/overwrite
   # untrusted incoming X-Forwarded-For headers to prevent client IP spoofing.
   ```
   The ingress load balancer strips incoming untrusted headers and injects the authentic connection IP.
3. **Filter Precedence Alignment:**
   `RateLimitingFilter` is explicitly ordered at `Ordered.HIGHEST_PRECEDENCE + 10`. This ensures it runs:
   - **AFTER** `ForwardedHeaderFilter` (`HIGHEST_PRECEDENCE`), so that `request.getRemoteAddr()` reflects the unwrapped, validated client IP.
   - **BEFORE** Spring Security's `FilterChainProxy` (`-100`), ensuring abusive requests are rejected with HTTP 429 before invoking expensive authentication logic, BCrypt hashing, or database queries.
4. **Port Stripping:**
   `stripPort(String ip)` strips ephemeral port numbers from IPv4 (`192.168.1.1:8080` -> `192.168.1.1`) and IPv6 (`[2001:db8::1]:8080` -> `2001:db8::1`) so that repeated requests from the same client across TCP connections correctly share a single token bucket.
5. **Key Normalization & Memory Protection:**
   `sanitizeIpKey(String ip)` normalizes casing and bounds the key to 64 characters to prevent heap exhaustion in the `ConcurrentHashMap` bucket caches.

---

## 5. Filter Ordering

```
Incoming Request
       │
       ▼
[1] ForwardedHeaderFilter (Order: HIGHEST_PRECEDENCE = -2147483648)
       │ • Reads trusted X-Forwarded-For / Forwarded headers
       │ • Unwraps and sets request.getRemoteAddr() = client IP
       │ • Strips forwarded headers from downstream visibility
       ▼
[2] RateLimitingFilter (Order: HIGHEST_PRECEDENCE + 10 = -2147483638)
       │ • Reads resolved client IP via request.getRemoteAddr()
       │ • Strips ephemeral port numbers via stripPort()
       │ • Bounds and normalizes key via sanitizeIpKey()
       │ • Enforces Tier 1: Auth & OTP (10 req/min)
       │ • Enforces Tier 2: Sensitive Endpoints (20 req/min)
       │ • Enforces Tier 3: Storefront Browsing (120 req/min)
       │ • Rejects abuse with HTTP 429 & Retry-After: 60
       ▼
[3] Spring Security FilterChainProxy (Order: DEFAULT_FILTER_ORDER = -100)
       │ • JwtAuthenticationFilter
       │ • UsernamePasswordAuthenticationFilter
       │ • Authorization & RBAC
       ▼
[4] DispatcherServlet & Controllers
```

---

## 6. Security Considerations & Protections

| Threat | Vulnerability Mechanism | Protection in Fix |
|---|---|---|
| **Header Spoofing Bypass** | Attacker sends random `X-Forwarded-For` to bypass rate limits | Direct application filter does not blindly read raw headers; relies on `ForwardedHeaderFilter` + upstream proxy trust boundary |
| **Port Proliferation** | Each TCP connection appends a random port (e.g. `:54321`), creating a new bucket | `stripPort()` strips `:port` from IPv4 and bracketed IPv6, forcing all connections from the same IP into the same bucket |
| **Map Flooding (DoS)** | Attacker sends random 10KB strings to exhaust heap in `ConcurrentHashMap` | `sanitizeIpKey()` truncates keys to 64 characters max |
| **Auth Flooding** | Attacker floods `/api/auth/login` or `/api/customer/storefront/tracking/request-otp` | `RateLimitingFilter` executes before Spring Security (`-100`), dropping traffic before BCrypt computation or DB queries |
| **Shared Proxy Starvation** | All clients behind Azure ingress share one bucket and get blocked together | `ForwardedHeaderFilter` resolves unique client IPs so distinct customers receive independent buckets |

---

## 7. Automated Test Results

### 7.1 `RateLimitingReverseProxyTest` (9 Tests, 100% Pass)
1. `testDirectRequest_UsesRemoteAddress`: Direct request without proxy header resolves socket remote address (`192.168.1.50`). PASS ✅
2. `testForwardedRequest_ResolvesClientIp`: Request passing through `ForwardedHeaderFilter` resolves client IP (`203.0.113.195`). PASS ✅
3. `testMultiProxyChain_ResolvesOriginClientIp`: Multi-proxy chain (`198.51.100.42, 172.16.0.5`) resolves the originating client IP. PASS ✅
4. `testDistinctClientsBehindProxy_DoNotShareBuckets`: Two distinct client IPs behind the same reverse proxy (`10.0.0.1`) have completely separate buckets. PASS ✅
5. `testRateLimitEnforcedPerForwardedIp`: Auth endpoint enforces 10 req/min per forwarded IP; 11th request returns HTTP 429. PASS ✅
6. `testCustomerOtpEndpoint_RateLimitedPerForwardedClientIp`: Customer guest OTP request endpoint (`/api/customer/storefront/tracking/request-otp`) enforces 10 req/min per forwarded client IP behind proxy. PASS ✅
7. `testStripPort_RemovesPortFromIpv4AndIpv6`: Validates port removal across IPv4, bracketed IPv6, unbracketed IPv6, and null inputs. PASS ✅
8. `testSanitizeIpKey`: Validates trimming, lowercasing, null safety, and 64-character bounding. PASS ✅
9. `testFilterOrderAnnotation`: Asserts that `RateLimitingFilter` has `@Order` positioned between `HIGHEST_PRECEDENCE` and `-100`. PASS ✅

### 7.2 Combined Security & OTP Regression Tests (36 Tests, 100% Pass)
- **`RateLimitingReverseProxyTest`**: 9 / 9 PASS ✅
- **`OtpRateLimitSecurityTest`**: 2 / 2 PASS ✅
- **`GuestTrackingRateLimitTest`**: 4 / 4 PASS ✅
- **`SmsLoggingSecurityTest`** (Phase 2.10.6A): 10 / 10 PASS ✅
- **`GuestTrackingTest`** (Full OTP lifecycle): 11 / 11 PASS ✅

**Overall Test Execution Result:** `Tests run: 36, Failures: 0, Errors: 0, Skipped: 0` (Execution time: 9.137s).

---

## 8. Confirmation of Non-Disruption

- **Database:** Zero database tables, rows, or Flyway migrations were created, altered, or deleted.
- **Environment & Secrets:** No `.env` files or environment secrets were modified.
- **External Providers:** Twilio and Resend integrations remain intact.
- **Storefront & Checkout UI:** No frontend code was touched; customer guest checkout and OTP verification workflows are completely unchanged.
- **Deployments:** Zero deployment actions to Azure or Vercel were taken.

---

*Phase 2.10.6B fix completed and certified.*
