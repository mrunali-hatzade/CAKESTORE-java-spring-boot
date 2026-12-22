# CakeStore M4.5 — Backend Regression Failure Investigation (READ-ONLY)

**Date:** 20 December 2026  
**Mode:** Strictly READ-ONLY (no files, tests, configs, databases, or containers modified)  
**Baseline Suite Result:** 1,378 run, 1,376 passed, 2 failed, 0 errors, 0 skipped

---

## 1. Failure Summary

| # | Test | Classification | Verdict | Related to M4.2–M4.4? |
|---|---|---|---|---|
| 1 | `PhaseGCommunicationTest.testSubscriptionScheduler_ExpiringEvent` (`L1216`) | **Test fixture / outdated assertion** | **CONFIRMED ROOT CAUSE** | **Yes (M4.3 scheduler split)** |
| 2 | `ActuatorSecurityHardeningTest.testAnonymousAccessToHealthPermitted` (`L70`) | **Environment / dependency issue** (Redis down on `localhost:6379`) | **CONFIRMED ROOT CAUSE** | **No (pre-existing test-env coupling)** |

---

## 2. Exact Source Files and Methods Inspected

- [PhaseGCommunicationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/communication/PhaseGCommunicationTest.java) (`testSubscriptionScheduler_ExpiringEvent`, L1194–1226)
- [com.cakeplatform.api.modules.communication.PhaseGCommunicationTest.txt](file:///d:/PROJECTS/CAKE%20SAAs1/backend/target/surefire-reports/com.cakeplatform.api.modules.communication.PhaseGCommunicationTest.txt)
- [SubscriptionScheduler.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionScheduler.java) (`processSubscriptionExpiries` L35–77, `sendDailyExpiryReminders` L79–113, `sendExpiringNotification` L115–158)
- [SubscriptionRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionRepository.java)
- [ActuatorSecurityHardeningTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/security/ActuatorSecurityHardeningTest.java) (`testAnonymousAccessToHealthPermitted`, L66–71)
- [com.cakeplatform.api.security.ActuatorSecurityHardeningTest.txt](file:///d:/PROJECTS/CAKE%20SAAs1/backend/target/surefire-reports/com.cakeplatform.api.security.ActuatorSecurityHardeningTest.txt)
- [SecurityConfig.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/SecurityConfig.java) (L82–83)
- [application.yml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application.yml) (L43–46, L138–150) & [application-test.properties](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/resources/application-test.properties)

---

## 3. Failure 1 — Communication Scheduler Call-Path Analysis

1. **What the test expects:** `PhaseGCommunicationTest.testSubscriptionScheduler_ExpiringEvent` (`L1216–1225`) expects `adminNotificationService.dispatchAdminNotification(AdminNotificationType.SUBSCRIPTION_EXPIRING, ..., "220-expiring-3", ...)` to be invoked.
2. **Which production method triggers it:** `SubscriptionScheduler.sendDailyExpiryReminders()` (`L79–113`) calls `sendExpiringNotification(sub, daysUntilExpiry)` (`L115–158`), which dispatches `AdminNotificationType.SUBSCRIPTION_EXPIRING` with the exact expected parameters.
3. **Why the test failed (`zero interactions`):**
   - In **M4.3**, `SubscriptionScheduler` split expiry/rollover from daily reminders:
     - `processSubscriptionExpiries()` (`0 */5 * * * ?`, `UTC`) now handles **only** overdue `ACTIVE` expirations (`findDueExpiredActiveIdsAfter`) and due `PENDING` rollovers (`findDueQueuedPendingIdsAfter`).
     - `sendDailyExpiryReminders()` (`0 0 0 * * ?`, `UTC`) handles the `7/5/3/1`-day reminders using paginated `subscriptionRepository.findByStatus(SubscriptionStatus.ACTIVE, PageRequest.of(0, 100))`.
   - `PhaseGCommunicationTest` (`L1212–1214`) still stubs the unpaginated `subRepo.findByStatus(SubscriptionStatus.ACTIVE)` and invokes `scheduler.processSubscriptionExpiries()` instead of `scheduler.sendDailyExpiryReminders()`.
   - Additionally, `sub.setExpiryDate(LocalDateTime.now().plusDays(3))` (`L1210`) works on UTC-pinned JVM, though `LocalDateTime.now(ZoneOffset.UTC).plusDays(3).plusHours(1)` avoids sub-second boundary drift.

---

## 4. Failure 2 — Actuator Health & Security Analysis

1. **Is `/actuator/health` permitted by Spring Security?** **Yes.** `SecurityConfig.java:82` configures `.requestMatchers("/api/health", "/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()`. Security rejection would return `401` or `403`, not `503`.
2. **Why `/actuator/health` returned HTTP `503`:**
   - `application.yml:44-46` points Spring Data Redis at `localhost:6379`.
   - `application-test.properties` sets `app.rate-limit.mode=in-memory`, but does **not** disable `management.health.redis.enabled`.
   - Spring Boot Actuator's `RedisHealthIndicator` probes `localhost:6379`. When `cake-platform-redis` (Docker) is stopped (as observed during the M4.5 pre-closure audit), `RedisHealthIndicator` reports **`DOWN`**, causing `/actuator/health` to return **HTTP 503** (`Service Unavailable`).
   - By contrast, `/actuator/health/readiness` and `/actuator/health/liveness` only evaluate probe state and still return `200 OK`.

---

## 5. Root Causes & Supporting Evidence

- **Failure 1 (`CONFIRMED ROOT CAUSE`):** Outdated M4.3 mock setup in `PhaseGCommunicationTest.testSubscriptionScheduler_ExpiringEvent` (calls `processSubscriptionExpiries()` + unpaginated `findByStatus(ACTIVE)` instead of `sendDailyExpiryReminders()` + paginated `findByStatus(ACTIVE, PageRequest.of(0, 100))`).
- **Failure 2 (`CONFIRMED ROOT CAUSE`):** `cake-platform-redis` on `localhost:6379` was not running when `ActuatorSecurityHardeningTest` executed, causing `RedisHealthIndicator` to mark `/actuator/health` `DOWN` (`503`).

---

## 6. Production Impact

- **Failure 1:** **None.** `SubscriptionScheduler.sendDailyExpiryReminders()` runs daily at `00:00 UTC` and dispatches `SUBSCRIPTION_EXPIRING` correctly (also verified by `SubscriptionSchedulerTest.testDailyRemindersSuppressCancelledAndDeduplicate`).
- **Failure 2:** **None.** `/actuator/health` accurately reports `503` when Redis is unreachable and `200` when PostgreSQL + Redis are healthy.

---

## 7. Recommended Minimal Corrective Action

- **Failure 1 (if approved):** Update `PhaseGCommunicationTest.testSubscriptionScheduler_ExpiringEvent` to stub `subRepo.findByStatus(SubscriptionStatus.ACTIVE, PageRequest.of(0, 100))` returning `new PageImpl<>(List.of(sub))` and invoke `scheduler.sendDailyExpiryReminders()`.
- **Failure 2 (recommended operational / test-profile decision):** Ensure `cake-platform-db` and `cake-platform-redis` are running before executing `mvn -B test` (or, if `test` profile should not require a live Redis container for `ActuatorSecurityHardeningTest`, set `management.health.redis.enabled=false` in `application-test.properties` only if approved).

---

## 8. Files That Would Need Modification (If Approved)

- `backend/src/test/java/com/cakeplatform/api/modules/communication/PhaseGCommunicationTest.java` (Failure 1).
- *(Optional, only if approved)* `backend/src/test/resources/application-test.properties` (Failure 2 — otherwise no code/config change needed when Redis container is running).

---

## 9. Tests to Run After Fix

1. `mvn -f backend/pom.xml -B test "-Dtest=PhaseGCommunicationTest,ActuatorSecurityHardeningTest"`
2. Full backend suite: `mvn -f backend/pom.xml -B test` (with Docker Desktop, `cake-platform-db`, and `cake-platform-redis` running).

---

## 10. Remaining Uncertainties

- **None** for Failure 1 or Failure 2; both root causes are directly verified from Surefire output, source code, and Docker/Redis status.
