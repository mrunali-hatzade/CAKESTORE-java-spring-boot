# CakeStore — Stage C2 Detailed Implementation Plan (READ-ONLY)

**Date:** 17 December 2026  
**Milestone:** M2 Stabilization — Stage C2 (Financial Reconciliation & Projections)  
**Status:** Planning Only — Implementation NOT Authorized

---

## 1. Current Implementation & Exact References

- **`SalesLedgerService.reconcileOrder` (`SalesLedgerService.java:44-107`):**
  - Reads `order.getSubtotal()` (`:63`), `order.getDiscountAmount()` (`:64`), `order.getDeliveryCharge()` (`:65`).
  - Ignores `OrderPriceAdjustmentRepository` (`OrderPriceAdjustment`).
  - Loops `OrderPaymentTransaction` (`:80-102`), summing `COLLECTION` into `collected` and syncing `REFUND` into `SalesLedgerAdjustment`, but **ignores `CORRECTION_REVERSAL`**.
- **`SalesLedgerService.recomputeProjections` (`SalesLedgerService.java:220-249`):**
  - `netRevenue = max(0, grossAmount - discountAmount - totalRefunds)` (`:235-238`).
  - `expectedSettlementAmount = max(0, grossAmount - discountAmount - platformFeeAmount - gatewayFeeAmount)` (`:240-244`) — **ignores `totalRefunds`** and **treats `CAKESTORE_COD` identically to `CAKESTORE_ONLINE`**.
- **`SalesSettlementService` (`SalesSettlementService.java:14-134`):**
  - Service-only (`createSettlementBatch`, `allocateToSale`); no write endpoints exposed.

---

## 2. Proposed Changes by Work Package

### C2-A — Order Reconciliation (`SalesLedgerService.reconcileOrder`)
- **Latest Adjusted Payable (FR-01, FR-02):**
  - Inject `OrderPriceAdjustmentRepository`.
  - Fetch `findByOrderIdAndShopIdOrderBySequenceNoAsc(order.getId(), shop.getId())`.
  - Map adjustments by `adjustmentType`:
    - `ADDON_ADDED`, `ITEM_MODIFIED` → adjust `grossAmount` (product gross).
    - `DISCOUNT_APPLIED` → adjust `discountAmount`.
    - `DELIVERY_UPDATED` → adjust `deliveryCharge`.
    - `CANCELLATION_SETTLEMENT` → if `orderStatus = CANCELLED`, `recomputeProjections` already zeroes `netRevenue` and `expectedSettlementAmount`.
  - *Limitation:* `OrderPriceAdjustment` stores `netChange` (`adjustedPayable - previousPayable`) without a separate product-vs-delivery split if a single adjustment combined both. By convention, `ADDON_ADDED`/`ITEM_MODIFIED` map to product gross, `DELIVERY_UPDATED` to delivery, and `DISCOUNT_APPLIED` to discount.
- **Collection Reversals (FR-08):**
  - In `reconcileOrder`, handle `CORRECTION_REVERSAL` transactions: subtract `tx.getAmount()` from `collected` (clamped `>= 0`) and record a `SalesLedgerAdjustment(adjustmentType="CORRECTION", sourceTransaction=tx)` so `CORRECTION_REVERSAL` is tracked separately from `REFUND`.

### C2-B — Revenue & Refund Projections (`SalesLedgerService.recomputeProjections`)
- **Net Product Revenue (FR-10):**
  - `netRevenue = max(0, grossAmount - discountAmount - totalRefunds)` (already excludes `deliveryCharge` and `taxAmount` when `STATUS != VOIDED/CANCELLED`).
- **Delivery Refunds & Tax Inclusivity (FR-02, FR-03):**
  - *Schema Limitation:* `sales_entries` has `delivery_charge` and `tax_amount` (`NULL` if unknown), but **no** `delivery_refund_amount` column and **no** `tax_treatment` (`INCLUSIVE`/`EXCLUSIVE`) column.
  - Without a migration, `delivery_refund_amount` and `tax_treatment` cannot be persisted; `taxAmount` remains stored independently (`NULL` when unknown) and excluded from `netRevenue`.

### C2-C — Collection & Settlement (`SalesLedgerService.recomputeProjections`)
- **Direct Bakery vs Gateway Collections (FR-05, FR-06, FR-07):**
  - For `WALK_IN`, `WHATSAPP`, `PHONE` (Manual POS) and `CAKESTORE_COD` (direct bakery collection): `expectedSettlementAmount = 0.00`.
  - For `CAKESTORE_ONLINE` (gateway collection):
    `expectedSettlementAmount = max(0, grossAmount - discountAmount + deliveryCharge - totalRefunds - platformFeeAmount - gatewayFeeAmount)` *(or `max(0, gatewayCollected - gatewayRefunds - actualFees)`)*, **only** for gateway-collected amounts.
  - *Schema Limitation:* `SalesEntry` does not track `gateway_collected_amount` separately from `collected_amount` if an order has mixed COD + gateway collections. For `CAKESTORE_ONLINE` orders, all `ONLINE_GATEWAY` collections come from `OrderPaymentTransaction(paymentMethod="ONLINE_GATEWAY")`, which can be summed directly in `reconcileOrder` without a migration.

### C2-D — Regression & Verification
Add integration tests in `SalesLedgerServiceIntegrationTest.java` and `ManualPosServiceIntegrationTest.java` covering:
1. Adjusted order (`ADDON_ADDED`, `DELIVERY_UPDATED`, `DISCOUNT_APPLIED`) reconciled to `SalesEntry`.
2. Partial & multiple `REFUND`s reducing `netRevenue` and `CAKESTORE_ONLINE` `expectedSettlementAmount`.
3. `CORRECTION_REVERSAL` reducing `collectedAmount` without inflating `refundAmount`.
4. `CAKESTORE_COD` vs `CAKESTORE_ONLINE` `expectedSettlementAmount` (`0.00` vs gateway receivable).
5. Multiple/partial collections (`ADVANCE` + `FULL_OR_BALANCE`) on one sale.
6. Tenant isolation, idempotency, and existing Manual POS regression.

---

## 3. Database Compatibility & Migration Assessment

- **No migration required** for `C2-A`, `C2-C`, and `C2-D` (`order_price_adjustments`, `order_payment_transactions`, `sales_entries`, `sales_ledger_adjustments` already exist in `V60`–`V65`).
- **Optional future migration (NOT in C2 unless authorized):** Adding `tax_treatment VARCHAR(20)` and `delivery_refund_amount NUMERIC(12,2)` to `sales_entries` if tax-inclusive/exclusive and delivery-specific refunds must be persisted.

---

## 4. Recommended Implementation Order

1. **C2-A:** Update `SalesLedgerService.reconcileOrder` to apply `OrderPriceAdjustment` breakdown and `CORRECTION_REVERSAL` subtraction.
2. **C2-C & C2-B:** Update `SalesLedgerService.recomputeProjections` so `CAKESTORE_COD` / POS have `expectedSettlementAmount = 0.00` and `CAKESTORE_ONLINE` subtracts `totalRefunds`.
3. **C2-D:** Add and run the full Stage C2 regression suite + Stage C1 + Stage B checks.

Waiting for your explicit authorization before starting Stage C2.
