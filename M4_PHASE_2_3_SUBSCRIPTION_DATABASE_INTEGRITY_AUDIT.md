# CakeStore — M4.2.3: Subscription Database Integrity Audit

**Date:** 2026-12-22  
**Milestone:** M4 — Subscription Cancellation & Lifecycle Hardening  
**Scope:** D-5 only (Read-Only Pre-Migration Audit)  
**Target Database:** `cake_platform_e2e` (verified via `SELECT current_database()`)  
**Current Flyway Version:** `V68` (`V68__settlement_allocation_and_fee_attribution.sql`)  
**DDL / Migration / Source Changes Made:** None

---

## 1. Current Schema and Index Inventory

Verified read-only on `cake_platform_e2e`:

| Column | Type | Nullable | Default |
|---|---|---|---|
| `id` | `bigint` | NO | `nextval('subscriptions_id_seq')` |
| `shop_id` | `bigint` | NO | — |
| `status` | `character varying(50)` | NO | `'PENDING'::character varying` |
| `amount` | `numeric(10,2)` | NO | — |
| `start_date` | `timestamp without time zone` | YES | — |
| `expiry_date` | `timestamp without time zone` | YES | — |
| `created_at` | `timestamp without time zone` | NO | `CURRENT_TIMESTAMP` |
| `updated_at` | `timestamp without time zone` | NO | `CURRENT_TIMESTAMP` |
| `plan_id` | `bigint` | YES | — |
| `auto_renew` | `boolean` | NO | `false` |
| `cancelled_at` | `timestamp without time zone` | YES | — |
| `cancellation_reason` | `character varying(500)` | YES | — |

**Existing Indexes:**
- `subscriptions_pkey` — `PRIMARY KEY, btree (id)`
- `idx_subscriptions_shop_id` — `btree (shop_id)`

**Existing Foreign Keys:**
- `fk_subscription_shop`: `(shop_id) REFERENCES shops(id) ON DELETE CASCADE`
- `subscriptions_plan_id_fkey`: `(plan_id) REFERENCES subscription_plans(id)`
- Referenced by `payments.fk_payment_subscription`: `(subscription_id) REFERENCES subscriptions(id) ON DELETE SET NULL`

**Existing CHECK / Unique Constraints (beyond PK):** None.

**Relevant Migrations:** `V3__add_subscriptions_and_payouts.sql`, `V47__add_marketplace_restriction_and_operational_status.sql` (`cancelled_at`, `cancellation_reason`).

---

## 2. Existing-Data Integrity Results (`cake_platform_e2e`)

| Check | Result |
|---|---|
| `current_database()` | `cake_platform_e2e` |
| Max successful Flyway version | `68` |
| Total `subscriptions` rows | `7` |
| Distinct `status` values | `ACTIVE` (`6`), `EXPIRED` (`1`) |
| Duplicate `ACTIVE` rows per `shop_id` | **`0` rows** |
| Negative amounts (`amount < 0`) | **`0`** |
| Zero amounts (`amount = 0`) | **`0`** |
| `ACTIVE` rows with `NULL` `expiry_date` | **`0`** |
| Inverted dates (`expiry_date < start_date`) | **`0`** |

All 7 existing rows (`id` 1, 2, 3, 4, 5, 22, 23) are valid and consistent.

---

## 3. Duplicate `ACTIVE` Subscription Analysis

No shop in `cake_platform_e2e` currently has more than one `ACTIVE` subscription.  
However, because `cake_platform_e2e` is a synthetic E2E database, **staging/production databases must be pre-checked** with the identical query before applying a unique index in those environments:
```sql
SELECT shop_id, COUNT(*) AS active_count
FROM subscriptions
WHERE status = 'ACTIVE'
GROUP BY shop_id
HAVING COUNT(*) > 1;
```

---

## 4. Renewal and Rollover Compatibility — **Confirmed Workflow Conflict**

Auditing all `subscriptionRepository.save(...)` call sites in [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java) revealed a **critical Hibernate flush-ordering conflict** if the partial unique index `(shop_id) WHERE status = 'ACTIVE'` is applied without a companion code change:

1. **`processSuccessfulPayment()` (lines ~267 & ~330):**
   - Marks overdue `ACTIVE` row as `EXPIRED` via `subscriptionRepository.save(candidate)` (queued **UPDATE**).
   - Immediately inserts a new `ACTIVE` row via `subscriptionRepository.save(created)` (**INSERT** with `GenerationType.IDENTITY`).
   - **Hibernate behavior:** `IDENTITY` inserts execute **immediately** to obtain the generated primary key, **before** queued `UPDATE` statements flush!
   - **Failure mode:** Renewing an overdue subscription *before the 5-minute scheduler runs* will fail with `DataIntegrityViolationException` violating `uq_subscriptions_one_active_per_shop`!
2. **`expireSubscription()` (lines ~422, ~437, ~556) & `activateDueQueuedSubscription()` (lines ~523, ~556):**
   - Marks overdue `ACTIVE` row(s) as `EXPIRED` via `save(...)`, then promotes a due `PENDING` row to `ACTIVE` via `save(candidate)`.
   - Without an explicit `saveAndFlush(...)` / `flush()` after expiring the old `ACTIVE` row(s), Hibernate's action-queue execution order can issue the promotion `UPDATE ... SET status = 'ACTIVE'` before the expiry `UPDATE ... SET status = 'EXPIRED'`, causing a transient unique-index violation during rollover.

**Required companion fix (prior to or alongside `V69`):**
- Call `subscriptionRepository.saveAndFlush(candidate)` when transitioning existing `ACTIVE` rows to `EXPIRED` in `processSuccessfulPayment()`, `expireSubscription()`, and `activateDueQueuedSubscription()` before creating or promoting a replacement `ACTIVE` row.
- Add a PostgreSQL Testcontainers test specifically verifying (a) pre-scheduler renewal after expiry and (b) queued-plan rollover with the partial unique index active.

*(Note: `E2eAccountProvisioner` and `AdminUserInitializer` also call `subscriptionRepository.save(...)`; inspect those provisioning paths as well before rollout.)*

---

## 5. Evaluation of Proposed Constraints and Indexes

| Item | Proposed Definition | Audit Assessment |
|---|---|---|
| **A. One active per shop** | `CREATE UNIQUE INDEX uq_subscriptions_one_active_per_shop ON subscriptions (shop_id) WHERE status = 'ACTIVE';` | Data-clean in E2E, **BLOCKED on Hibernate flush-ordering fix** in `SubscriptionService.java` (Section 4). |
| **B. Valid status CHECK** | `CHECK (status IN ('PENDING','ACTIVE','EXPIRING_SOON','EXPIRED','GRACE_PERIOD','SUSPENDED','CANCELLED'))` | **SAFE.** Matches `SubscriptionStatus.java` enum values 1:1. All existing rows (`ACTIVE`, `EXPIRED`) comply. |
| **C. Non-negative amount** | `CHECK (amount >= 0)` | **SAFE.** Allows zero-value/promotional plans while blocking negative amounts. All existing rows (`999.00`) comply. |
| **D. Scheduler index** | `idx_subscriptions_status_expiry_date (status, expiry_date)` | **SAFE & RECOMMENDED.** Matches `findDueExpiredActiveIdsAfter` (`status = 'ACTIVE' AND expiry_date <= :now`) and the `NOT IN` subquery of `findDueQueuedPendingIdsAfter`. |

---

## 6. Query-Plan Evidence (`cake_platform_e2e`)

Both scheduler queries currently perform `Seq Scan` because the table has only 7 rows:

1. **Due expired `ACTIVE` query:**
   - Plan: `Limit -> Sort (id) -> Seq Scan on subscriptions`
   - Filter: `expiry_date IS NOT NULL AND id > 0 AND status = 'ACTIVE' AND expiry_date <= (now() AT TIME ZONE 'UTC')`
   - Execution time: `0.133 ms` (7 rows)
2. **Due queued `PENDING` query:**
   - Plan: `Limit -> Sort (s.id) -> Seq Scan on subscriptions s` with hashed `SubPlan 1` (`Seq Scan on subscriptions a` filtering `status = 'ACTIVE' AND expiry_date > nowUtc`).
   - Execution time: `0.144 ms` (7 rows)

At production scale (thousands+ historical rows), `idx_subscriptions_status_expiry_date (status, expiry_date)` eliminates full-table scans on both the expiry predicate and the active-shop exclusion subquery. Because the active-due query also orders by `id ASC` for keyset pagination, an alternative partial index `ON subscriptions (expiry_date, id) WHERE status = 'ACTIVE'` is even smaller and more targeted for the expiry loop, while `(status, expiry_date)` serves both `ACTIVE` and `PENDING` status predicates cleanly.

---

## 7. Proposed Migration Design (`V69` — DO NOT CREATE YET)

Once the Section 4 `saveAndFlush(...)` fix is implemented and verified against Testcontainers:

```sql
-- V69__subscription_integrity_constraints_and_indexes.sql
-- Prerequisite: SubscriptionService must flush EXPIRED transitions before inserting/promoting ACTIVE rows.

ALTER TABLE subscriptions
    ADD CONSTRAINT chk_subscriptions_status
        CHECK (status IN ('PENDING', 'ACTIVE', 'EXPIRING_SOON', 'EXPIRED', 'GRACE_PERIOD', 'SUSPENDED', 'CANCELLED'))
        NOT VALID;

ALTER TABLE subscriptions
    VALIDATE CONSTRAINT chk_subscriptions_status;

ALTER TABLE subscriptions
    ADD CONSTRAINT chk_subscriptions_amount_non_negative
        CHECK (amount >= 0)
        NOT VALID;

ALTER TABLE subscriptions
    VALIDATE CONSTRAINT chk_subscriptions_amount_non_negative;

CREATE UNIQUE INDEX IF NOT EXISTS uq_subscriptions_one_active_per_shop
    ON subscriptions (shop_id)
    WHERE status = 'ACTIVE';

CREATE INDEX IF NOT EXISTS idx_subscriptions_status_expiry_date
    ON subscriptions (status, expiry_date);
```

- Uses `NOT VALID` + `VALIDATE CONSTRAINT` so table validation takes only a `SHARE UPDATE EXCLUSIVE` lock rather than blocking reads/writes during full scan.
- Preserves all historical rows; performs zero updates or deletes.
- **Rollback:** `DROP INDEX IF EXISTS idx_subscriptions_status_expiry_date;`, `DROP INDEX IF EXISTS uq_subscriptions_one_active_per_shop;`, `ALTER TABLE subscriptions DROP CONSTRAINT IF EXISTS chk_subscriptions_amount_non_negative;`, `ALTER TABLE subscriptions DROP CONSTRAINT IF EXISTS chk_subscriptions_status;`.

---

## 8. Deployment Risks

- **Application-before-migration ordering:** Deploy the `saveAndFlush(...)` fix **before** applying `V69` in any shared/production environment; otherwise concurrent renewals or rollovers can fail with unique-index violations.
- **Locking on `CREATE UNIQUE INDEX`:** Standard `CREATE UNIQUE INDEX` inside a Flyway transaction briefly acquires a `SHARE` lock (blocks writes for table scan duration). Acceptable for small tables; for very large production tables, consider `CREATE UNIQUE INDEX CONCURRENTLY` outside a transaction.
- **Pre-existing production duplicates:** Always run the duplicate-`ACTIVE` check query on staging/production before running `V69`.
- **No `TIMESTAMPTZ` change:** Out of scope here; columns remain `timestamp without time zone` (UTC by convention).

---

## 9. Recommendation for Implementation

1. Approve a minimal code-plus-migration **M4.2.3b** step:
   - First update `SubscriptionService.java` to use `saveAndFlush(...)` when expiring overdue `ACTIVE` rows before inserting/promoting a new `ACTIVE` row.
   - Then create `V69__subscription_integrity_constraints_and_indexes.sql`.
   - Verify with PostgreSQL Testcontainers (including pre-scheduler renewal after expiry and queued-plan rollover under the active unique index).
2. Keep M4.2.1 and M4.2.2 unchanged.

---

## Final Verdict

**`BLOCKED — EXISTING DATA OR WORKFLOW CONFLICT`**

*(Existing data in `cake_platform_e2e` is clean; the block is the confirmed Hibernate `IDENTITY`-insert flush-ordering conflict in `SubscriptionService.java` that must be resolved before applying `uq_subscriptions_one_active_per_shop`.)*
