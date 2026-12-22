# CakeStore — M4.2.2: Active Subscription Lookup Hardening Report

**Date:** 2026-12-22  
**Milestone:** M4 — Subscription Cancellation & Lifecycle Hardening  
**Scope:** D-3 and D-4 only  
**Mode:** Controlled Implementation with Focused Regression Testing  
**Frontend / Schema / Migrations Changed:** None

---

## 1. Root Causes

### D-3 — Expiry-Blind `getActiveSubscription()`
`SubscriptionService.getActiveSubscription(Long userId)` previously called:
```java
subscriptionRepository.findFirstByShopIdAndStatusOrderByCreatedAtDesc(shop.getId(), SubscriptionStatus.ACTIVE)
```
It never checked `expiryDate > nowUtc()`. Until the 5-minute `SubscriptionScheduler` transitioned overdue rows to `EXPIRED`, `GET /api/owner/subscriptions/current` (the sole caller) could return an `ACTIVE` subscription whose `expiryDate <= nowUtc()`.

### D-4 — Fragile `ShopAccessValidator` Selection
Both `ShopAccessValidator.getValidShopForOwner()` and `ShopAccessValidator.validateCatalogAccess()` previously queried `findFirstByShopIdOrderByCreatedAtDesc(shopId)` and only fell back to an `ACTIVE` subscription when the newest row happened to be `PENDING`. If a newer `EXPIRED`, `CANCELLED`, or other non-`ACTIVE` record coexisted with an older unexpired `ACTIVE` subscription, access could be wrongly denied.

---

## 2. Files Changed

1. [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java)
2. [ShopAccessValidator.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/security/ShopAccessValidator.java)
3. [ActiveSubscriptionLookupHardeningTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/ActiveSubscriptionLookupHardeningTest.java) *(new deterministic fixed-clock test suite)*

No frontend files, database schemas, Flyway migrations, scheduler intervals, cancellation logic, or storefront visibility policies were modified.

---

## 3. Lookup Behavior — Before vs After

| Scenario | Before | After |
|---|---|---|
| `ACTIVE` with `expiryDate > nowUtc()` | Returned | Returned (latest expiry first) |
| `ACTIVE` with `expiryDate == nowUtc()` | Returned as active | Returns `null` / throws `SubscriptionExpiredException` |
| `ACTIVE` with `expiryDate < nowUtc()` (pre-scheduler) | Returned as active | Returns `null` / throws `SubscriptionExpiredException` without mutating DB |
| Older valid `ACTIVE` + newer `PENDING` | Fallback to `ACTIVE` | Prefers latest unexpired `ACTIVE` directly |
| Older valid `ACTIVE` + newer `EXPIRED` / `CANCELLED` | Incorrectly locked shop | Prefers latest unexpired `ACTIVE` directly |
| Multiple `ACTIVE` rows | Ordered by `createdAt DESC` | Ordered by `expiryDate DESC`, selecting first unexpired |
| No valid `ACTIVE` subscription | Denied | Denied with existing status-specific message |
| `SUSPENDED` / `INACTIVE` shop | Enforced existing rules | Unchanged |
| `getActiveSubscription()` caller audit | `OwnerSubscriptionController.getCurrentSubscription()` only | Unchanged contract (`null` -> `204 No Content`) |

Both `SubscriptionService` and `ShopAccessValidator` now expose an optional injectable `java.time.Clock` (defaulting to `Clock.systemUTC()`) for deterministic UTC evaluation.

---

## 4. Regression Scenarios Verified

In [ActiveSubscriptionLookupHardeningTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/ActiveSubscriptionLookupHardeningTest.java) using `Clock.fixed(2026-12-22T06:00:00Z, UTC)`:

- `D-3.1`: `ACTIVE` subscription with future expiry (`now + 1s`) is returned and grants operational/catalog access.
- `D-3.2`: `ACTIVE` subscription expiring **exact at `nowUtc`** returns `null` and denies operational/catalog access.
- `D-3.3`: `ACTIVE` subscription with past expiry (`now - 2m`) before scheduler execution returns `null`, denies access, and never mutates DB status.
- `D-3.4`: No valid `ACTIVE` subscription returns `null` and denies operational/catalog access.
- `D-4.1`: Older valid `ACTIVE` + newer `PENDING` allows operational and catalog access.
- `D-4.2`: Older valid `ACTIVE` + newer `EXPIRED` allows operational and catalog access.
- `D-4.3`: Multiple `ACTIVE` rows pick the latest unexpired `ACTIVE` subscription.
- `D-4.4`: `SUSPENDED` shop remains blocked across operational, catalog, and dashboard access.
- `D-4.5`: `INACTIVE` shop stays blocked for operational access while retaining existing dashboard access policy.
- `D-4.6`: Queued `PENDING` plan rollover activates at due fixed clock time.
- `D-4.7`: Renewal after expiry creates a new `ACTIVE` subscription anchored to fixed UTC clock and activates the `EXPIRED` shop.

---

## 5. Test Results

Executed command:
```
mvn -f backend/pom.xml test "-Dtest=ActiveSubscriptionLookupHardeningTest,ShopAccessValidatorTest,SubscriptionDecouplingTest,SubscriptionSchedulerTest,StageCPaymentAndSubscriptionTest"
```

| Result | Count |
|---|---|
| **Tests run** | **70** |
| **Failures** | **0** |
| **Errors** | **0** |
| **Skipped** | **0** |
| **Outcome** | **BUILD SUCCESS** |

---

## 6. Remaining Risks (Out of Scope for M4.2.2)

- `D-5`: `subscriptions` table still lacks a partial unique index `(shop_id) WHERE status = 'ACTIVE'`, CHECK constraints, and `(status, expiry_date)` scheduler index (requires a future Flyway migration).
- `D-6`: Owner subscription UI and `getQueuedSubscriptions()` still prefer live `plan.price` over snapshotted `subscription.amount`.
- `D-7`: Subscription lifecycle audit logs still use `@Async` `logActivity(...)`.
- `SubscriptionLifecycleHardeningIntegrationTest` and `SubscriptionRolloverAndDiscoveryIntegrationTest` (Testcontainers) were not re-run in this targeted unit-test cycle; consider running them during the full M4 regression gate.

---

## Final Verdict

**`APPROVED — SUBSCRIPTION LOOKUPS HARDENED`**
