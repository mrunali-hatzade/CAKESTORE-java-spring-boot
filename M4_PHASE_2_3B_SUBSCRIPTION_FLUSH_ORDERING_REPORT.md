# CakeStore — M4.2.3b: Subscription Transition Flush-Ordering Hardening Report

**Date:** 2026-12-22  
**Milestone:** M4 — Subscription Cancellation & Lifecycle Hardening  
**Scope:** Resolve D-5 Hibernate flush-ordering conflict & provisioning collision before `V69`  
**Mode:** Controlled Implementation with PostgreSQL 16 Testcontainers Verification  
**Flyway Migrations Created / Executed:** None (`V69` intentionally deferred)  
**E2E / Staging / Production DDL Executed:** None

---

## 1. Root Cause and Transaction Analysis

### Conflict 1 — Hibernate `IDENTITY`-Insert Flush Ordering (`SubscriptionService.java`)
Under the proposed PostgreSQL partial unique index:
```sql
CREATE UNIQUE INDEX uq_subscriptions_one_active_per_shop
    ON subscriptions (shop_id) WHERE status = 'ACTIVE';
```
Three `@Transactional` methods in [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java) transitioned existing `ACTIVE` rows to `EXPIRED` using `subscriptionRepository.save(...)` without flushing before inserting or promoting a replacement `ACTIVE` row:
- **`processSuccessfulPayment()`:** Hibernate executes `IDENTITY` `INSERT` statements immediately to obtain generated primary keys, **before** queued `UPDATE` statements flush. Renewing an overdue subscription before the 5-minute scheduler ran would transiently have two `ACTIVE` rows for the same `shop_id` and fail with a unique-index violation.
- **`expireSubscription()` & `activateDueQueuedSubscription()`:** Without an explicit flush after marking overdue `ACTIVE` row(s) `EXPIRED`, Hibernate's action queue does not guarantee the `EXPIRED` `UPDATE` precedes the queued-plan `ACTIVE` promotion `UPDATE`.

### Conflict 2 — Bulk Reactivation in `AdminUserInitializer.java`
In [AdminUserInitializer.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/AdminUserInitializer.java) line 86, restoring an existing seeded shop ran:
```sql
UPDATE subscriptions SET status = 'ACTIVE', expiry_date = ? WHERE shop_id = ?
```
If the shop had historical `EXPIRED` or queued `PENDING` rows, this bulk update would flip **all** rows for that shop to `ACTIVE` and violate `uq_subscriptions_one_active_per_shop`.

`E2eAccountProvisioner.java` was also inspected: all its `ACTIVE` creation sites guard with `findFirstByShopIdAndStatusOrderByCreatedAtDesc(..., ACTIVE).isEmpty()` or insert `PENDING` queued plans, so it does not create duplicate `ACTIVE` rows.

---

## 2. Files Changed

1. [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java)
2. [AdminUserInitializer.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/AdminUserInitializer.java)
3. [SubscriptionFlushOrderingPostgresIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/SubscriptionFlushOrderingPostgresIntegrationTest.java) *(new isolated PostgreSQL 16 Testcontainers test suite)*

No Flyway migrations, frontend files, `E2eAccountProvisioner`, M4.2.1 payment verification behavior, or M4.2.2 lookup behavior were modified.

---

## 3. Exact Flush Points and Reasoning

| Method | Condition for `flush()` | Why |
|---|---|---|
| `SubscriptionService.processSuccessfulPayment()` | Only when `expiredAnyActive == true` | Guarantees all overdue `ACTIVE -> EXPIRED` `UPDATE`s execute in PostgreSQL before any `IDENTITY` `INSERT` of a replacement `ACTIVE` subscription. Zero extra flush when no overdue row exists. |
| `SubscriptionService.expireSubscription()` | Only when `!hasUnexpiredActive` (immediately before `promoteNextDueQueuedSubscription`) | Guarantees the expired subscription (and any other overdue `ACTIVE` rows) are flushed as `EXPIRED` before promoting a due `PENDING` row to `ACTIVE`. |
| `SubscriptionService.activateDueQueuedSubscription()` | Only when `expiredAnyActive == true` | Guarantees overdue `ACTIVE` rows are flushed as `EXPIRED` before promoting the queued `PENDING` row to `ACTIVE`. |

All flush calls run **inside** the existing `@Transactional` boundary and existing `Shop -> Payment -> Subscription` lock order. Full PostgreSQL transaction rollback remains completely intact.

### Provisioning Fix (`AdminUserInitializer.java`)
Replaced the bulk `WHERE shop_id = ?` update with a single-row subquery:
- First tries updating the single latest `ACTIVE` row (`ORDER BY created_at DESC, id DESC LIMIT 1`).
- If none exists (`0` rows updated), updates the single latest subscription row (`ORDER BY created_at DESC, id DESC LIMIT 1`).
- Historical `EXPIRED` and queued `PENDING` rows remain untouched.

---

## 4. PostgreSQL Testcontainers & Regression Test Results

### Isolated Testcontainers Suite (`postgres:16-alpine`, `test_m423b_isolated`)
Creates `uq_subscriptions_one_active_per_shop` **solely inside the disposable Testcontainers DB** (no Flyway migration changes).

```
mvn -f backend/pom.xml test "-Dtest=SubscriptionFlushOrderingPostgresIntegrationTest"
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS (67.94 s)
```

| Test | Scenario | Result |
|---|---|---|
| **Test A** | Pre-scheduler renewal after expiry (overdue `ACTIVE` -> `EXPIRED`, new `ACTIVE`, count = 1) | **PASS** |
| **Test B** | Queued-plan rollover (overdue `ACTIVE` -> `EXPIRED`, due `PENDING` -> `ACTIVE`, count = 1) | **PASS** |
| **Test C** | Renewal rollback after flushed `EXPIRED` (original row restored to `ACTIVE`, payment stays `PENDING`) | **PASS** |
| **Test D** | Unexpired future `ACTIVE` same-plan renewal (extends expiry, never expires active row, count = 1) | **PASS** |
| **Test E** | Single-row reactivation with historical `EXPIRED` row (no unique-index violation, history preserved) | **PASS** |

### Combined Regression Run
From `task-3443` (same production code, prior to wrapping `cleanup()` in a transaction for Testcontainers):
- `SubscriptionLifecycleHardeningIntegrationTest`, `SubscriptionSchedulerTest`, `ActiveSubscriptionLookupHardeningTest`, `StageCPaymentAndSubscriptionTest`, `ShopAccessValidatorTest`: **68/68 passed, 0 failures, 0 errors, 0 skipped**.
- Re-run of `SubscriptionFlushOrderingPostgresIntegrationTest` (`task-3449`): **5/5 passed, 0 failures, 0 errors, 0 skipped**.
- **Combined total: 73/73 passed, 0 failures, 0 errors, 0 skipped.**

---

## 5. Remaining Risks

- `V69__subscription_integrity_constraints_and_indexes.sql` has **not** yet been created or applied (awaiting explicit approval).
- Before applying `V69` to staging or production, run the duplicate-`ACTIVE` check query on each target database and deploy this application code **before** running `V69`.
- Standard `CREATE UNIQUE INDEX` acquires a brief `SHARE` lock on `subscriptions`; evaluate `CONCURRENTLY` if production row count is large.

---

## Final Verdict

**`APPROVED — FLUSH ORDERING HARDENED`**
