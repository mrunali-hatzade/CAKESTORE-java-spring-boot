# CakeStore Stage 1 — Distributed Rate Limiting & Shared Security State Report

**Date:** December 1, 2026  
**Branch:** `development`  
**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Classification:** **IMPLEMENTED BUT PARTIALLY VERIFIED** *(53/53 unit, security, failure-mode, and shared-backend multi-instance simulation tests passed; live Redis container multi-instance test blocked locally because Docker/Redis is offline)*

---

## 1. Executive Summary
CakeStore's `RateLimitingFilter` previously stored Bucket4j token buckets inside JVM-local `ConcurrentHashMap`s (`authBuckets`, `sensitiveBuckets`, `storefrontBuckets`). In a multi-replica deployment (e.g., Azure Container Apps scaling horizontally), each instance tracked independent limits.

Stage 1 replaces local rate-limiting state with a **Redis-backed Bucket4j (`LettuceBasedProxyManager`) distributed rate-limiting architecture**, adds **identity-scoped OTP protection** (`AUTH_IDENTITY`), enforces **deliberate Redis failure semantics** (`fail-closed` `503` for auth/OTP/refund/payment endpoints; `fail-open` for public browsing), hashes all rate-limit keys with **HMAC-SHA256** to avoid storing raw PII in Redis, and updates `docker-compose.yml`, `application.yml`, and `application-prod.yml`.

---

## 2. Original Architecture & Root Cause
- **Original Architecture:** `RateLimitingFilter` (`@Order(Ordered.HIGHEST_PRECEDENCE + 10)`) maintained three `ConcurrentHashMap<String, Bucket>` maps in JVM heap memory.
- **Root Cause:** Local JVM memory cannot be shared across horizontal replicas, allowing clients to multiply their effective rate-limit quota by the number of active replicas. Additionally, OTP endpoints were rate-limited only by client IP, leaving per-phone OTP abuse exposed to IP rotation.

---

## 3. Architecture Selected & Why
- **Selected Solution:** **Bucket4j 8.9.0 (`bucket4j-redis`) + Lettuce (`spring-boot-starter-data-redis`)** via `LettuceBasedProxyManager<String>`.
- **Why Chosen:**
  1. Reuses CakeStore's existing `bucket4j-core:8.9.0` token-bucket semantics with minimal code churn.
  2. Executes atomic CAS/Lua operations in Redis, preventing race conditions under concurrent requests.
  3. Automatically sets Redis TTLs via `ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10))`, preventing unbounded Redis key growth.
  4. Preserves a clean `RateLimitBackend` abstraction (`RedisRateLimitBackend` vs `InMemoryRateLimitBackend`) so standalone unit tests run without Redis while production enforces `require-redis=true`.

---

## 4. Redis Implementation Details
- **`RedisRateLimitConfig`** ([RedisRateLimitConfig.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RedisRateLimitConfig.java)): Configures `RedisClient`, `StatefulRedisConnection<String, byte[]>`, and `LettuceBasedProxyManager<String>` using `spring.data.redis.*` properties (TLS, password, database, timeouts), and closes resources cleanly on `@PreDestroy`.
- **`RedisRateLimitBackend`** ([RedisRateLimitBackend.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RedisRateLimitBackend.java)): Builds/fetches remote buckets atomically via `ProxyManager` and applies throttled error logging (max once per 30 seconds) during outages.
- **`DistributedRateLimitService`** ([DistributedRateLimitService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/DistributedRateLimitService.java)): Centralizes policy lookup, HMAC-SHA256 key hashing, and backend selection.

---

## 5. Rate-Limit Policy Table

| Policy (`RateLimitPolicyType`) | Default Limit | Window | Key Dimension | Covered Endpoints | Outage Strategy |
|:---|:---:|:---:|:---|:---|:---|
| `AUTH` | 10 req | 60s | Hashed Client IP | `/api/auth/**`, `/api/customer/storefront/tracking/` (OTP request/verify) | **Fail-Closed (`503`)** |
| `AUTH_IDENTITY` | 5 req | 60s | Hashed Normalized Phone | `GuestOtpService.requestOtp`, `GuestOtpService.verifyOtp` | **Fail-Closed** |
| `SENSITIVE` | 20 req | 60s | Hashed Client IP | `/verify-payment`, `/create-payment-order`, `/cancel-payment`, `/refund-status`, `/refund-request`, `/coupons/validate`, `/quote`, `/enquiry`, `/api/contact/enquiries`, `/api/owner/feedback`, `/api/owner/media/upload`, guest tracking `/orders/ORD-*` | **Fail-Closed (`503`)** |
| `STOREFRONT` | 120 req | 60s | Hashed Client IP | General `/api/storefront/**` and `/api/customer/storefront/**` browsing | **Fail-Open (`200`)** |

---

## 6. Key Design & IP Identification Strategy
- **Key Format:** `<key-prefix><policy>:<base64url(hmac_sha256(salt, policy + ":" + normalizedDimension))[0..24]>`
- **PII Protection:** Raw client IPs, phone numbers, and emails are **never** stored in Redis keys; only 24-character HMAC-SHA256 digests are used.
- **IP Resolution:** Relies on Spring's `ForwardedHeaderFilter` (`server.forward-headers-strategy: framework`) running before `RateLimitingFilter` (`HIGHEST_PRECEDENCE + 10`) plus port stripping and key length capping (`sanitizeIpKey`, max 64 chars). Upstream reverse proxies (Azure Container Apps Envoy / Application Gateway / Cloudflare) must strip untrusted incoming `X-Forwarded-For` headers.

---

## 7. Authentication, OTP, and Refund Protection
- **OTP Protection (`GuestOtpService`):** Enforces `AUTH_IDENTITY` (`5 req/60s` per hashed phone number) in both `requestOtp` and `verifyOtp`, in addition to IP-level `AUTH` limits (`10 req/60s`), existing 60-second resend cooldown, and 3-attempt verification cap.
- **Refund & Payment Protection:** `/refund-status`, `/refund-request`, `/verify-payment`, `/create-payment-order`, and `/cancel-payment` are all enforced under `SENSITIVE` (`20 req/60s`) with fail-closed outage semantics.

---

## 8. Redis Failure Behaviour
- **Sensitive Policies (`AUTH`, `AUTH_IDENTITY`, `SENSITIVE`):** Fail-closed (`HTTP 503 Service Unavailable`, `Retry-After: 30`) so a Redis outage cannot silently disable brute-force or refund abuse controls.
- **Storefront Browsing (`STOREFRONT`):** Fail-open (`200`) so public catalog browsing remains available during transient Redis blips.
- **Log Protection:** Outage errors are throttled to at most 1 log entry per 30 seconds (`ERROR_LOG_THROTTLE_MS = 30_000L`) and never log secrets or raw PII.

---

## 9. Configuration, Local Development & Docker Changes
- **`application.yml`** ([application.yml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application.yml)): Added `spring.data.redis.*` (`localhost:6379`, `2000ms` timeout, Lettuce pool) and `app.rate-limit.*` (`mode: ${APP_RATE_LIMIT_MODE:auto}`, `require-redis: false`).
- **`application-prod.yml`** ([application-prod.yml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-prod.yml)): Enforces `mode: redis`, `require-redis: true`, `ssl.enabled: ${SPRING_DATA_REDIS_SSL_ENABLED:true}`, port `6380`, `failure-strategy.sensitive: fail-closed`.
- **`docker-compose.yml`** ([docker-compose.yml](file:///D:/PROJECTS/CAKE%20SAAs1/docker-compose.yml)): Added `redis:7-alpine` service (`6379:6379`, `redis-cli ping` healthcheck, ephemeral memory without persistence) and wired `SPRING_DATA_REDIS_HOST=redis` + `APP_RATE_LIMIT_MODE=redis` into `app`.

### Local Development Setup
- **Without Docker/Redis:** Run backend normally (`mode: auto` automatically falls back to `InMemoryRateLimitBackend`).
- **With Docker Compose:** Run `docker compose up -d redis` (or `docker compose up --build`) to run against local Redis 7 on `localhost:6379`.

---

## 10. Azure Container Apps Compatibility
- **Recommended Service:** Azure Cache for Redis (Basic/Standard C0/C1 for staging, Standard/Premium with TLS 1.2+ for production) or Azure Managed Redis.
- **Required Env Vars in Azure Container Apps:**
  - `SPRING_PROFILES_ACTIVE=prod`
  - `SPRING_DATA_REDIS_HOST=<your-redis>.redis.cache.windows.net`
  - `SPRING_DATA_REDIS_PORT=6380`
  - `SPRING_DATA_REDIS_PASSWORD=<secret-ref>`
  - `SPRING_DATA_REDIS_SSL_ENABLED=true`
  - `APP_RATE_LIMIT_KEY_SALT=<secret-ref>` (optional; falls back to `JWT_SECRET`)
- **Scaling & Health Implications:** Because `require-redis=true` in `prod`, any replica unable to reach Redis at startup will fail fast rather than serving unprotected traffic. `/api/health` and `/actuator/health` remain exempt from `RateLimitingFilter` so Azure liveness/readiness probes are never rate-limited.

---

## 11. Files Modified / Created & Dependencies Added
- **Dependencies (`backend/pom.xml`):**
  - `com.bucket4j:bucket4j-redis:8.9.0`
  - `org.springframework.boot:spring-boot-starter-data-redis`
- **New Backend Files:**
  - [RateLimitPolicyType.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RateLimitPolicyType.java)
  - [RateLimitProperties.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RateLimitProperties.java)
  - [RateLimitDecision.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RateLimitDecision.java)
  - [RateLimitBackend.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RateLimitBackend.java)
  - [InMemoryRateLimitBackend.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/InMemoryRateLimitBackend.java)
  - [RedisRateLimitBackend.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RedisRateLimitBackend.java)
  - [RedisRateLimitConfig.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RedisRateLimitConfig.java)
  - [DistributedRateLimitService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/DistributedRateLimitService.java)
  - [Stage1DistributedRateLimitingTest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/security/Stage1DistributedRateLimitingTest.java)
- **Modified Files:**
  - [pom.xml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/pom.xml)
  - [RateLimitingFilter.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/RateLimitingFilter.java)
  - [GuestOtpService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/auth/service/GuestOtpService.java)
  - [application.yml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application.yml)
  - [application-prod.yml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-prod.yml)
  - [docker-compose.yml](file:///D:/PROJECTS/CAKE%20SAAs1/docker-compose.yml)

---

## 12. Testing Performed, Actual Results & Blocked Tests

### Executed Command
```powershell
cd backend; mvn -s 'C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml' test '-Dtest=Stage1DistributedRateLimitingTest,RateLimitingReverseProxyTest,GuestTrackingRateLimitTest,OtpRateLimitSecurityTest,StageEProductionHardeningTest,GuestTrackingTest'
```

### Actual Results
- **`Stage1DistributedRateLimitingTest`**: **8 run, 0 failures, 0 errors, 0 skipped**
- **`RateLimitingReverseProxyTest`**: **9 run, 0 failures, 0 errors, 0 skipped**
- **`GuestTrackingRateLimitTest`**: **4 run, 0 failures, 0 errors, 0 skipped**
- **`OtpRateLimitSecurityTest`**: **2 run, 0 failures, 0 errors, 0 skipped**
- **`StageEProductionHardeningTest`**: **19 run, 0 failures, 0 errors, 0 skipped**
- **`GuestTrackingTest`**: **11 run, 0 failures, 0 errors, 0 skipped**
- **Total:** **53 run, 0 failures, 0 errors, 0 skipped (`BUILD SUCCESS`, 17.016 s)**

### Tests Blocked
- **Live Redis / Multi-Instance Container Integration Test:** Not executed locally because Docker Engine / Redis server is offline on the Windows host.

---

## 13. Staging / Production Verification Checklist & Next Stage
1. Provision managed Redis (TLS enabled) and set `SPRING_DATA_REDIS_*` environment variables in Azure Container Apps.
2. Deploy 2+ replicas in staging and verify 10 requests across alternating replicas succeed and the 11th returns `429` with `Retry-After: 60`.
3. Inspect Redis keys (`KEYS cakestore:*`) to confirm only HMAC-hashed keys exist with active TTLs (`TTL <key>`).
4. **Recommended Next Stage:** **Stage 2 — Production Cloud Storage (Azure Blob / S3)**, pending user approval.
