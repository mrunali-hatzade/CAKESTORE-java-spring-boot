# CakeStore M4.3 — Pre-Implementation Audit (READ-ONLY)

**Milestone:** M4.3 — Scheduler, Subscription Rollover & Public Discovery Filtering  
**Date:** 19 December 2026  
**Mode:** Strictly READ-ONLY  
**M4.3 Readiness Verdict:** **PASS (Ready for M4.3 implementation, subject to confirming scheduler cadence & queued-plan promotion rules)**

---

## 1. Files and Methods Inspected

- [SubscriptionScheduler.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionScheduler.java): `processSubscriptionExpiries()` (L28–57), `sendExpiringNotification()` (L59–88).
- [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java): `expireSubscription(Long)` (L358–419), `processSuccessfulPayment(...)` (L190–354).
- [SubscriptionRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionRepository.java): `findByStatus`, `findFirstByShopIdAndStatusOrderByCreatedAtDesc`, `findByShopIdAndStatusOrderByExpiryDateDesc`.
- [CustomerStorefrontService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/storefront/CustomerStorefrontService.java): `isShopSubscriptionValid(Long)` (L226–256), `searchShops(...)` (L267–292), `getPopularCities(int)` (L302–326), `getStorefrontStats()` (L332–344), `discoverShopsPaged(...)` (L346–521), `discoverShops(...)` (L523–555).
- [ShopRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/ShopRepository.java): `findPopularCities()` (L69–76), `findNearbyActiveShopsOrderBy*` (L78–316), `countNearbyActiveShops` (L317–380), `findActiveShopsWithSummaryOrderBy*` (L380–610), `countActiveShops` (L611–702).
- [CustomerInteractionController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/interaction/controller/CustomerInteractionController.java): `getShopFeedback(Long)` (L21–25).
- [SubscriptionSchedulerTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/SubscriptionSchedulerTest.java) (L1–142) and discovery/feedback test references.

---

## 2. Current Behaviour

### A. Queued Subscription (`PENDING`) Activation
- M4.2 creates queued different-plan purchases as `Subscription` rows with `status = SubscriptionStatus.PENDING`, `startDate = max(activeExpiry, latestQueuedExpiry)`, and `expiryDate = startDate.plusDays(durationDays)`.
- **No rollover/activation mechanism exists yet.** Neither `SubscriptionScheduler` nor `SubscriptionService.expireSubscription` promotes `PENDING` rows to `ACTIVE` when the prior `ACTIVE` subscription expires.
- Consequently, when the `ACTIVE` subscription expires:
  - `expireSubscription` sets `ACTIVE` → `EXPIRED` and sees `hasActiveSubscription == false`, transitioning `Shop.status` to `ShopStatus.EXPIRED` even though the owner already paid for a queued `PENDING` plan!
  - `ShopAccessValidator` and `CustomerStorefrontService.isShopSubscriptionValid` reject `PENDING`-only shops.

### B. Scheduler Accuracy and Reliability (`SubscriptionScheduler`)
- **Cron & Cadence:** `@Scheduled(cron = "0 0 0 * * ?")` (runs once per day at `00:00:00` UTC).
- **Expiry check:** Uses `ChronoUnit.DAYS.between(now.toLocalDate(), sub.getExpiryDate().toLocalDate()) <= 0` (`LocalDate` truncation, NOT `expiryDate <= nowUtc`). A subscription expiring at `23:59:59 UTC` on Dec 20 is expired at `00:00:00 UTC` on Dec 20 (~24 hours early), while a subscription expiring at `00:05:00 UTC` on Dec 20 waits until `00:00:00 UTC` on Dec 21 (~24 hours late) if the scheduler only runs daily.
- **Unbounded loading:** `subscriptionRepository.findByStatus(SubscriptionStatus.ACTIVE)` loads all active rows into memory without pagination or batch size.
- **Concurrency & Locking:**
  - `SubscriptionScheduler` has no distributed lock / ShedLock / per-row lock; concurrent scheduler instances could process the same subscription concurrently.
  - `SubscriptionService.expireSubscription(Long)` does **not** lock `Shop` (`shopRepository.findByIdWithLock`) before expiring the subscription and updating `Shop.status`, unlike M4.2's `processSuccessfulPayment`, `cancelSubscription`, and `resumeSubscription`.
- **Failure Isolation & Retry:** Per-item `try/catch` in `SubscriptionScheduler` isolates failures so one failing shop does not abort others; failed items are retried on the next scheduler run (every 24h under current cron).
- **Cancellation Metadata:** `expireSubscription` preserves `cancelledAt` and `cancellationReason` on the expired row and `SubscriptionScheduler` suppresses `"Expiring Soon"` reminders when `cancelledAt != null`.

### C. Public Discovery & Feedback Filtering
- **`discoverShopsPaged` / `discoverShops` (`ShopRepository` native SQL):** Filters only by `s.status = 'ACTIVE' AND s.is_deleted = false AND COALESCE(s.is_owner_enabled, true) = true AND COALESCE(s.is_marketplace_restricted, false) = false`. **Does NOT check `subscriptions`** (neither `status = 'ACTIVE'` nor `expiry_date > NOW()`).
  - Any shop whose subscription expired (`expiryDate <= nowUtc`) before the scheduler runs, or whose `Shop.status` is `ACTIVE` with `PENDING`/`EXPIRED`/`CANCELLED`/`SUSPENDED`/missing subscription, still appears in public search, map/nearby discovery, and pagination counts (`countNearbyActiveShops`, `countActiveShops`), as well as `findPopularCities()` and `getStorefrontStats()`.
  - By contrast, legacy `CustomerStorefrontService.searchShops` (L283) *does* filter by `isShopSubscriptionValid(shop.getId())`.
- **`CustomerInteractionController.getShopFeedback` (L21–25):** Queries `feedbackRepository.findByShopIdAndIsApprovedTrueAndDeletedAtIsNullOrderByCreatedAtDesc(shopId)` directly without calling `customerStorefrontService.getActiveShop(shopId)`, exposing feedback for `EXPIRED`, `SUSPENDED`, `PENDING`, `INACTIVE`, and soft-deleted shops.

---

## 3. Confirmed Defects & Risks

1. **Queued `PENDING` plans are never activated at rollover:** When `ACTIVE` expires, `expireSubscription` marks the shop `EXPIRED` and sends `"Subscription Expired"` notifications even when a paid `PENDING` subscription is due (`startDate <= nowUtc`).
2. **`LocalDate` truncation in `SubscriptionScheduler`:** Expires subscriptions up to ~24h early on the expiry calendar day, contradicting M4.2's exact UTC `expiryDate > nowUtc` contract.
3. **Daily-only cron delay:** A once-daily `00:00` cron leaves due queued plans unactivated and expired `Shop.status` stale for up to 24 hours.
4. **Missing `Shop` lock in `expireSubscription`:** Race condition if `expireSubscription` runs concurrently with `processSuccessfulPayment`, `cancelSubscription`, or `resumeSubscription`.
5. **Unpaginated `findByStatus(ACTIVE)`:** Memory/transaction risk as active shop count grows.
6. **Public discovery SQL queries leak expired/unsubscribed shops:** `discoverShopsPaged`, `discoverShops`, `findPopularCities`, and `getStorefrontStats` ignore `subscriptions`.
7. **`getShopFeedback` bypasses `getActiveShop`:** Exposes feedback for `EXPIRED`, `SUSPENDED`, and `INACTIVE` shops.

---

## 4. Existing Tests & Missing Tests

- **Existing coverage:** `SubscriptionSchedulerTest` (3 Mockito unit tests) verifies `findByStatus(ACTIVE)` is called, `cancelledAt != null` suppresses `SUBSCRIPTION_EXPIRING` reminders, and cancelled-but-expired rows still call `expireSubscription`. Storefront discovery tests (`StorefrontLocationDiscoveryTest`, `CustomerStorefrontDietarySearchTest`, `CustomerStorefrontOpenNowAndMapTest`) and `CustomerFeedbackAndMediaPhase1Test` do **not** test subscription expiry filtering in `discoverShopsPaged` or `getShopFeedback`.
- **Missing tests:**
  1. Queued `PENDING` plan activation at exact `startDate <= nowUtc` rollover (including `ACTIVE` → `EXPIRED`, `PENDING` → `ACTIVE`, `Shop.status` preserved as `ACTIVE`, `SUSPENDED` / `INACTIVE` / deleted shops preserved).
  2. Prevention of premature activation when `PENDING.startDate > nowUtc`.
  3. Multiple queued `PENDING` plans activating strictly in `startDate` order (one `ACTIVE` at a time).
  4. Exact UTC boundary in `SubscriptionScheduler` (`expiryDate == nowUtc` / `nowUtc - 1s` expires; `nowUtc + 1s` does NOT expire even on the same UTC calendar date).
  5. Scheduler batching/pagination, failure isolation (one shop error does not block others), and concurrent `expireSubscription` vs `processSuccessfulPayment` locking.
  6. `discoverShopsPaged` / `discoverShops` / `getShopFeedback` excluding expired, `PENDING`-only, `SUSPENDED`, and `CANCELLED` shops.

---

## 5. Recommended Minimal M4.3 Implementation Scope

1. **`SubscriptionService.expireSubscription` & Rollover:**
   - Acquire `Shop` `PESSIMISTIC_WRITE` lock (`shopRepository.findByIdWithLock`).
   - Verify `subscription.getExpiryDate() == null || !subscription.getExpiryDate().isAfter(nowUtc)` (exact UTC).
   - Mark current `ACTIVE` subscription `EXPIRED`.
   - Look for the earliest due queued `PENDING` subscription (`startDate <= nowUtc` and `expiryDate > nowUtc`, ordered by `startDate ASC, id ASC`):
     - If found, promote **only that single** `PENDING` subscription to `ACTIVE` (preserving `SUSPENDED`/`INACTIVE`/deleted shop statuses; keeping `ACTIVE` shops `ACTIVE` without sending false `"Subscription Expired"` owner/admin alerts; sending activation/rollover notification & audit log).
     - If none is due, transition eligible `ACTIVE` shop to `ShopStatus.EXPIRED` and dispatch expiry notifications.
   - Also handle standalone due `PENDING` rows (in case an `ACTIVE` row was already expired in a prior partial run).
2. **`SubscriptionScheduler`:**
   - Replace `LocalDate` truncation with exact UTC timestamp comparison (`expiryDate <= nowUtc`) for expiry, while keeping `7/5/3/1` day reminder notifications (idempotently).
   - Process in bounded pages/batches (e.g., `PageRequest.of(0, 100)` or ID-keyset loop).
   - Use a frequent interval (e.g. every 5–15 minutes for expiry/rollover, or separate frequent rollover/expiry job from daily reminders) so `expiryDate` and `startDate` take effect promptly rather than waiting up to 24h.
3. **Public Discovery & Feedback Filtering:**
   - Add `EXISTS (SELECT 1 FROM subscriptions sub WHERE sub.shop_id = s.id AND sub.status = 'ACTIVE' AND sub.expiry_date > (NOW() AT TIME ZONE 'UTC'))` (matching `TIMESTAMP WITHOUT TIME ZONE` UTC storage!) to `ShopRepository` discovery/count/popular-cities native queries.
   - Enforce `customerStorefrontService.getActiveShop(shopId)` in `CustomerInteractionController.getShopFeedback(shopId)`.

---

## 6. Database & Concurrency Considerations

- **Timezone in native SQL:** `subscriptions.expiry_date` is `TIMESTAMP WITHOUT TIME ZONE` storing **UTC** (per M3/M4.2). Native PostgreSQL queries comparing `sub.expiry_date` must compare against `(NOW() AT TIME ZONE 'UTC')` (not bare `NOW()`, which depends on PostgreSQL session timezone!).
- **Locking:** `expireSubscription` and `activateDueQueuedSubscriptions` must acquire `Shop` (`findByIdWithLock`) first—matching M4.2's `Shop → Payment → Subscription` lock order—to eliminate deadlocks and duplicate `ACTIVE` rows.

---

## 7. Unresolved Business-Rule Ambiguities (Confirm Before Implementing)

1. **Scheduler cadence:** Should expiry & queued-plan rollover run on a frequent interval (e.g., every 5 minutes) while `7/5/3/1`-day reminder emails remain once daily at `00:00 UTC`?
2. **Queued plan on a `SUSPENDED` shop:** When a `SUSPENDED` shop's `ACTIVE` subscription expires and it has a due `PENDING` plan, should the `PENDING` plan still promote to `ACTIVE` (keeping `Shop.status = SUSPENDED` and blocked, consistent with M4.2 early renewal), or stay `PENDING`?

---

## Verdict: **PASS (Ready for M4.3)**
Once the two minor M4.3 cadence/suspension questions above are confirmed, proceed with M4.3 implementation.
