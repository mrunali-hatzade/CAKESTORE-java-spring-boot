# Phase 2.10.8B — Bakery-Owned Payment Gateway Architecture Audit

**Report Date:** November 16, 2026  
**Auditor:** Antigravity Advanced Agentic Engineering  
**Scope:** Architectural Audit, Gap Analysis, and Design Specification for Bakery-Owned Payment Gateways  
**Repository Working Directory:** `D:\PROJECTS\CAKE SAAs1`  
**Git Branch:** `development`  
**Status:** Strictly READ-ONLY Architecture Audit & Specification  

---

## 1. Executive Summary

CakeStore's core business model is a **0% commission SaaS platform for independent artisanal bakeries**. CakeStore generates revenue exclusively through baker software subscriptions and value-added software features — **not** by collecting, holding, splitting, or routing customer cake-order transactions.

Under the current implementation (Phases 2.1 through 2.10.6), customer online payments and bakery subscription payments are commingled:
- Both customer cake orders and bakery subscriptions are initiated against CakeStore's single corporate Razorpay account (`GlobalSettings.razorpayKeyId`).
- Customer online order funds land directly in CakeStore's corporate bank account.
- The owner dashboard presents a "Direct Bank Settlement" tab collecting bakery bank accounts and IFSC codes, suggesting that CakeStore will manually or automatically disburse customer funds to bakeries.

### Regulatory, Financial & Architectural Assessment
1. **Regulatory Non-Compliance (RBI Guidelines):** In India, an entity that collects customer funds for third-party merchants and settles payouts acts as an unlicensed **Payment Aggregator (PA)** under Reserve Bank of India (RBI) regulations. Operating without a formal PA license or escrow arrangement poses severe legal and financial risks.
2. **Business Alignment:** CakeStore promises **0% commission**. Collecting customer funds only to disburse 100% of them back to bakeries creates administrative overhead, chargeback exposure, tax complications (TCS/TDS under GST), and banking reconciliation burdens with zero commercial upside.
3. **Architectural Objective:** Transition CakeStore to a **Bakery-Owned Payment Gateway Architecture**. Each bakery owner connects their own payment gateway account (e.g. Razorpay or Cashfree). When a customer orders a cake, the payment flows directly from the customer's payment method to the individual bakery's merchant gateway account. CakeStore never touches customer funds.

---

## 2. Mandatory Business Rules & Architectural Constraints

```
                                  CUSTOMER CAKE ORDER
                                           │
                                           ▼
                       ┌───────────────────────────────────────┐
                       │   Bakery Payment Gateway Configured?   │
                       └───────────────────┬───────────────────┘
                                           │
                         YES               │               NO
            ┌──────────────────────────────┴──────────────────────────────┐
            ▼                                                             ▼
 ┌──────────────────────┐                                      ┌──────────────────────┐
 │ Offer BOTH:          │                                      │ Offer ONLY:          │
 │ • Online Payment     │                                      │ • Cash on Delivery   │
 │   (Direct to Bakery) │                                      │   (COD)              │
 │ • Cash on Delivery   │                                      │                      │
 └──────────────────────┘                                      └──────────────────────┘
```

1. **Subscription Payments Remain Separate:** CakeStore SaaS subscription payments belong exclusively to CakeStore and must continue using CakeStore's corporate payment gateway credentials.
2. **Customer Order Payments Belong Directly to Bakery:** Customer payments for cakes, delivery fees, and add-ons belong 100% to the individual bakery and must be collected directly into the bakery's own merchant gateway account.
3. **0% Commission Guarantee:** CakeStore does not deduct commission, hold escrow, or route funds between customer and baker.
4. **Independent Provider Configuration:** Each bakery independently chooses and configures its supported gateway (Razorpay, Cashfree, etc.).
5. **COD Availability:** Cash on Delivery (COD) remains permanently available regardless of online gateway status.
6. **Fail-Closed Online Payment Gating:** A bakery without an active, verified payment gateway configuration **must not be offered online payment at checkout**. The customer must only be presented with COD.
7. **Payment Success vs. Settlement Separation:** A successful customer payment (`PAYMENT_CAPTURED`) means the gateway charged the customer's card. It does **not** mean the funds have been deposited into the baker's bank account. Bank settlement is governed by the payment gateway's settlement cycle (T+1 / T+2 days).
8. **Truth in Messaging:** CakeStore must **never** claim an owner has received settled bank funds merely because an order payment succeeded.

---

## 3. Audit of Existing Payment Architecture

A systematic inspection of the codebase was conducted to identify all locations where customer order payments currently depend on CakeStore's global credentials.

### 3.1 Backend Codebase Audit

#### 1. `RazorpayService.java` (`com.cakeplatform.api.modules.payment`)
- **Lines 48–64 (`getActiveKeyId`, `getActiveKeySecret`, `getActiveWebhookSecret`):** Reads credentials exclusively from the singleton `GlobalSettings` table or fallback `application.yml` environment variables.
- **Lines 177–204 (`createCustomerOrder`):** Instantiates `RazorpayClient(getActiveKeyId(), getActiveKeySecret())` to create customer payment orders on **CakeStore's merchant account**.
- **Lines 70–99 (`verifyPaymentSignature`):** Verifies customer checkout HMAC-SHA256 signatures against **CakeStore's platform secret**.
- **Lines 105–117 (`verifyWebhookSignature`):** Verifies webhook payloads against **CakeStore's platform webhook secret**.
- **Lines 206–230 (`verifyOrderDetails`):** Fetches order details from Razorpay using CakeStore's platform key and secret.

#### 2. `CustomerPaymentController.java` (`com.cakeplatform.api.modules.payment.controller`)
- **Lines 128 (`createCustomerPaymentOrder`):** Calls `razorpayService.createCustomerOrder(...)` and passes `authoritativeAmount` to CakeStore's corporate gateway.
- **Line 153:** Returns `responseMap.put("keyId", razorpayService.getKeyId())` to the customer's browser, transmitting CakeStore's corporate Key ID.
- **Lines 264–280 (`verifyCustomerPayment`):** Calls `razorpayService.verifyPaymentSignature(...)` using CakeStore's corporate secret.
- **Line 302:** Saves a `Payment` entity recording the payment under the shop's ID, even though the money was collected in CakeStore's merchant account.

#### 3. `WebhookController.java` (`com.cakeplatform.api.modules.order.controller`)
- **Lines 69–92 (`handleRazorpayWebhook`):** Exposes a single global endpoint `POST /api/webhooks/razorpay` verified with `razorpayService.verifyWebhookSignature(rawPayload, signature)`.
- **Lines 147–240:** Processes `payment.captured` for customer orders and subscription orders through the same gateway endpoint.
- **Architectural Limitation:** Because this endpoint verifies signatures with CakeStore's global secret, it is structurally incapable of handling webhooks from independent bakery gateway accounts.

#### 4. `Payment.java` & `PaymentRepository.java` (`com.cakeplatform.api.modules.payment`)
- **Lack of Discriminator:** `Payment.java` lacks a `payment_type` column distinguishing `PLATFORM_SUBSCRIPTION` from `CUSTOMER_STOREFRONT_ORDER`.
- **Missing Foreign Key:** `Payment.java` lacks an `order_id` foreign key. Line 139 of `CustomerPaymentController.java` stores `"ORDER:" + order.getOrderNumber()` inside the `failureReason` column as a workaround.
- **Complex Repository Query:** `PaymentRepository.java` (lines 61–75) uses an `EXISTS (SELECT 1 FROM Order o ...)` subquery in `findAdminCrossShopPayments` to guess whether a payment is a retail order or a subscription.

#### 5. `ShopPayoutDetails.java` & `ShopPayoutController.java` (`com.cakeplatform.api.modules.shop`)
- **Lines 25–38 (`ShopPayoutDetails.java`):** Contains fields `bankAccountNumber`, `ifscCode`, `beneficiaryName`, `upiId`, and `razorpayAccountId`.
- **Lines 45–47 (`ShopPayoutController.java`):** Generates a placeholder mock ID (`"acc_mock_" + System.currentTimeMillis()`).
- **Defect:** Reflects a legacy multi-vendor payout / split-settlement model that is unexecuted, non-functional, and legally inappropriate for a 0% commission SaaS.

#### 6. `Order.java` (`com.cakeplatform.api.modules.order`)
- **Line 66:** Contains `@Column(name = "razorpay_order_id") private String razorpayOrderId;`. Hardcodes provider coupling to Razorpay, preventing clean provider extensibility.

---

### 3.2 Frontend Codebase Audit

#### 1. `StorefrontCheckoutTab.tsx` (`frontend_v2/components/customer/storefront/tabs/`)
- **Lines 1640–1675:** Offers `ONLINE` payment unconditionally to every customer, regardless of whether the bakery has connected a payment gateway.
- **Lines 846–854:** Calls `ordersApi.createPaymentOrder(order.orderNumber)` and passes `paymentOrderData.keyId` (CakeStore's platform key) to the checkout modal.
- **Violation:** Directly violates Mandatory Business Rule #6 ("A bakery without a connected and verified payment gateway must not be offered online payment").

#### 2. `payments.ts` (`frontend_v2/lib/services/`)
- **Line 74:** Falls back to `process.env.NEXT_PUBLIC_RAZORPAY_KEY_ID` if `options.keyId` is missing.
- **Coupling:** Only loads Razorpay's `checkout.js` script (`https://checkout.razorpay.com/v1/checkout.js`); lacks abstraction for other payment providers.

#### 3. `PayoutTab.tsx` (`frontend_v2/components/owner/settings/`)
- **Lines 87–90:** Displays text: *"Direct Bank Settlement Details: Funds from online prepaid cake orders will be disbursed directly to this registered bank account with 0% platform commission."*
- **Violation:** Misinforms the bakery owner that CakeStore collects and disburses money, violating Mandatory Business Rules #2, #7, and #8.

#### 4. `AdminPaymentsPage` (`frontend_v2/app/admin/payments/page.tsx`)
- Displays retail customer order payments alongside subscription payments in the platform admin ledger, implying CakeStore holds financial stewardship over customer cake transactions.

---

## 4. Owner-Owned Gateway Architecture Design

```
                                  BAKERY OWNER DASHBOARD
                                             │
                        ┌────────────────────┴────────────────────┐
                        ▼                                         ▼
            OPTION A: DIRECT CREDENTIALS               OPTION B: PARTNER OAUTH
             (Standard Merchant Account)             (Subject to Partner Approval)
                        │                                         │
                        │ • Owner enters Key ID                   │ • One-click "Connect"
                        │ • Owner enters Key Secret               │ • OAuth 2.0 Auth Code
                        │ • Owner sets Webhook Secret             │ • Token Exchange
                        │                                         │
                        └────────────────────┬────────────────────┘
                                             │
                                             ▼
                        ┌─────────────────────────────────────────┐
                        │        AES-256-GCM Envelope             │
                        │       Encryption in Database            │
                        └────────────────────┬────────────────────┘
                                             │
                                             ▼
                        ┌─────────────────────────────────────────┐
                        │      Pre-Flight Verification Ping       │
                        │  (Test API Auth & Order Creation)       │
                        └────────────────────┬────────────────────┘
                                             │
                                             ▼
                        ┌─────────────────────────────────────────┐
                        │      Unique Webhook URL Generated       │
                        │  /api/webhooks/gateway/shops/{endpoint} │
                        └─────────────────────────────────────────┘
```

### 4.1 Connection Models Evaluated

#### Option A: Direct Merchant Credentials (Recommended Baseline for Pilot & Phase 1)
- **Mechanism:** The bakery owner signs up for their own Razorpay (or Cashfree) merchant account, undergoes provider KYC directly with the gateway, and generates API Keys (`Key ID` and `Key Secret`) from their provider dashboard.
- **Configuration:** The owner enters their Key ID, Key Secret, and Webhook Secret in the CakeStore Bakery Settings portal.
- **Provider Policy Compliance:**
  - Providers allow merchants to use API keys with their own software.
  - To prevent credential leakage, CakeStore must **never** return the `Key Secret` or `Webhook Secret` back to the frontend in any API response.
  - CakeStore must store secrets using authenticated **AES-256-GCM** encryption.
- **Advantages:** Immediate feasibility; does **not** require waiting for Razorpay or Cashfree corporate partnership contracts or marketplace partner approval.

#### Option B: Provider-Supported OAuth / App Store (Target Architecture for Long-Term)
- **Mechanism:** CakeStore registers as an approved Platform Partner on Razorpay / Cashfree App Store. The bakery owner clicks "Connect Razorpay" and authorizes CakeStore via OAuth 2.0.
- **Advantages:** Zero custody of merchant secrets; credentials can be revoked by the merchant at any time directly from the Razorpay dashboard.
- **Constraint:** Requires formal business approval, technical vetting, and commercial agreement with payment providers. **Cannot be assumed to be available today.**

---

### 4.2 Credential Encryption & Key Management

The existing `EncryptionConverter.java` uses `Cipher.getInstance("AES")`, which defaults to **AES-128 in ECB mode without authenticated tags**. ECB mode is cryptographically weak because identical plaintext blocks produce identical ciphertext blocks.

#### Proposed Hardened Encryption Architecture:
1. **Algorithm:** `AES/GCM/NoPadding` (AES-256-GCM).
2. **Parameters:** 256-bit encryption key, 96-bit random Initialization Vector (IV) generated uniquely for each write, and a 128-bit authentication tag.
3. **Format in Database:**
   ```
   ENC:GCM:<Base64(12-byte IV + Ciphertext + 16-byte Tag)>
   ```
4. **Key Source:** Master encryption key supplied strictly via `APP_ENCRYPTION_SECRET` environment variable (never checked into Git).

---

### 4.3 Webhook Routing & Verification Architecture

In a multi-merchant architecture where each bakery has its own gateway account, incoming webhooks **cannot** be verified with a single platform secret.

```
Incoming Webhook Request:
POST /api/webhooks/gateway/shops/whtok_7a9f8b2c1d0e...
                    │
                    ▼
1. Extract webhookEndpointToken ("whtok_7a9f8b2c1d0e...")
                    │
                    ▼
2. Look up ShopPaymentGatewayConfig by token
   • If not found or status != CONNECTED ──► Return HTTP 404/403
                    │
                    ▼
3. Decrypt Shop's Webhook Secret (AES-256-GCM)
                    │
                    ▼
4. Calculate HMAC-SHA256(rawPayload, shopWebhookSecret)
   • Compare constant-time with X-Razorpay-Signature
   • If mismatch ──► Return HTTP 400 Bad Request
                    │
                    ▼
5. Check Event Idempotency in webhook_events
   • If already processed ──► Return HTTP 200 OK
                    │
                    ▼
6. Process Event (payment.captured) strictly for this shop's order
```

#### Advantages of Tenant-Scoped Webhook URLs:
1. **Zero Secret Guessing:** The backend identifies the exact shop and its specific secret before attempting HMAC calculation.
2. **Cryptographic Tenant Isolation:** Even if an attacker attempts to spoof a webhook for Bakery B at Bakery A's endpoint, signature verification fails immediately.
3. **High Entropy Token:** `webhook_endpoint_token` is a 256-bit secure random hexadecimal token, preventing URL enumeration.

---

### 4.4 Payment Status vs. Bank Settlement Architecture

```
+───────────────────────────+       +───────────────────────────+
|      PAYMENT STATUS       |       |     SETTLEMENT STATUS     |
| (Customer Transaction)    |       | (Bakery Bank Payout)      |
+───────────────────────────+       +───────────────────────────+
| • PENDING                 |       | • NOT_APPLICABLE (COD)    |
| • PAID (Captured)         |       | • SETTLEMENT_PENDING      |
| • FAILED                  |       | • SETTLED_BY_GATEWAY      |
| • REFUNDED                |       | • UNKNOWN                 |
+───────────────────────────+       +───────────────────────────+
```

1. When customer checkout succeeds:
   - Order `payment_status` becomes **`PAID`**.
   - Order `order_status` becomes **`CONFIRMED`**.
   - Payment `settlement_status` is initialized to **`SETTLEMENT_PENDING`**.
2. **Owner Dashboard Messaging:**
   - Display: *"Payment Captured (Direct to your Gateway Account)"*.
   - Tooltip: *"Funds are held by your payment gateway and deposited into your bank account according to your gateway payout cycle (typically T+1 or T+2 business days)."*
   - **Never display:** *"Funds deposited into bank account"* unless confirmed via provider settlement webhook or reconciliation report.

---

## 5. Provider Extensibility & Abstraction Specification

To support multiple payment gateways (Razorpay, Cashfree, COD) cleanly without spaghetti `if/else` logic, the payment engine must be organized around a pluggable interface.

### 5.1 Architecture Diagram

```
                                  Order Checkout Flow
                                           │
                                           ▼
                           +───────────────────────────────+
                           |     PaymentGatewayRegistry    |
                           +───────────────────────────────+
                                           │
                                           ▼
                           +───────────────────────────────+
                           |   <<PaymentGatewayProvider>>  |
                           +───────────────────────────────+
                                /          |            \
                               /           |             \
            +────────────────────+  +──────────────+  +──────────────+
            |  RazorpayGateway   |  |   Cashfree   |  |     COD      |
            |      Provider      |  |   Gateway    |  |   Provider   |
            +────────────────────+  +──────────────+  +──────────────+
```

### 5.2 Java Interface Contracts (Design Specification — Do Not Implement Yet)

```java
public interface PaymentGatewayProvider {
    
    PaymentProviderType getProviderType();
    
    /**
     * Verifies that the supplied gateway credentials are valid with the provider.
     * Invoked when the owner connects or tests their gateway in settings.
     */
    GatewayVerificationResult verifyCredentials(ShopPaymentGatewayConfig config);
    
    /**
     * Creates an authoritative payment order on the bakery's merchant gateway account.
     */
    PaymentOrderInitiationResult initiateCustomerPayment(Order order, ShopPaymentGatewayConfig config);
    
    /**
     * Verifies the client-side payment completion signature using the bakery's secret.
     */
    PaymentVerificationResult verifyCustomerPayment(
            Order order, 
            ShopPaymentGatewayConfig config, 
            Map<String, String> payload);
            
    /**
     * Verifies and processes an asynchronous webhook event received from the provider.
     */
    WebhookProcessingResult processWebhook(
            ShopPaymentGatewayConfig config, 
            String rawPayload, 
            String signatureHeader);
}
```

---

## 6. Tenant Security & Cross-Bakery Isolation

| Attack Vector | Defense Mechanism |
| :--- | :--- |
| **Bakery A attempts to read Bakery B's gateway credentials** | 1. API endpoint `/api/owner/settings/payment-gateway` strictly retrieves shop via `@AuthenticationPrincipal CustomUserDetails` -> `shopAccessValidator.getShopByOwnerId(user.getId())`.<br>2. Outgoing DTO never includes `keySecret` or `webhookSecret` (masked as `••••••••`). |
| **Bakery A creates payment using Bakery B's account** | Payment initiation strictly resolves `order.getShop().getId()` from the authoritative server database Order record. Client cannot pass a `shopId` parameter. |
| **Bakery A receives Bakery B's webhook data** | Webhook endpoints are partitioned by high-entropy `webhook_endpoint_token`. Signature verification strictly uses the specific shop's decrypted secret. |
| **Bakery A attempts to issue refund on Bakery B's transaction** | Refund actions strictly enforce `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")` and verify `payment.getShop().getId() == currentOwnerShop.getId()`. |

---

## 7. CakeStore SaaS Subscription Isolation

CakeStore's software subscription billing must be **completely isolated** from bakery marketplace transactions.

```
+─────────────────────────────────────────+       +─────────────────────────────────────────+
|     CAKESTORE SUBSCRIPTION BILLING      |       |     BAKERY CUSTOMER CAKE PAYMENTS       |
+─────────────────────────────────────────+       +─────────────────────────────────────────+
| • Merchant: CakeStore SaaS Platform     |       | • Merchant: Individual Bakery Owner     |
| • Gateway Credentials: Global / Env     |       | • Gateway Credentials: Per-Shop Config  |
| • Webhook URL: /api/webhooks/platform   |       | • Webhook URL: /api/webhooks/gateway/.. |
| • Payment Type: PLATFORM_SUBSCRIPTION   |       | • Payment Type: RETAIL_ORDER            |
| • Purpose: Monthly / Annual SaaS fee    |       | • Purpose: Cake, Customizations, Delivery|
| • Ledger: CakeStore Corporate Revenue   |       | • Ledger: Bakery Merchant Revenue       |
+─────────────────────────────────────────+       +─────────────────────────────────────────+
```

### Architectural Guarantees:
1. **Dedicated Service:** `SubscriptionPaymentService.java` manages subscription checkout and uses `GlobalSettings` credentials exclusively.
2. **Dedicated Controller:** `OwnerPaymentController.java` only initiates subscriptions and never handles cake order payments.
3. **Database Segregation:** Subscription payments have `payment_type = 'PLATFORM_SUBSCRIPTION'`, `order_id = NULL`, and `subscription_id NOT NULL`.
4. **Admin Ledger Isolation:** CakeStore Super Admin Revenue metrics (`getTotalRevenue()`, `getMonthlyRevenue()`) strictly filter by `payment_type = 'PLATFORM_SUBSCRIPTION'`. Customer cake orders are **never** included in CakeStore platform revenue calculations.

---

## 8. Proposed Database Schema & Migration Specification

### Migration: `V59__add_shop_payment_gateway_configs.sql`

```sql
-- 1. Create table for per-bakery payment gateway configurations
CREATE TABLE shop_payment_gateway_configs (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL UNIQUE REFERENCES shops(id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL DEFAULT 'RAZORPAY',
    connection_mode VARCHAR(32) NOT NULL DEFAULT 'DIRECT_CREDENTIALS',
    gateway_account_id VARCHAR(128),
    key_id VARCHAR(128) NOT NULL,
    encrypted_key_secret TEXT NOT NULL,
    encrypted_webhook_secret TEXT,
    webhook_endpoint_token VARCHAR(64) NOT NULL UNIQUE,
    is_verified BOOLEAN NOT NULL DEFAULT FALSE,
    verified_at TIMESTAMP,
    status VARCHAR(32) NOT NULL DEFAULT 'DISCONNECTED',
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_shop_pg_configs_shop ON shop_payment_gateway_configs(shop_id);
CREATE INDEX idx_shop_pg_configs_token ON shop_payment_gateway_configs(webhook_endpoint_token);
CREATE INDEX idx_shop_pg_configs_status ON shop_payment_gateway_configs(status);

-- 2. Enhance payments table with explicit classification and settlement tracking
ALTER TABLE payments 
    ADD COLUMN payment_type VARCHAR(32) NOT NULL DEFAULT 'RETAIL_ORDER',
    ADD COLUMN order_id BIGINT REFERENCES orders(id) ON DELETE SET NULL,
    ADD COLUMN settlement_status VARCHAR(32) NOT NULL DEFAULT 'NOT_APPLICABLE',
    ADD COLUMN gateway_fee_amount NUMERIC(10,2) DEFAULT 0.00,
    ADD COLUMN gateway_tax_amount NUMERIC(10,2) DEFAULT 0.00,
    ADD COLUMN settlement_reference VARCHAR(128);

-- Backfill existing payments data
UPDATE payments SET payment_type = 'PLATFORM_SUBSCRIPTION' 
WHERE subscription_id IS NOT NULL OR plan_id IS NOT NULL;

CREATE INDEX idx_payments_type_status ON payments(shop_id, payment_type, status);
CREATE INDEX idx_payments_order ON payments(order_id);

-- 3. Update orders table to support provider-agnostic identifiers
ALTER TABLE orders
    ADD COLUMN gateway_provider VARCHAR(32),
    ADD COLUMN gateway_account_id VARCHAR(128);

UPDATE orders SET gateway_provider = 'RAZORPAY' WHERE razorpay_order_id IS NOT NULL;
```

---

## 9. Provider Approval Requirements & Unresolved Questions

### 9.1 Razorpay Provider Evaluation
1. **Direct API Keys (Option A):**
   - Available immediately to any registered Indian business or sole proprietor with an active Razorpay account.
   - Requires the baker to generate standard Live Key ID and Secret from `Razorpay Dashboard -> Settings -> API Keys`.
   - Webhook must be configured by the baker (or programmatically via API) pointing to `https://api.cakestore.com/api/webhooks/gateway/shops/{token}` with event `payment.captured`.
2. **Razorpay Partner OAuth (Option B):**
   - Requires CakeStore company registration, website review, and business approval from Razorpay's Partner Program team.
   - **Unresolved Question 1:** Does the CakeStore business entity hold an active Razorpay Partner Account approval?
   - **Unresolved Question 2:** What is the onboarding rejection rate for home bakers lacking formal GST registration?

### 9.2 Cashfree Provider Evaluation
1. Cashfree operates on a `client_id` / `client_secret` model with auto-collection and dynamic payment sessions (`POST /pg/orders`).
2. Webhooks require signature verification using an asymmetric public key or shared secret.
3. **Unresolved Question 3:** Does Cashfree offer self-serve sub-merchant onboarding without corporate aggregator vetting?

---

## 10. Phased Implementation Roadmap

```
Phase 2.10.8C: Database Foundation & Encryption Hardening
├── Implement V59 Flyway migration
├── Upgrade EncryptionConverter to AES-256-GCM
└── Create ShopPaymentGatewayConfig entity and repository

Phase 2.10.8D: Gateway Provider Abstraction & Razorpay Implementation
├── Create PaymentGatewayProvider interface and PaymentGatewayRegistry
├── Implement RazorpayGatewayProvider with per-shop credentials
└── Implement CodGatewayProvider

Phase 2.10.8E: Bakery Owner Payment Settings Dashboard
├── Build /dashboard/owner/settings/payment-gateway UI
├── Replace legacy PayoutTab bank details with Payment Gateway Connection Manager
├── Add "Test Connection" verification ping
└── Display generated Webhook URL and Secret configuration instructions

Phase 2.10.8F: Customer Storefront Dynamic Gateway Gating
├── Storefront Quote API returns `onlinePaymentAvailable: boolean`
├── StorefrontCheckoutTab checks if bakery has verified gateway
├── If unverified/disconnected: hide "Pay Online" and default strictly to COD
└── Checkout modal mounts Razorpay with the specific bakery's Key ID

Phase 2.10.8G: Tenant-Scoped Webhook Ingestion & Admin Ledger Separation
├── Expose /api/webhooks/gateway/shops/{webhookEndpointToken}
├── Verify signatures using shop-specific webhook secret
└── Refactor Admin Payment Ledger to strictly display CakeStore Subscription revenue
```

---

## 11. Risks, Failure Modes & Test Strategy

| Risk / Failure Mode | Severity | Mitigation & Verification Plan |
| :--- | :---: | :--- |
| **Owner enters typo in API Secret** | High | "Test Connection" button performs a dry-run authenticated call (e.g. creating a simulated ₹1 test order) before marking status `CONNECTED`. |
| **Owner rotates keys in Razorpay without updating CakeStore** | Medium | When `createCustomerPaymentOrder` receives `HTTP 401 Unauthorized` from the gateway, the backend fails gracefully, logs an alert, and prompts the customer to switch to COD. |
| **Timing attacks on webhook signature verification** | Critical | Enforce constant-time comparison via `MessageDigest.isEqual` across all provider implementations. |
| **Stolen database snapshot leaks merchant secrets** | Critical | AES-256-GCM encryption with master key stored outside the database in secure runtime environment variables. |
| **Customer order payment credited to CakeStore account** | Critical | Unit tests assert that `CustomerPaymentController` never references `GlobalSettings.razorpayKeyId` or environment defaults. |

---

## 12. Conclusion & Next Steps

This audit establishes the blueprint for an **unambiguously compliant, tenant-isolated, 0% commission bakery-owned payment architecture**. 

By decoupling customer cake transactions from CakeStore's corporate merchant account, CakeStore eliminates regulatory liability under RBI Payment Aggregator guidelines, eliminates merchant payout reconciliation overhead, and empowers independent bakers to maintain full direct ownership of their customer revenue.

*No source code, database records, or environment configurations were modified during this read-only audit.*
