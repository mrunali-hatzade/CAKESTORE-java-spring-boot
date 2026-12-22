# CakeStore M4.2 — Backend Subscription Lifecycle & Concurrency Hardening Report

**Milestone:** M4.2 — Backend Subscription Lifecycle & Concurrency Hardening  
**Date:** 19 December 2026  
**Branch:** `development` (uncommitted local changes; no commit, push, merge, or deployment)  
**Final Verdict:** **PASS**

---

## 1. Initial Codebase Findings

From M4.1 audit and pre-edit inspection:
- `SubscriptionService.processSuccessfulPayment` created a **new** `ACTIVE` `Subscription` starting from `now` on every payment, even when an unexpired `ACTIVE` subscription existed—forfeiting remaining paid days and leaving duplicate `ACTIVE` rows.
- `SubscriptionService` had no `resumeSubscription` / cancellation-reversal path or `OwnerSubscriptionController` resume endpoint.
- `SubscriptionService.cancelSubscription` and `processSuccessfulPayment` did not lock `Shop` or `Subscription` rows, leaving concurrent renewal/cancellation races unguarded.
- `SubscriptionService.processSuccessfulPayment` dispatched `"Subscription Activated"` with `NotificationType.SUBSCRIPTION_EXPIRING`.
- `WebhookController.handleRazorpayWebhook` checked `razorpayService.getWebhookSecret()` (`@Value`) instead of `getActiveWebhookSecret()` (`GlobalSettings` + `@Value` fallback), used `.longValue()` instead of `.longValueExact()`, and did not reject `FAILED` payments before calling `processSuccessfulPayment`.
- `OwnerPaymentController.verifySubscriptionPayment` called `getShopByOwnerId` instead of `validateBillingAccess`.
- `ShopAccessValidator`, `ShopStatusManager.activateShop`, and `CustomerStorefrontService.isShopSubscriptionValid` used `isBefore(LocalDateTime.now())` (allowing `expiryDate == now` or `expiryDate == null`) and did not reject `PENDING` subscriptions.

---

## 2. Changed Files

| File | Purpose |
|---|---|
| [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java) | Same-plan early renewal extension, different-plan `PENDING` queueing, `Shop`→`Payment`→`Subscription` locking, `resumeSubscription()`, exact UTC expiry, `NotificationType.PAYMENT_SUCCESS` fix. |
| [SubscriptionRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionRepository.java) | Added `findFirstByShopIdAndStatusOrderByExpiryDateDesc` and `findByShopIdAndStatusOrderByExpiryDateDesc`. |
| [OwnerSubscriptionController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/controller/OwnerSubscriptionController.java) | Added `POST /api/owner/subscriptions/resume`. |
| [ShopRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/ShopRepository.java) | Added `PESSIMISTIC_WRITE` `findByIdWithLock(@Param("id") Long id)`. |
| [ShopStatusManager.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/ShopStatusManager.java) | `activateShop` now requires an `ACTIVE` subscription with `expiryDate > now` (UTC). |
| [ShopAccessValidator.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/security/ShopAccessValidator.java) | Rejects `PENDING` and `expiryDate <= now` (UTC); resolves underlying `ACTIVE` subscription when a queued `PENDING` plan exists. |
| [CustomerStorefrontService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/storefront/CustomerStorefrontService.java) | `isShopSubscriptionValid` checks `ACTIVE` first, rejects `PENDING`, and enforces exact UTC `expiryDate > now`. |
| [RazorpayService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/RazorpayService.java) | Exposed `public String getActiveWebhookSecret()`. |
| [OwnerPaymentController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerPaymentController.java) | `verifySubscriptionPayment` enforces `shopAccessValidator.validateBillingAccess(...)`. |
| [WebhookController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/controller/WebhookController.java) | Uses `getActiveWebhookSecret()` (with `getWebhookSecret()` fallback for test mocks), `longValueExact()`, and rejects non-`PENDING` (e.g. `FAILED`) payments. |
| [StageCPaymentAndSubscriptionTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/StageCPaymentAndSubscriptionTest.java) | Updated `verifySubscriptionPayment` test stubs from `getShopByOwnerId` to `validateBillingAccess`. |
| [ShopAccessValidatorTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/security/ShopAccessValidatorTest.java) | Set explicit future `expiryDate` on `mockSubscription` fixture to satisfy exact-expiry validation. |
| [SubscriptionLifecycleHardeningIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/SubscriptionLifecycleHardeningIntegrationTest.java) | New 8-test SpringBootTest + PostgreSQL integration & multi-threaded concurrency suite. |

---

## 3. Business Rules Implemented

- **A. Same-plan early renewal:** Extends `activeSub.expiryDate` by `plan.durationDays`, clears `cancelledAt` and `cancellationReason`, and avoids creating duplicate `ACTIVE` rows.
- **B. Different-plan purchase before expiry:** Queues a `PENDING` `Subscription` starting at `activeSub.expiryDate` (chaining after any existing queued `PENDING` row), preserving the current `ACTIVE` period.
- **C. Exact UTC expiry:** All validity checks use `LocalDateTime.now(ZoneOffset.UTC)` and require `expiryDate != null && expiryDate.isAfter(now)` (`expiryDate <= now` is expired).
- **D. Cancellation reversal (`POST /api/owner/subscriptions/resume`):** Authenticated owning owner can clear `cancelledAt` / `cancellationReason` before expiry, preserving original `expiryDate`, with idempotent repeat calls and post-expiry rejection.
- **E. Admin activation:** `ShopStatusManager.activateShop` requires an unexpired `ACTIVE` subscription (`expiryDate > now`).
- **F. Suspended shop cancellation:** `OwnerSubscriptionController.cancelSubscription` remains accessible to `SUSPENDED` shop owners without altering `ShopStatus.SUSPENDED` or granting operational access.

---

## 4. Same-Plan Renewal & Queued-Plan Design

Reuses the existing `subscriptions` schema and `SubscriptionStatus` enum (`ACTIVE` and `PENDING`) with zero schema migration:
1. Under `Shop` lock, `processSuccessfulPayment` inspects `ACTIVE` rows for the shop (closing any overdue `ACTIVE` rows with `expiryDate <= now` to `EXPIRED`).
2. If an unexpired `ACTIVE` row exists with the **same `plan.id`**, its `expiryDate` is extended by `durationDays` and cancellation metadata is cleared.
3. If an unexpired `ACTIVE` row exists with a **different `plan.id`**, a new `Subscription` is saved with `status = SubscriptionStatus.PENDING`, `startDate = max(activeExpiry, latestQueuedExpiry)`, and `expiryDate = startDate.plusDays(durationDays)`.
4. `ShopAccessValidator` and `CustomerStorefrontService.isShopSubscriptionValid` resolve `ACTIVE` when the latest row is `PENDING`, while rejecting `PENDING`-only shops.

---

## 5. Transaction and Locking Strategy

- **Global lock order:** `Shop` (`shopRepository.findByIdWithLock(shopId)`, `PESSIMISTIC_WRITE`) → `Payment` (`paymentRepository.findByIdWithLock(paymentId)`, `PESSIMISTIC_WRITE`) → `Subscription`.
- Used in `SubscriptionService.processSuccessfulPayment`, `cancelSubscription`, and `resumeSubscription` so concurrent renewals, duplicate activations, and concurrent cancel+renewal serialize cleanly with zero deadlocks or duplicate `ACTIVE` rows.

---

## 6. Database Migration Details

- **None.** No Flyway migrations were added; existing `subscriptions` columns (`status`, `start_date`, `expiry_date`, `cancelled_at`, `cancellation_reason`) and `SubscriptionStatus.PENDING` / `ACTIVE` / `EXPIRED` support the full M4.2 model cleanly.

---

## 7. Payment and Webhook Changes

- `WebhookController` resolves `razorpayService.getActiveWebhookSecret()` (with `getWebhookSecret()` fallback for unit/integration test mocks).
- `WebhookController` Case B converts expected amount using `.longValueExact()` and rejects non-`PENDING` payments (`400 Bad Request`), preventing `FAILED` payments from being overwritten while keeping `COMPLETED` idempotent (`200 OK`).
- `OwnerPaymentController.verifySubscriptionPayment` enforces `shopAccessValidator.validateBillingAccess(...)` (blocking `SUSPENDED` shops from checkout verification).
- `SubscriptionService.processSuccessfulPayment` sends `NotificationType.PAYMENT_SUCCESS` instead of `SUBSCRIPTION_EXPIRING`.

---

## 8. Access-Control Changes

- `ShopAccessValidator.getValidShopForOwner` and `validateCatalogAccess` reject `PENDING`, `EXPIRED`, `SUSPENDED`, `CANCELLED`, and `expiryDate == null || !expiryDate.isAfter(nowUtc)`, while resolving underlying `ACTIVE` rows if a queued `PENDING` plan exists.
- `ShopStatusManager.activateShop` enforces `expiryDate != null && expiryDate.isAfter(nowUtc)` on the `ACTIVE` subscription.
- `CustomerStorefrontService.isShopSubscriptionValid` rejects `PENDING` and enforces exact UTC `expiryDate > now`.

---

## 9. Tests Added & Execution Results

Added [SubscriptionLifecycleHardeningIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/SubscriptionLifecycleHardeningIntegrationTest.java) (8 tests, real PostgreSQL + MockMvc + `ExecutorService` concurrency).

Executed command:
`mvn -f backend/pom.xml -B test "-Dtest=SubscriptionLifecycleHardeningIntegrationTest,BakeryLifecyclePhase1Test,SubscriptionDecouplingTest,SubscriptionSchedulerTest,StageCPaymentAndSubscriptionTest,OwnerPaymentControllerTest,ShopAccessValidatorTest,OperationalAccessModelTest,WebhookControllerIntegrationTest,StorefrontCacheSubscriptionTest"`

- **Result:** Exit code `0` — **143 run, 0 failures, 0 errors, 0 skipped** (`BUILD SUCCESS`, 01:23 min):
  - `SubscriptionLifecycleHardeningIntegrationTest`: 8/8 passed (same-plan early renewal, different-plan queueing, post-expiry renewal, cancel/idempotency/resume/cross-tenant/post-expiry API, suspended owner cancel, admin expired-sub rejection & `PENDING` rejection, webhook hardening, and 3 multi-threaded concurrency scenarios).
  - Existing subscription, payment, webhook, and access-control suites: 135/135 passed.

---

## 10. Known Limitations & Unresolved Issues

- **M4.3 scope deferred (as instructed):** `SubscriptionScheduler` still triggers on daily `LocalDate` midnight (`M4.3` will transition to exact UTC timestamp expiry + queued `PENDING` -> `ACTIVE` activation at period rollover, plus public `discoverShopsPaged` subscription filtering).
- **Frontend UI (`M4.4` deferred):** Frontend `/dashboard/owner/subscription` does not yet expose the `"Resume Subscription"` button for `POST /api/owner/subscriptions/resume` or a queued-plan card.

---

## 11. Git & Deployment Confirmation

- **Confirmed:** No Git commit, push, merge, or deployment was performed. No production data or secrets were modified.

---

## 12. Final M4.2 Verdict: **PASS**
