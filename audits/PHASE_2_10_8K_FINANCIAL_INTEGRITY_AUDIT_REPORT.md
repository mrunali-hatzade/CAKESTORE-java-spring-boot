# CakeStore — Phase 2.10.8K: Independent Financial Integrity Audit Report

**Audit Mode**: Strictly Non-Operational Audit Only  
**Audit Target**: Complete Retail Payment Lifecycle, Ledger Infrastructure, Revenue & Analytics Queries, Order Mutations, and Backfill Safeguards  
**Repository**: `D:\PROJECTS\CAKE SAAs1`  
**Branch**: `development`  
**Timestamp**: 2026-11-27T20:00:00+05:30  
**Status**: COMPLETE — AUDIT ONLY (Zero code modifications, zero schema changes, zero historical backfill executed)

---

## Executive Summary

Following the completion of Slice 2C-4.5 (Canonical Encoding & Execution Isolation Final Verification), an independent, adversarial, code-level financial integrity audit was conducted across the CakeStore repository.

While the Slice 2C-4.x backfill infrastructure successfully hardened manifest checksums, isolated datasource gates, and established composite database foreign keys, **the wider application retains critical financial architecture gaps**. Specifically, CakeStore currently operates in a **dual-state financial divergence**:
1. **The Modern Ledger (Slice 2B / V60)**: Provides a mathematically sound, 5-table, trigger-enforced, immutable ledger architecture (`order_payment_transactions`, `order_refund_requests`, `order_payment_reconciliations`, `order_price_adjustments`, `order_payment_intents`) with strict capacity tracking and rollback protection.
2. **The Active Operational Core**: The live storefront, webhook handlers, owner order management, custom cake conversion, and analytics dashboards **bypass the modern ledger entirely**. They continue to mutate unstructured legacy columns (`orders.payment_status`, `orders.paid_at`, `orders.transaction_id`, `payments.*`) directly.

As a direct consequence, **legacy payment-status bypass is active in production code**, **revenue reporting in owner and admin dashboards double-counts unpaid COD and delivered orders as realized revenue**, and **online refunds and manual offline payments have zero operational ledger integration**.

---

## Scope & Inspected Components

| Domain | Files Inspected |
| :--- | :--- |
| **Retail Ledger** | `OrderPaymentLedgerService.java`, `OrderPaymentTransaction.java`, `OrderRefundRequest.java`, `OrderPriceAdjustment.java`, `OrderPaymentReconciliation.java`, `OrderFinancialSummary.java` |
| **Storefront & Checkout** | `CustomerStorefrontService.java`, `CustomerPaymentController.java`, `RazorpayService.java` |
| **Webhooks** | `WebhookController.java`, `RazorpayWebhookController.java`, `WebhookEventService.java` |
| **Order Management** | `OrderService.java`, `OwnerOrderController.java`, `OrderRepository.java`, `OrderExpiryScheduler.java` |
| **Interactions & Custom Cakes** | `OwnerInteractionService.java`, `ConvertToOrderRequest.java` |
| **Owner Billing & Admin** | `OwnerPaymentController.java`, `AdminPaymentController.java`, `AdminPaymentService.java`, `AdminOrderService.java`, `AdminDashboardService.java` |
| **Analytics & Dashboards** | `AnalyticsService.java`, `OwnerDashboardService.java`, `OwnerAnalyticsController.java` |
| **Backfill Safety** | `BackfillExecutionGate.java`, `BackfillApprovalManifest.java`, `BackfillRecordProcessor.java`, `BackfillAuditPersistenceService.java` |
| **Database Migrations** | `V5__orders_and_customers.sql`, `V50__create_global_settings_table.sql`, `V51__add_unique_provider_payment_id.sql`, `V55__add_timezone_to_shops.sql`, `V59__daily_operations_and_pos_foundation.sql`, `V60__retail_payment_ledger_foundation.sql`, `V61__backfill_execution_audit_foundation.sql`, `V62__backfill_audit_composite_payment_fk.sql` |

---

## Payment-Flow Architecture Map

```mermaid
flowchart TD
    subgraph Operational_Core["Active Operational Core (Legacy Path)"]
        A["Customer Checkout / COD"] -->|Creates Order| B["orders (payment_status='PENDING', financial_status='UNCOLLECTED')"]
        C["Razorpay Webhook / Verify"] -->|Direct Update| D["orders.payment_status = 'PAID'"]
        C -->|Direct Insert| E["payments table (Flat row)"]
        F["Owner Mark Paid"] -->|OwnerOrderController| D
        G["Custom Cake Conversion"] -->|OwnerInteractionService| D
    end

    subgraph Dual_State_Gap["Architectural Disconnect (Bypassed)"]
        D -.->|NO LEDGER RECORD| H["OrderPaymentLedgerService"]
    end

    subgraph Modern_Ledger["Modern Financial Ledger (Slice 2B - V60)"]
        H --> I["order_payment_transactions (Immutable)"]
        H --> J["order_refund_requests (Obligations)"]
        H --> K["order_price_adjustments (Sequential)"]
        H --> L["order_payment_reconciliations (State)"]
        I --> M["orders.financial_status ('SETTLED', 'PARTIALLY_COLLECTED')"]
    end

    subgraph Reporting["Analytics & Dashboards"]
        D --> N["sumRevenueByShopId: Counts (PAID OR DELIVERED)"]
        D --> O["sumRevenueForShopByDateRange: Counts (PAID OR COD)"]
    end
```

---

## Payment Mutation Pathway Inventory

| ID | Entrypoint / Controller | Service / Method | Mutated Entity & Columns | Ledger Invoked? | Classification |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **MP-1** | `PATCH /api/owner/orders/{id}/payment-status` | `OrderService.updatePaymentStatus` | `orders.payment_status`, `orders.paid_at`, `orders.transaction_id` | **NO** | Legacy Mutation Bypass |
| **MP-2** | `POST /api/storefront/orders/{orderNumber}/verify-payment` | `CustomerPaymentController.verifyCustomerPayment` | `orders.payment_status`, `orders.transaction_id`, `orders.paid_at`, `payments.*` | **NO** | Legacy Mutation Bypass |
| **MP-3** | `POST /api/webhooks/razorpay` | `WebhookController.handleRazorpayWebhook` | `orders.payment_status`, `orders.transaction_id`, `orders.paid_at`, `payments.*` | **NO** | Legacy Mutation Bypass |
| **MP-4** | `POST /api/owner/custom-cakes/{id}/convert-to-order` | `OwnerInteractionService.convertToOrder` | `orders.payment_status`, `orders.paid_at`, `orders.transaction_id` | **NO** | Arbitrary Payment Injection |
| **MP-5** | `POST /api/storefront/orders/{orderNumber}/cancel-payment` | `CustomerPaymentController.cancelCustomerPayment` | `orders.order_status='CANCELLED'`, `orders.payment_status='FAILED'` | **NO** | Direct Cancellation |
| **MP-6** | `POST /api/owner/payments/verify-subscription` | `OwnerPaymentController.verifySubscriptionPayment` | `payments.*`, `subscriptions.*` | N/A (Platform Revenue) | Platform Subscription |
| **MP-7** | `OrderPaymentLedgerService.recordBackfillVerifiedGatewayCollection` | `BackfillRecordProcessor.processBatch` | `order_payment_transactions`, `orders.financial_status` | **YES** | Gated Non-Operational |

---

## Detailed Audit Findings

### Finding 1: Arbitrary Legacy Payment-Status Bypass via Owner API
- **Severity**: **CRITICAL**
- **Location**: `OwnerOrderController.java:59-69`, `OrderService.java:154-223`
- **Execution Pathway**:
  A shop owner invokes `PATCH /api/owner/orders/{id}/payment-status` with `{"paymentStatus": "PAID", "paymentNote": "cash"}` or `{"paymentStatus": "REFUNDED"}`.
- **Root Cause**:
  `OrderService.updatePaymentStatus` directly executes `order.setPaymentStatus(newStatus); orderRepository.save(order);`. It completely bypasses `OrderPaymentLedgerService.recordManualCollection()` and `createRefundRequest()`. No row is written to `order_payment_transactions`.
- **Financial & Operational Impact**:
  - The order's `payment_status` flips to `PAID` or `REFUNDED` while `orders.financial_status` remains `UNCOLLECTED`.
  - Zero double-entry or immutable audit records are created.
  - Cashiers/owners can mark orders paid without recording who collected the money, currency, or actual amount collected.
  - An order can be marked `REFUNDED` without disbursing funds or verifying whether money was ever collected.
- **Status**: **CONFIRMED**

---

### Finding 2: Unearned / Uncollected Revenue Counted in Analytics & Dashboards
- **Severity**: **CRITICAL**
- **Location**: `OrderRepository.java:76-81, 148-151, 274-280, 306-314`, `AnalyticsService.java:52-57`, `OwnerDashboardService.java:55, 88-89`
- **Execution Pathway**:
  Analytics queries in `OrderRepository` calculate realized revenue using loose SQL predicates:
  ```sql
  -- OrderRepository.java:79
  WHERE (UPPER(COALESCE(o.paymentStatus, '')) IN ('PAID', 'COMPLETED') 
     OR UPPER(COALESCE(o.orderStatus, '')) IN ('COMPLETED', 'DELIVERED'))
    AND UPPER(COALESCE(o.paymentStatus, '')) NOT IN ('REFUNDED', 'FAILED')
  ```
  And in `sumRevenueForShopByDateRange`:
  ```sql
  -- OrderRepository.java:278-279
  WHERE (UPPER(COALESCE(o.paymentStatus, '')) IN ('PAID', 'COMPLETED') 
     OR UPPER(COALESCE(o.paymentMethod, '')) IN ('COD', 'CASH_ON_DELIVERY'))
  ```
- **Root Cause**:
  1. Any order marked `DELIVERED` or `COMPLETED` is counted as 100% realized revenue **even if `payment_status` is `PENDING`** (e.g. uncollected COD deliveries).
  2. Any COD order placed within a date range is counted as realized revenue **before delivery or cash collection**.
  3. Queries never inspect actual collected amounts or sum `order_payment_transactions`.
- **Financial & Operational Impact**:
  - Uncollected cash-on-delivery orders inflate owner dashboard revenue.
  - Stolen or uncollected deliveries appear as earned income on financial statements.
  - Cancelled or disputed orders with pending refunds remain counted as revenue until explicitly marked `REFUNDED`.
- **Status**: **CONFIRMED**

---

### Finding 3: Complete Disconnect Between Operational Core and Retail Ledger (Dual-State Divergence)
- **Severity**: **HIGH**
- **Location**: `CustomerPaymentController.java:232-250`, `WebhookController.java:213-231`, `OrderPaymentLedgerService.java:30`
- **Execution Pathway**:
  When a customer successfully completes checkout via Razorpay or the Razorpay webhook arrives (`payment.captured`):
  1. `CustomerPaymentController` or `WebhookController` executes `order.setPaymentStatus("PAID")`.
  2. It saves a flat row in `payments` table (`savePaymentRecordIdempotent`).
  3. **It never calls `OrderPaymentLedgerService`**.
- **Root Cause**:
  `OrderPaymentLedgerService` has zero callers across the active application controllers. The only class injecting it is `BackfillRecordProcessor` (which is gated and disabled).
- **Financial & Operational Impact**:
  - Every new online retail order leaves `orders.financial_status = 'UNCOLLECTED'` in the database (the V60 default).
  - The immutable ledger `order_payment_transactions` remains completely empty for all live operations.
  - The system is building up a fresh legacy audit deficit with every incoming transaction.
- **Status**: **CONFIRMED**

---

### Finding 4: Arbitrary Payment Injection via Custom Cake Conversion
- **Severity**: **HIGH**
- **Location**: `OwnerInteractionService.java:296-298, 339-346`
- **Execution Pathway**:
  When a shop owner converts an inquiry into a custom cake order (`POST /api/owner/custom-cakes/{id}/convert-to-order`), the request payload contains `paymentMethod` and `paymentStatus`.
  ```java
  String paymentStatus = (request != null && request.getPaymentStatus() != null && !request.getPaymentStatus().isBlank())
          ? request.getPaymentStatus().trim().toUpperCase()
          : ("PAID".equalsIgnoreCase(paymentMethod) || "ADVANCE_PAID".equalsIgnoreCase(paymentMethod) ? "PAID" : "PENDING");
  ```
- **Root Cause**:
  The owner can specify `paymentStatus: "PAID"` and `paymentMethod: "ADVANCE_PAID"` with arbitrary `price` and `deliveryCharge`. The system sets:
  ```java
  order.setPaymentStatus(paymentStatus);
  order.setPaidAt(LocalDateTime.now());
  order.setTransactionId("CUSTOM_CAKE_CONVERSION");
  ```
- **Financial & Operational Impact**:
  - Orders are marked `PAID` with fake transaction IDs (`CUSTOM_CAKE_CONVERSION`).
  - No cash, UPI, or advance payment transaction is logged in the ledger.
  - There is no audit trail of who received the customer advance or how much was actually collected.
- **Status**: **CONFIRMED**

---

### Finding 5: Complete Absence of Customer Online Refund Pipeline
- **Severity**: **HIGH**
- **Location**: `CustomerPaymentController.java`, `OrderService.java:189-194`, `RazorpayService.java`
- **Execution Pathway**:
  When an order is cancelled or marked `REFUNDED`:
  1. In `CustomerPaymentController.cancelCustomerPayment`: only sets `order.setOrderStatus("CANCELLED"); order.setPaymentStatus("FAILED");`. If the order was already paid, it throws `IllegalStateException`.
  2. In `OrderService.updatePaymentStatus`: setting `REFUNDED` sets `order.setTransactionId("REFUND_ISSUED")` and sends an email saying a manual refund was recorded.
  3. `RazorpayService` contains **zero refund methods** (no `payments.refund` API call).
- **Root Cause**:
  The application has no operational gateway refund mechanism. `OrderPaymentLedgerService.executeRefund()` exists as a service method, but is never exposed or connected to Razorpay APIs.
- **Financial & Operational Impact**:
  - Online payments on cancelled orders cannot be refunded programmatically.
  - Funds remain stuck in the corporate Razorpay escrow account.
  - Owners must execute manual out-of-band banking transfers, which are then untracked in the platform ledger.
- **Status**: **CONFIRMED**

---

### Finding 6: Timezone Shift Flaws in Dashboard Revenue Aggregation
- **Severity**: **MEDIUM**
- **Location**: `OwnerDashboardService.java:70-75`, `OrderRepository.java:274-280`, `PaymentRepository.java:49-56`
- **Execution Pathway**:
  In `OwnerDashboardService.getDashboardStats`:
  ```java
  ZoneId shopZone = operatingHoursService.resolveZoneId(shop.getTimezone());
  LocalDate today = LocalDate.now(shopZone);
  ZonedDateTime localStart = today.atStartOfDay(shopZone);
  ZonedDateTime localEnd = today.plusDays(1).atStartOfDay(shopZone);
  LocalDateTime startOfDay = localStart.withZoneSameInstant(ZoneId.of("UTC")).toLocalDateTime();
  LocalDateTime endOfDay = localEnd.withZoneSameInstant(ZoneId.of("UTC")).toLocalDateTime();
  ```
  However, in PostgreSQL, `orders.created_at` is `TIMESTAMP WITHOUT TIME ZONE` (or evaluated via JDBC `LocalDateTime` without zone parameter).
  Furthermore, native query `to_char(p.created_at, 'YYYY-MM')` in `PaymentRepository.getMonthlySubscriptionRevenueSince` evaluates against the database server's local timezone (UTC on servers / local on dev), shifting end-of-month payments between calendar months.
- **Root Cause**:
  Inconsistent mixing of `TIMESTAMP WITH TIME ZONE` (V60 ledger tables) vs `TIMESTAMP WITHOUT TIME ZONE` (V5 legacy tables) and application vs database timezone conversions.
- **Financial & Operational Impact**:
  Transactions occurring between 00:00:00 and 05:30:00 IST are attributed to the previous calendar day in native database queries.
- **Status**: **CONFIRMED**

---

### Finding 7: Lack of Operational Webhook Signature for Cancelled Order Collections
- **Severity**: **MEDIUM**
- **Location**: `WebhookController.java:211-227, 248-250`
- **Execution Pathway**:
  If a customer initiates checkout, the order is cancelled (due to customer timeout or manual cancellation), and subsequently the gateway captures payment (`payment.captured`):
  `WebhookController` catches this case (`wasCancelled = true`):
  ```java
  order.setPaymentStatus("PAID");
  order.setTransactionId(transactionId);
  // Leaves orderStatus as CANCELLED
  handlePaymentOnCancelledOrder(order, transactionId);
  ```
- **Root Cause**:
  While the order status remains `CANCELLED` (protecting slot overbooking), `order.paymentStatus` is flipped to `PAID`. Because `orders.financial_status` is never updated, this order does not enter `RECONCILIATION_REQUIRED` in the V60 projection, and no ledger transaction or reconciliation entry is inserted.
- **Financial & Operational Impact**:
  Customer money is captured for a cancelled order, but the order is neither tracked in `order_payment_reconciliations` nor queued for refund disbursal.
- **Status**: **CONFIRMED**

---

### Finding 8: Backfill Isolation and Safeguards Re-Verification
- **Severity**: **INFORMATIONAL / VERIFIED SECURE**
- **Location**: `BackfillExecutionGate.java`, `BackfillApprovalManifest.java`, `BackfillRecordProcessor.java`, `OrderPaymentLedgerService.java`
- **Execution Pathway**:
  Adversarial inspection of the backfill infrastructure remediated in Slice 2C-4.4 / 2C-4.5 confirms:
  1. `BackfillExecutionGate` strictly parses JDBC URLs, rejecting userinfo, commas (multi-host URLs), and non-localhost authorities.
  2. `BackfillApprovalManifest.CANONICAL_V1` strictly encodes UTF-8 byte lengths and sorts all lists with null-safe comparators.
  3. `OrderPaymentLedgerService.recordBackfillVerifiedGatewayCollection` asserts `backfillExecutionGate.assertExecutionPermitted()`.
  4. Flyway migration `V62` enforces composite `(payment_id, shop_id)` foreign keys.
- **Assessment**:
  The backfill execution infrastructure remains **completely dormant, fail-closed, and strictly isolated**. No operational code can trigger backfills inadvertently.
- **Status**: **VERIFIED SECURE**

---

## Comprehensive Risk Assessment

```
+-----------------------------------------------------------------------------------+
| CakeStore Financial Architecture Dual-State Matrix                               |
+------------------------------------+----------------------------------------------+
| Modern Retail Ledger (V60 / 2B)    | Active Operational Core (V5 / Storefront)    |
+------------------------------------+----------------------------------------------+
| Append-only immutable transactions | Mutable flat order & payment rows            |
| Trigger-enforced capacity limits   | Arbitrary owner paymentStatus patching       |
| Multi-entry partial refunds        | No operational refund processing             |
| Real-time discrepancy detection    | Delivery counted as revenue without payment  |
| Tenant-isolated composite FKs      | Fake transaction IDs (CUSTOM_CAKE_CONVERSION)|
| Status: HARDENED & NON-OPERATIONAL | Status: OPERATIONALLY ACTIVE & VULNERABLE    |
+------------------------------------+----------------------------------------------+
```

---

## Recommended Remediation Roadmap (Phase 2.10.8L+)

Remediation must be conducted in strict sequential order:

1. **Phase 2.10.8L: Operational Core Ledger Integration**
   - Wire `CustomerPaymentController.verifyCustomerPayment` to invoke `OrderPaymentLedgerService.recordGatewayCollection()`.
   - Wire `WebhookController` to invoke `OrderPaymentLedgerService.recordGatewayCollection()`.
   - Ensure all live payments write to `order_payment_transactions` and update `orders.financial_status`.

2. **Phase 2.10.8M: Legacy Payment Mutation Deprecation & Owner Manual Payment Flow**
   - Deprecate raw `PATCH /api/owner/orders/{id}/payment-status`.
   - Replace with dedicated, audited endpoints:
     - `POST /api/owner/orders/{id}/payments/cash-collection` -> invokes `recordManualCollection(CASH)`.
     - `POST /api/owner/orders/{id}/payments/upi-collection` -> invokes `recordManualCollection(MANUAL_UPI)`.
     - `POST /api/owner/orders/{id}/payments/correction-reversal` -> invokes `recordCorrectionReversal()`.
   - Enforce mandatory idempotency keys and recorded-by user IDs.

3. **Phase 2.10.8N: Revenue Analytics Query Overhaul**
   - Rewrite `OrderRepository.sumRevenueByShopId`, `sumGrossSalesByShopId`, and `AnalyticsService` queries.
   - Separate **Gross Merchandise Value (GMV)** from **Realized Net Collections**.
   - Ensure revenue queries compute net realized income from `order_payment_transactions` (`COLLECTION` minus `REFUND` minus `CORRECTION_REVERSAL`) rather than relying on order fulfillment statuses.

4. **Phase 2.10.8O: End-to-End Online Refund Pipeline**
   - Implement Razorpay gateway refund integration in `RazorpayService`.
   - Connect owner refund approvals to `OrderPaymentLedgerService.executeRefund()`.

---

## Explicit Go / No-Go Recommendation

### Verdict: **NO-GO FOR OPERATIONAL BACKFILL OR PRODUCTION RETAIL LAUNCH**

**Justification**:
1. While Slice 2C-4.5 successfully hardened the backfill serialization format and isolation gates, executing historical backfills into the ledger right now would create a clean historical ledger that is immediately corrupted by ongoing live operational traffic (which continues to bypass the ledger).
2. The operational application currently has no mechanism to maintain ledger consistency for newly placed orders, manual cash collections, or custom cake conversions.
3. Enabling backfill before wiring the active operational core would result in immediate ledger divergence.

**Condition for Future Readiness**:
The operational payment mutation pathways (MP-1 through MP-5) and revenue analytics queries must be remediated and integrated with `OrderPaymentLedgerService` before any historical backfill execution can be sanctioned.
