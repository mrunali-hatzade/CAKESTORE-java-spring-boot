# CakeStore M4.3 — Scheduler Accuracy, Queued Subscription Rollover & Public Discovery Hardening Report

**Milestone:** M4.3 — Backend Scheduler & Subscription Rollover  
**Date:** 19 December 2026  
**Branch:** `development` (uncommitted local changes; M4.2 preserved; no commit, push, merge, or deployment)  
**Final Verdict:** **PASS**

---

## 1. Files Changed and Purpose

| File | Purpose |
|---|---|
| [SubscriptionScheduler.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionScheduler.java) | Split 5-minute UTC expiry/rollover scheduler (`0 */5 * * * ?`, `UTC`) from daily 00:00 UTC reminder scheduler (`0 0 0 * * ?`, `UTC`); bounded `BATCH_SIZE = 100` keyset/paginated processing; duplicate reminder suppression. |
| [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java) | Added `Shop` `PESSIMISTIC_WRITE` locking to `expireSubscription`, implemented `promoteNextDueQueuedSubscription` and `activateDueQueuedSubscription` for exact-UTC queued-plan rollover, and preserved `SUSPENDED`/`INACTIVE`/deleted restrictions. |
| [SubscriptionRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionRepository.java) | Added bounded keyset ID queries `findDueExpiredActiveIdsAfter` and `findDueQueuedPendingIdsAfter`, paginated `findByStatus`, and `findByShopIdAndStatusOrderByStartDateAscIdAsc`. |
| [NotificationRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/notification/NotificationRepository.java) | Added `existsByRecipientIdAndTypeAndReferenceIdAndMessageContaining` for reminder deduplication. |
| [ShopRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/ShopRepository.java) | Added `EXISTS (SELECT 1 FROM subscriptions sub WHERE sub.shop_id = s.id AND sub.status = 'ACTIVE' AND sub.expiry_date IS NOT NULL AND sub.expiry_date > (NOW() AT TIME ZONE 'UTC'))` to all 8 public discovery, count, and popular-city native SQL queries. |
| [CustomerStorefrontService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/storefront/CustomerStorefrontService.java) | Exposed `public Shop getActiveShop(Long shopId)` for controller reuse. |
| [CustomerInteractionController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/interaction/controller/CustomerInteractionController.java) | Validated shop eligibility via `customerStorefrontService.getActiveShop(shopId)` in `getShopFeedback`. |
| [SubscriptionSchedulerTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/SubscriptionSchedulerTest.java) | Verified 5-minute/daily UTC `@Scheduled` configs, bounded >100-record batching, failure isolation, cancelled suppression, and duplicate reminder prevention. |
| [OperationalAccessModelTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/security/OperationalAccessModelTest.java) | Updated `testSchedulerIsolatesExceptionsAcrossSubscriptions` to stub `findDueExpiredActiveIdsAfter`. |
| [SubscriptionRolloverAndDiscoveryIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/SubscriptionRolloverAndDiscoveryIntegrationTest.java) | New 4-test SpringBootTest + PostgreSQL + MockMvc + `ExecutorService` integration suite covering exact UTC expiry, multi-queued rollover, suspended/inactive rollover, concurrency, and public discovery/feedback filtering. |

---

## 2. Scheduler Configuration & UTC Behaviour

- **Expiry & Rollover (`processSubscriptionExpiries`):** `@Scheduled(cron = "0 */5 * * * ?", zone = "UTC")`. Uses `LocalDateTime.now(ZoneOffset.UTC)` exclusively; expires `ACTIVE` rows only when `expiryDate <= nowUtc` and promotes queued `PENDING` rows only when `startDate <= nowUtc`. No `LocalDate` or `ChronoUnit.DAYS` truncation is used for expiry.
- **Reminders (`sendDailyExpiryReminders`):** `@Scheduled(cron = "0 0 0 * * ?", zone = "UTC")`. Paginates `ACTIVE` subscriptions (`PageRequest.of(page, 100)`), sends `7/5/3/1`-day reminders only when `cancelledAt == null`, and deduplicates via `NotificationRepository` + `AdminNotificationService` reference IDs.

---

## 3. Queued-Plan Rollover Implementation

1. `expireSubscription(subId)` acquires `Shop` lock, marks the overdue `ACTIVE` row `EXPIRED`, and closes any other overdue `ACTIVE` rows on the shop.
2. If no unexpired `ACTIVE` subscription remains, `promoteNextDueQueuedSubscription(shop, nowUtc)` inspects `PENDING` rows ordered by `startDate ASC, id ASC`.
3. Only the first eligible due plan (`startDate <= nowUtc` and `expiryDate > nowUtc`) is promoted to `ACTIVE` with its original `startDate` and `expiryDate` preserved; no payment/charge is created.
4. `activateDueQueuedSubscription(queuedId)` handles standalone due `PENDING` rows when no active row exists.

---

## 4. Multiple-Queue Handling

- `PENDING` rows are processed in chronological `startDate ASC, id ASC` order.
- If a queued window has already elapsed (`expiryDate <= nowUtc`), it is marked `EXPIRED` and the loop continues to the next queued plan.
- Once a single due `PENDING` plan is promoted to `ACTIVE`, the method returns immediately—guaranteeing at most one `ACTIVE` subscription per shop and preventing premature activation of later queued plans.

---

## 5. Suspended & Blocked Shop Behaviour

- For `SUSPENDED` shops: due queued `PENDING` plans promote to `ACTIVE` with original `expiryDate` preserved, while `Shop.status` remains `SUSPENDED` and `ShopAccessValidator` / `CustomerStorefrontService` continue blocking operational and storefront access.
- For `INACTIVE` and soft-deleted shops: due queued `PENDING` plans promote to `ACTIVE` while `Shop.status` (`INACTIVE`) and `isDeleted` remain unchanged.

---

## 6. Locking, Transactions, Batching & Retry Strategy

- **Lock order:** `Shop` (`findByIdWithLock`, `PESSIMISTIC_WRITE`) → `Payment` (`findByIdWithLock`) → `Subscription`.
- **Bounded keyset batching:** `SubscriptionScheduler` fetches IDs in `BATCH_SIZE = 100` chunks (`s.id > :afterId ORDER BY s.id ASC`), invoking each shop's `@Transactional` `expireSubscription` / `activateDueQueuedSubscription` individually.
- **Failure isolation & retries:** Per-item `try/catch` prevents one failing shop from halting subsequent shops or batches; failed records remain `ACTIVE`/`PENDING` and are retried on the next 5-minute run.

---

## 7. Public Discovery SQL Changes

Added `EXISTS (SELECT 1 FROM subscriptions sub WHERE sub.shop_id = s.id AND sub.status = 'ACTIVE' AND sub.expiry_date IS NOT NULL AND sub.expiry_date > (NOW() AT TIME ZONE 'UTC'))` to all 8 queries in `ShopRepository`:
- `findPopularCities`
- `findNearbyActiveShopsOrderByDistance`, `findNearbyActiveShopsOrderByRating`, `findNearbyActiveShopsOrderByNewest`, `countNearbyActiveShops`
- `findActiveShopsWithSummaryOrderByRating`, `findActiveShopsWithSummaryOrderByNewest`, `countActiveShops`

---

## 8. Feedback Endpoint Changes

- `CustomerInteractionController.getShopFeedback(shopId)` now calls `customerStorefrontService.getActiveShop(shopId)` before querying `feedbackRepository`, blocking public feedback for expired, `PENDING`-only, `SUSPENDED`, `INACTIVE`, and soft-deleted shops while preserving existing response structure for eligible shops.

---

## 9. Tests Added & Execution Results

- **Unit tests (`SubscriptionSchedulerTest`):** 3/3 passed — verifies 5-min & daily UTC `@Scheduled` configs, >100-record bounded batching, failure isolation, cancelled reminder suppression, and duplicate reminder prevention.
- **Integration & concurrency tests (`SubscriptionRolloverAndDiscoveryIntegrationTest`):** 4/4 passed against real PostgreSQL + MockMvc + `ExecutorService` — verifies exact UTC expiry boundaries, multi-queued chronological rollover, idempotent retries, `SUSPENDED`/`INACTIVE` rollover restrictions, concurrent `expireSubscription` vs `processSuccessfulPayment` locking, and `discoverShopsPaged` (non-geo + nearby geo + popular cities + counts) & `getShopFeedback` filtering across eligible, expired, `PENDING`-only, `SUSPENDED`, `INACTIVE`, and soft-deleted shops.

---

## 10. Regression Test Results

Executed 15-class M4.3 + M4.2 + storefront discovery/feedback regression suite:
`mvn -f backend/pom.xml -B test "-Dtest=SubscriptionSchedulerTest,SubscriptionRolloverAndDiscoveryIntegrationTest,SubscriptionLifecycleHardeningIntegrationTest,BakeryLifecyclePhase1Test,SubscriptionDecouplingTest,StageCPaymentAndSubscriptionTest,OwnerPaymentControllerTest,ShopAccessValidatorTest,OperationalAccessModelTest,WebhookControllerIntegrationTest,StorefrontCacheSubscriptionTest,StorefrontLocationDiscoveryTest,CustomerStorefrontDietarySearchTest,CustomerStorefrontOpenNowAndMapTest,CustomerFeedbackAndMediaPhase1Test"`

- **Result:** Exit code `0` — **183 run, 0 failures, 0 errors, 0 skipped** (`BUILD SUCCESS`, 01:52 min).

---

## 11. Remaining Risks / Deferred Work

- **Multi-instance scheduler coordination:** Concurrent `expireSubscription` / `activateDueQueuedSubscription` calls are safe under PostgreSQL `Shop` `PESSIMISTIC_WRITE` locks; if multi-pod deployments later want to avoid redundant 5-minute reminder/rollover scans, ShedLock can be added.
- **M4.4 Frontend & M4.5 Closure:** Deferred per scope boundaries.

---

## 12. Final Verdict: **PASS**
