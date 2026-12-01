# CakeStore Stage 1 — Live Redis Rate-Limiting Verification Report

**Verification Date:** December 1, 2026  
**Environment:** Local Windows 11 Host, Java 17, Spring Boot 3.3.2, PostgreSQL 18.4 (`localhost:5432`), Docker Redis 7 (`cake-platform-redis`, `127.0.0.1:6379`)  
**Repository:** `D:\PROJECTS\CAKE SAAs1` (`development` branch)  
**Final Verdict:** **VERIFIED** *(Single-instance, multi-instance shared Redis enforcement across two independent JVMs on ports `8091` & `8092`, HMAC-hashed Redis keys with TTLs, and fail-closed/fail-open outage & recovery behavior all verified live)*

---

## 1. Implementation Reviewed
- [RateLimitingFilter.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/RateLimitingFilter.java)
- [DistributedRateLimitService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/DistributedRateLimitService.java)
- [RedisRateLimitConfig.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RedisRateLimitConfig.java)
- [RedisRateLimitBackend.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RedisRateLimitBackend.java)
- [RateLimitProperties.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/ratelimit/RateLimitProperties.java)
- [GuestOtpService.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/auth/service/GuestOtpService.java)

---

## 2. Redis Configuration & Backend Startup Evidence
Two independent Spring Boot instances (`8091` and `8092`) were launched from `backend/target/api-0.0.1-SNAPSHOT.jar` (leaving the pre-existing process on `8080` untouched) with forced Redis configuration:
- `app.rate-limit.mode=redis`
- `app.rate-limit.require-redis=true`
- `app.rate-limit.enabled=true`
- `app.rate-limit.key-hash-salt=cakestore-local-stage1-test-salt-2026`
- `spring.data.redis.host=127.0.0.1` (`port=6379`)

**Startup Log Evidence (observed on both `8091` and `8092`):**
```text
Connected to Redis for distributed rate limiting (host=127.0.0.1, port=6379, ssl=false, ping=PONG).
Initialized DistributedRateLimitService with backend=RedisRateLimitBackend (mode=redis, enabled=true)
```
**Fail-Fast Startup Evidence:** When Redis handshake timed out during an initial `localhost` startup attempt on `8092`, startup failed fast with `IllegalStateException: Failed to initialize required Redis distributed rate-limiting backend`, confirming production cannot silently fall back to in-memory limiting.

---

## 3. Endpoint & Policy Mapping Tested

| Policy | Limit / Window | Live Test Endpoint | Outage Strategy |
|:---|:---|:---|:---|
| `AUTH` | 10 req / 60s (per hashed IP) | `POST /api/auth/login` | Fail-Closed (`503`) |
| `AUTH_IDENTITY` | 5 req / 60s (per hashed phone) | `POST /api/customer/storefront/tracking/verify-otp` | Fail-Closed |
| `SENSITIVE` | 20 req / 60s (per hashed IP) | `GET /api/storefront/orders/ORD-STAGE1-TEST/refund-status` | Fail-Closed (`503`) |
| `STOREFRONT` | 120 req / 60s (per hashed IP) | `GET /api/storefront/shops/stats` | Fail-Open (`200`) |

---

## 4. Live Test Execution & Multi-Instance (`8091` + `8092`) Results

| Test Case | Execution Split (`8091` / `8092`) | Observed HTTP Results | Status |
|:---|:---|:---|:---|
| **`AUTH_IDENTITY`** (`verify-otp`, phone `9000000001`) | Req 1–3 -> `8091`, Req 4–6 -> `8092` | Req 1–5: `400 Invalid or expired OTP`; Req 6 (`8092`): `400 Too many verification attempts. Please wait a minute before trying again.` | **VERIFIED** |
| **`AUTH` Concurrent Burst** (`login`, 13 requests) | Req 1–7 -> `8091`, Req 8–13 -> `8092` | `non-429=10`, `429=3` | **VERIFIED** |
| **`SENSITIVE` Shared Limit** (`refund-status`, 21 requests) | Req 1–10 -> `8091`, Req 11–20 -> `8092`, Req 21 -> `8091` | Req 1–20: `401 Unauthorized`; Req 21 (`8091`): `429 Too Many Requests` with `Retry-After: 60` | **VERIFIED** |
| **`STOREFRONT` Concurrent Burst** (`shops/stats`, 145 requests) | Req 1–73 -> `8091`, Req 74–145 -> `8092` | `200 OK=136` (120 initial + greedy refill during DB burst), `429 Too Many Requests=9` | **VERIFIED** |

---

## 5. Redis Key & TTL Evidence
Observed live in `cake-platform-redis` via `redis-cli KEYS "cakestore:rl:*"` and `TTL`:
```text
KEY=cakestore:rl:sensitive:nUGDeMV66ZxJbCx0ONqoyKTG     | TTL=57s
KEY=cakestore:rl:auth:bxtQg0Hjk9lZynI6Zv9f8U0d          | TTL=56s
KEY=cakestore:rl:storefront:fdLtrvzrQtZsBWj-cET1a8-w    | TTL=60s
KEY=cakestore:rl:auth-identity:O9BaJHHFK9sXsh2UVOuSPXRg | TTL=49s
```
- **Zero raw PII:** No raw IP addresses, phone numbers (`9000000001`), emails, or OTPs appear in Redis keys.
- **Automatic Expiration:** Every key has a finite Redis TTL (~49–60s).

---

## 6. Redis Failure Behavior & Recovery (`docker stop` -> test -> `docker start`)

| Policy | Endpoint | Observed Result During Redis Outage | Observed Result After `docker start` |
|:---|:---|:---|:---|
| `AUTH` | `POST /api/auth/login` | `HTTP 503 Service Unavailable`, `Retry-After: 30` | `HTTP 400` (recovered automatically) |
| `SENSITIVE` | `GET /api/storefront/orders/ORD-STAGE1-TEST/refund-status` | `HTTP 503 Service Unavailable`, `Retry-After: 30` | Normal `401`/`429` |
| `STOREFRONT` | `GET /api/storefront/shops/stats` | `HTTP 200 OK` (fail-open) | `HTTP 200 OK` |

---

## 7. Defect Discovered & Minimal Fix Applied
- **Defect Found During Live Outage Test:** Initially, stopping `cake-platform-redis` caused HTTP requests to hang past 5 seconds instead of failing fast, because Lettuce's default `DisconnectedBehavior.DEFAULT` queued commands during reconnect.
- **Minimal Fix Applied (`RedisRateLimitConfig.java`):** Configured Lettuce `ClientOptions` with `autoReconnect(true)`, `disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)`, `connectTimeout(1000ms)`, and `TimeoutOptions.enabled(1000ms)`. Re-testing confirmed immediate `503` (fail-closed) / `200` (fail-open) responses and automatic reconnect after `docker start cake-platform-redis`.

---

## 8. Final Verdict & Next Step
- **Final Verdict:** **VERIFIED**
- **Recommended Next Step:** Proceed to **Stage 2 — Production Cloud Storage (Azure Blob / S3)** upon user approval.
