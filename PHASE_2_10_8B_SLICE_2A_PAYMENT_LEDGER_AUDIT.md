# CAKESTORE — PHASE 2.10.8B — SLICE 2A
## PAYMENT LEDGER FOUNDATION — READ-ONLY ARCHITECTURE & FINANCIAL INVARIANT AUDIT

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Mode:** STRICTLY READ-ONLY  
**Database Baseline:** Flyway V59 (`V59__daily_operations_and_pos_foundation.sql`)  
**Target Migration (Future Slice 2B):** Flyway V60 (`V60__retail_payment_ledger_foundation.sql`)  
**Date:** 2026-11-26  

---

## 1. CURRENT ARCHITECTURE CONFIRMED FROM ACTUAL CODE

Direct inspection of the repository confirms the following active state following **Phase 1 Slice 1** and **Phase 2.10.8B Slice 1 (Containment)**:

1. **Containment Active (Verified):**
   - `CustomerPaymentController.createCustomerPaymentOrder` (`POST /api/storefront/orders/{orderNumber}/create-payment-order`) returns `400 Bad Request` (`ONLINE_PAYMENT_UNAVAILABLE`).
   - `CustomerStorefrontService.placeGuestOrder` (`POST /api/storefront/shops/{shopId}/orders`) rejects `ONLINE_PAYMENT` and `RAZORPAY` requests.
   - `RazorpayService.createCustomerOrder` throws `IllegalStateException`.
   - `StorefrontCheckoutTab.tsx` disables `Pay Online` selection and preserves `COD` and `SELF_PICKUP`.
2. **Subscription Billing Preserved (Verified):**
   - `OwnerPaymentController` (`/api/owner/payments/initiate-subscription`, `/verify-subscription`) and `WebhookController` Case B continue to use CakeStore's corporate Razorpay credentials in `GlobalSettings` and write to `payments` (`subscription_id` / `plan_id`).
3. **Retail Order Financial State (Verified Gap):**
   - Retail customer orders still lack a transaction ledger. Financial state is stored as mutable scalar columns on `orders`: `total_amount`, `payment_status`, `payment_method`, `transaction_id`, `paid_at`, and `payment_notes`.
   - `DailyOperationsService.java` (lines 91–97) explicitly defers `paymentsCollected` and `outstandingBalance` (`paymentsCollectedSupported = false`, `outstandingBalanceSupported = false`) until the retail payment ledger is implemented.

---

## 2. EXISTING PAYMENT STATE & DATA STRUCTURES

| Table / Entity | Verified Columns / Fields | Current Role & Limitations |
| :--- | :--- | :--- |
| **`orders` (`Order.java`)** | `id`, `shop_id`, `customer_id`, `order_number`, `subtotal`, `delivery_charge`, `discount_amount`, `total_amount`, `payment_status`, `order_status`, `fulfillment_method`, `payment_method`, `transaction_id`, `paid_at`, `order_source`, `payment_notes` | Single `payment_status` string (`PENDING`, `PAID`, `FAILED`, `REFUNDED`). Cannot represent partial collections, advances, split payments, multiple transactions, or partial refunds. |
| **`payments` (`Payment.java`)** | `id`, `shop_id`, `subscription_id`, `plan_id`, `amount`, `currency`, `provider`, `provider_order_id`, `provider_payment_id`, `status`, `failure_reason`, `paid_at` | Designed for SaaS subscriptions. Lacks an `order_id` foreign key; legacy customer payments stored `"ORDER:" + orderNumber` inside `failure_reason` (`CustomerPaymentController.java:588`). |
| **`webhook_events` (`WebhookEvent.java`)** | `id`, `event_id` (unique), `event_type`, `processed_at` | Global deduplication table for Razorpay webhooks via `X-Razorpay-Event-Id`. |
| **`global_settings` (`GlobalSettings.java`)** | `razorpay_key_id`, `razorpay_key_secret` (encrypted), `razorpay_webhook_secret` (encrypted) | Singleton corporate credentials (`id = 1`). Must remain exclusively for CakeStore SaaS billing. |
| **`shop_payout_details` (`ShopPayoutDetails.java`)** | `bank_account_number`, `ifsc_code`, `beneficiary_name`, `upi_id`, `razorpay_account_id` | Stores bank payout coordinates and an unused `razorpay_account_id` Route assumption. Does not store per-shop gateway credentials or verification state. |

---

## 3. EXISTING FINANCIAL MUTATION PATHS (COMPLETE INVENTORY)

Every code path that mutates retail order financial state in the current codebase:

1. **`CustomerStorefrontService.placeGuestOrder` (`CustomerStorefrontService.java:1202-1205`)**
   - Sets `paymentMethod = request.getPaymentMethod()` (`COD` / `CASH_ON_DELIVERY`), `paymentStatus = "PENDING"`, `orderStatus = "NEW"`.
2. **`OwnerInteractionService.convertToOrder` (`OwnerInteractionService.java:292-350`)**
   - **CRITICAL LEGACY DEFECT DISCOVERED:** When converting a custom cake inquiry, line 298 sets:
     `paymentStatus = ("PAID".equalsIgnoreCase(paymentMethod) || "ADVANCE_PAID".equalsIgnoreCase(paymentMethod)) ? "PAID" : "PENDING";`
   - Thus, an order with `paymentMethod = "ADVANCE_PAID"` (partial deposit) was marked `paymentStatus = "PAID"` for the full `totalAmount`, creating false 100%-paid evidence.
3. **`OrderService.updatePaymentStatus` (`OrderService.java:155-199`)**
   - `PATCH /api/owner/orders/{id}/payment-status` (`OwnerOrderController.java:59`).
   - Directly overwrites `order.paymentStatus` (`PAID`, `PENDING`, `REFUNDED`), sets `paidAt = now()`, sets `transactionId = "CASH_COLLECTED"` or `"REFUND_ISSUED"`, and logs to `activityLogger`. Does **not** create a `Payment` record or track amount.
4. **`CustomerPaymentController.verifyCustomerPayment` (`CustomerPaymentController.java:178-335`)**
   - Preserved for legacy pending Razorpay intents. Updates `order.paymentStatus = "PAID"`, `order.transactionId = razorpayPaymentId`, and calls `savePaymentRecordIdempotent(...)` into `payments`.
5. **`CustomerPaymentController.cancelCustomerPayment` (`CustomerPaymentController.java:341-402`)**
   - Marks `order.orderStatus = "CANCELLED"`, `order.paymentStatus = "FAILED"`, and marks `Payment.status = "FAILED"`.
6. **`WebhookController.handleRazorpayWebhook` (`WebhookController.java:69-357`)**
   - Preserved for legacy pending customer intents (with Slice 1 containment guards against COD hijacking and amount/currency mismatch) and CakeStore SaaS subscriptions.

---

## 4. LEGACY PAYMENT RISKS

1. **False `PAID` Status on `ADVANCE_PAID` Custom Orders:** `OwnerInteractionService` marked `ADVANCE_PAID` custom cakes as `paymentStatus = 'PAID'`, making it impossible to know from `orders` alone whether the full total or only a partial advance was collected.
2. **Co-Mingled `payments` Table:** Mixing SaaS subscription payments with customer retail payments in `payments` risks reporting leaks and foreign-key ambiguity (`failure_reason = "ORDER:..."`).
3. **Binary COD & Refund Mutability:** `OrderDetailsModal.tsx` (lines 306-358) lets owners flip `PENDING -> PAID -> PENDING -> REFUNDED` with no amount entry, no method distinction (Cash vs. Standee UPI), and no immutable history.
4. **No Overpayment / Duplicate Capture Isolation:** `orders.totalAmount` cannot represent duplicate gateway captures or approved retention fees on cancelled orders.

---

## 5. PROPOSED LEDGER ARCHITECTURE

To eliminate ambiguity between **checkout attempts**, **order price changes**, and **realized money movement**, the retail payment domain is separated into three distinct, auditable tables (completely independent of the SaaS `payments` table):

1. **`order_payment_transactions` (Immutable Retail Financial Ledger):**
   - Records **only** actual financial events: `COLLECTION` and `REFUND`.
   - Never updated or deleted (`APPEND-ONLY`).
   - Supports `CASH`, `MANUAL_UPI`, `CARD_POS`, `ONLINE_GATEWAY`, and `UNKNOWN_LEGACY` (for unverified historical imports only; banned for new transactions via trigger/service).
   - **Collection Corrections (Cashier Mistakes):** If a cashier records ₹1,000 Cash instead of ₹100 Cash, the system does **not** edit the row. It posts a compensating contra-entry (`entry_type = 'REFUND'` or `COLLECTION_REVERSAL`—see Section 8 on whether to keep `COLLECTION_REVERSAL` distinct from customer `REFUND`!) and posts the corrected ₹100 `COLLECTION`.
   - *Design Challenge Resolved:* Should a cashier mistake reversal be recorded as `REFUND`? **NO!** Recording a cashier typo reversal as a `REFUND` would pollute refund analytics and falsely notify/appear as a customer refund! Therefore, `entry_type` MUST support:
     - `COLLECTION` (positive cash/gateway inflow)
     - `REFUND` (actual money returned to customer)
     - `CORRECTION_REVERSAL` (internal contra-entry reversing an erroneous manual `COLLECTION`, linked via `original_collection_id`, excluded from customer refund metrics)
2. **`order_payment_intents` (Mutable Gateway Attempt Lifecycle):**
   - Tracks online checkout attempts (`INITIATED` → `PROCESSING` → `SUCCEEDED` | `FAILED` | `EXPIRED` | `CANCELLED`).
   - Multiple intents may exist per order (e.g., customer retries after a failed UPI attempt, or pays an advance first and balance later).
   - A `SUCCEEDED` intent materializes exactly one `COLLECTION` row in `order_payment_transactions` (enforced by unique `intent_id` or `idempotency_key`).
3. **`order_price_adjustments` (Commercial Payable Audit Trail):**
   - Tracks authorized changes to `orders.total_amount` (e.g., delivery fee update, custom cake add-on, discount, cancellation waiver/retention fee).
   - Completely separate from money collected or refunded.
4. **`order_refund_obligations` (or columns + audit table):**
   - Separates **Refund Approval/Obligation** ($O_{\text{refund}}$) from **Refund Execution** (`order_payment_transactions` where `entry_type = 'REFUND'`).

---

## 6. PROPOSED SCHEMA WITH SQL-LEVEL DESIGN DETAILS (TARGET FLYWAY V60)

> **Note:** Read-only audit specification. No migration file is created in Slice 2A.

```sql
-- =========================================================================
-- PROPOSED V60: Retail Payment Ledger, Intents & Commercial Adjustments
-- =========================================================================

-- 1. Support composite (id, shop_id) foreign keys on orders
ALTER TABLE orders
    ADD CONSTRAINT uq_orders_id_shop_id UNIQUE (id, shop_id);

-- Optional denormalized summary columns on orders for fast read queries
-- (Maintained transactionally by OrderPaymentLedgerService)
ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS approved_refund_obligation NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN IF NOT EXISTS financial_status VARCHAR(35) NOT NULL DEFAULT 'UNCOLLECTED',
    ADD CONSTRAINT chk_orders_approved_refund_non_neg CHECK (approved_refund_obligation >= 0),
    ADD CONSTRAINT chk_orders_financial_status CHECK (financial_status IN (
        'UNCOLLECTED', 'PARTIALLY_COLLECTED', 'SETTLED',
        'REFUND_PENDING', 'PARTIALLY_REFUNDED', 'REFUNDED',
        'FINANCIALLY_VOID', 'FINANCIALLY_CLOSED', 'RECONCILIATION_REQUIRED'
    ));

-- 2. Bakery-Owned Gateway Configurations (Used in Slice 3; schema-ready)
CREATE TABLE IF NOT EXISTS shop_payment_configs (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    provider VARCHAR(30) NOT NULL,
    is_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    is_verified BOOLEAN NOT NULL DEFAULT FALSE,
    verified_at TIMESTAMP WITH TIME ZONE,
    encrypted_key_id VARCHAR(500),
    encrypted_key_secret VARCHAR(500),
    encrypted_webhook_secret VARCHAR(500),
    custom_upi_vpa VARCHAR(100),
    custom_upi_payee_name VARCHAR(150),
    custom_upi_qr_url VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_shop_payment_provider UNIQUE (shop_id, provider),
    CONSTRAINT chk_spc_provider CHECK (provider IN ('RAZORPAY', 'CASHFREE', 'MANUAL_UPI'))
);

-- 3. Mutable Gateway Payment Intents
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

-- 4. Immutable Retail Financial Ledger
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
    collection_purpose VARCHAR(30) NOT NULL DEFAULT 'FULL_OR_BALANCE', -- 'ADVANCE', 'FULL_OR_BALANCE', 'SPLIT_PART', 'REFUND_DISBURSAL', 'CORRECTION'

    -- Mandatory linkage for REFUND and CORRECTION_REVERSAL
    original_collection_id BIGINT,

    -- Gateway / External Reference Metadata
    gateway_provider VARCHAR(30) NOT NULL, -- 'RAZORPAY', 'OFFLINE', 'LEGACY'
    gateway_order_id VARCHAR(100),
    gateway_payment_id VARCHAR(100),
    gateway_refund_id VARCHAR(100),
    external_reference VARCHAR(120), -- UPI UTR / POS RRN / Receipt #
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,

    -- Provenance, Reconciliation & Audit
    provenance VARCHAR(40) NOT NULL DEFAULT 'VERIFIED_TRANSACTION',
    reconciliation_status VARCHAR(30) NOT NULL DEFAULT 'MATCHED', -- 'MATCHED', 'PENDING_VERIFICATION', 'DISCREPANCY', 'UNVERIFIED_LEGACY'
    recorded_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    effective_at TIMESTAMP WITH TIME ZONE NOT NULL,
    notes VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    -- Tenant & Referential Integrity
    CONSTRAINT fk_opt_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_opt_intent_order_shop FOREIGN KEY (intent_id, order_id, shop_id) REFERENCES order_payment_intents(id, order_id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT uq_opt_id_order_shop_currency UNIQUE (id, order_id, shop_id, currency),
    CONSTRAINT fk_opt_orig_collection FOREIGN KEY (original_collection_id, order_id, shop_id, currency)
        REFERENCES order_payment_transactions(id, order_id, shop_id, currency) ON DELETE RESTRICT,

    -- Financial Invariants
    CONSTRAINT chk_opt_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_opt_currency CHECK (currency = 'INR'),
    CONSTRAINT chk_opt_entry_type CHECK (entry_type IN ('COLLECTION', 'REFUND', 'CORRECTION_REVERSAL')),
    CONSTRAINT chk_opt_payment_method CHECK (payment_method IN ('ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS', 'UNKNOWN_LEGACY')),
    CONSTRAINT chk_opt_provenance CHECK (provenance IN (
        'VERIFIED_GATEWAY', 'MANUAL_RECORDED', 'LEGACY_VERIFIED_GATEWAY',
        'LEGACY_COD_RECORDED', 'LEGACY_ADVANCE_AMBIGUOUS',
        'LEGACY_UNVERIFIED_STATUS_ONLY', 'LEGACY_PAYMENT_METHOD_UNKNOWN'
    )),
    CONSTRAINT chk_opt_reconciliation CHECK (reconciliation_status IN (
        'MATCHED', 'PENDING_VERIFICATION', 'DISCREPANCY', 'UNVERIFIED_LEGACY'
    )),
    CONSTRAINT chk_opt_linkage CHECK (
        (entry_type IN ('REFUND', 'CORRECTION_REVERSAL') AND original_collection_id IS NOT NULL) OR
        (entry_type = 'COLLECTION' AND original_collection_id IS NULL)
    )
);

-- Provider-aware uniqueness for gateway captures and refunds
CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_payment
    ON order_payment_transactions (gateway_provider, gateway_payment_id)
    WHERE gateway_payment_id IS NOT NULL AND entry_type = 'COLLECTION';

CREATE UNIQUE INDEX IF NOT EXISTS uq_opt_provider_refund
    ON order_payment_transactions (gateway_provider, gateway_refund_id)
    WHERE gateway_refund_id IS NOT NULL AND entry_type = 'REFUND';

-- 5. Commercial Order Price Adjustments (Audit Trail for Payable Changes)
CREATE TABLE IF NOT EXISTS order_price_adjustments (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    adjustment_type VARCHAR(35) NOT NULL, -- 'ADDON_ADDED', 'ITEM_MODIFIED', 'DELIVERY_UPDATED', 'DISCOUNT_APPLIED', 'CANCELLATION_SETTLEMENT'
    previous_payable NUMERIC(12, 2) NOT NULL,
    adjusted_payable NUMERIC(12, 2) NOT NULL,
    net_change NUMERIC(12, 2) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    approved_by_user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_opa_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT chk_opa_adjusted_non_neg CHECK (adjusted_payable >= 0),
    CONSTRAINT chk_opa_net_change CHECK (net_change = adjusted_payable - previous_payable)
);

-- 6. Refund Requests / Approvals (Separates Obligation from Disbursal)
CREATE TABLE IF NOT EXISTS order_refund_requests (
    id BIGSERIAL PRIMARY KEY,
    refund_ref VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    original_collection_id BIGINT NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    requested_amount NUMERIC(12, 2) NOT NULL,
    refund_method VARCHAR(30) NOT NULL, -- 'GATEWAY_REFUND', 'CASH', 'MANUAL_UPI'
    status VARCHAR(30) NOT NULL DEFAULT 'APPROVED', -- 'REQUESTED', 'APPROVED', 'PROCESSING', 'SETTLED', 'FAILED', 'CANCELLED'
    reason VARCHAR(255) NOT NULL,
    failure_message VARCHAR(255),
    approved_by_user_id BIGINT REFERENCES users(id) ON DELETE RESTRICT,
    settled_transaction_id BIGINT REFERENCES order_payment_transactions(id) ON DELETE RESTRICT,
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_orr_order_shop FOREIGN KEY (order_id, shop_id) REFERENCES orders(id, shop_id) ON DELETE RESTRICT,
    CONSTRAINT fk_orr_orig_collection FOREIGN KEY (original_collection_id, order_id, shop_id, currency)
        REFERENCES order_payment_transactions(id, order_id, shop_id, currency) ON DELETE RESTRICT,
    CONSTRAINT chk_orr_amount_positive CHECK (requested_amount > 0),
    CONSTRAINT chk_orr_status CHECK (status IN ('REQUESTED', 'APPROVED', 'PROCESSING', 'SETTLED', 'FAILED', 'CANCELLED'))
);

-- Indexes
CREATE INDEX IF NOT EXISTS idx_opt_order_entry ON order_payment_transactions(order_id, entry_type);
CREATE INDEX IF NOT EXISTS idx_opt_shop_effective ON order_payment_transactions(shop_id, effective_at);
CREATE INDEX IF NOT EXISTS idx_opi_order_status ON order_payment_intents(order_id, status);
CREATE INDEX IF NOT EXISTS idx_orr_order_status ON order_refund_requests(order_id, status);
```

*Note on Database Immutability:* A PostgreSQL `BEFORE UPDATE OR DELETE` trigger on `order_payment_transactions` and `order_price_adjustments` should raise an exception (`RAISE EXCEPTION 'Financial ledger rows are immutable'`) so even direct SQL/JPA bugs cannot mutate historical financial records.

---

## 7. FINANCIAL INVARIANT DEFINITIONS (CHALLENGED & CORRECTED)

Evaluating the proposed formulas reveals a crucial subtlety regarding **Cashier Mistake Reversals** (`CORRECTION_REVERSAL`):

- Let:
  - $A_{\text{payable}}$ = Current authorized payable on `orders.total_amount` (updated only via `order_price_adjustments` or initial order creation).
  - $C_{\text{gross}}$ = $\sum \text{amount}$ where `entry_type = 'COLLECTION'`.
  - $C_{\text{reversed}}$ = $\sum \text{amount}$ where `entry_type = 'CORRECTION_REVERSAL'`.
  - **$C_{\text{settled}}$ (Effective Settled Collections)** = $C_{\text{gross}} - C_{\text{reversed}}$.
  - **$R_{\text{settled}}$ (Total Settled Customer Refunds)** = $\sum \text{amount}$ where `entry_type = 'REFUND'`.
  - **$C_{\text{net}}$ (Net Collections Retained)** = $C_{\text{settled}} - R_{\text{settled}}$.
  - **$O_{\text{refund}}$ (Approved Refund Obligation)** = Explicit sum of `requested_amount` on `order_refund_requests` where `status IN ('APPROVED', 'PROCESSING', 'SETTLED')`.
  - **$R_{\text{pending}}$ (Pending Refund Due)** = $\max(0, O_{\text{refund}} - R_{\text{settled}})$.
  - **$B_{\text{due}}$ (Customer Balance Due)** = $\max(0, A_{\text{payable}} - C_{\text{settled}})$.

### Why `CORRECTION_REVERSAL` Must Subtract from $C_{\text{settled}}$ (Unlike `REFUND`)
- If a customer owes ₹1,000, pays ₹0, and the cashier accidentally records ₹1,000 Cash, $C_{\text{gross}} = 1000$. When the cashier posts a ₹1,000 `CORRECTION_REVERSAL`, $C_{\text{settled}} = 1000 - 1000 = 0$, restoring $B_{\text{due}} = ₹1,000$ without creating a fake ₹1,000 customer refund!
- Conversely, if a customer legitimately paid ₹1,000 and receives a ₹300 damage `REFUND`, $C_{\text{settled}}$ stays ₹1,000 (so $B_{\text{due}} = \max(0, 1000 - 1000) = 0$ — customer does NOT owe ₹300 back!), while $C_{\text{net}} = ₹700$.

### Edge Cases Verified:
1. **Pending Gateway Intents ($C_{\text{pending}}$):** Tracked in `order_payment_intents` (`INITIATED`, `PROCESSING`). Never included in $C_{\text{settled}}$ or $B_{\text{due}}$ until settled.
2. **Overpayments / Duplicate Captures:** If a late webhook or second browser tab captures a second ₹1,000 on a ₹1,000 order, $C_{\text{settled}} = ₹2,000 > A_{\text{payable}}$. The service records the second verified capture (`reconciliation_status = 'DISCREPANCY'`), sets `orders.financial_status = 'RECONCILIATION_REQUIRED'`, and surfaces the ₹1,000 excess for refund approval.
3. **Order Cancellation:** Operational `CANCELLED` status does NOT auto-set $O_{\text{refund}}$. If ₹500 advance was collected and bakery retention policy charges ₹200, owner records a `CANCELLATION_SETTLEMENT` adjustment setting $A_{\text{payable}} = ₹200$ and approves a ₹300 refund request ($O_{\text{refund}} = ₹300$).

---

## 8. REFUND MODEL & ENFORCEMENT

1. **Two-Phase Refund Lifecycle:**
   - **Phase 1 (Obligation / Approval):** Creates an `order_refund_requests` row (`APPROVED`) linked to `original_collection_id`.
   - **Phase 2 (Execution / Disbursal):** Executes gateway refund API (for `ONLINE_GATEWAY` when Slice 3 is live) or records cash/UPI handover (`CASH` / `MANUAL_UPI`). Only upon confirmation does it insert an immutable `REFUND` row in `order_payment_transactions` and update `order_refund_requests.status = 'SETTLED'`.
2. **Database vs. Transactional Enforcement:**
   - **PostgreSQL Enforced:** `original_collection_id IS NOT NULL` (`chk_opt_linkage`), same order/shop/currency (`fk_opt_orig_collection` composite FK on `(id, order_id, shop_id, currency)`), positive amounts (`chk_opt_amount_positive`), and unique `gateway_refund_id` (`uq_opt_provider_refund`).
   - **Transactional Application Enforced (with Pessimistic Row Lock):** Inside `@Transactional`, the service locks the `Order` row and the target `original_collection_id` row (`SELECT ... FOR UPDATE`), computes `alreadyRefundedAndReversed = sum(REFUND + CORRECTION_REVERSAL for original_collection_id) + sum(pending order_refund_requests for original_collection_id)`, and rejects if `alreadyRefundedAndReversed + requestedAmount > originalCollection.amount`.

---

## 9. IDEMPOTENCY DESIGN

| Operation | Idempotency Mechanism | Scope & Concurrency Behavior |
| :--- | :--- | :--- |
| **Manual Collection (Cash / UPI / POS)** | Client-generated `Idempotency-Key` header (UUID) stored in `order_payment_transactions.idempotency_key` (`UNIQUE`) | Same key returns the existing transaction (`200 OK`) instead of inserting a duplicate row on double-click/network retry. |
| **Gateway Payment Capture (Verify / Webhook)** | `uq_opt_provider_payment` on `(gateway_provider, gateway_payment_id)` + `webhook_events.event_id` (`UNIQUE`) | Concurrent `verify-payment` + `payment.captured` webhook race hits the partial unique index; loser catches `DataIntegrityViolationException` and returns the existing transaction. |
| **Refund Approval & Execution** | `order_refund_requests.idempotency_key` (`UNIQUE`) + `uq_opt_provider_refund` | Retrying a failed refund uses a new execution attempt against the same `order_refund_requests` row without creating a duplicate `REFUND` ledger entry. |

---

## 10. TENANT-INTEGRITY DESIGN

- **Composite Foreign Keys:** `orders` exposes `UNIQUE (id, shop_id)`. Both `order_payment_intents`, `order_payment_transactions`, `order_price_adjustments`, and `order_refund_requests` reference `orders(id, shop_id)`. PostgreSQL physically rejects any cross-shop order reference.
- **Service-Layer Isolation:** Every owner endpoint resolves `Shop` strictly via `ShopAccessValidator.validateOrderArchiveAccess(ownerId)` / `validateOrderFulfillmentAccess(ownerId)`. No `shopId` parameter from the frontend is trusted.

---

## 11. LEGACY RECONCILIATION STRATEGY

A **Reconciliation-First** strategy avoids fabricating evidence:

1. **Read-Only Audit Report (Pre-Backfill):** Categorize every historical order in `orders` into 6 explicit buckets:
   - **Bucket A (`LEGACY_VERIFIED_GATEWAY`):** `payment_status = 'PAID'`, `transaction_id LIKE 'pay_%'`, matching `payments` row with `status = 'COMPLETED'` and matching amount.
   - **Bucket B (`LEGACY_COD_RECORDED`):** `payment_status = 'PAID'`, `payment_method IN ('COD', 'CASH_ON_DELIVERY')`, `order_source != 'CUSTOM_INQUIRY'` (not `ADVANCE_PAID`).
   - **Bucket C (`LEGACY_ADVANCE_AMBIGUOUS`):** `payment_method = 'ADVANCE_PAID'` (from `OwnerInteractionService.convertToOrder`). **Must NOT be auto-assumed as 100% collected** — flagged `reconciliation_status = 'DISCREPANCY'` for owner review.
   - **Bucket D (`LEGACY_PAYMENT_METHOD_UNKNOWN`):** `payment_status = 'PAID'`, `payment_method IS NULL OR ''`. Migrated with `payment_method = 'UNKNOWN_LEGACY'`, `reconciliation_status = 'UNVERIFIED_LEGACY'` (never falsely labeled `CASH`).
   - **Bucket E (`LEGACY_UNVERIFIED_STATUS_ONLY`):** `payment_status = 'PAID'`, non-COD/non-gateway or missing `payments` match. Marked `UNVERIFIED_LEGACY`.
   - **Bucket F (`UNPAID / PENDING / CANCELLED`):** No ledger rows created.
2. **Idempotent Backfill:** Uses `idempotency_key = 'LEGACY_BACKFILL_ORD_' || order.id` so backfill can be safely re-run without duplicates.

---

## 12. SECURITY ARCHITECTURE

- **Credential Storage (Slice 3 Prep):** Per-shop gateway secrets stored in `shop_payment_configs` encrypted via AES-256-GCM using `APP_ENCRYPTION_SECRET` (never stored in DB). `EncryptionConverter.java` currently uses `"AES"` (ECB mode, 16-byte padded key) — **must be upgraded to AES-256-GCM with random IV per encryption** before storing bakery gateway keys in Slice 3.
- **Zero Secret Exposure:** `encrypted_key_secret` and `encrypted_webhook_secret` are never serialized to any DTO or frontend response.
- **Role & Authorization:** Manual collection, price adjustment, and refund endpoints require `ROLE_SHOP_OWNER` + `ShopAccessValidator` ownership check.

---

## 13. API SPECIFICATION (FUTURE SLICE 2B/2C)

All endpoints resolve `shop` from `@AuthenticationPrincipal CustomUserDetails` via `ShopAccessValidator`.

1. `GET /api/owner/orders/{orderId}/payments` — Returns financial summary ($A_{\text{payable}}, C_{\text{settled}}, R_{\text{settled}}, C_{\text{net}}, B_{\text{due}}, O_{\text{refund}}, R_{\text{pending}}$), immutable `transactions[]`, `refundRequests[]`, and `priceAdjustments[]`.
2. `POST /api/owner/orders/{orderId}/payments/manual` — Headers: `Idempotency-Key`. Body: `{ amount, paymentMethod: 'CASH'|'MANUAL_UPI'|'CARD_POS', collectionPurpose, externalReference, effectiveAt, notes }`. Validates `amount <= B_due`.
3. `POST /api/owner/orders/{orderId}/payments/{txId}/correct` — Headers: `Idempotency-Key`. Body: `{ reason, correctedAmount? }`. Posts `CORRECTION_REVERSAL` (and optional corrected `COLLECTION`).
4. `POST /api/owner/orders/{orderId}/price-adjustments` — Body: `{ adjustmentType, adjustedPayable, reason }`.
5. `POST /api/owner/orders/{orderId}/refunds` — Headers: `Idempotency-Key`. Body: `{ originalCollectionId, amount, refundMethod: 'CASH'|'MANUAL_UPI'|'GATEWAY_REFUND', reason }`.
6. `GET /api/owner/operations/payments-summary?date=YYYY-MM-DD` — Powers Daily Operations Dashboard KPIs (`Payments Collected`, `Outstanding Balance`, method breakdown) strictly from `order_payment_transactions`!
7. *(Slice 3)* `POST /api/storefront/orders/{orderNumber}/payment-intents` & `POST /api/storefront/orders/{orderNumber}/verify-payment` (using bakery's own verified gateway).

---

## 14. FRONTEND DESIGN PLAN (CAKESTORE DESIGN SYSTEM)

Using CakeStore's warm cream (`#FAF6F0`), plum (`#5C2434`), and espresso (`#2C1810`) design tokens:
1. **Order Details Modal / Drawer (`OrderDetailsModal.tsx`):**
   - Replace the simplistic `Pending / Paid / Refunded` dropdown for orders with a **Financial Summary Strip** (Payable, Collected, Refunded, Balance Due).
   - Add **Payment Timeline** showing each transaction's date, method badge, reference/UTR, provenance badge (e.g., `Unverified Legacy` if applicable), and recorded-by user.
   - Add **Record Payment Modal** (`Cash`, `Manual UPI` with UTR input, `Card/POS`, supporting partial amounts up to Balance Due).
   - Add **Issue Refund / Correction Modal** selecting the specific original collection, displaying max refundable amount, and requiring a reason.
2. **Daily Operations Dashboard (`DailyKpiGrid.tsx`):**
   - Replace the current `"Phase 2.10.8B — Ledger integration pending"` placeholders on **Payments Collected** and **Outstanding Balance** with live ledger-backed totals (excluding `CORRECTION_REVERSAL` from refunds and clearly flagging unverified legacy totals if any).

---

## 15. CONCURRENCY & TRANSACTIONAL SAFETY

- **Row-Level Locking:** `OrderRepository.findByIdAndShopIdWithLock(orderId, shopId)` (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) serializes concurrent collections, refunds, price adjustments, and cancellations on the same order.
- **Lock Ordering:** Always lock `orders` row FIRST, then `order_payment_transactions` (`original_collection_id`) if refunding, preventing deadlocks.
- **Unique Constraints as Last Line of Defense:** `idempotency_key` and `uq_opt_provider_payment` guarantee zero duplicate financial rows even under concurrent webhook + client verification races.

---

## 16. IMPLEMENTATION PHASES (SLICE 2 SEQUENCING)

1. **Slice 2B — Schema & Ledger Core (Backend):**
   - Flyway `V60` migration (`orders` composite unique key + ledger/intent/adjustment/refund tables + immutability trigger).
   - JPA Entities, Repositories (with `PESSIMISTIC_WRITE` locks), `OrderPaymentLedgerService`, and comprehensive unit/integration tests.
2. **Slice 2C — Legacy Reconciliation & Owner Ledger APIs:**
   - Read-only reconciliation diagnostic endpoint/report + idempotent backfill script.
   - Owner manual collection, correction reversal, price adjustment, and refund endpoints + `DailyOperationsService` KPI activation.
3. **Slice 2D — Owner Frontend Payment Ledger UI:**
   - Upgrade `OrderDetailsModal.tsx`, add Record Collection / Refund modals, and activate `DailyKpiGrid.tsx` live metrics.
4. **Slice 3 (Separate Future Phase) — Bakery-Owned Gateway Config & Direct Storefront Checkout:**
   - Upgrade `EncryptionConverter` to AES-256-GCM, implement `ShopPaymentConfigService`, owner gateway UI, separated `/api/webhooks/storefront/razorpay/{shopId}`, and storefront checkout re-enablement.

---

## 17. RISKS & UNRESOLVED DECISIONS

1. **Unverified Assumption / Provider Dependency:** Direct bakery Razorpay API keys vs. Razorpay Partner OAuth (Slice 3) still requires provider/legal confirmation; Slice 2 ledger is provider-agnostic and unblocked.
2. **`EncryptionConverter.java` Weakness (Verified Fact):** Currently uses AES-128 ECB without random IV (`Cipher.getInstance("AES")`). Safe for existing `GlobalSettings` compatibility, but **must be upgraded** (e.g., new `GcmEncryptionConverter`) before Slice 3 stores per-shop secrets.
3. **Decision Required:** Confirm whether `OwnerInteractionService.convertToOrder` should immediately stop setting `paymentStatus = 'PAID'` for `ADVANCE_PAID` in Slice 2C and instead record the actual advance amount via `OrderPaymentLedgerService`. *(Recommended: Yes.)*

---

## 18. EXACT FILES TO BE CHANGED IN SLICE 2B/2C/2D (FUTURE)

- **Database:** `backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql` (New)
- **Backend Entities/Repos:** `Order.java`, `OrderRepository.java`, new `modules/payment/ledger/` entities & repositories (`OrderPaymentTransaction`, `OrderPaymentIntent`, `OrderPriceAdjustment`, `OrderRefundRequest`).
- **Backend Services/Controllers:** `OrderPaymentLedgerService.java` (New), `OwnerOrderPaymentController.java` (New), `OrderService.java`, `OwnerInteractionService.java`, `DailyOperationsService.java`.
- **Frontend:** `frontend_v2/types/order.ts`, `frontend_v2/types/operations.ts`, `frontend_v2/lib/api/orders.ts`, `frontend_v2/components/owner/OrderDetailsModal.tsx`, `frontend_v2/components/dashboard/DailyKpiGrid.tsx`.

---

## 19. TEST STRATEGY (FOR SLICE 2B/2C)

- **Financial Invariants:** Partial advance + balance collection, split Cash + UPI, overpayment rejection, price increase/decrease after partial collection, cancellation with retention fee.
- **Refund Integrity:** Partial refund, multiple partial refunds up to collection cap, rejection when `sum(refunds) > collection.amount`, cross-order/cross-shop refund rejection.
- **Concurrency & Idempotency:** Multi-threaded `CountDownLatch` test firing 2 concurrent full collections / 2 concurrent refunds on the same order; duplicate `Idempotency-Key` replay; immutability trigger test attempting SQL `UPDATE`/`DELETE` on `order_payment_transactions`.
- **Legacy Reconciliation:** Verify `ADVANCE_PAID` is flagged `LEGACY_ADVANCE_AMBIGUOUS`, null method is `LEGACY_PAYMENT_METHOD_UNKNOWN` (not `CASH`), and `PENDING` orders generate 0 ledger rows.

---
*Audit completed strictly READ-ONLY. No source files, migrations, or configurations were modified.*
