# CakeStore — Existing Financial Architecture & Business Logic

**Date:** 17 December 2026  
**Branch:** `development`  
**Scope:** Strictly read-only extraction of existing database schemas, Java entities/repositories, transaction flows, formulas, and API behavior. No source code, migrations, or business rules were modified.

---

## 1. Executive Summary

CakeStore's financial architecture consists of **three distinct, partially decoupled subsystems**:

1. **Retail Order & Payment Ledger (`orders`, `order_payment_intents`, `order_payment_transactions`, `order_refund_requests`, `order_payment_reconciliations`, `order_price_adjustments`):**
   - Backed by PostgreSQL immutability and capacity-reservation triggers (`V60`, `V63`).
   - Online gateway checkout for customer bakery orders is **currently blocked/contained** (`CustomerStorefrontService.java:1145-1151`, `CustomerPaymentController.java:118-128`, `RazorpayService.java:179-182`); only `COD` and self-pickup orders can be placed.
2. **Unified Sales Ledger & Manual POS (`sales_entries`, `sales_entry_items`, `sales_entry_collections`, `sales_ledger_adjustments`, `sales_settlement_batches`, `sales_settlement_allocations`):**
   - Backed by `V64` and `V65`.
   - Online orders do **not** automatically sync to `sales_entries`; they enter only via manual `POST /api/owner/sales-ledger/reconcile-orders`.
   - Manual POS sales (`WALK_IN`, `WHATSAPP`, `PHONE`) write **only** to `sales_entries` (`source_order_id = NULL`) and are **excluded** from Owner Dashboard, Owner Analytics, and Admin GMV.
3. **CakeStore SaaS Subscription Finances (`subscriptions`, `subscription_plans`, `payments`):**
   - Completely separate from retail bakery orders; Razorpay subscription checkout is **active** (`OwnerPaymentController.initiateSubscriptionPayment` / `verifySubscriptionPayment`).

---

## 2. Database Schema Inventory (`V60`–`V65`)

| Table | Migration | Mutability | Key Constraints & Triggers |
|---|---|---|---|
| `orders` | `V60` (altered) | **Mutable** (`version`, `financial_status`) | `uq_orders_id_shop_id` `UNIQUE(id, shop_id)`, `total_amount >= 0`, `chk_orders_financial_status` (9 states). |
| `order_payment_intents` | `V60` | **Mutable** | `fk_opi_order_shop`, `uq_opi_provider_gateway_order`, `amount > 0`, `currency = 'INR'`, 6 statuses. |
| `order_payment_transactions` | `V60` | **Append-Only / Immutable** | `trg_opt_immutable` (`BEFORE UPDATE OR DELETE`), `trg_opt_capacity` (`BEFORE INSERT` locks collection & enforces refund/reversal capacity), composite FKs to `orders`, `order_payment_intents`, `order_refund_requests`, and self-FK `fk_opt_orig_collection`. |
| `order_refund_requests` | `V60`, `V63` | **Mutable** | `trg_orr_capacity` (reserves collection capacity for `APPROVED`/`PROCESSING`/`PARTIALLY_SETTLED`), 8 statuses (added `REJECTED` in `V63`), `gateway_refund_id` partial index (`V63`). |
| `order_payment_reconciliations` | `V60` | **Mutable** | `UNIQUE(transaction_id)`, `fk_opr_order_shop`, 5 statuses (`MATCHED`, `PENDING_VERIFICATION`, `DISCREPANCY`, `UNVERIFIED_LEGACY`, `RESOLVED`). |
| `order_price_adjustments` | `V60` | **Append-Only / Immutable** | `trg_opa_immutable` (`BEFORE UPDATE OR DELETE`), `trg_opa_chain` (`previous_payable = orders.total_amount`, `sequence_no = MAX + 1`). |
| `sales_entries` | `V64`, `V65` | **Mutable** | Partial unique indexes on `(shop_id, source_order_id)`, `(shop_id, source_channel, external_reference)`, `(shop_id, idempotency_key)`; `tax_amount IS NULL OR tax_amount >= 0`; `entry_mode IN ('QUICK_TOTAL', 'ITEM_WISE')` (`V65`). |
| `sales_ledger_adjustments` | `V64` | **Mutable at DB level** (no trigger) | `amount >= 0`, `uq_sales_adjustments_shop_idempotency` on `(shop_id, idempotency_key)`. |
| `sales_settlement_batches` | `V64` | **Mutable** | Non-negative payout/fee checks, `uq_settlement_batches_shop_channel_ref`. |
| `sales_settlement_allocations` | `V64` | **Mutable at DB level** | `allocated_amount > 0`, `UNIQUE(settlement_batch_id, sales_entry_id)`. |
| `sales_entry_items` | `V65` | **Mutable at DB level** | `quantity > 0`, `unit_price >= 0`, `discount_amount >= 0`, `line_total >= 0`, `ON DELETE CASCADE` from `sales_entries`. |
| `sales_entry_collections` | `V65` | **Mutable at DB level** | `payment_method IN ('CASH', 'UPI', 'CARD', 'OTHER')`, `amount > 0`, `uq_sales_entry_collections_shop_idem`, `ON DELETE CASCADE`. |
| `payments` | `V62` (altered) | **Mutable** | `uq_payments_id_shop_id` `UNIQUE(id, shop_id)`. |
| `backfill_execution_batches` / `audit_records` | `V61`, `V62` | **Guarded / Append-Only** | `trg_beb_guard` (batch lifecycle), `trg_bear_immutable` (append-only audit), composite FK `(payment_id, shop_id) -> payments(id, shop_id)`. |

---

## 3. Entity & Repository Inventory

- **`Order`** (`order/Order.java`, `OrderRepository.java`): `subtotal`, `deliveryCharge`, `totalAmount`, `discountAmount` (`BigDecimal`, no explicit JPA `precision`/`scale`). `orderStatus` (`String`), `paymentStatus` (`String`), `fulfillmentMethod` (`HOME_DELIVERY`/`SELF_PICKUP`), `paymentMethod`, `orderSource` (default `"ONLINE_STOREFRONT"`), `financialStatus` (default `"UNCOLLECTED"`).
- **`Payment`** (`payment/Payment.java`, `PaymentRepository.java`): `amount` (`BigDecimal`), `currency` (`"INR"`), `provider`, `status` (`PENDING`, `COMPLETED`, `FAILED`), `shop`, `subscription`, `plan`.
- **`OrderPaymentTransaction`** (`payment/ledger/OrderPaymentTransaction.java`): `amount` (`12,2`), `entryType` (`COLLECTION`, `REFUND`, `CORRECTION_REVERSAL`), `paymentMethod` (`ONLINE_GATEWAY`, `CASH`, `MANUAL_UPI`, `CARD_POS`, `UNKNOWN_LEGACY`), `collectionPurpose`, `provenance`.
- **`OrderPaymentIntent`** (`payment/ledger/OrderPaymentIntent.java`): `amount` (`12,2`), `status` (`INITIATED`, `PROCESSING`, `SUCCEEDED`, `FAILED`, `EXPIRED`, `CANCELLED`).
- **`OrderRefundRequest`** (`payment/ledger/OrderRefundRequest.java`): `requestedAmount` (`12,2`), `refundMethod` (`GATEWAY_REFUND`, `CASH`, `MANUAL_UPI`), `status` (`REQUESTED`, `APPROVED`, `PROCESSING`, `PARTIALLY_SETTLED`, `SETTLED`, `FAILED`, `CANCELLED`, `REJECTED`).
- **`OrderPriceAdjustment`** (`payment/ledger/OrderPriceAdjustment.java`): `previousPayable`, `adjustedPayable`, `netChange` (`12,2`), `adjustmentType`.
- **`OrderPaymentReconciliation`** (`payment/ledger/OrderPaymentReconciliation.java`): `status` (`MATCHED`, `PENDING_VERIFICATION`, `DISCREPANCY`, `UNVERIFIED_LEGACY`, `RESOLVED`).
- **`SalesEntry`** (`salesledger/SalesEntry.java`, `SalesEntryRepository.java`): All 11 monetary fields `NUMERIC(12,2)`. `sourceChannel`, `status` (`RECORDED`, `CANCELLED`, `VOIDED`), `entryMode` (`QUICK_TOTAL`, `ITEM_WISE`), `sourceOrder` (nullable).
- **`SalesEntryItem`** (`salesledger/SalesEntryItem.java`): `unitPrice`, `discountAmount`, `lineTotal` (`12,2`).
- **`SalesEntryCollection`** (`salesledger/SalesEntryCollection.java`): `amount` (`12,2`), `paymentMethod` (`CASH`, `UPI`, `CARD`, `OTHER`).
- **`SalesLedgerAdjustment`** (`salesledger/SalesLedgerAdjustment.java`): `amount` (`12,2`), `adjustmentType` (`REFUND`, `VOID`, `CORRECTION`).
- **`SalesSettlementBatch`** & **`SalesSettlementAllocation`** (`salesledger/`): `grossPayoutAmount`, `platformFeeDeducted`, `gatewayFeeDeducted`, `netPayoutAmount`, `discrepancyAmount`, `allocatedAmount` (`12,2`).
- **`Subscription`** & **`SubscriptionPlan`** (`subscription/`): `amount`/`price` (`BigDecimal`), `SubscriptionStatus` enum (`PENDING`, `ACTIVE`, `EXPIRING_SOON`, `EXPIRED`, `GRACE_PERIOD`, `SUSPENDED`, `CANCELLED`).

---

## 4. Order and Payment Lifecycle

1. **Placement (`CustomerStorefrontService.placeGuestOrder`, `:1066-1468`):** Recomputes item prices, variants, add-ons, dietary upcharges, delivery charges (`getAuthoritativeDeliveryConfig`), and coupon discounts server-side; validates `expectedTotal`/`expectedDeliveryFee`. Online gateway checkout is **blocked** (`:1145-1151`), so only `COD` / `SELF_PICKUP` orders are placed.
2. **Price Adjustments:** Stored in `order_price_adjustments` via `OrderPaymentLedgerService`; `trg_opa_chain` enforces `previous_payable = orders.total_amount`.
3. **Collection:**
   - **Manual/COD (`OrderService.updatePaymentStatus`, `:156-270`):** Calls `OrderPaymentLedgerService.recordManualCollection` (`CASH`, `MANUAL_UPI`, `CARD_POS`).
   - **Online Gateway (contained):** `CustomerPaymentController.verifyCustomerPayment` & `WebhookController.handleRazorpayWebhook` write both a legacy `Payment` row and an `OrderPaymentTransaction` (`ONLINE_GATEWAY`, `VERIFIED_GATEWAY`).
4. **Corrections:** `OrderPaymentLedgerService.recordCorrectionReversal` (`:122-180`) inserts `CORRECTION_REVERSAL` against offline `COLLECTION` transactions.

---

## 5. Unified Sales Ledger (`salesledger/`)

- **Order Sync:** Manual only via `POST /api/owner/sales-ledger/reconcile-orders` (`OwnerSalesLedgerController.reconcileOrders`) → `SalesLedgerService.reconcileOrder` (`:44-107`). Duplicate reconciliation is prevented by `uq_sales_entries_shop_order` (`(shop_id, source_order_id)`).
- **Formulas (`SalesLedgerService.recomputeProjections`, `:220-249`):**
  - If `status` in `CANCELLED`, `VOIDED`: `netRevenue = 0`, `expectedSettlementAmount = 0`.
  - Otherwise:
    - `netRevenue = max(0, grossAmount - discountAmount - totalRefunds)` *(excludes `deliveryCharge` and `taxAmount`)*.
    - `expectedSettlementAmount = max(0, grossAmount - discountAmount - platformFeeAmount - gatewayFeeAmount)` *(excludes `totalRefunds` and `deliveryCharge`)*.
- **Tenant Isolation:** All `SalesEntryRepository` queries filter by `shopId`.

---

## 6. Manual POS Implementation (`OwnerPosController`, `SalesLedgerService`)

- **Modes:** `QUICK_TOTAL` (direct `grossAmount` + `discountAmount`, no items) and `ITEM_WISE` (snapshots `SalesEntryItem` rows from authoritative DB `Product`, `ProductVariant`, `ProductAddon` prices).
- **Channels:** `WALK_IN`, `WHATSAPP`, `PHONE`.
- **Tax & Delivery:** `taxAmount` is optional (`NULL` if unknown); `deliveryCharge` defaults to `0.00`.
- **Collections:** Supports split payments at creation and subsequent `POST /api/owner/pos/sales/{id}/collections` (`CASH`, `UPI`, `CARD`, `OTHER`).
- **Void / Refund / Correction:** `POST /sales/{id}/cancel` (`VOIDED`, `netRevenue = 0`), `POST /sales/{id}/refund` (increments `refundAmount`, recomputes `netRevenue`), `POST /sales/{id}/correct` (adjusts `grossAmount`, recomputes `netRevenue`). `sourceOrder` is always `null` for POS sales.

---

## 7. Refund & Correction Lifecycle

- **Order Refunds:** Customer requests (`CustomerPaymentController.requestRefund`, status `REQUESTED`) or Owner initiates (`OwnerRefundController.initiateRefund`, status `APPROVED`). Owner approves/rejects/cancels/dispatches (`GATEWAY_REFUND` → `PROCESSING` → webhook/`reconcileRefund` → `executeRefund`; offline `CASH`/`MANUAL_UPI` → immediate `executeRefund`). `executeRefund` inserts `OrderPaymentTransaction(entryType="REFUND")` and updates `Order.financialStatus` / `paymentStatus`.
- **POS Refunds & Voids:** Recorded in `sales_ledger_adjustments` (`REFUND`, `VOID`, `CORRECTION`) and projected onto `sales_entries.refund_amount` / `net_revenue`.

---

## 8. Settlement Architecture (`SalesSettlementService`)

- `SalesSettlementService.createSettlementBatch` and `allocateToSale` are implemented in service code with `PESSIMISTIC_WRITE` locking (`SalesSettlementBatch` → `SalesEntry`) and discrepancy calculation, **but no controller endpoint exposes them**.
- `OwnerSalesLedgerController` exposes read-only `GET /settlements` and `GET /settlements/{id}`.
- `ShopPayoutController` (`POST /api/shops/my-shop/payouts`) only stores bank/UPI details with mock `acc_mock_*` IDs; no real Razorpay payouts exist.

---

## 9. Owner Dashboard & Admin Calculations

| Surface | Metric | Formula | Source Table | Refunds Subtracted? | Manual POS Included? |
|---|---|---|---|---|---|
| `OwnerDashboardService` | `totalRevenue` | `max(0, COLLECTION - CORRECTION_REVERSAL - REFUND)` | `order_payment_transactions` | Yes | **No** |
| `OwnerDashboardService` | `todayRevenue` | `COLLECTION - CORRECTION_REVERSAL - REFUND` (unclamped) | `order_payment_transactions` | Yes | **No** |
| `AnalyticsService` | `netCollections` / `totalRevenue` | `max(0, COLLECTION - CORRECTION_REVERSAL - REFUND)` | `order_payment_transactions` | Yes | **No** |
| `AnalyticsService` | `totalGrossSales` / `periodRevenue` | `SUM(o.totalAmount)` (non-cancelled, paid online + all COD) | `orders` | **No** | **No** |
| `OwnerSalesLedgerController` | `netRevenue` | `SUM(SalesEntry.netRevenue)` | `sales_entries` | Yes | **Yes** |
| `AdminDashboardService` | `totalPlatformRevenue` | `SUM(p.amount)` (`COMPLETED` SaaS) | `payments` | N/A | **No** |
| `AdminDashboardService` | `totalGmv` | `SUM(o.totalAmount)` (realized orders) | `orders` | Full only (partial ignored) | **No** |
| `AdminDashboardService` | `getShopDetails.totalRevenue` | `max(0, COLLECTION - CORRECTION_REVERSAL - REFUND)` | `order_payment_transactions` | Yes | **No** |

---

## 10. Subscription Payment Architecture

- **Plans:** `SubscriptionPlan` (`AdminSubscriptionPlanController`, `PublicSubscriptionPlanController`).
- **Billing:** `OwnerPaymentController.initiateSubscriptionPayment` creates `PENDING` `Payment` + Razorpay order; `verifySubscriptionPayment` and `WebhookController` (Case B) verify and call `SubscriptionService.processSuccessfulPayment`.
- **Lifecycle:** `OwnerSubscriptionController.cancel` schedules end-of-period cancellation; `SubscriptionScheduler` expires subscriptions daily at `00:00` (`ShopStatus.EXPIRED`).

---

## 11. Financial Flow Diagrams

```mermaid
flowchart LR
  subgraph A["A. Customer COD Order & Payment"]
    C[Customer] -->|placeGuestOrder| CS[CustomerStorefrontService]
    CS -->|writes| O[(orders)]
    Owner -->|updatePaymentStatus| OS[OrderService]
    OS -->|recordManualCollection| OPL[OrderPaymentLedgerService]
    OPL -->|inserts| OPT[(order_payment_transactions)]
  end

  subgraph B["B. Manual POS Sale"]
    Owner2[Owner] -->|POST /api/owner/pos/sales| POS[OwnerPosController]
    POS --> SLS[SalesLedgerService]
    SLS -->|writes| SE[(sales_entries)]
    SLS -->|writes| SEI[(sales_entry_items)]
    SLS -->|writes| SEC[(sales_entry_collections)]
  end

  subgraph C["C. Order Refund Lifecycle"]
    Cust[Customer/Owner] -->|request/initiate| ORC[OwnerRefundController]
    ORC -->|writes| ORR[(order_refund_requests)]
    ORC -->|dispatch/executeRefund| OPL2[OrderPaymentLedgerService]
    OPL2 -->|inserts REFUND| OPT2[(order_payment_transactions)]
  end

  subgraph D["D. Sales Ledger Reconciliation"]
    Owner3[Owner] -->|POST /reconcile-orders| OSLC[OwnerSalesLedgerController]
    OSLC --> SLS2[SalesLedgerService.reconcileOrder]
    SLS2 -->|reads| O2[(orders + order_payment_transactions)]
    SLS2 -->|upserts| SE2[(sales_entries)]
  end

  subgraph E["E. Settlement Batch (Service Only)"]
    SS[SalesSettlementService] -->|writes| SSB[(sales_settlement_batches)]
    SS -->|writes| SSA[(sales_settlement_allocations)]
    SS -->|updates actualSettlementAmount| SE3[(sales_entries)]
  end

  subgraph F["F. Bakery Subscription Payment"]
    Owner4[Owner] -->|initiate/verify| OPC[OwnerPaymentController]
    OPC -->|writes| P[(payments)]
    OPC -->|activates| SubS[SubscriptionService]
    SubS -->|writes| SUB[(subscriptions)]
  end
```

---

## 12. Existing vs Missing Functionality Matrix

| Feature | Existing Implementation | API Available | Tests Available | Current Limitation |
|---|---|---|---|---|
| Customer COD / Pickup Checkout | `CustomerStorefrontService` | Yes | Yes | Online gateway checkout blocked |
| Customer Online Gateway Checkout | `CustomerPaymentController`, `RazorpayService` | Blocked (400/disabled) | Containment tests | Intentionally disabled |
| Order Payment Ledger (`V60`) | `OrderPaymentLedgerService` | Yes | Yes | Not auto-synced to `sales_entries` |
| Order Refunds (`V60`/`V63`) | `OwnerRefundController`, `CustomerPaymentController` | Yes | Yes | `OwnerRefundController` lacks `SUSPENDED` check |
| Manual POS (`V65`) | `OwnerPosController`, `SalesLedgerService` | Yes | Yes (unit/int) | Excluded from Dashboard/Analytics; guard gaps |
| Sales Ledger Reconciliation | `SalesLedgerService.reconcileOrder` | Manual endpoint only | Yes | Manual trigger; misses `OrderPriceAdjustment` & `CORRECTION_REVERSAL` |
| Settlement Batches & Allocations | `SalesSettlementService` | **Read-only** (`GET` only) | Partial | No write endpoints exposed |
| Bakery Payouts | `ShopPayoutController` | Mock only | No | Generates `acc_mock_*` IDs |
| Subscription Billing | `OwnerPaymentController`, `SubscriptionService` | Yes | Yes | Multiple `ACTIVE` rows possible on early renewal |

---

## 13. Identified Inconsistencies

1. **Dual Unsynchronized Ledgers:** `orders` and `sales_entries` are separate; Manual POS is excluded from `OwnerDashboardService`, `AnalyticsService`, and `AdminDashboardService`.
2. **`reconcileOrder` vs `OrderPaymentLedgerService`:** `reconcileOrder` reads `order.subtotal` (ignoring `OrderPriceAdjustment`) and ignores `CORRECTION_REVERSAL`.
3. **`netRevenue` vs `Order.totalAmount`:** `SalesLedgerService.recomputeProjections` excludes `deliveryCharge` from `netRevenue` and excludes `totalRefunds` from `expectedSettlementAmount`.
4. **Analytics Mixing Sources:** `AnalyticsService` mixes `order_payment_transactions` (`totalRevenue`) with raw `orders.totalAmount` (`periodRevenue`, `dailyData`).
5. **Missing POS Guards:** `voidManualPosSale`, `recordManualRefund`, and `correctManualPosSale` lack `sourceOrder == null` guards and have `idempotencyKey` scoping/ordering bugs.

---

## 14. Business Rules Requiring Owner Clarification

1. Should `SalesEntry.netRevenue` for `CAKESTORE_ONLINE` / `CAKESTORE_COD` include `deliveryCharge` or keep `deliveryCharge` separate?
2. Should `reconcileOrder` use `order.getTotalAmount()` (to capture `OrderPriceAdjustment`) and subtract `CORRECTION_REVERSAL` transactions?
3. Should `SalesEntry.expectedSettlementAmount` subtract `refundAmount`?

---

## 15. Exact Source References

- Migrations: `backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql` through `V65__manual_pos_domain_foundation.sql`
- Order & Webhook: `order/Order.java`, `order/OrderRepository.java`, `order/service/OrderService.java`, `order/controller/WebhookController.java`
- Payment & Ledger: `payment/Payment.java`, `payment/PaymentRepository.java`, `payment/ledger/OrderPaymentLedgerService.java`, `payment/controller/CustomerPaymentController.java`, `payment/controller/OwnerPaymentController.java`, `payment/controller/OwnerRefundController.java`
- Sales Ledger & POS: `salesledger/SalesEntry.java`, `salesledger/SalesEntryRepository.java`, `salesledger/SalesLedgerService.java`, `salesledger/SalesSettlementService.java`, `salesledger/OwnerPosController.java`, `salesledger/OwnerSalesLedgerController.java`
- Dashboards & Subscriptions: `shop/service/OwnerDashboardService.java`, `shop/service/AnalyticsService.java`, `admin/AdminDashboardService.java`, `subscription/SubscriptionService.java`, `subscription/Subscription.java`, `subscription/SubscriptionPlan.java`
