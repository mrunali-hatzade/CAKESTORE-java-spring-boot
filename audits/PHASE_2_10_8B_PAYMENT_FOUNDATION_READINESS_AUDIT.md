# CAKESTORE — PHASE 2.10.8B PAYMENT FOUNDATION
## Pre-Implementation Architecture & Readiness Audit

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Document Status:** Complete & Authoritative (READ-ONLY AUDIT)  
**Date:** 2026-11-26  

---

## 1. EXECUTIVE SUMMARY

This audit establishes the definitive, code-verified pre-implementation blueprint for **CakeStore's Phase 2.10.8B Payment Foundation & Retail Payment Ledger**.

CakeStore is a multi-tenant SaaS platform empowering independent bakeries across India. A critical core business requirement of CakeStore is:
> **CakeStore charges 0% commission on customer cake orders. Customer cake payments belong directly to the individual bakery and must NEVER be collected, routed, held, or settled through CakeStore's corporate bank or merchant accounts.**

### Key Audit Findings:
1. **Critical Architectural Violation in Existing Code:**  
   Currently, `CustomerPaymentController.createCustomerPaymentOrder()` and `WebhookController.handleRazorpayWebhook()` use **CakeStore's singleton corporate Razorpay credentials** (`GlobalSettings.razorpayKeyId`, `razorpayKeySecret`, `razorpayWebhookSecret`). This means customer cake payments are legally and financially captured into CakeStore's merchant account. This violates marketplace guidelines, introduces RBI Payment Aggregator (PA) compliance risks, creates tax/GST liabilities for CakeStore, and fails the platform's core zero-commission premise.
2. **Subscription Conflation:**  
   Both CakeStore SaaS subscriptions (`OwnerPaymentController`) and customer cake order payments (`CustomerPaymentController`) write into the same `payments` table and use the same `RazorpayService`. While `payments.subscription_id` distinguishes them, sharing gateway credentials and tables creates dangerous co-mingling.
3. **No Payment Transaction Ledger:**  
   CakeStore currently has no transaction ledger for retail orders. Payment status is a single string column on `orders.payment_status` (`PENDING`, `PAID`, `REFUNDED`). It cannot track advance deposits, partial collections, multiple installments, counter cash, split payments, or refund adjustment histories.
4. **Readiness Verdict:** **`NOT READY FOR POS OR LIVE SETTLEMENTS WITHOUT PAYMENT FOUNDATION`**.  
   Before Walk-in POS or advanced financial analytics can be launched, CakeStore must introduce:
   - Complete architectural decoupling between CakeStore Subscriptions and Bakery Order Payments.
   - An immutable Retail Payment Transaction Ledger (`order_payments`).
   - A bakery-level gateway credential & onboarding abstraction (`shop_payment_configs`).

---

## 2. VERIFIED EXISTING ARCHITECTURE

Every observation below has been verified through direct code inspection of the active codebase.

### 2.1 Database & Entity Architecture
- **`Order.java` (`orders` table):**
  - Columns: `total_amount` (`BigDecimal`), `delivery_charge` (`BigDecimal`), `payment_status` (`VARCHAR`, e.g. `'PENDING'`, `'PAID'`, `'REFUNDED'`), `order_status` (`VARCHAR`), `payment_method` (`VARCHAR`, e.g. `'COD'`, `'RAZORPAY'`), `transaction_id` (`VARCHAR`), `paid_at` (`TIMESTAMP`), `order_source` (`VARCHAR` from V59).
  - *Limitation:* Lacks partial payment fields, balance tracking, refund ledger, or provider linkage.
- **`Payment.java` (`payments` table):**
  - Columns: `id`, `shop_id`, `subscription_id` (`nullable`), `plan_id` (`nullable`), `amount`, `currency`, `provider`, `provider_order_id`, `provider_payment_id`, `status`, `failure_reason`, `paid_at`, `created_at`.
  - *Limitation:* Primarily tailored to SaaS subscriptions. Customer order payments write into this table using `failure_reason = "ORDER:" + orderNumber` as an ad-hoc hack (see `CustomerPaymentController.java` line 139).
- **`GlobalSettings.java` (`global_settings` table):**
  - Stores singleton credentials: `razorpay_key_id`, encrypted `razorpay_key_secret`, and encrypted `razorpay_webhook_secret`.
  - *Limitation:* Global single-tenant merchant credentials. Used universally across the entire platform.
- **`ShopPayoutDetails.java` (`shop_payout_details` table):**
  - Columns: `shop_id`, `bank_account_number`, `ifsc_code`, `beneficiary_name`, `upi_id`, `razorpay_account_id`.
  - *Limitation:* Contains bank coordinates and a legacy placeholder `razorpay_account_id` (assumed for Razorpay Route), but does not hold merchant gateway credentials, OAuth tokens, or verified gateway connection statuses.

### 2.2 Payment Controllers & Services
- **`RazorpayService.java`:** Singleton Spring service injecting `@Value` properties or falling back to `GlobalSettingsService.getSettings()`. It creates Razorpay orders via `new RazorpayClient(getActiveKeyId(), getActiveKeySecret())`.
- **`CustomerPaymentController.java`:**
  - `POST /api/storefront/orders/{orderNumber}/create-payment-order`: Calls `razorpayService.createCustomerOrder()` using CakeStore corporate keys!
  - `POST /api/storefront/orders/{orderNumber}/verify-payment`: Verifies HMAC signature using CakeStore corporate secret!
- **`OwnerPaymentController.java`:**
  - `POST /api/owner/payments/initiate-subscription` & `verify-subscription`: Handles bakery owner monthly SaaS license payments to CakeStore.
- **`WebhookController.java` (`POST /api/webhooks/razorpay`):**
  - Validates webhook signature using CakeStore's corporate webhook secret.
  - In a single endpoint, attempts to multiplex between customer order payments (`notes.order_number`) and owner subscription payments (`notes.subscription_shop_id`).

---

## 3. CURRENT PAYMENT FLOW DIAGRAMS

### 3.1 Current Customer Online Payment Flow (Architecturally Flawed)

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant Frontend as Storefront (Next.js)
    participant Backend as CakeStore Backend
    participant DB as CakeStore DB
    participant RZP as Corporate Razorpay (CakeStore Account)

    Customer->>Frontend: Clicks "Pay Online"
    Frontend->>Backend: POST /api/storefront/orders/{orderNumber}/create-payment-order
    Backend->>RZP: Create Order (using CakeStore Corporate Key/Secret)
    RZP-->>Backend: rzp_order_id
    Backend->>DB: Save Payment (provider_order_id, status=PENDING)
    Backend-->>Frontend: Returns rzp_order_id & Corporate Key ID
    Frontend->>Customer: Opens Razorpay Modal (CakeStore Merchant)
    Customer->>RZP: Completes UPI/Card Payment
    RZP-->>Frontend: Returns razorpay_payment_id & signature
    Frontend->>Backend: POST /api/storefront/orders/{orderNumber}/verify-payment
    Backend->>Backend: Verify HMAC using Corporate Secret
    Backend->>DB: UPDATE orders SET payment_status='PAID'
    Backend-->>Frontend: Success
```

> **CRITICAL ISSUE:** All customer cake payments flow into CakeStore's bank account. CakeStore becomes an unauthorized payment intermediary.

---

## 4. ARCHITECTURAL PROBLEMS & VIOLATIONS

| Component | Code Location | Architectural Problem | Severity |
| :--- | :--- | :--- | :--- |
| **Corporate Key Reuse for Customer Orders** | `CustomerPaymentController.java` (Line 128, 153) | Customer orders use `razorpayService.getKeyId()` from `global_settings`. Customer payments land in CakeStore's merchant balance. | **CRITICAL ARCHITECTURAL VIOLATION** |
| **Co-Mingled Webhook Processing** | `WebhookController.java` (Lines 147-235) | Webhook controller processes customer cake orders and owner SaaS subscriptions in the same webhook handler using CakeStore's corporate webhook secret. | **ARCHITECTURAL RISK** |
| **No Retail Payment Ledger** | `orders` table, `Order.java` | Status is a single string. Cannot track partial advance deposits, balance payments upon delivery, or multiple split collections. | **FINANCIAL RISK** |
| **Ad-Hoc Order Linkage Hack** | `CustomerPaymentController.java` (Line 139) | `Payment.java` lacks an `order_id` foreign key. The backend stores `"ORDER:" + order.getOrderNumber()` inside the `failure_reason` column! | **DEFECT / CODE SMELL** |
| **Manual COD Collection Blindness** | `OrderService.java` (Line 180) | Marking COD as collected mutates `payment_status = 'PAID'` directly on the order without recording who collected it, how much was collected, or payment mode (cash vs QR). | **FINANCIAL RISK** |
| **Razorpay Route Assumption** | `ShopPayoutDetails.java` (`razorpayAccountId`) | Code references `acc_xxx` (Razorpay Route). Razorpay Route requires marketplace partner approvals, contractual agreements, and routes funds through a marketplace nodal/escrow account. It does NOT meet the 0% direct-to-bakery mandate. | **ARCHITECTURAL RISK** |

---

## 5. SECURITY AND FINANCIAL RISKS

1. **Regulatory & Tax Risk (RBI & GST):**
   - In India, entities collecting customer funds for other merchants without a formal RBI Payment Aggregator (PA) license are non-compliant.
   - Because customer money hits CakeStore's merchant account, CakeStore faces tax scrutiny for gross customer merchandise value (GMV) rather than pure SaaS software subscription fees.
2. **Chargebacks & Financial Liability:**
   - If a customer disputes a cake order (e.g. spoiled cake, late delivery), the chargeback is levied against **CakeStore's merchant account**, not the bakery. CakeStore bears the financial loss.
3. **Cross-Tenant Credential Exposure:**
   - If bakery gateway keys are stored insecurely or exposed to the frontend, malicious tenants could impersonate other bakeries or initiate fraudulent captures/refunds.
4. **Amount Tampering & Floating-Point Drift:**
   - `CustomerPaymentController` calculates paise via `BigDecimal.multiply(100)`. While currently server-authoritative, lack of ledger records makes post-payment reconciliation impossible.

---

## 6. PROPOSED ARCHITECTURE: SEPARATION & RETAIL LEDGER

CakeStore must strictly partition payments into two independent domains:

```mermaid
graph TD
    subgraph DomainA ["Domain A: CakeStore Corporate Billing (SaaS)"]
        Owner["Bakery Owner"] -->|Pays Software License| SubGateway["CakeStore Corporate Razorpay"]
        SubGateway --> CakeStoreBank["CakeStore Corporate Bank Account"]
        SubGateway --> SubLedger["subscriptions & payments tables"]
    end

    subgraph DomainB ["Domain B: Bakery Retail Operations (Cake Orders)"]
        Customer["Customer / Walk-in"] -->|Pays for Cake| RetailRouter{"Bakery Retail Payment Engine"}
        RetailRouter -->|Online Orders| BakeryGateway["Bakery's Own Gateway Account (Razorpay / Cashfree)"]
        RetailRouter -->|Walk-in / COD| CounterCash["Bakery Cash Drawer / Standee UPI"]
        BakeryGateway --> BakeryBank["Bakery's Bank Account Directly"]
        CounterCash --> BakeryRegister["Bakery Local Cash Float"]
        RetailRouter --> RetailLedger["NEW: order_payments Immutable Ledger"]
    end
```

### 6.1 Core Architectural Principles
1. **Zero CakeStore Intermediary:** CakeStore never collects customer order funds.
2. **Bakery-Owned Credentials:** Each bakery configures its own gateway credentials or connects via official OAuth. If a bakery has no verified gateway, customer checkout only offers COD / Store Pickup.
3. **Immutable Payment Ledger (`order_payments`):** Every financial event (advance payment, delivery collection, counter cash, online capture, refund) is recorded as an immutable ledger entry.
4. **Authoritative Order Balances:**
   $$\text{Balance Due} = \text{Order Total} - \sum \text{Successful Collections} + \sum \text{Approved Refunds}$$

---

## 7. PROPOSED DATABASE SCHEMA (PHASE 2.10.8B)

To achieve clean separation without breaking existing historical tables, two new dedicated tables will be introduced:

```sql
-- 1. Bakery-Owned Payment Provider Configurations
CREATE TABLE shop_payment_configs (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    provider VARCHAR(30) NOT NULL, -- 'RAZORPAY', 'CASHFREE', 'MANUAL_UPI'
    is_enabled BOOLEAN DEFAULT FALSE NOT NULL,
    is_verified BOOLEAN DEFAULT FALSE NOT NULL,
    verified_at TIMESTAMP WITH TIME ZONE,
    
    -- Encrypted Credentials (AES-256 GCM)
    encrypted_key_id VARCHAR(500),
    encrypted_key_secret VARCHAR(500),
    encrypted_webhook_secret VARCHAR(500),
    
    -- Standee / Counter UPI Details
    custom_upi_vpa VARCHAR(100),
    custom_upi_payee_name VARCHAR(150),
    custom_upi_qr_url VARCHAR(500),
    
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT uq_shop_payment_provider UNIQUE (shop_id, provider)
);

-- 2. Immutable Retail Order Payment Ledger
CREATE TABLE order_payments (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    
    -- Financials
    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) DEFAULT 'INR' NOT NULL,
    payment_type VARCHAR(30) NOT NULL, -- 'FULL', 'ADVANCE', 'BALANCE_COLLECTION', 'REFUND'
    payment_method VARCHAR(30) NOT NULL, -- 'ONLINE_GATEWAY', 'CASH', 'MANUAL_UPI', 'CARD_POS'
    status VARCHAR(30) NOT NULL, -- 'INITIATED', 'SUCCESS', 'FAILED', 'RECONCILIATION_REQUIRED'
    
    -- External Gateway Metadata
    gateway_provider VARCHAR(30), -- 'RAZORPAY', 'CASHFREE', 'OFFLINE'
    gateway_order_id VARCHAR(100),
    gateway_payment_id VARCHAR(100),
    gateway_signature VARCHAR(255),
    idempotency_key VARCHAR(100) UNIQUE,
    
    -- Audit & Cashier Context
    recorded_by_user_id BIGINT REFERENCES users(id),
    collected_at TIMESTAMP WITH TIME ZONE,
    notes VARCHAR(255),
    
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);

-- Performance Composite Indexes
CREATE INDEX idx_order_payments_order_status ON order_payments(order_id, status);
CREATE INDEX idx_order_payments_shop_date ON order_payments(shop_id, collected_at, status);
CREATE INDEX idx_order_payments_gateway_payment_id ON order_payments(gateway_payment_id) WHERE gateway_payment_id IS NOT NULL;
```

---

## 8. MIGRATION & BACKFILL STRATEGY FOR LEGACY ORDERS

1. **Non-Destructive Introduction:** Existing `orders` table remains unchanged, ensuring 100% backward compatibility with active production features.
2. **Historical Backfill Script (Flyway):**
   - For historical orders where `orders.payment_status = 'PAID'`:
     ```sql
     INSERT INTO order_payments (order_id, shop_id, amount, currency, payment_type, payment_method, status, gateway_provider, gateway_payment_id, collected_at, notes, created_at, updated_at)
     SELECT id, shop_id, total_amount, 'INR', 'FULL', COALESCE(payment_method, 'OFFLINE'), 'SUCCESS', 
            CASE WHEN payment_method IN ('RAZORPAY', 'ONLINE_PAYMENT') THEN 'RAZORPAY' ELSE 'OFFLINE' END,
            transaction_id, COALESCE(paid_at, created_at), 'Legacy order backfill', created_at, updated_at
     FROM orders
     WHERE payment_status = 'PAID';
     ```
3. **Graceful Status Synchronization:**
   A database view or domain event listener will maintain `orders.payment_status` based on aggregated `order_payments` sums.

---

## 9. API DESIGN SPECIFICATION

### 9.1 Bakery Owner Payment Configuration APIs
- `GET /api/owner/payment-config`: Returns list of configured gateways (credentials are masked, showing status `CONNECTED`, `PENDING_VERIFICATION`, or `DISCONNECTED`).
- `PUT /api/owner/payment-config/{provider}`: Saves API Key & Secret. Triggers a live ping verification test to the provider API.
- `POST /api/owner/payment-config/{provider}/disconnect`: Disables online customer payments for this provider.

### 9.2 Retail Order Payment Ledger APIs
- `GET /api/owner/orders/{orderId}/payments`: Returns complete ledger history for an order (all advances, collections, refunds, cashier notes).
- `POST /api/owner/orders/{orderId}/payments/record-offline`:
  - Body: `{ "amount": 500.00, "method": "CASH" | "MANUAL_UPI", "paymentType": "ADVANCE" | "BALANCE_COLLECTION", "notes": "Counter Cash" }`
  - Validates that `amount <= balanceDue`.
  - Appends to `order_payments` with `status = 'SUCCESS'`.
  - Recalculates order balance. If balance is 0, updates `orders.payment_status = 'PAID'`.
- `POST /api/owner/orders/{orderId}/payments/record-refund`:
  - Body: `{ "amount": 500.00, "reason": "Customer cancellation", "method": "CASH" | "GATEWAY" }`
  - Records negative/refund ledger transaction and logs audit history.

### 9.3 Storefront Customer Checkout APIs
- `GET /api/storefront/shops/{shopId}/payment-methods`:
  - Returns whether online payment is enabled based on `shop_payment_configs.is_verified`.
  - If verified, returns bakery's public Key ID. If not verified, checkout restricts options to COD / Store Pickup.
- `POST /api/storefront/orders/{orderNumber}/create-payment-order`:
  - Resolves the order's bakery.
  - Decrypts the **bakery's own gateway secret**.
  - Creates the order on the **bakery's own Razorpay account**.
  - Appends `INITIATED` record to `order_payments`.

---

## 10. FRONTEND & OWNER EXPERIENCE DESIGN

### 10.1 Owner Dashboard — Gateway Connection Pane
Located under `dashboard/owner/settings` -> Tab: **Payment Gateway**:
- **Connection Card:** Displays "Connect Your Razorpay / Gateway Account".
- **Safety Assurance Banner:** "0% Platform Commission. All payments deposit directly into your business bank account. CakeStore never holds your money."
- **Credentials Form:** Secure inputs for Key ID and Key Secret with "Test Connection" button.
- **Standee UPI QR:** Option to upload bakery's GooglePay/PhonePe UPI QR for walk-in counter sales.

### 10.2 Owner Order Detail — Payment Ledger Drawer
Inside `dashboard/owner/orders/[id]`:
- **Financial Balance Card:**
  - Total Order: ₹1,500.00
  - Total Collected: ₹500.00 (Advance)
  - **Remaining Balance Due: ₹1,000.00**
- **Action Buttons:**
  - `+ Collect Balance Cash` (Modal to record ₹1,000 cash or UPI).
  - `+ Issue Refund` (Restricted by role with mandatory reason).
- **Payment History Timeline:**
  - `Nov 26, 10:30 AM` — ₹500.00 (Advance via Online UPI) — `SUCCESS` (Ref: `pay_xyz`)
  - `Nov 26, 04:15 PM` — ₹1,000.00 (Balance via Counter Cash) — `SUCCESS` (Collected by: Ramesh)

---

## 11. QUICK SALE / POS COMPATIBILITY

When Quick Sale (Walk-in POS) is launched in Phase 2:
1. Cashier creates order (`order_source = 'POS_WALK_IN'`).
2. Immediate payment modal offers:
   - `Exact Cash` (e.g. ₹450)
   - `Counter UPI QR` (Displays bakery's UPI VPA/QR, cashier clicks "Payment Confirmed on Standee")
   - `Split Payment` (e.g. ₹200 Cash + ₹250 UPI)
3. POS writes directly to `order_payments` ledger.
4. Total order status marks `COMPLETED` and `PAID` in a single atomic transaction.
5. **Zero Corporate Credential Dependency:** Walk-in sales are completely offline or settled directly to the bakery's UPI.

---

## 12. PROVIDER AND REGULATORY DEPENDENCIES

| Provider / Model | Technical Feasibility | Regulatory / Approval Prerequisite | Recommendation for CakeStore |
| :--- | :--- | :--- | :--- |
| **Direct API Keys (Owner-Provided)** | High (immediate) | Bakeries must have an active, verified Razorpay business account. Key secret must be encrypted at rest. | **RECOMMENDED FOR STAGE 1** |
| **Razorpay Partner OAuth** | High | Requires CakeStore to be approved as a registered Razorpay Partner. Seamless one-click OAuth connect. | **RECOMMENDED FOR STAGE 2** |
| **Standee UPI / Counter Cash** | High (zero cost) | Purely retail offline settlement. No gateway fees. | **RECOMMENDED IMMEDIATELY** |
| **Razorpay Route (Marketplace)** | Low | Requires RBI marketplace PA compliance, escrow accounts, nodal settlement, and KYC onboarding APIs. | **DO NOT PURSUE (Violates 0% commission direct model)** |

---

## 13. COMPREHENSIVE TESTING STRATEGY

1. **Isolation & Key Boundary Tests:**
   - Verify Shop A's credentials are never accessible or used by Shop B.
   - Verify customer orders for Shop A use Shop A's Key ID and never CakeStore's corporate Key ID.
2. **Ledger Arithmetic Tests:**
   - Multi-step payment: Order of ₹1,000 -> Advance ₹300 -> Balance ₹700 -> Balance becomes 0 -> Status becomes `PAID`.
   - Overpayment rejection: Reject attempting to collect ₹800 when balance due is ₹700.
3. **Webhook Tenant Routing Tests:**
   - Webhook must identify target bakery and verify HMAC using that specific bakery's webhook secret.
4. **Idempotency & Race Protection:**
   - Concurrent duplicate webhook deliveries must record only one ledger entry via unique `idempotency_key`.

---

## 14. FINDINGS CLASSIFICATION & DECISIONS REQUIRING APPROVAL

| Classification | File / Area | Finding | Impact |
| :--- | :--- | :--- | :--- |
| **CRITICAL ARCHITECTURAL VIOLATION** | `CustomerPaymentController.java`, `RazorpayService.java` | Customer orders currently route through CakeStore corporate gateway credentials. | CakeStore acts as an unauthorized fund collector; violates 0% commission model. |
| **ARCHITECTURAL RISK** | `WebhookController.java` | Single endpoint multiplexes customer cake orders and owner SaaS subscriptions. | Webhook verification breaks if signatures derive from different secrets. |
| **FINANCIAL RISK** | `Order.java`, `orders` table | Lack of transaction ledger; payment status is an un-audited string. | Cannot support partial advance payments or accurate balance tracking. |
| **RECOMMENDATION** | `shop_payment_configs`, `order_payments` | Introduce dedicated bakery gateway configuration and immutable order payment ledger tables. | Provides 100% clean separation, zero corporate liability, and full POS readiness. |

### Decisions Requiring Architecture Approval:
1. **Approval of Stage 1 Gateway Model:** Approve direct encrypted API key entry by bakery owners (with live verification test ping) as Stage 1, followed by Razorpay Partner OAuth in Stage 2.
2. **Approval of Schema Design:** Approve introducing `shop_payment_configs` and `order_payments` in Flyway `V60`.
3. **Approval of COD / Manual UPI Ledger:** Approve allowing bakery owners to record manual cash and standee UPI payments against orders without gateway fees.

---

## 15. READINESS VERDICT

### Final Verdict: **`NOT READY FOR POS OR LIVE SETTLEMENTS WITHOUT PAYMENT FOUNDATION`**

**Conclusion:**  
The Daily Operations Foundation (Slice 1) was implemented safely precisely because financial metrics were deferred. However, CakeStore **cannot** launch walk-in POS, advance payments, or live customer online checkout until this Payment Foundation architecture is implemented.

Proceeding directly to the implementation of the **Bakery-Owned Payment Foundation & Retail Payment Ledger** is the mandatory, architecturally sound next step.

---
*Report Compiled & Certified by Antigravity Technical Architecture Team.*
