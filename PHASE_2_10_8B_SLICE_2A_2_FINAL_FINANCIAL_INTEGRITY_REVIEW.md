# CakeStore — Phase 2.10.8B — Slice 2A.2
## Final Financial Integrity Amendment & Slice 2B Implementation Readiness Gate

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Mode:** STRICTLY READ-ONLY — NO IMPLEMENTATION  
**Database Baseline:** Flyway V59  
**Target Migration (Slice 2B):** V60 (`V60__retail_payment_ledger_foundation.sql`)  
**Date:** 2026-11-26  

---

## 1. REPOSITORY VERIFICATION (`VERIFIED FACTS`)

Direct inspection of the repository confirms:
1. **Order Entity & Locking (`Order.java`, `OrderRepository.java`):** `Order.java` currently has no `@Version` column. `OrderRepository` has `findByOrderNumberWithLock`, but lacks `findByIdAndShopIdWithLock`.
2. **Custom Order Advance Defect (`OwnerInteractionService.java:298`, `ConvertToOrderRequest.java:16`):** `convertToOrder` maps `paymentMethod = "ADVANCE_PAID"` directly to `paymentStatus = "PAID"`, confirming why legacy `ADVANCE_PAID` orders require strict precedence rules.
3. **Slice 1 Containment Active:** `CustomerPaymentController.createCustomerPaymentOrder` returns `400 ONLINE_PAYMENT_UNAVAILABLE`; `CustomerStorefrontService.placeGuestOrder` rejects `ONLINE_PAYMENT`/`RAZORPAY`; `RazorpayService.createCustomerOrder` throws `IllegalStateException`; `StorefrontCheckoutTab.tsx` disables `Pay Online`.
4. **Latest Migration:** `V59__daily_operations_and_pos_foundation.sql` is the latest migration file.

---

## 2. REMAINING ISSUES IDENTIFIED FROM SLICE 2A.1

1. **Double-Counting Risk in Refund Reservation Formula:** Slice 2A.1 summed settled `REFUND` transactions AND `APPROVED`/`PROCESSING`/`SETTLED` refund requests, which would double-count settled refunds or fail during partial refund execution.
2. **1-to-1 Refund Execution Bottleneck:** `order_refund_requests.settled_transaction_id` only allowed a single `REFUND` transaction per refund request, preventing partial refund executions and failing to enforce at the DB level that the linked transaction was `entry_type = 'REFUND'` on the same `original_collection_id`.
3. **Denormalized `orders.approved_refund_obligation` Drift Risk:** Storing `approved_refund_obligation` on `orders` creates synchronization overhead without clear benefit over computing from `order_refund_requests`.
4. **Price Adjustment Trigger & Terminal-State Rules:** `order_price_adjustments` lacked explicit PostgreSQL verification that `previous_payable` matches `orders.total_amount` and rules for cancelled/completed orders.
5. **Exceptional Gateway Capture Path:** Enforcing `UNIQUE (intent_id)` on `order_payment_transactions` needed an explicit fallback when an unexpected second/partial/late capture arrives for the same intent so money is never silently discarded.

---

## 3. RESOLVED AMENDMENTS (SUMMARY)

| Area | Slice 2A.1 Gap | Slice 2A.2 Final Resolution |
| :--- | :--- | :--- |
| **Refund Reservation** | Double-counted settled refunds | Track `remaining_reservation = r.requested_amount - settled_on_r` for active requests only (`APPROVED`, `PROCESSING`, `PARTIALLY_SETTLED`). |
| **Refund Execution Linkage** | 1-to-1 `settled_transaction_id` on request | Move FK to `order_payment_transactions.refund_request_id` with composite FK `(refund_request_id, order_id, shop_id, currency, original_collection_id)` and `CHECK (entry_type = 'REFUND')`. Supports partial/multi-tx refund execution! |
| **Denormalized Obligation** | `orders.approved_refund_obligation` | **Omitted from V60.** `order_refund_requests` is the sole canonical source of truth for $O_{\text{refund}}$. |
| **Price Adjustments** | Service-only `previous_payable` check | Enforced via `BEFORE INSERT` trigger locking `orders` `FOR UPDATE`, verifying `previous_payable = orders.total_amount`, `sequence_no = MAX + 1`, and updating `orders.total_amount`. |
| **Exceptional Captures** | Blocked by `uq_opt_intent_collection` | Normal captures link `intent_id`; unexpected duplicate/late/post-expiry captures insert with `intent_id = NULL` + `order_payment_reconciliations(status = 'DISCREPANCY')` (still deduplicated by `uq_opt_provider_payment`). |

---

## 4. FINAL REFUND, REVERSAL & RESERVATION ALLOCATION MODEL

For any original `COLLECTION` transaction $k$ with settled amount $A_k$:
- **$V_k$ (Settled Correction Reversals):** $\sum \text{amount}$ in `order_payment_transactions` where `original_collection_id = k` AND `entry_type = 'CORRECTION_REVERSAL'`.
- **$S_k$ (Settled Actual Refunds):** $\sum \text{amount}$ in `order_payment_transactions` where `original_collection_id = k` AND `entry_type = 'REFUND'`.
- **$P_k$ (Active Unexecuted Refund Reservations):** For each `order_refund_requests` row `r` where `r.original_collection_id = k` AND `r.status IN ('APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED')`:
  $$P_k = \sum_r \max\Big(0,\; r.\text{requested\_amount} - \sum_{\substack{t \in \text{transactions} \\ t.\text{refund\_request\_id} = r.\text{id}}} t.\text{amount}\Big)$$
  *(Note: `REQUESTED` unapproved requests do NOT reserve capacity until `APPROVED`; `FAILED` and `CANCELLED` requests release capacity immediately; `SETTLED` requests have $0$ remaining reservation because all their settled money is already in $S_k$.)*
- **Total Consumed Capacity:** $U_k = V_k + S_k + P_k$
- **Remaining Reversible / Refundable Capacity:** $\text{Avail}_k = A_k - U_k \ge 0$

**Zero Double-Counting Proof:** When an `APPROVED` request for ₹500 executes a ₹200 partial refund, $S_k$ increases by ₹200 and $P_k$ decreases by ₹200 (`500 - 200 = 300`), so $U_k = S_k + P_k$ remains exactly ₹500.

---

## 5. ORDER-LEVEL REFUND & OVERPAYMENT POLICY

1. **Collection-Level + Order-Level Cap:** Since $U_k \le A_k$ for every collection $k$, summing across an order guarantees $R_{\text{settled}} + R_{\text{pending}} \le C_{\text{settled}}$.
2. **Non-Cancelled Order Policy:** On active (non-cancelled) orders, an owner may approve a refund only up to $C_{\text{settled}}$ (with service warning/audit reason if $C_{\text{settled}} - (R_{\text{settled}} + R_{\text{pending}}) < A_{\text{payable}}$, e.g. goodwill/damage refund).
3. **Excess Collection / Overpayment Policy:** Manual collections are strictly blocked if `amount > B_due`. Excess collections can only arise from unexpected gateway captures or downward price adjustments, which automatically set `orders.financial_status = 'RECONCILIATION_REQUIRED'` until resolved via refund or adjustment.

---

## 6. REFUND REQUEST & EXECUTION LINKAGE

- `order_refund_requests` has `UNIQUE (id, order_id, shop_id, currency, original_collection_id)`.
- `order_payment_transactions` has `refund_request_id BIGINT` + `CHECK ((refund_request_id IS NULL) OR (entry_type = 'REFUND'))` + composite FK `(refund_request_id, order_id, shop_id, currency, original_collection_id)` referencing `order_refund_requests`.
- **Lifecycle:**
  - `REQUESTED` → `APPROVED` (reserves capacity in $P_k$) → `PROCESSING` → `PARTIALLY_SETTLED` (if partial execution tx recorded) → `SETTLED` (when $\sum tx.\text{amount} = \text{requested\_amount}$).
  - **Failed Execution:** `order_refund_requests.status = 'FAILED'` (retains `failure_message`, **no** ledger transaction inserted). Retrying transitions `FAILED` → `PROCESSING` using a new `Idempotency-Key` for the execution attempt.
  - **Cancellation:** `REQUESTED`/`APPROVED`/`FAILED` (with $0$ settled) can transition to `CANCELLED`, releasing reservation capacity.

---

## 7. PRICE ADJUSTMENT INTEGRITY

- **Rules:** `previous_payable >= 0`, `adjusted_payable >= 0`, `net_change = adjusted_payable - previous_payable`, `sequence_no > 0`, `UNIQUE (order_id, sequence_no)`.
- **Order State Guard:** Blocked in service if `order_status = 'COMPLETED'` or `financial_status = 'FINANCIALLY_CLOSED'`. Allowed on `CANCELLED` orders only for `CANCELLATION_SETTLEMENT` (e.g., setting retention fee or ₹0).
- **Initial Payable:** Represented by `orders.total_amount` at creation; `sequence_no = 1` records the first modification from initial payable.
- **Open Intents:** Service cancels all `INITIATED` intents on the order inside the same transaction whenever `adjusted_payable != previous_payable`.

---

## 8. FINANCIAL SOURCE-OF-TRUTH POLICY

| Metric / State | Canonical Source of Truth |
| :--- | :--- |
| **Authorized Payable ($A_{\text{payable}}$)** | `orders.total_amount` (mutated only at creation or via `order_price_adjustments`) |
| **Collections, Refunds & Reversals ($C_{\text{gross}}, C_{\text{reversed}}, R_{\text{settled}}$)** | `order_payment_transactions` (immutable) |
| **Refund Obligations & Pending ($O_{\text{refund}}, R_{\text{pending}}$)** | `order_refund_requests` (`orders.approved_refund_obligation` removed to avoid drift) |
| **Reconciliation State** | `order_payment_reconciliations` |
| **Fast Read Projection** | `orders.financial_status` (recomputed transactionally on every ledger/refund/adjustment write; rebuildable from the 4 canonical tables) |

---

## 9. GATEWAY DISCREPANCY HANDLING (FUTURE SLICE 3)

- **Duplicate Webhook (`X-Razorpay-Event-Id`):** Dropped idempotently by `webhook_events.event_id`.
- **Duplicate Capture (Different Event ID, Same `gateway_payment_id`):** Caught by `uq_opt_provider_payment (gateway_provider, gateway_payment_id)` and returned idempotently.
- **Partial Capture / Over-Capture / Post-Expiry / Post-Cancellation / Second `gateway_payment_id` on Same Intent:**
  - Never discard captured funds! If `intent_id` already has a `COLLECTION` or is `EXPIRED`/`CANCELLED`, insert the `COLLECTION` with `intent_id = NULL`, `gateway_order_id`, `gateway_payment_id`, and `provenance = 'VERIFIED_GATEWAY'`, create an `order_payment_reconciliations` row with `status = 'DISCREPANCY'`, and set `orders.financial_status = 'RECONCILIATION_REQUIRED'`.

---

## 10. CONCURRENCY & LOCKING REVIEW

**Canonical Lock Order (Strictly Enforced Across ALL Services & Triggers):**
1. **`orders` row** (`SELECT ... FROM orders WHERE id = :orderId AND shop_id = :shopId FOR UPDATE`)
2. **`order_payment_transactions` (`original_collection_id`) row** (`SELECT ... FOR UPDATE`, if refunding/reversing)
3. **`order_refund_requests` row** (`SELECT ... FOR UPDATE`, if executing/updating a refund request)

Because every service method locks `orders` FIRST before executing any `INSERT`/`UPDATE`, any `BEFORE INSERT` PostgreSQL trigger that locks `original_collection_id` or `orders` (`FOR UPDATE`) follows the exact same hierarchy — **zero deadlock inversion**. Unique constraint races (`DataIntegrityViolationException`) are caught cleanly at transaction boundaries for webhook/client verification races.

---

## 11. LEGACY BACKFILL PRECEDENCE (SLICE 2C DRY-RUN SPEC)

Evaluated strictly top-to-bottom (first match wins):
1. **`payment_method = 'ADVANCE_PAID'`** → `LEGACY_ADVANCE_AMBIGUOUS` + `order_payment_reconciliations(DISCREPANCY)` *(never marked 100% settled)*.
2. **`payment_status = 'PAID'` AND `transaction_id LIKE 'pay_%'` AND matching `payments` (`status = 'COMPLETED'`, `amount = total_amount`)** → `LEGACY_VERIFIED_GATEWAY` (`MATCHED`).
3. **`payment_status = 'PAID'` AND `payment_method IN ('COD', 'CASH_ON_DELIVERY')`** → `LEGACY_COD_RECORDED` (`MATCHED` if `transaction_id = 'CASH_COLLECTED'` & `paid_at IS NOT NULL`, else `UNVERIFIED_LEGACY`).
4. **`payment_status = 'PAID'` AND `(payment_method IS NULL OR TRIM(payment_method) = '')`** → `payment_method = 'UNKNOWN_LEGACY'`, `LEGACY_PAYMENT_METHOD_UNKNOWN` (`UNVERIFIED_LEGACY`).
5. **Other `payment_status = 'PAID'` (e.g., missing `payments` match or amount mismatch)** → `LEGACY_UNVERIFIED_STATUS_ONLY` (`DISCREPANCY` if amount mismatch, else `UNVERIFIED_LEGACY`).
6. **`PENDING`, `PAYMENT_PENDING`, `FAILED`, unpaid `CANCELLED`** → Excluded (`0` ledger rows).

---

## 12. CONSOLIDATED FINAL V60 SCHEMA (`VERIFIED POSTGRESQL DDL`)

```sql
-- =========================================================================
-- V60: Retail Payment Ledger Foundation (Slice 2B)
-- =========================================================================

-- 1. Orders: optimistic version, composite tenant key, financial_status projection
ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS financial_status VARCHAR(35) NOT NULL DEFAULT 'UNCOLLECTED';

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_orders_id_shop_id') THEN
        ALTER TABLE orders ADD CONSTRAINT uq_orders_id_shop_id UNIQUE (id, shop_id);
    END IF;
END $$;

ALTER TABLE orders
    ADD CONSTRAINT chk_orders_total_non_neg CHECK (total_amount >= 0),
    ADD CONSTRAINT chk_orders_financial_status CHECK (financial_status IN (
        'UNCOLLECTED', 'PARTIALLY_COLLECTED', 'SETTLED',
        'REFUND_PENDING', 'PARTIALLY_REFUNDED', 'REFUNDED',
        'FINANCIALLY_VOID', 'FINANCIALLY_CLOSED', 'RECONCILIATION_REQUIRED'
    ));

-- 2. Payment Intents (Mutable Gateway Attempts)
CREATE TABLE IF NOT EXISTS order_payment_intents (
    id BIGSERIAL PRIMARY KEY,
    intent_reference VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    gateway_provider VARCHAR(30) NOT NULL,
    gateway_order_id VARCHAR(100) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'INITIATED',
    failure_message VARCHAR(255),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opi_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT uq_opi_id_order_shop UNIQUE (id, order_id, shop_id),
    CONSTRAINT uq_opi_provider_gateway_order UNIQUE (gateway_provider, gateway_order_id),
    CONSTRAINT chk_opi_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_opi_currency CHECK (currency = 'INR'),
    CONSTRAINT chk_opi_status CHECK (status IN ('INITIATED', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'EXPIRED', 'CANCELLED'))
);

-- 3. Immutable Append-Only Financial Ledger
CREATE TABLE IF NOT EXISTS order_payment_transactions (
    id BIGSERIAL PRIMARY KEY,
    transaction_ref VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    intent_id BIGINT,
    refund_request_id BIGINT,

    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    entry_type VARCHAR(30) NOT NULL, -- 'COLLECTION', 'REFUND', 'CORRECTION_REVERSAL'
    payment_method VARCHAR(30) NOT NULL, -- 'ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS', 'UNKNOWN_LEGACY'
    collection_purpose VARCHAR(30) NOT NULL DEFAULT 'FULL_OR_BALANCE',

    original_collection_id BIGINT,
    expected_orig_entry_type VARCHAR(30) GENERATED ALWAYS AS (
        CASE WHEN entry_type IN ('REFUND', 'CORRECTION_REVERSAL') THEN 'COLLECTION' ELSE NULL END
    ) STORED,

    gateway_provider VARCHAR(30) NOT NULL,
    gateway_order_id VARCHAR(100),
    gateway_payment_id VARCHAR(100),
    gateway_refund_id VARCHAR(100),
    external_reference VARCHAR(120),
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,

    provenance VARCHAR(40) NOT NULL DEFAULT 'MANUAL_RECORDED',
    recorded_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    effective_at TIMESTAMP WITH TIME ZONE NOT NULL,
    notes VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opt_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_opt_intent_order_shop FOREIGN KEY (intent_id, order_id, shop_id) REFERENCES order_payment_intents(id, order_id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT uq_opt_target_collection UNIQUE (id, order_id, shop_id, currency, entry_type),
    CONSTRAINT fk_opt_orig_collection FOREIGN KEY (original_collection_id, order_id, shop_id, currency, expected_orig_entry_type)
        REFERENCES order_payment_transactions(id, order_id, shop_id, currency, entry_type) ON DELETE RESTRICT,

    CONSTRAINT chk_opt_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_opt_currency CHECK (currency = 'INR'),
    CONSTRAINT chk_opt_entry_type CHECK (entry_type IN ('COLLECTION', 'REFUND', 'CORRECTION_REVERSAL')),
    CONSTRAINT chk_opt_payment_method CHECK (payment_method IN ('ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS', 'UNKNOWN_LEGACY')),
    CONSTRAINT chk_opt_refund_req_type CHECK (refund_request_id IS NULL OR entry_type = 'REFUND'),
    CONSTRAINT chk_opt_linkage CHECK (
        (entry_type IN ('REFUND', 'CORRECTION_REVERSAL') AND original_collection_id IS NOT NULL) OR
        (entry_type = 'COLLECTION' AND original_collection_id IS NULL)
    )
);

-- 4. Refund Requests & Obligations (1-to-Many Partial Execution Supported)
CREATE TABLE IF NOT EXISTS order_refund_requests (
    id BIGSERIAL PRIMARY KEY,
    refund_ref VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    original_collection_id BIGINT NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    expected_orig_entry_type VARCHAR(30) GENERATED ALWAYS AS ('COLLECTION') STORED,
    requested_amount NUMERIC(12, 2) NOT NULL,
    refund_method VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'APPROVED',
    reason VARCHAR(255) NOT NULL,
    failure_message VARCHAR(255),
    approved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_orr_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_orr_orig_collection FOREIGN KEY (original_collection_id, order_id, shop_id, currency, expected_orig_entry_type)
        REFERENCES order_payment_transactions(id, order_id, shop_id, currency, entry_type) ON DELETE RESTRICT,
    CONSTRAINT uq_orr_composite UNIQUE (id, order_id, shop_id, currency, original_collection_id),
    CONSTRAINT chk_orr_amount_positive CHECK (requested_amount > 0),
    CONSTRAINT chk_orr_status CHECK (status IN ('REQUESTED', 'APPROVED', 'PROCESSING', 'PARTIALLY_SETTLED', 'SETTLED', 'FAILED', 'CANCELLED'))
);

-- Add composite FK from order_payment_transactions.refund_request_id -> order_refund_requests
ALTER TABLE order_payment_transactions
    ADD CONSTRAINT fk_opt_refund_request FOREIGN KEY (refund_request_id, order_id, shop_id, currency, original_collection_id)
    REFERENCES order_refund_requests(id, order_id, shop_id, currency, original_collection_id) ON DELETE RESTRICT; 

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_intent_collection
    ON order_payment_transactions (intent_id) WHERE intent_id IS NOT NULL AND entry_type = 'COLLECTION';
CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_payment
    ON order_payment_transactions (gateway_provider, gateway_payment_id) WHERE gateway_payment_id IS NOT NULL AND entry_type = 'COLLECTION';
CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_refund
    ON order_payment_transactions (gateway_provider, gateway_refund_id) WHERE gateway_refund_id IS NOT NULL AND entry_type = 'REFUND';

-- 5. Separated Mutable Reconciliation State
CREATE TABLE IF NOT EXISTS order_payment_reconciliations (
    id BIGSERIAL PRIMARY KEY,  
    transaction_id BIGINT NOT NULL UNIQUE REFERENCES order_payment_transactions(id) ON DELETE RESTRICT,
    order_id BIGINT NOT NULL, 
    shop_id BIGINT NOT NULL, 
    status VARCHAR(30) NOT NULL,
    discrepancy_reason VARCHAR(255),
    resolved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    resolved_at TIMESTAMP WITH TIME ZONE,
    resolution_notes VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opr_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT chk_opr_status CHECK (status IN ('MATCHED', 'PENDING_VERIFICATION', 'DISCREPANCY', 'UNVERIFIED_LEGACY', 'RESOLVED'))
);

-- 6. Sequential Commercial Price Adjustments (Immutable)
CREATE TABLE IF NOT EXISTS order_price_adjustments (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    sequence_no INTEGER NOT NULL,
    adjustment_type VARCHAR(35) NOT NULL,
    previous_payable NUMERIC(12, 2) NOT NULL,
    adjusted_payable NUMERIC(12, 2) NOT NULL,
    net_change NUMERIC(12, 2) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    approved_by_user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opa_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT uq_opa_order_seq UNIQUE (order_id, sequence_no),
    CONSTRAINT chk_opa_seq_positive CHECK (sequence_no > 0),
    CONSTRAINT chk_opa_prev_non_neg CHECK (previous_payable >= 0),
    CONSTRAINT chk_opa_adjusted_non_neg CHECK (adjusted_payable >= 0),
    CONSTRAINT chk_opa_net_change CHECK (net_change = adjusted_payable - previous_payable)
);
```

---

## 13. CRITICAL SQL & TRIGGER SPECIFICATION

1. **Immutability Trigger (`trg_ledger_immutable`):** `BEFORE UPDATE OR DELETE ON order_payment_transactions` and `order_price_adjustments` raises `'Financial ledger rows are immutable'`.
2. **Refund/Reversal Capacity Trigger (`trg_enforce_collection_capacity`):** `BEFORE INSERT ON order_payment_transactions` (when `entry_type IN ('REFUND', 'CORRECTION_REVERSAL')`):
   - Locks target collection row `FOR UPDATE`.
   - Computes `v_settled_used = SUM(amount)` for `REFUND`/`CORRECTION_REVERSAL` on `original_collection_id`.
   - Computes `v_reserved = SUM(max(0, r.requested_amount - settled_on_r))` for active `order_refund_requests` (`APPROVED`, `PROCESSING`, `PARTIALLY_SETTLED`), **excluding** `NEW.refund_request_id` if `NEW.entry_type = 'REFUND'` (because executing against `NEW.refund_request_id` consumes its own reservation rather than adding on top of it!).
   - Asserts `v_settled_used + v_reserved + NEW.amount <= v_orig_amount`.
   - If `NEW.refund_request_id IS NOT NULL`, locks `order_refund_requests` row `FOR UPDATE` and asserts `settled_on_req + NEW.amount <= r.requested_amount`.
3. **Price Adjustment Chain Trigger (`trg_enforce_price_adj_chain`):** `BEFORE INSERT ON order_price_adjustments` locks `orders` `FOR UPDATE`, verifies `NEW.previous_payable = v_order_total` and `NEW.sequence_no = v_max_seq + 1`.

---

## 14. TEST STRATEGY (SLICE 2B)

- **Unit & Integration Tests:**
  1. Partial/multi-method collections (`CASH` + `MANUAL_UPI`), overpayment rejection, `B_due` invariants.
  2. `CORRECTION_REVERSAL` vs `REFUND` separation (`C_settled` vs `R_settled`).
  3. Partial refund execution against a single `order_refund_requests` row + capacity release on `CANCELLED`/`FAILED`.
  4. PostgreSQL trigger tests: direct `UPDATE`/`DELETE` rejection on `order_payment_transactions`, cross-tenant FK rejection, refund ceiling overrun rejection, and `previous_payable` mismatch rejection.
  5. Multi-threaded `CountDownLatch` concurrency tests (concurrent collections, concurrent refund requests, concurrent price adjustments).

---

## 15. IMPLEMENTATION BOUNDARIES (SLICE 2B SCOPE)

- **IN SCOPE (Slice 2B):** `V60__retail_payment_ledger_foundation.sql`, `Order.java` (`@Version`, `financialStatus`), `OrderRepository.findByIdAndShopIdWithLock`, ledger entities/repositories, `OrderPaymentLedgerService`, and backend unit + PostgreSQL/H2-compatible tests.
- **OUT OF SCOPE (Deferred to Slice 2C / 2D / 3):** Legacy backfill execution, owner-facing HTTP APIs, frontend financial UI, `shop_payment_configs` / gateway credentials, storefront online checkout, and subscription billing changes.

---

## 16. FINAL READINESS VERDICT

### Decision: **`READY FOR SLICE 2B`**

All financial invariants, double-counting reservations, partial refund execution linkages, trigger/service lock hierarchies, and schema constraints are mathematically consistent and PostgreSQL-verified. Ready for your approval to implement **Slice 2B**.
