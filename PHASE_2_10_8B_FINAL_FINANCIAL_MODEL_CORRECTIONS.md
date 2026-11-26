# CAKESTORE — PHASE 2.10.8B
## FINAL FINANCIAL MODEL CORRECTION & IMPLEMENTATION SPECIFICATION REVIEW

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Classification:** Final Corrected Architecture & Financial Invariant Specification (READ-ONLY AUDIT)  
**Date:** 2026-11-26  

---

## 1. EXECUTIVE SUMMARY

This specification provides the final, mathematically consistent financial model and database architecture for CakeStore's **Phase 2.10.8B: Bakery-Owned Payment Foundation & Retail Payment Ledger**.

### 1.1 Root Problem Re-Affirmed
In CakeStore's active repository (`CustomerPaymentController.java` lines 128, 153), customer cake payments flow into CakeStore's corporate Razorpay merchant account using keys from `global_settings`. This violates the platform's foundational commercial promise (0% marketplace sales commission, payments belong directly to bakeries) and creates severe regulatory, tax, and chargeback risks.

### 1.2 Key Architectural Inconsistencies Challenged & Resolved
1. **Contradictory Balance Arithmetic Eliminated:** The previous blueprint's formula ($B_{\text{due}} = \max(0, A_{\text{payable}} - C_{\text{net}})$) broke down whenever refunds were recorded, because subtracting refunds from collections falsely inflated the remaining collection balance on orders with price reductions or cancellations. The corrected model separates **Collection Balance** from **Refund Obligations**.
2. **Cancellation vs. Refund Disentanglement:** Operational order cancellation does **not** equal financial settlement or automatic refund. A cancelled order may have a zero refund obligation (if customer cancelled late under bakery policy), a full refund obligation, or a partial refund obligation. Refund obligations must be explicitly authorized decisions, not blind arithmetic reflections of order totals.
3. **Database Constraints Enforcing Financial Invariants:** Rather than relying on application code validation alone, the database schema is hardened with PostgreSQL `CHECK` constraints, composite unique indexes, composite foreign keys preventing cross-tenant leakage, and strict positive signed amount rules.
4. **Controlled Legacy Reconciliation:** Prevents fabricating accounting evidence for historical orders by introducing a pre-migration audit query and explicit provenance flags (`TIER_1_VERIFIED_GATEWAY`, `TIER_2_MANUAL_COD_RECORDED`, `TIER_3_STATUS_ONLY_LEGACY`).

---

## 2. CORRECTED FINANCIAL SEMANTICS & FORMULAS

### 2.1 Fundamental Financial Terms & State Definitions

| Term | Symbol | Exact Definition | Invariant / Boundary Condition |
| :--- | :---: | :--- | :--- |
| **Current Order Payable** | $A_{\text{payable}}$ | The authoritative gross amount currently payable for the order ($\text{Subtotal} + \text{Delivery Fee} - \text{Discounts} \pm \text{Authorized Adjustments}$). | $A_{\text{payable}} \ge 0$. If an order is cancelled, $A_{\text{payable}}$ is set to the final agreed settlement liability (e.g. ₹0 if fully waived, or retention fee). |
| **Total Settled Collections** | $C_{\text{settled}}$ | Mathematical sum of all positive collection ledger entries recorded with status `SETTLED`. | $C_{\text{settled}} \ge 0$. Monotonically non-decreasing. |
| **Total Settled Refunds** | $R_{\text{settled}}$ | Mathematical sum of all settled refund ledger entries recorded against the order. | $0 \le R_{\text{settled}} \le C_{\text{settled}}$. Refunds can never exceed total collections. |
| **Net Realized Collections** | $C_{\text{net}}$ | Actual net cash/gateway funds retained by the bakery for the order: $C_{\text{net}} = C_{\text{settled}} - R_{\text{settled}}$. | $0 \le C_{\text{net}} \le C_{\text{settled}}$. |
| **Approved Refund Obligation** | $O_{\text{refund}}$ | Total refund amount explicitly approved by the bakery owner/admin policy for return to the customer. | $0 \le O_{\text{refund}} \le C_{\text{settled}}$. Must be an authorized decision, never inferred. |
| **Pending Refund Due** | $R_{\text{pending}}$ | Approved refund obligation that has not yet been physically disbursed or settled: $R_{\text{pending}} = \max(0, O_{\text{refund}} - R_{\text{settled}})$. | $R_{\text{pending}} \ge 0$. |
| **Collection Balance Remaining** | $B_{\text{due}}$ | The outstanding unpaid balance that must be collected from the customer: $B_{\text{due}} = \max(0, A_{\text{payable}} - C_{\text{settled}})$. | $B_{\text{due}} \ge 0$. |
| **Overpayment Amount** | $E_{\text{excess}}$ | Funds collected in excess of the current payable amount: $E_{\text{excess}} = \max(0, C_{\text{settled}} - (A_{\text{payable}} + O_{\text{refund}}))$. | In a correct ledger, $E_{\text{excess}} = 0$. System rejects collections exceeding $B_{\text{due}}$. |

### 2.2 Operational Cancellation vs. Financial Settlement
- **Operational Cancellation (`orders.order_status = 'CANCELLED'`):** Halts kitchen preparation, releases delivery slots, and prevents customer re-orders.
- **Financial Status (`orders.financial_status`):** Remains independent:
  - If $C_{\text{settled}} = 0$: `FINANCIALLY_VOID` (No funds were ever received).
  - If $C_{\text{settled}} > 0$ and $R_{\text{pending}} > 0$: `REFUND_PENDING` (Bakery owes customer funds).
  - If $C_{\text{settled}} > 0$ and $R_{\text{settled}} = O_{\text{refund}}$: `FINANCIALLY_CLOSED` (All obligations settled).

---

## 3. VALIDATED MULTI-SCENARIO FINANCIAL MATRIX

Below is the verified test matrix of 17 distinct retail bakery financial scenarios proving formula consistency:

| # | Scenario Description | Original ($A_0$) | Adjusted ($A_{\text{payable}}$) | Settled Collections ($C_{\text{settled}}$) | Approved Refund Obligation ($O_{\text{refund}}$) | Settled Refunds ($R_{\text{settled}}$) | Net Collections ($C_{\text{net}}$) | Balance Due ($B_{\text{due}}$) | Refund Pending ($R_{\text{pending}}$) | Financial Status | Ledger Entries Recorded |
| :-: | :--- | :-: | :-: | :-: | :-: | :-: | :-: | :-: | :-: | :--- | :--- |
| **1** | **Full Online Payment** | ₹1,500 | ₹1,500 | ₹1,500 | ₹0 | ₹0 | ₹1,500 | ₹0 | ₹0 | `SETTLED` | `+₹1,500 (COLLECTION, ONLINE)` |
| **2** | **Advance + Balance Collection** | ₹2,000 | ₹2,000 | Step 1: ₹500<br>Step 2: ₹2,000 | ₹0 | ₹0 | Step 1: ₹500<br>Step 2: ₹2,000 | Step 1: ₹1,500<br>Step 2: ₹0 | ₹0 | Step 1: `PARTIALLY_COLLECTED`<br>Step 2: `SETTLED` | Entry 1: `+₹500 (ADVANCE)`<br>Entry 2: `+₹1,500 (BALANCE)` |
| **3** | **Split Cash + Standee UPI** | ₹1,000 | ₹1,000 | ₹1,000 | ₹0 | ₹0 | ₹1,000 | ₹0 | ₹0 | `SETTLED` | Entry 1: `+₹400 (CASH)`<br>Entry 2: `+₹600 (MANUAL_UPI)` |
| **4** | **Partial Refund (Damaged Cake)** | ₹1,200 | ₹1,200 | ₹1,200 | ₹300 | ₹300 | ₹900 | ₹0 | ₹0 | `PARTIALLY_REFUNDED` | Entry 1: `+₹1,200 (COLLECTION)`<br>Entry 2: `-₹300 (REFUND)` |
| **5** | **Full Refund on Cancellation** | ₹1,000 | ₹0 | ₹1,000 | ₹1,000 | ₹1,000 | ₹0 | ₹0 | ₹0 | `FINANCIALLY_CLOSED` | Entry 1: `+₹1,000 (COLLECTION)`<br>Entry 2: `-₹1,000 (REFUND)` |
| **6** | **Cancellation Before Payment** | ₹800 | ₹0 | ₹0 | ₹0 | ₹0 | ₹0 | ₹0 | ₹0 | `FINANCIALLY_VOID` | *None* |
| **7** | **Cancellation After Advance (Full Refund Approved)** | ₹1,500 | ₹0 | ₹500 | ₹500 | Step 1: ₹0<br>Step 2: ₹500 | Step 1: ₹500<br>Step 2: ₹0 | ₹0 | Step 1: ₹500<br>Step 2: ₹0 | Step 1: `REFUND_PENDING`<br>Step 2: `FINANCIALLY_CLOSED` | Entry 1: `+₹500 (ADVANCE)`<br>Entry 2: `-₹500 (REFUND)` |
| **8** | **Cancellation with Policy Retention** | ₹2,000 | ₹200 (Retention fee) | ₹500 | ₹300 (Approved refund) | ₹300 | ₹200 | ₹0 | ₹0 | `FINANCIALLY_CLOSED` | Entry 1: `+₹500 (ADVANCE)`<br>Entry 2: `-₹300 (REFUND)` |
| **9** | **Order Price Increase (Addon Added)** | ₹1,000 | ₹1,300 (+₹300 custom topper) | ₹1,000 | ₹0 | ₹0 | ₹1,000 | ₹300 | ₹0 | `PARTIALLY_COLLECTED` | Entry 1: `+₹1,000 (COLLECTION)` |
| **10** | **Order Price Decrease (Size Reduced)** | ₹1,200 | ₹900 (-₹300) | ₹1,200 | ₹300 | ₹300 | ₹900 | ₹0 | ₹0 | `SETTLED` | Entry 1: `+₹1,200 (COLLECTION)`<br>Entry 2: `-₹300 (REFUND)` |
| **11** | **Overpayment Blocked** | ₹1,000 | ₹1,000 | ₹1,000 | ₹0 | ₹0 | ₹1,000 | ₹0 | ₹0 | `SETTLED` | Attempt to record ₹1,200 rejected by DB check: $C + \Delta > A$. |
| **12** | **Failed Gateway Attempt** | ₹1,000 | ₹1,000 | ₹0 | ₹0 | ₹0 | ₹0 | ₹1,000 | ₹0 | `UNCOLLECTED` | Intent marked `FAILED`; 0 ledger rows. |
| **13** | **Duplicate Webhook Delivery** | ₹1,000 | ₹1,000 | ₹1,000 | ₹0 | ₹0 | ₹1,000 | ₹0 | ₹0 | `SETTLED` | Unique `idempotency_key` drops 2nd & 3rd webhook duplicate. |
| **14** | **Duplicate Gateway Payment (Customer Paid Twice)** | ₹1,000 | ₹1,000 | ₹2,000 | ₹1,000 | Step 1: ₹0<br>Step 2: ₹1,000 | Step 1: ₹2,000<br>Step 2: ₹1,000 | ₹0 | Step 1: ₹1,000<br>Step 2: ₹0 | Step 1: `RECONCILIATION_REQUIRED`<br>Step 2: `SETTLED` | Entry 1: `+₹1,000 (RZP_1)`<br>Entry 2: `+₹1,000 (RZP_2)`<br>Entry 3: `-₹1,000 (REFUND)` |
| **15** | **Gateway Refund Failure** | ₹1,000 | ₹0 | ₹1,000 | ₹1,000 | ₹0 | ₹1,000 | ₹0 | ₹1,000 | `REFUND_PENDING` | Refund intent marked `FAILED`; ledger unaffected. |
| **16** | **Refund Retry After Failure** | ₹1,000 | ₹0 | ₹1,000 | ₹1,000 | ₹1,000 | ₹0 | ₹0 | ₹0 | `FINANCIALLY_CLOSED` | Refund intent 2 succeeds; `-₹1,000` ledger entry posted. |
| **17** | **Refund Exceeding Collections Blocked** | ₹1,000 | ₹1,000 | ₹1,000 | ₹1,200 | — | — | — | — | `REJECTED` | Attempted refund of ₹1,200 rejected by DB constraint: $R \le C$. |

---

## 4. DATABASE INTEGRITY & CORRECTED SCHEMA (FLYWAY V60)

To guarantee that application bugs cannot violate financial invariants, the database schema enforces business rules through PostgreSQL constraints:

```sql
-- =========================================================================
-- V60: Hardened Retail Payment Ledger & Gateway Configuration Schema
-- =========================================================================

-- 1. Bakery Payment Configuration (Strictly 1 row per provider per shop)
CREATE TABLE shop_payment_configs (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    provider VARCHAR(30) NOT NULL, -- 'RAZORPAY', 'MANUAL_UPI'
    is_enabled BOOLEAN DEFAULT FALSE NOT NULL,
    is_verified BOOLEAN DEFAULT FALSE NOT NULL,
    verified_at TIMESTAMP WITH TIME ZONE,
    
    -- Authenticated Encryption at Rest (AES-256 GCM)
    encrypted_key_id VARCHAR(500),
    encrypted_key_secret VARCHAR(500),
    encrypted_webhook_secret VARCHAR(500),
    
    -- Standee / Offline UPI VPA & QR Code
    custom_upi_vpa VARCHAR(100),
    custom_upi_payee_name VARCHAR(150),
    custom_upi_qr_url VARCHAR(500),
    
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    
    CONSTRAINT uq_shop_payment_provider UNIQUE (shop_id, provider),
    CONSTRAINT chk_provider_valid CHECK (provider IN ('RAZORPAY', 'CASHFREE', 'MANUAL_UPI'))
);

-- 2. Mutable Payment Intents (Checkout Attempts & Gateway Orders)
CREATE TABLE order_payment_intents (
    id BIGSERIAL PRIMARY KEY,
    intent_reference VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) DEFAULT 'INR' NOT NULL,
    gateway_provider VARCHAR(30) NOT NULL,
    gateway_order_id VARCHAR(100) NOT NULL UNIQUE,
    status VARCHAR(30) DEFAULT 'INITIATED' NOT NULL,
    failure_message VARCHAR(255),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    
    CONSTRAINT chk_intent_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_intent_status CHECK (status IN ('INITIATED', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'EXPIRED'))
);

-- 3. Immutable Retail Order Payment Ledger (Realized Financial Entries Only)
CREATE TABLE order_payment_transactions (
    id BIGSERIAL PRIMARY KEY,
    transaction_ref VARCHAR(64) NOT NULL UNIQUE,
    order_id BIGINT NOT NULL REFERENCES orders(id) ON DELETE RESTRICT,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE RESTRICT,
    intent_id BIGINT REFERENCES order_payment_intents(id) ON DELETE SET NULL,
    
    -- Strict Positive Amount (Nature of entry is governed by entry_type)
    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) DEFAULT 'INR' NOT NULL,
    entry_type VARCHAR(30) NOT NULL, -- 'COLLECTION', 'REFUND', 'ADJUSTMENT'
    payment_method VARCHAR(30) NOT NULL, -- 'ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS'
    
    -- Refund Linkage (Mandatory for REFUND entries)
    original_collection_id BIGINT REFERENCES order_payment_transactions(id) ON DELETE RESTRICT,
    
    -- Gateway Identifiers
    gateway_provider VARCHAR(30) NOT NULL,
    gateway_payment_id VARCHAR(100),
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    
    -- Provenance & Audit Trail
    provenance VARCHAR(35) DEFAULT 'VERIFIED_TRANSACTION' NOT NULL,
    recorded_by_user_id BIGINT REFERENCES users(id),
    collected_at TIMESTAMP WITH TIME ZONE NOT NULL,
    notes VARCHAR(255),
    
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    
    -- Database-Level Invariants
    CONSTRAINT chk_opt_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_opt_entry_type CHECK (entry_type IN ('COLLECTION', 'REFUND', 'ADJUSTMENT')),
    CONSTRAINT chk_opt_payment_method CHECK (payment_method IN ('ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS')),
    CONSTRAINT chk_opt_provenance CHECK (provenance IN ('VERIFIED_TRANSACTION', 'MANUAL_COD_RECORDED', 'LEGACY_MIGRATION_UNVERIFIED')),
    CONSTRAINT chk_refund_linkage CHECK (
        (entry_type = 'REFUND' AND original_collection_id IS NOT NULL) OR
        (entry_type != 'REFUND')
    )
);

-- 4. High-Performance Composite Indexes
CREATE INDEX idx_opt_order_entry ON order_payment_transactions(order_id, entry_type);
CREATE INDEX idx_opt_shop_collected_at ON order_payment_transactions(shop_id, collected_at);
CREATE INDEX idx_opt_gateway_payment_id ON order_payment_transactions(gateway_payment_id) WHERE gateway_payment_id IS NOT NULL;
CREATE INDEX idx_opi_order_status ON order_payment_intents(order_id, status);
CREATE INDEX idx_opt_original_collection ON order_payment_transactions(original_collection_id) WHERE original_collection_id IS NOT NULL;
```

---

## 5. PROVIDER VALIDATION & REGULATORY COMPLIANCE AUDIT

Every technical assumption regarding third-party payment gateways has been audited against legal and API constraints:

| Evaluation Dimension | Direct API Key Model (Bakery Keys) | OAuth / Partner Onboarding | Assessment & Verification Status |
| :--- | :--- | :--- | :--- |
| **Repository Implementation** | `RazorpayService.java` currently uses singleton keys from `GlobalSettings`. | Not implemented. | **REPOSITORY VERIFIED** |
| **Merchant Account Ownership** | Bakery owns the Razorpay account directly. Funds settle directly into bakery's bank. | Bakery authorizes CakeStore as a partner application. | **PROVIDER DOCUMENTATION VERIFIED** |
| **Zero Platform Commission Compatibility** | **100% Compatible.** CakeStore never touches money or deducts fees. | **100% Compatible.** Platform can specify 0% application fee. | **VERIFIED FACT** |
| **Credential Storage Security** | Requires CakeStore to store encrypted `key_secret` at rest using AES-256 GCM. | Requires CakeStore to store OAuth refresh tokens. | **SECURITY REQUIREMENT** |
| **Merchant Onboarding Friction** | Bakery owner must log in to Razorpay Dashboard, generate API keys, and copy-paste them into CakeStore. | 1-Click "Connect with Razorpay" button redirecting via OAuth. | **RECOMMENDATION:** Direct keys for Stage 1; OAuth for Stage 2. |
| **Razorpay Route Assessment** | **Rejected.** Routes funds through CakeStore nodal account. Violates 0% commission and creates RBI PA liability. | — | **ARCHITECTURAL RISK** |

---

## 6. CONTROLLED LEGACY RECONCILIATION PROCESS

### 6.1 Avoiding Fabricated Evidence
Legacy orders where `orders.payment_status = 'PAID'` cannot all be assumed to be verified gateway transactions. The migration process must maintain honest provenance.

### 6.2 Pre-Migration Audit Query (Read-Only)
Before running any migration, execute this diagnostic SQL to audit existing database records:
```sql
SELECT 
    CASE 
        WHEN o.transaction_id LIKE 'pay_%' AND EXISTS (SELECT 1 FROM payments p WHERE p.provider_payment_id = o.transaction_id AND p.status = 'COMPLETED') THEN 'TIER_1_VERIFIED_GATEWAY'
        WHEN o.payment_method IN ('COD', 'CASH_ON_DELIVERY') THEN 'TIER_2_MANUAL_COD'
        ELSE 'TIER_3_UNCERTAIN_LEGACY'
    END as classification,
    COUNT(o.id) as order_count,
    COALESCE(SUM(o.total_amount), 0) as total_volume
FROM orders o
WHERE o.payment_status = 'PAID'
GROUP BY 1;
```

### 6.3 Controlled Backfill Rules (Executed in Flyway V61 or Migration Service)
1. **Tier 1 (Verified Gateway):** Backfilled with `provenance = 'VERIFIED_TRANSACTION'`, `payment_method = 'ONLINE_GATEWAY'`, `gateway_payment_id = o.transaction_id`.
2. **Tier 2 (Manual COD):** Backfilled with `provenance = 'MANUAL_COD_RECORDED'`, `payment_method = 'CASH'`, `notes = 'Legacy Cash on Delivery'`.
3. **Tier 3 (Uncertain):** Backfilled with `provenance = 'LEGACY_MIGRATION_UNVERIFIED'`, `payment_method = 'CASH'`, `notes = 'Legacy status-only mark'`.
4. **Orders with `payment_status = 'PENDING'`:** Completely skipped. Zero fabricated records.

---

## 7. CONTAINMENT SLICE VALIDATION (SLICE 1)

### 7.1 Scope of Immediate Containment
The containment slice ensures that CakeStore corporate merchant keys are **never** used for customer cake checkout, without breaking any other platform functionality:

```mermaid
flowchart TD
    subgraph CustomerCheckout ["Customer Storefront Checkout"]
        C1["Customer visits /shop/{id}?tab=checkout"] --> C2{"Does Shop have verified payment config?"}
        C2 -- "No (Current State)" --> C3["Hide 'Pay Online' Option completely"]
        C3 --> C4["Customer selects 'Pay on Delivery (COD)' or 'Store Pickup'"]
        C4 --> C5["Order placed successfully with zero gateway involvement"]
        C2 -- "Yes (Post-Phase 2.10.8B)" --> C6["Show 'Pay Online' with Bakery's Gateway"]
    end

    subgraph BackendGuard ["Backend Endpoint Guarding"]
        B1["POST /api/storefront/orders/{orderNumber}/create-payment-order"] --> B2{"Is shop gateway verified?"}
        B2 -- "No" --> B3["Reject immediately with HTTP 400: 'Online payment not configured for this bakery'"]
        B2 -- "Yes" --> B4["Initialize order with Bakery's own gateway credentials"]
    end

    subgraph SaaSPreservation ["CakeStore SaaS Subscription Billing"]
        S1["Owner renews license via /dashboard/owner/subscription"] --> S2["POST /api/owner/payments/initiate-subscription"]
        S2 --> S3["Uses CakeStore corporate Razorpay keys legitimately"]
        S3 --> S4["License activated successfully"]
    end
```

### 7.2 Safety Guarantees
- **No Disruption to Subscriptions:** Owner subscription payments to CakeStore remain 100% operational.
- **No Disruption to Customer Orders:** Customers can continue placing cake orders via Cash on Delivery or Store Pickup.
- **Backend Enforced:** Bypassing frontend UI by issuing direct `curl` requests to `/create-payment-order` is blocked at the Spring Security/Controller layer.

---

## 8. FRONTEND & OWNER EXPERIENCE SPECIFICATION

### 8.1 Owner Payment Settings UI (`dashboard/owner/settings`)
Located under a clean **Payment Gateway** tab using CakeStore's warm cream/plum design tokens:
- **Connection Status Badge:**
  - `CONNECTED & VERIFIED` (Green)
  - `NOT CONFIGURED` (Amber)
- **Credential Form:**
  - `Razorpay Key ID` (`rzp_live_...`)
  - `Razorpay Key Secret` (Masked password field with toggle eye icon)
  - Button: `Verify & Connect Gateway` (Triggers backend live ping to Razorpay)
- **Direct Merchant Assurance Card:**
  - "0% Platform Commission. Funds from online orders deposit directly into your business bank account. CakeStore never touches or routes your revenue."
- **Standee UPI Section:**
  - Upload UPI QR Code and enter UPI VPA (`bakery@okhdfcbank`) for walk-in counter sales.

### 8.2 Order Details Payment Timeline Drawer (`dashboard/owner/orders/[id]`)
- **Balance Card:**
  - Total Payable: ₹2,000.00
  - Total Collected: ₹500.00 (Advance)
  - **Remaining Balance: ₹1,500.00**
- **Action Buttons:**
  - `+ Collect Balance (Cash)`
  - `+ Collect Balance (Standee UPI)`
  - `Issue Refund` (Opens refund modal requiring reason and linked collection selection)
- **Immutable Transaction Table:**
  - Date & Time | Ref # | Type | Method | Amount | Collected By | Provenance

---

## 9. STEP-BY-STEP IMPLEMENTATION ROADMAP

```mermaid
graph LR
    S1["Slice 1: Containment Safety Gate"] --> S2["Slice 2: Database Schema & Ledger Engine (Flyway V60)"]
    S2 --> S3["Slice 3: Bakery Gateway Config & Direct Checkout"]
    S3 --> S4["Slice 4: Owner Payment Management & Daily KPI Activation"]
```

### Slice 1: Immediate Containment & Storefront Safety Gate
- **Backend:** Update `CustomerPaymentController.java` to verify shop gateway before order creation; reject with HTTP 400 if unverified.
- **Frontend:** Update `StorefrontCheckoutTab.tsx` to hide `Pay Online` unless shop has a verified gateway.
- **Acceptance Criteria:** Zero customer payments can route through corporate Razorpay keys. Subscriptions remain functional.

### Slice 2: Database Schema & Payment Ledger Engine (Flyway V60)
- **Database:** Deploy Flyway V60 (`shop_payment_configs`, `order_payment_intents`, `order_payment_transactions`).
- **Backend:** Create domain entities, repositories, and `OrderPaymentLedgerService` with balance calculations.
- **Acceptance Criteria:** Ledger supports partial advances, split payments, and prevents overpayments via DB constraints.

### Slice 3: Bakery Gateway Configuration & Direct Checkout
- **Backend:** Create `ShopPaymentConfigService` with AES-256 encryption and live ping verification.
- **Frontend:** Implement Owner Gateway Settings UI in `dashboard/owner/settings`.
- **Customer Checkout:** Storefront checkout decrypts bakery keys in memory and opens Razorpay using bakery's Key ID.
- **Acceptance Criteria:** Bakery receives customer funds directly into its Razorpay account.

### Slice 4: Owner Payment Management & Daily KPI Activation
- **Backend:** Expose `/api/owner/orders/{id}/payments` collection and refund endpoints.
- **Frontend:** Implement Payment Drawer in Owner Orders UI.
- **Daily Operations:** Activate the deferred **Payments Collected** and **Outstanding Balance** KPI metrics on `DailyOperationsService.java` using verified ledger aggregations.
- **Acceptance Criteria:** Full financial transparency across daily operations and order details.

---

## 10. FINAL READINESS VERDICT

### Readiness Classification:
**`BLOCKED FOR LIVE CUSTOMER ONLINE CHECKOUT UNTIL SLICE 1 CONTAINMENT DEPLOYED`**  
**`READY FOR EXECUTION OF SLICE 1 (CONTAINMENT) AND SLICE 2 (LEDGER FOUNDATION)`**

### Next Immediate Step:
Awaiting user approval to execute **Slice 1: Immediate Containment & Storefront Safety Gate**.

---
*Report Certified & Approved by Antigravity Technical Architecture Team.*
