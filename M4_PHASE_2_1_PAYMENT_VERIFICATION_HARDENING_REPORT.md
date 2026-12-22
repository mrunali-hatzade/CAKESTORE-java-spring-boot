# CakeStore — M4.2.1: Subscription Payment Verification Hardening Report

**Date:** 2026-12-22  
**Milestone:** M4 — Subscription Cancellation & Lifecycle Hardening  
**Scope:** D-2 only (Subscription Payment Verification Safety)  
**Mode:** Controlled Implementation with Focused Regression Testing  
**Frontend / Schema / Migrations Changed:** None

---

## 1. Root Cause


In `OwnerPaymentController.verifySubscriptionPayment()`, verification previously:
1. Loaded the live `SubscriptionPlan` from `subscriptionPlanRepository.findById(planId)` **before** looking up the server-recorded `PENDING` `Payment`.
2. Rejected verification if `!plan.getIsActive()`, which broke legitimately captured Razorpay payments whenever a Super Admin deactivated a plan between payment initiation and verification.
3. Verified Razorpay order details (`verifyOrderDetails`) and `payment.getAmount()` against the **live** `plan.getPrice()`, causing a legitimately captured payment to fail if a Super Admin changed the plan price mid-checkout.
4. Performed signature and external Razorpay `orders.fetch()` checks **before** verifying that the authenticated owner actually owned the `PENDING` `Payment` record.
5. In `SubscriptionService.processSuccessfulPayment()`, the created `Subscription.amount` used live `plan.getPrice()` rather than the snapshotted `payment.getAmount()`.

This was also inconsistent with `WebhookController.handleRazorpayWebhook()`, which already used `paymentToUpdate.getPlan()` and `paymentToUpdate.getAmount()` without rejecting deactivated plans.

---

## 2. Files Changed

1. [OwnerPaymentController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerPaymentController.java) — `verifySubscriptionPayment()`
2. [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java) — `processSuccessfulPayment()`
3. [StageCPaymentAndSubscriptionTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/StageCPaymentAndSubscriptionTest.java) — updated 6 existing tests to match ownership-first lookup and added 9 focused M4.2.1 regression tests

No frontend files, database schemas, Flyway migrations, Docker configs, or unrelated M4/M5 files were modified.

---

## 3. Implementation Details

### `OwnerPaymentController.verifySubscriptionPayment()`
Verification now uses the server-recorded `PENDING` `Payment` record as the sole authoritative reference for the initiated transaction, executed in strict order:
1. Validates required parameters (`razorpayOrderId`, `razorpayPaymentId`, `razorpaySignature`, `planId`) are present and non-blank.
2. Authenticates the owner and checks billing access via `shopAccessValidator.validateBillingAccess(userDetails.getId())`.
3. Loads the authoritative `Payment` via `paymentRepository.findByProviderOrderId(razorpayOrderId)`.
4. Verifies tenant ownership (`payment.getShop().getId().equals(shop.getId())`) before any state disclosure or external gateway call.
5. Defensively verifies `payment.getProviderOrderId().equals(razorpayOrderId)`.
6. Returns idempotent `SUCCESS` (`"Payment already verified"`) when `payment.status == "COMPLETED"`.
7. Rejects any non-`PENDING` status (e.g., `FAILED`, uncaptured/cancelled).
8. Uses `SubscriptionPlan initiatedPlan = payment.getPlan()` directly (no live `isActive` rejection, so plans deactivated mid-checkout can still complete safely).
9. Verifies client-submitted `planId` equals `initiatedPlan.getId()` (prevents plan switching during verification).
10. Validates `payment.getAmount()` is non-null and strictly positive (`> 0`), and resolves currency from `payment.getCurrency()` (defaulting to `"INR"`). Client-submitted amount/price fields are completely ignored.
11. Verifies HMAC-SHA256 signature (preserving strict non-production mock-mode gating) and calls `razorpayService.verifyOrderDetails(razorpayOrderId, payment.getAmount(), expectedCurrency)` against the **server-recorded Payment amount snapshot**, not the live plan price.
12. Delegates activation/renewal/queueing to `subscriptionService.processSuccessfulPayment(userDetails.getId(), initiatedPlan, razorpayOrderId, razorpayPaymentId, payment)`.

### `SubscriptionService.processSuccessfulPayment()`
- Updated `BigDecimal amount = (payment.getAmount() != null) ? payment.getAmount() : plan.getPrice();` so the recorded `Subscription.amount` reflects the exact server-initiated payment amount even if a Super Admin changed the plan price afterward.

---

## 4. Tests Executed & Results

Executed command:
```
mvn -f backend/pom.xml test "-Dtest=StageCPaymentAndSubscriptionTest,SubscriptionDecouplingTest,SubscriptionSchedulerTest"
```

| Result | Count |
|---|---|
| **Tests run** | **51** |
| **Failures** | **0** |
| **Errors** | **0** |
| **Skipped** | **0** |
| **Outcome** | **BUILD SUCCESS** |

### M4.2.1 Regression Scenarios Verified
- Active plan at initiation and verification (`C3.6`) — **PASS**
- Plan deactivated after successful payment initiation (`M4.2.1-1`) — **PASS**
- Plan price changed after initiation; untrusted client `amount` ignored (`M4.2.1-2`) — **PASS**
- Payment amount mismatch from Razorpay order verification rejected (`M4.2.1-3`) — **PASS**
- Plan ID mismatch rejected (`M4.2.1-4`) — **PASS**
- Razorpay order ID mismatch rejected (`M4.2.1-5`) — **PASS**
- Invalid HMAC signature rejected (`C3.7`) — **PASS**
- Payment belonging to another owner's shop rejected (`M4.2.1-6`) — **PASS**
- Duplicate successful verification returns idempotent `SUCCESS` (`M4.2.1-7`) — **PASS**
- Failed / non-pending payment rejected (`M4.2.1-8`) — **PASS**
- `processSuccessfulPayment` snapshots `payment.getAmount()` when plan price changed & plan deactivated (`M4.2.1-9`) — **PASS**
- Simulated signature rejected in `prod`, `staging`, and default profiles (`C3.9`, `C3.10`, `C3.11`) — **PASS**
- Existing webhook idempotency & subscription webhook capture (`C2.4`, `C2.5`) — **PASS**
- `SubscriptionDecouplingTest` & `SubscriptionSchedulerTest` — **PASS**

*Note on first run:* All 51 assertions passed on the first run; 2 legacy tests (`C3.6`, `C3.8`) raised Mockito `UnnecessaryStubbingException` for obsolete `subscriptionPlanRepository.findById` stubs (removed since `verifySubscriptionPayment()` no longer queries the live plan repository). Re-run exited `0` with `51/51` passing.

---

## 5. Preserved Security & Financial Invariants

- Server-authoritative payment amount (`payment.getAmount()` only; client amount ignored)
- Original payment-plan association (`payment.getPlan()`; plan switching rejected)
- Razorpay HMAC-SHA256 signature verification preserved
- Razorpay authoritative `orders.fetch()` amount & currency verification preserved
- Payment/shop ownership validation enforced **before** status checks and external gateway calls
- Duplicate callback protection and `COMPLETED` idempotency preserved
- `PESSIMISTIC_WRITE` transaction locking (`Shop -> Payment -> Subscription`) preserved
- Exactly-once subscription activation/renewal/queueing preserved
- Public storefront visibility, dashboard access policies, and subscription cancellation behavior untouched

---

## 6. Remaining Risks (Out of Scope for M4.2.1)

- `D-3` / `D-4`: `getActiveSubscription()` expiry filter and `ShopAccessValidator` lookup ordering remain deferred to a subsequent stage.
- `D-5`: Database partial unique index `(shop_id) WHERE status = 'ACTIVE'`, CHECK constraints, and `(status, expiry_date)` scheduler index require a future Flyway migration.
- `D-6`: Owner subscription UI and `getQueuedSubscriptions()` still prefer live `plan.price` over `subscription.amount` for display.
- `D-7`: Lifecycle audit logs in `SubscriptionService` still use `@Async` `logActivity(...)`.
- Live `RazorpayClient` order fetch behavior was not executed against real Razorpay APIs (prohibited in this stage).

---

## Final Verdict

**`APPROVED — PAYMENT VERIFICATION HARDENED`**
