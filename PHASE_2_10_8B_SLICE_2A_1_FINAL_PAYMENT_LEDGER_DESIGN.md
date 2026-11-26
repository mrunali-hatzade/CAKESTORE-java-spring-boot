# CAKESTORE — PHASE 2.10.8B — SLICE 2A.1
## FINANCIAL DESIGN CORRECTIONS & FINAL PAYMENT LEDGER SCHEMA REVIEW

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Mode:** STRICTLY READ-ONLY  
**Previous Phase:** Slice 2A — Payment Ledger Architecture Audit  
**Database Baseline:** Flyway V59 (`V59__daily_operations_and_pos_foundation.sql`)  
**Target Migration (Future Slice 2B):** Flyway V60 (`V60__retail_payment_ledger_foundation.sql`)  
**Date:** 2026-11-26  

--- 

## 1. ACTUAL CURRENT ARCHITECTURE (VERIFIED FACTS)

Direct inspection of the repository confirms:
1. **Slice 1 Containment Active (`VERIFIED FACT`):**
   - `CustomerPaymentController.createCustomerPaymentOrder` returns `400 Bad Request` (`ONLINE_PAYMENT_UNAVAILABLE`).
   - `CustomerStorefrontService.placeGuestOrder` rejects `ONLINE_PAYMENT` / `RAZORPAY`.
   - `RazorpayService.createCustomerOrder` throws `IllegalStateException`.
   - `StorefrontCheckoutTab.tsx` disables `Pay Online` selection and preserves `COD` and `SELF_PICKUP`.
2. **Subscription Billing Independent (`VERIFIED FACT`):**
   - `OwnerPaymentController` and `WebhookController` Case B continue using corporate Razorpay credentials in `GlobalSettings` and writing to `payments`.
3. **Order Locking & Concurrency Baseline (`VERIFIED FACT`):**
   - `Order.java` (144 lines) has **no** `@Version` optimistic locking column.
   - `OrderRepository.java` has `findByOrderNumberWithLock` (`PESSIMISTIC_WRITE`), but does **not** yet have `findByIdAndShopIdWithLock`.
4. **Daily Operations Deferral (`VERIFIED FACT`):**
   - `DailyOperationsService.java` returns `paymentsCollectedSupported = false` and `outstandingBalanceSupported = false` until the retail payment ledger is implemented.

---

## 2. VERIFIED EXISTING FINANCIAL MUTATION PATHS

1. `CustomerStorefrontService.placeGuestOrder` — creates `COD` orders with `paymentStatus = "PENDING"`, `orderStatus = "NEW"`.
2. `OwnerInteractionService.convertToOrder` — converts custom cake requests; **line 298** sets `paymentStatus = "PAID"` when `paymentMethod = "ADVANCE_PAID"`, conflating partial advances with full payment.
3. `OrderService.updatePaymentStatus` (`PATCH /api/owner/orders/{id}/payment-status`) — mutates `order.paymentStatus` (`PAID`, `PENDING`, `REFUNDED`), sets `paidAt`, and writes `"CASH_COLLECTED"` or `"REFUND_ISSUED"` into `order.transactionId` with no `Payment` record or amount tracking.
4. `CustomerPaymentController.verifyCustomerPayment` — preserved for legacy pending Razorpay intents; updates `order.paymentStatus = "PAID"` and writes to `payments` (`failureReason = "ORDER:" + orderNumber`).
5. `CustomerPaymentController.cancelCustomerPayment` — marks `orderStatus = "CANCELLED"` and `paymentStatus = "FAILED"`.
6. `WebhookController.handleRazorpayWebhook` — preserved for legacy pending customer intents (with COD-hijack and amount/currency guards) and CakeStore subscriptions.

---

## 3. CONFIRMED LEGACY RISKS

1. **False Full-Paid Status on `ADVANCE_PAID` Custom Orders (`VERIFIED FACT`):** `OwnerInteractionService.convertToOrder` marks `ADVANCE_PAID` orders as `paymentStatus = 'PAID'`, obscuring how much advance was actually paid.
2. **Co-Mingled `payments` Table (`VERIFIED FACT`):** Legacy customer payments sit in `payments` without an `order_id` FK.
3. **Unconstrained Status Toggles (`VERIFIED FACT`):** `OrderDetailsModal.tsx` allows toggling `PENDING` / `PAID` / `REFUNDED` without amount, method, or audit evidence.
4. **ECB Encryption in `EncryptionConverter.java` (`VERIFIED FACT`):** Uses `Cipher.getInstance("AES")` (AES-128 ECB without random IV) — must not be used for future bakery gateway keys in Slice 3.

---

## 4. FINAL LEDGER ARCHITECTURE (SCOPE & SEPARATION)

The retail ledger is strictly separated from `payments` (CakeStore SaaS subscriptions) and comprises **5 focused tables**:
1. `order_payment_transactions` — **100% immutable** append-only financial inflows (`COLLECTION`), customer outflows (`REFUND`), and cashier typo contra-entries (`CORRECTION_REVERSAL`).
2. `order_payment_reconciliations` — **Mutable** reconciliation state separated from the immutable ledger (`Option A`), preserving financial evidence while allowing discrepancy resolution.
3. `order_payment_intents` — **Mutable** online gateway checkout attempts (`INITIATED` → `SUCCEEDED` | `FAILED` | `EXPIRED` | `CANCELLED`).
4. `order_price_adjustments` — **Immutable** commercial payable adjustment chain (`sequence_no`, `previous_payable`, `adjusted_payable`).
5. `order_refund_requests` — **Mutable lifecycle** separating refund obligation/approval (`REQUESTED` / `APPROVED`) from actual disbursal (`SETTLED` / `FAILED`).

> **Scope Decision (`shop_payment_configs`):** Deferred to **Slice 3** (`RECOMMENDATION`). Slice 2B focuses strictly on financial records, integrity, manual/offline collections, refunds, and legacy reconciliation without premature gateway credential coupling.

---

## 5. FINAL COLLECTION TRANSACTION MODEL (`order_payment_transactions`)

- **Immutable Fields (Never updated after `INSERT`):** `id`, `transaction_ref`, `order_id`, `shop_id`, `intent_id`, `amount`, `currency`, `entry_type`, `payment_method`, `collection_purpose`, `original_collection_id`, `expected_orig_entry_type`, `gateway_provider`, `gateway_order_id`, `gateway_payment_id`, `gateway_refund_id`, `external_reference`, `idempotency_key`, `provenance`, `recorded_by_user_id`, `effective_at`, `notes`, `created_at`.
- **Entry Types:** `COLLECTION`, `REFUND`, `CORRECTION_REVERSAL`.
- **Payment Methods:** `ONLINE_GATEWAY`, `CASH`, `MANUAL_UPI`, `CARD_POS`, `UNKNOWN_LEGACY` *(legacy backfill only; rejected by service for all new transactions)*.
- **Provenance Values:** `VERIFIED_GATEWAY`, `MANUAL_RECORDED`, `LEGACY_VERIFIED_GATEWAY`, `LEGACY_COD_RECORDED`, `LEGACY_ADVANCE_AMBIGUOUS`, `LEGACY_UNVERIFIED_STATUS_ONLY`, `LEGACY_PAYMENT_METHOD_UNKNOWN`.
- **Delete Behavior:** `ON DELETE RESTRICT` on `order_id`, `shop_id`, `intent_id`, and `original_collection_id`.

---

## 6. CORRECTION REVERSALS VS. ACTUAL REFUNDS

| Dimension | Actual Customer Refund (`REFUND`) | Cashier Mistake Reversal (`CORRECTION_REVERSAL`) |
| :--- | :--- | :--- |
| **Meaning** | Real money returned to customer (cash, UPI, or gateway refund). | Accounting contra-entry cancelling an erroneous manual `COLLECTION` (e.g. cashier typed ₹1,000 instead of ₹100 or customer never paid). |
| **Origin Linkage** | Must reference a valid `COLLECTION` via `original_collection_id`. | Must reference the erroneous manual `COLLECTION` via `original_collection_id`. |
| **Effect on $C_{\text{settled}}$** | Does **not** reduce $C_{\text{settled}}$ (money *was* collected, then refunded). | **Reduces** $C_{\text{settled}}$ ($C_{\text{settled}} = C_{\text{gross}} - C_{\text{reversed}}$), restoring $B_{\text{due}}$. |
| **Effect on $R_{\text{settled}}$** | **Increases** $R_{\text{settled}}$ (counted in refund reports). | Does **not** affect $R_{\text{settled}}$ (never pollutes customer refund metrics). |
| **Effect on Refund Allowance** | Consumes refundable cap of `original_collection_id`. | Consumes reversible/refundable cap of `original_collection_id` so a reversed collection cannot *also* be refunded. |

---

## 7. REFUND OBLIGATION & EXECUTION MODEL

1. **Approval / Obligation (`order_refund_requests`):**
   - Tracks `requested_amount`, `refund_method` (`GATEWAY_REFUND`, `CASH`, `MANUAL_UPI`), `status` (`REQUESTED`, `APPROVED`, `PROCESSING`, `SETTLED`, `FAILED`, `CANCELLED`), `reason`, `approved_by_user_id`, and `settled_transaction_id`.
   - `orders.approved_refund_obligation` ($O_{\text{refund}}$) equals the sum of `requested_amount` for `status IN ('APPROVED', 'PROCESSING', 'SETTLED')`.
2. **Execution:**
   - Only when cash/UPI handover is confirmed or gateway refund succeeds does the service insert a `REFUND` row in `order_payment_transactions` and transition `order_refund_requests.status = 'SETTLED'` with `settled_transaction_id`.
   - **Failed Refunds:** Transition `order_refund_requests.status = 'FAILED'` with `failure_message`; **zero** rows inserted into `order_payment_transactions`. Retries create a new execution attempt against the approved obligation without duplicating settled refunds.
3. **How Refund Integrity is Enforced (Exact Split):**
   - **PostgreSQL Enforced (DDL):**
     - `original_collection_id IS NOT NULL` for `REFUND` and `CORRECTION_REVERSAL` (`chk_opt_linkage`).
     - Same order, same shop, same currency, AND target must be `entry_type = 'COLLECTION'` enforced by composite FK `(original_collection_id, order_id, shop_id, currency, expected_orig_entry_type) REFERENCES order_payment_transactions(id, order_id, shop_id, currency, entry_type)` where `expected_orig_entry_type` is constrained to `'COLLECTION'` when `entry_type IN ('REFUND', 'CORRECTION_REVERSAL')`.
     - Thus, PostgreSQL physically blocks refunds referencing another refund, a correction reversal, a different order, a different shop, or a different currency.
   - **PostgreSQL Trigger + Transactional Service Enforced (Cumulative Limit):**
     - Service acquires `SELECT ... FOR UPDATE` on `orders` row FIRST, then `SELECT ... FOR UPDATE` on `original_collection_id` row, verifies `sum(settled REFUND + CORRECTION_REVERSAL + active order_refund_requests) + requested_amount <= original_collection.amount`.
     - A `BEFORE INSERT` PostgreSQL trigger on `order_payment_transactions` (and `order_refund_requests`) locks the target `original_collection_id` row `FOR UPDATE` and rejects any cumulative overrun at the DB boundary too.

---

## 8. RECONCILIATION ARCHITECTURE (OPTION A — SEPARATED MUTABLE STATE)

- **Decision:** **Option A** (`RECOMMENDATION`) — Keep `order_payment_transactions` 100% immutable (`BEFORE UPDATE OR DELETE` trigger), and store mutable reconciliation state in `order_payment_reconciliations` (`transaction_id` UNIQUE FK, `status` in `MATCHED`, `PENDING_VERIFICATION`, `DISCREPANCY`, `UNVERIFIED_LEGACY`, `RESOLVED`, plus `discrepancy_reason`, `resolved_by_user_id`, `resolved_at`, `resolution_notes`).
- **Why:** Resolves the Slice 2A contradiction where `reconciliation_status` on an immutable table could never be updated when an owner resolves a discrepancy. Financial evidence is never overwritten.

---

## 9. PAYMENT INTENT & CAPTURE INTEGRITY

- **1 Intent = Max 1 Settled Collection:** Enforced via partial unique index `UNIQUE (intent_id) WHERE intent_id IS NOT NULL AND entry_type = 'COLLECTION'`.
- **Multiple Attempts:** Multiple `order_payment_intents` can exist per order (e.g., failed attempt #1, expired attempt #2, succeeded attempt #3).
- **Partial Captures (v1 Policy):** Partial gateway captures are not initiated by CakeStore. If a gateway unexpectedly captures less than `intent.amount`, the system **never discards the captured money**: it records the actual captured amount in `order_payment_transactions` and inserts an `order_payment_reconciliations` row with `status = 'DISCREPANCY'` (`discrepancy_reason = 'PARTIAL_GATEWAY_CAPTURE'`).
- **Late Capture After Cancellation:** Recorded in `order_payment_transactions` (money arrived!), `orders.order_status` stays `CANCELLED` (no slot overbooking), `orders.financial_status = 'RECONCILIATION_REQUIRED'`, and a `DISCREPANCY` reconciliation record is created.
- **Amount Changes After Intent Creation:** If `orders.total_amount` changes while an intent is `INITIATED`, open uncaptured intents are marked `CANCELLED` inside the price-adjustment transaction so stale amounts cannot be captured cleanly without flagging.

---

## 10. ORDER-PRICE ADJUSTMENT ARCHITECTURE

- `order_price_adjustments` enforces a strict sequential chain per order: `sequence_no INTEGER NOT NULL`, `UNIQUE (order_id, sequence_no)`.
- Inside `@Transactional`, the service locks `orders` (`SELECT ... FOR UPDATE`), verifies `previous_payable == order.total_amount`, computes `net_change = adjusted_payable - previous_payable`, inserts the next `sequence_no` row, cancels open `INITIATED` intents if payable changed, and updates `orders.total_amount = adjusted_payable`.
- **Constraint:** `adjusted_payable >= 0` and `net_change = adjusted_payable - previous_payable`.

---

## 11. FINAL FINANCIAL INVARIANTS

Let:
- $A_{\text{payable}}$ = `orders.total_amount` (current authorized payable)
- $C_{\text{gross}}$ = $\sum \text{amount}$ (`entry_type = 'COLLECTION'`)
- $C_{\text{reversed}}$ = $\sum \text{amount}$ (`entry_type = 'CORRECTION_REVERSAL'`)
- **$C_{\text{settled}}$ (Effective Settled Collections)** = $C_{\text{gross}} - C_{\text{reversed}}$
- $C_{\text{pending}}$ = $\sum \text{amount}$ on `order_payment_intents` where `status IN ('INITIATED', 'PROCESSING')`
- **$R_{\text{settled}}$ (Settled Customer Refunds)** = $\sum \text{amount}$ (`entry_type = 'REFUND'`)
- **$O_{\text{refund}}$ (Approved Refund Obligation)** = $\sum \text{requested\_amount}$ on `order_refund_requests` where `status IN ('APPROVED', 'PROCESSING', 'SETTLED')`
- **$R_{\text{pending}}$ (Pending Refund Execution)** = $\sum \text{requested\_amount}$ on `order_refund_requests` where `status IN ('APPROVED', 'PROCESSING')` *(note: equals $\max(0, O_{\text{refund}} - R_{\text{settled}})$ when obligations are settled in full, and remains exact even if partial refund execution is supported)*
- **$C_{\text{net}}$ (Net Settled Collections)** = $C_{\text{settled}} - R_{\text{settled}}$
- **$B_{\text{due}}$ (Customer Balance Due)** = $\max(0, A_{\text{payable}} - C_{\text{settled}})$
  - *Rule:* `B_due` **never** includes `C_pending` (unsettled gateway attempts do not reduce customer balance until captured/settled).
  - *Overpayment:* If $C_{\text{settled}} > A_{\text{payable}} + O_{\text{refund}}$, excess $= C_{\text{settled}} - (A_{\text{payable}} + O_{\text{refund}})$ triggers `financial_status = 'RECONCILIATION_REQUIRED'`.

---

## 12. FINAL DATABASE SCHEMA (PROPOSED FLYWAY V60)

> **Read-only specification — no migration created.** `shop_payment_configs` is intentionally deferred to Slice 3.

```sql
-- =========================================================================
-- FINAL PROPOSED V60: Retail Payment Ledger Foundation (Slice 2B)
-- =========================================================================

-- 1. Orders tenant composite key, optimistic version, and financial summary
ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS approved_refund_obligation NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN IF NOT EXISTS financial_status VARCHAR(35) NOT NULL DEFAULT 'UNCOLLECTED';

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_orders_id_shop_id') THEN
        ALTER TABLE orders ADD CONSTRAINT uq_orders_id_shop_id UNIQUE (id, shop_id);
    END IF;
END $$;

ALTER TABLE orders
    ADD CONSTRAINT chk_orders_total_non_neg CHECK (total_amount >= 0),
    ADD CONSTRAINT chk_orders_refund_obl_non_neg CHECK (approved_refund_obligation >= 0),
    ADD CONSTRAINT chk_orders_financial_status CHECK (financial_status IN (
        'UNCOLLECTED', 'PARTIALLY_COLLECTED', 'SETTLED',
        'REFUND_PENDING', 'PARTIALLY_REFUNDED', 'REFUNDED',
        'FINANCIALLY_VOID', 'FINANCIALLY_CLOSED', 'RECONCILIATION_REQUIRED'
    ));

-- 2. Mutable Gateway Payment Intents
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

-- 3. Immutable Append-Only Retail Financial Ledger
CREATE TABLE IF NOT EXISTS order_payment_transactions (
    id BIGSERIAL PRIMARY KEY,
    transaction_ref VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    intent_id BIGINT,

    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    entry_type VARCHAR(30) NOT NULL, -- 'COLLECTION', 'REFUND', 'CORRECTION_REVERSAL'
    payment_method VARCHAR(30) NOT NULL, -- 'ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS', 'UNKNOWN_LEGACY'
    collection_purpose VARCHAR(30) NOT NULL DEFAULT 'FULL_OR_BALANCE',

    -- Origin Collection Linkage (PostgreSQL-enforced to target ONLY entry_type = 'COLLECTION')
    original_collection_id BIGINT,
    expected_orig_entry_type VARCHAR(30) GENERATED ALWAYS AS (
        CASE WHEN entry_type IN ('REFUND', 'CORRECTION_REVERSAL') THEN 'COLLECTION' ELSE NULL END
    ) STORED,

    gateway_provider VARCHAR(30) NOT NULL, -- 'RAZORPAY', 'OFFLINE', 'LEGACY'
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
    CONSTRAINT chk_opt_provenance CHECK (provenance IN (
        'VERIFIED_GATEWAY', 'MANUAL_RECORDED', 'LEGACY_VERIFIED_GATEWAY',
        'LEGACY_COD_RECORDED', 'LEGACY_ADVANCE_AMBIGUOUS',
        'LEGACY_UNVERIFIED_STATUS_ONLY', 'LEGACY_PAYMENT_METHOD_UNKNOWN'
    )),
    CONSTRAINT chk_opt_linkage CHECK (
        (entry_type IN ('REFUND', 'CORRECTION_REVERSAL') AND original_collection_id IS NOT NULL) OR
        (entry_type = 'COLLECTION' AND original_collection_id IS NULL)
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_intent_collection
    ON order_payment_transactions (intent_id)
    WHERE intent_id IS NOT NULL AND entry_type = 'COLLECTION';

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_payment
    ON order_payment_transactions (gateway_provider, gateway_payment_id)
    WHERE gateway_payment_id IS NOT NULL AND entry_type = 'COLLECTION';

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_refund
    ON order_payment_transactions (gateway_provider, gateway_refund_id)
    WHERE gateway_refund_id IS NOT NULL AND entry_type = 'REFUND';

-- 4. Separated Mutable Reconciliation State (Resolves Option A Immutability)
CREATE TABLE IF NOT EXISTS order_payment_reconciliations (
    id BIGSERIAL PRIMARY KEY,
    transaction_id BIGINT NOT NULL UNIQUE REFERENCES order_payment_transactions(id) ON DELETE RESTRICT,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL, -- 'MATCHED', 'PENDING_VERIFICATION', 'DISCREPANCY', 'UNVERIFIED_LEGACY', 'RESOLVED'
    discrepancy_reason VARCHAR(255),
    resolved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    resolved_at TIMESTAMP WITH TIME ZONE,
    resolution_notes VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opr_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT chk_opr_status CHECK (status IN ('MATCHED', 'PENDING_VERIFICATION', 'DISCREPANCY', 'UNVERIFIED_LEGACY', 'RESOLVED'))
);

-- 5. Sequential Commercial Order Price Adjustments (Immutable)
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
    CONSTRAINT chk_opa_adjusted_non_neg CHECK (adjusted_payable >= 0),
    CONSTRAINT chk_opa_net_change CHECK (net_change = adjusted_payable - previous_payable)
);

-- 6. Refund Obligations & Execution Lifecycle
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
    settled_transaction_id BIGINT UNIQUE REFERENCES order_payment_transactions(id) ON DELETE RESTRICT,
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_orr_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_orr_orig_collection FOREIGN KEY (original_collection_id, order_id, shop_id, currency, expected_orig_entry_type)
        REFERENCES order_payment_transactions(id, order_id, shop_id, currency, entry_type) ON DELETE RESTRICT,
    CONSTRAINT chk_orr_amount_positive CHECK (requested_amount > 0),
    CONSTRAINT chk_orr_status CHECK (status IN ('REQUESTED', 'APPROVED', 'PROCESSING', 'SETTLED', 'FAILED', 'CANCELLED'))
);

-- Indexes
CREATE INDEX IF NOT EXISTS idx_opt_order_entry ON order_payment_transactions(order_id, entry_type);
CREATE INDEX IF NOT EXISTS idx_opt_shop_effective ON order_payment_transactions(shop_id, effective_at);
CREATE INDEX IF NOT EXISTS idx_opt_orig_coll ON order_payment_transactions(original_collection_id) WHERE original_collection_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_opr_shop_status ON order_payment_reconciliations(shop_id, status);
CREATE INDEX IF NOT EXISTS idx_opi_order_status ON order_payment_intents(order_id, status);
CREATE INDEX IF NOT EXISTS idx_orr_order_status ON order_refund_requests(order_id, status);
```

---

## 13. CRITICAL SQL-LEVEL CONSTRAINTS & TRIGGERS

1. **Immutability Trigger:** `BEFORE UPDATE OR DELETE ON order_payment_transactions` and `order_price_adjustments` raises `'Financial ledger rows are immutable'`.
2. **Cumulative Refund / Reversal Ceiling Trigger:** `BEFORE INSERT ON order_payment_transactions` (when `entry_type IN ('REFUND', 'CORRECTION_REVERSAL')`) executes `SELECT amount INTO v_orig_amt FROM order_payment_transactions WHERE id = NEW.original_collection_id FOR UPDATE;` and verifies `COALESCE(SUM(amount), 0) + NEW.amount <= v_orig_amt`. Same lock + check on `order_refund_requests` `BEFORE INSERT OR UPDATE`.

---

## 14. CONCURRENCY STRATEGY

- **Canonical Lock Order:** Always acquire `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) on `orders` row FIRST (`OrderRepository.findByIdAndShopIdWithLock`), then on `original_collection_id` row in `order_payment_transactions` (if refunding/reversing). Uniform lock ordering eliminates deadlocks.
- **Optimistic Locking Fallback:** `orders.version` (`@Version`) catches any stale read-modify-write outside pessimistic lock paths.
- **Idempotency & Deduplication:** `idempotency_key` (`UNIQUE`) on manual collections and refund requests, `uq_opt_provider_payment` on gateway captures, and `webhook_events.event_id` (`UNIQUE`) on webhooks guarantee zero duplicate financial rows.

---

## 15. LEGACY RECONCILIATION PLAN

Preserves all existing columns on `orders` and `payments` untouched. Controlled backfill (Slice 2C) maps:
- `payment_status = 'PAID'` + matching `payments` (`status = 'COMPLETED'`, `provider_payment_id = transaction_id`, `amount = total_amount`) → `LEGACY_VERIFIED_GATEWAY` (`MATCHED`).
- `payment_status = 'PAID'` + `COD` (excluding `ADVANCE_PAID`) → `LEGACY_COD_RECORDED` (`UNVERIFIED_LEGACY` until owner confirms or `MATCHED` if `paid_at` + `CASH_COLLECTED` present).
- `payment_method = 'ADVANCE_PAID'` → `LEGACY_ADVANCE_AMBIGUOUS` + `order_payment_reconciliations(status = 'DISCREPANCY')` (never falsely marked 100% settled!).
- `payment_status = 'PAID'` + `payment_method IS NULL` → `payment_method = 'UNKNOWN_LEGACY'`, `provenance = 'LEGACY_PAYMENT_METHOD_UNKNOWN'`, `reconciliation = 'UNVERIFIED_LEGACY'`.
- `PENDING`, `PAYMENT_PENDING`, `FAILED`, `CANCELLED` unpaid → 0 ledger rows created.

---

## 16. TENANT-INTEGRITY & IDEMPOTENCY DESIGN

- **Tenant Integrity:** Composite FKs `(order_id, shop_id)` referencing `orders(id, shop_id)` across all 5 tables + `ShopAccessValidator` resolution from `@AuthenticationPrincipal CustomUserDetails`.
- **Idempotency:** Client-supplied UUID `Idempotency-Key` header required on all `POST` collection, correction, and refund endpoints; `uq_opt_provider_payment` and `uq_opt_provider_refund` for gateway events.

---

## 17. API CONTRACTS (FUTURE SLICE 2C)

- `GET /api/owner/orders/{orderId}/payments` — Summary ($A_{\text{payable}}, C_{\text{settled}}, R_{\text{settled}}, C_{\text{net}}, B_{\text{due}}, O_{\text{refund}}, R_{\text{pending}}$) + transactions + reconciliations + refund requests + price adjustments.
- `POST /api/owner/orders/{orderId}/payments/manual` (`Idempotency-Key`) — Records `CASH`, `MANUAL_UPI`, or `CARD_POS` collection (`amount <= B_due`).
- `POST /api/owner/orders/{orderId}/payments/{txId}/correct` (`Idempotency-Key`) — Records `CORRECTION_REVERSAL` (+ optional corrected `COLLECTION`).
- `POST /api/owner/orders/{orderId}/price-adjustments` — Appends sequential price adjustment and updates `orders.total_amount`.
- `POST /api/owner/orders/{orderId}/refund-requests` (`Idempotency-Key`) — Creates refund obligation (`APPROVED` or `REQUESTED`).
- `POST /api/owner/orders/{orderId}/refund-requests/{refundId}/execute` (`Idempotency-Key`) — Records `CASH` / `MANUAL_UPI` refund disbursal (or gateway refund in Slice 3) and settles request.
- `POST /api/owner/orders/{orderId}/reconciliations/{reconciliationId}/resolve` — Marks `DISCREPANCY` / `UNVERIFIED_LEGACY` as `RESOLVED` with resolution notes.
- `GET /api/owner/operations/payments-summary?date=YYYY-MM-DD` — Ledger-backed daily collections, method breakdown, refunds, and outstanding balances.

---

## 18. FRONTEND & SECURITY PLAN (FUTURE SLICE 2D)

- **UI (Warm Cream/Plum Design System):** Upgrade `OrderDetailsModal.tsx` with Financial Summary Strip, Payment Timeline (with provenance & reconciliation badges), Record Collection Modal (`CASH` / `MANUAL_UPI` / `CARD_POS` + partial amount), Correction Modal, and 2-step Refund Modal. Activate `DailyKpiGrid.tsx` `Payments Collected` and `Outstanding Balance` cards using `payments-summary` API.
- **Security:** `ShopAccessValidator` on all endpoints, `UNKNOWN_LEGACY` blocked for new API calls, `EncryptionConverter` AES-256-GCM upgrade deferred to Slice 3 alongside `shop_payment_configs`.

---

## 19. IMPLEMENTATION SEQUENCING & SLICE 2B FILES

1. **Slice 2B — Schema & Ledger Core:** `V60__retail_payment_ledger_foundation.sql`, `Order.java` (`@Version`, `financialStatus`, `approvedRefundObligation`), `OrderRepository.java` (`findByIdAndShopIdWithLock`), new entities/repos under `modules/payment/ledger/`, `OrderPaymentLedgerService.java`, and full unit + integration tests (including immutability trigger, concurrency, and refund ceiling tests).
2. **Slice 2C — Legacy Reconciliation & Owner APIs:** Pre-backfill diagnostic + idempotent backfill, `OwnerOrderPaymentController.java`, `OwnerInteractionService.java` fix for `ADVANCE_PAID`, `DailyOperationsService.java` activation.
3. **Slice 2D — Owner Frontend Ledger UI:** `OrderDetailsModal.tsx`, `DailyKpiGrid.tsx`, `types/order.ts`, `types/operations.ts`, `lib/api/orders.ts`.
4. **Slice 3 — Bakery-Owned Gateway Config & Direct Storefront Checkout:** AES-256-GCM converter, `shop_payment_configs`, provider validation, separated webhooks.

---

## 20. RISKS, UNRESOLVED DECISIONS & TEST STRATEGY

- **Unresolved Decisions:** (1) Should `OwnerInteractionService.convertToOrder` require an explicit `advanceAmount` when `ADVANCE_PAID` is chosen in Slice 2C? *(Recommended: Yes.)* (2) Should legacy `COD` orders with `paid_at` be marked `UNVERIFIED_LEGACY` or `MATCHED`? *(Recommended: `LEGACY_COD_RECORDED` + `UNVERIFIED_LEGACY` if `transactionId` != `CASH_COLLECTED`.)*
- **Blockers:** None for Slice 2B! Provider approval (Razorpay Partner OAuth vs Direct Keys) only blocks **Slice 3**, not Slice 2B's ledger foundation.
- **Test Strategy:** Pessimistic locking race tests (`CountDownLatch`), DB immutability trigger tests, refund ceiling tests (`REFUND + CORRECTION_REVERSAL <= collection.amount`), composite FK cross-tenant rejection tests, and `CORRECTION_REVERSAL` vs `REFUND` formula tests.

---
*Strictly Read-Only Design Report Complete. Ready for user approval to proceed with Slice 2B.*
