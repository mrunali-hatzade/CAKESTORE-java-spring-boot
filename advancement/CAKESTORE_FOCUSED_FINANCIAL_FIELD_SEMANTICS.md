# CakeStore — Focused Financial Field Semantics Investigation

**Date:** 17 December 2026  
**Milestone:** M2 Stabilization  
**Scope:** Read-only investigation of unresolved financial field semantics. No source code, migrations, or business rules were modified.

---

## A. Executive Summary

1. **`Order.totalAmount` & Price Adjustments:** `Order.totalAmount` is initialized as `max(0, subtotal - discountAmount + deliveryCharge)` with **no tax**. `OrderPaymentLedgerService.recordPriceAdjustment` (`:458-517`) updates `Order.totalAmount` to `adjustedPayable` and writes an immutable `OrderPriceAdjustment` guarded by `trg_opa_chain`. Thus `Order.totalAmount` represents the **latest payable amount**, yet `SalesLedgerService.reconcileOrder` (`:63`) reads `order.getSubtotal()` instead of `order.getTotalAmount()`, omitting both `deliveryCharge` and any `OrderPriceAdjustment` changes from `SalesEntry.grossAmount` / `netRevenue`.
2. **`SalesEntry` Gross, Tax & Delivery:** `taxAmount` is optional (`NULL` if unknown) and is **never** added to `grossAmount` or `netRevenue`. `deliveryCharge` is `0.00` for Manual POS and copied from `order.getDeliveryCharge()` for reconciled orders, but `recomputeProjections` (`:235-244`) **excludes `deliveryCharge`** from both `netRevenue` and `expectedSettlementAmount`.
3. **Refunds & Corrections:** `SalesEntry.refundAmount` is stored cumulatively (sum of `REFUND` `SalesLedgerAdjustment` rows). `VOID` and `CORRECTION` do not modify `refundAmount`. `recomputeProjections` subtracts `totalRefunds` from `netRevenue` (`:235-238`) **but NOT from `expectedSettlementAmount`** (`:240-244`).
4. **COD vs Online Gateway:** Customer online gateway checkout is **contained/disabled** (`CustomerStorefrontService.java:1145-1151`). Both `COD` and `SELF_PICKUP` storefront orders carry `order.paymentMethod = "COD"` and are recorded as `OrderPaymentTransaction(entryType="COLLECTION", paymentMethod="CASH", provenance="MANUAL_RECORDED")`.
5. **Platform & Gateway Fees:** `SalesEntry.platformFeeAmount` and `gatewayFeeAmount` have **no writers anywhere in `backend/`**—they default to `0.00`. `SalesSettlementBatch.platformFeeDeducted` and `gatewayFeeDeducted` are manual parameters to `SalesSettlementService.createSettlementBatch`, which has **no controller endpoint**.

---

## B. Field Semantics Matrix

| Field | Meaning in Current Code | Where Written | Where Read | Calculation / Derivation | Confidence |
|---|---|---|---|---|---|
| `Order.subtotal` | Sum of item prices + variants + add-ons + dietary upcharges × qty | `CustomerStorefrontService.placeGuestOrder:1299` | `SalesLedgerService.reconcileOrder:63` | `SUM(unitPrice * qty)` | **VERIFIED** |
| `Order.discountAmount` | Coupon discount clamped to `[0, subtotal]` | `CustomerStorefrontService.placeGuestOrder:1373` | `SalesLedgerService.reconcileOrder:64` | `FLAT` or `PERCENTAGE` (capped) | **VERIFIED** |
| `Order.deliveryCharge` | `0` for `SELF_PICKUP`/free, else `fixedChargeAmount` | `CustomerStorefrontService.placeGuestOrder:1316`, `OwnerInteractionService.convertToOrder:335` | `SalesLedgerService.reconcileOrder:65` | Config-driven | **VERIFIED** |
| `Order.totalAmount` | **Latest payable amount** (no tax) | `placeGuestOrder:1410`, `convertToOrder:337`, `OrderPaymentLedgerService.recordPriceAdjustment:512` | `OrderService`, `AnalyticsService`, `AdminDashboardService` | `max(0, subtotal - discount + deliveryCharge)` ± adjustments | **VERIFIED** |
| `OrderPriceAdjustment.*` | Immutable delta log (`previousPayable`, `adjustedPayable`, `netChange`) | `OrderPaymentLedgerService.recordPriceAdjustment:490-502` | `OrderPaymentLedgerService` | `netChange = adjustedPayable - previousPayable` | **VERIFIED** |
| `SalesEntry.grossAmount` | POS: quick total or item-wise gross. Reconciled: `order.subtotal` | `SalesLedgerService.createManualPosSale:321,409`, `reconcileOrder:67`, `correctManualPosSale:588` | `recomputeProjections:235,240`, `OwnerSalesLedgerController.getSummary:192` | Stored | **VERIFIED** |
| `SalesEntry.taxAmount` | Optional/unknown tax (`NULL` if unknown); never added to net/gross | `createManualPosSale:301`, `reconcileOrder` (`null`) | `OwnerSalesLedgerController.getSummary:196-199` | Stored | **VERIFIED** |
| `SalesEntry.deliveryCharge` | `0` for POS; `order.deliveryCharge` for reconciled | `reconcileOrder:69` (POS uses entity default `0`) | `OwnerSalesLedgerController.getSummary:201` | Stored (excluded from `netRevenue`) | **VERIFIED** |
| `SalesEntry.refundAmount` | Cumulative sum of `REFUND` adjustments | `recomputeProjections:229`, `recordManualRefund:543` | `recomputeProjections:237`, `getSummary:194` | `SUM(REFUND adjustments)` | **VERIFIED** |
| `SalesEntry.netRevenue` | `0` if `VOIDED`/`CANCELLED`, else `max(0, gross - discount - refundAmount)` | `createManualPosSale:323,411`, `recomputeProjections:235-238`, `voidManualPosSale:506` | `OwnerSalesLedgerController.getSummary:195` | Derived & persisted | **VERIFIED** |
| `SalesEntry.expectedSettlementAmount` | `0` for POS & `VOIDED`/`CANCELLED`; `max(0, gross - discount - platformFee - gatewayFee)` for reconciled | `createManualPosSale:303`, `recomputeProjections:240-244` | `SalesSettlementService.allocateToSale:85`, `getSummary:205` | Derived & persisted (ignores `refundAmount` & `deliveryCharge`) | **VERIFIED** |
| `SalesEntry.platformFeeAmount` / `gatewayFeeAmount` | Always `0.00` (no writers in `backend/`) | Entity default `BigDecimal.ZERO` (`SalesEntry.java:66-70`) | `recomputeProjections:242-243`, `getSummary:202-203` | Default `0.00` | **VERIFIED** |
| `SalesSettlementBatch.*` | Manual batch payout & fee fields (service-only, no API) | `SalesSettlementService.createSettlementBatch:48-51`, `allocateToSale:103` | `OwnerSalesLedgerController` (`GET /settlements`) | `netPayout = gross - platformFee - gatewayFee`; `discrepancy = netPayout - allocated` | **VERIFIED** |

### Comparison: POS `QUICK_TOTAL` vs POS `ITEM_WISE` vs Reconciled Order

| Field | Manual POS `QUICK_TOTAL` | Manual POS `ITEM_WISE` | Reconciled Online / COD Order |
|---|---|---|---|
| `grossAmount` | `cmd.grossAmount()` (`> 0`) | `SUM((baseOrVariant + addons) * qty)` | `order.getSubtotal()` *(ignores `OrderPriceAdjustment`)* |
| `discountAmount` | `cmd.discountAmount()` (`<= gross`) | `SUM(itemDiscount) + orderDiscount` (`<= totalGross`) | `order.getDiscountAmount()` |
| `taxAmount` | `cmd.taxAmount()` (nullable) | `cmd.taxAmount()` (nullable) | `null` |
| `deliveryCharge` | `0.00` (not in command) | `0.00` (not in command) | `order.getDeliveryCharge()` |
| `netRevenue` | `gross - discount` (then `- refundAmount`) | `totalGross - combinedDiscount` (then `- refundAmount`) | `max(0, gross - discount - refundAmount)` *(excludes delivery)* |
| `expectedSettlementAmount` | `0.00` | `0.00` | `max(0, gross - discount - platformFee - gatewayFee)` *(ignores refunds)* |

---

## C. Financial Flow Diagrams

```mermaid
flowchart TD
  O1["1. placeGuestOrder: totalAmount = subtotal - discount + delivery"] --> O2["2. recordPriceAdjustment: trg_opa_chain checks previousPayable == totalAmount"]
  O2 --> O3["3. Order.totalAmount updated to adjustedPayable"]
  O3 --> R1["4. reconcileOrder: reads order.subtotal (misses adjustment & delivery)"]
  R1 --> SE["5. SalesEntry: netRevenue = gross - discount - refunds"]
  SE --> SS["6. expectedSettlement = gross - discount - fees (misses refunds)"]
```

---

## D. Illustrative Calculation Examples

*(All figures below are illustrative, using exact code formulas.)*

1. **Order Price Adjustment:**
   - Initial order: `subtotal = 1000`, `discount = 100`, `deliveryCharge = 50` → `Order.totalAmount = 950`.
   - Owner adjusts payable to `1100` (`ADDON_ADDED`): `OrderPriceAdjustment(previousPayable=950, adjustedPayable=1100, netChange=+150)` → `Order.totalAmount` becomes `1100`.
   - If reconciled via `reconcileOrder`: `SalesEntry.grossAmount = 1000` (`order.subtotal`), `discountAmount = 100`, `deliveryCharge = 50`, `netRevenue = 900` (misses both `deliveryCharge` `50` and adjustment `+150`).
2. **POS Tax & Delivery:**
   - `QUICK_TOTAL` with `grossAmount = 500`, `discountAmount = 50`, `taxAmount = 25`: `netRevenue = 450` (`taxAmount = 25` stored separately, `deliveryCharge = 0`, `expectedSettlementAmount = 0`).
3. **Partial Refund (POS):**
   - Sale `netRevenue = 800`, `collectedAmount = 800`.
   - Partial refund `1` of `200`: `SalesLedgerAdjustment(REFUND, 200)` → `refundAmount = 200`, `netRevenue = 600`.
   - Partial refund `2` of `150`: `SalesLedgerAdjustment(REFUND, 150)` → `refundAmount = 350`, `netRevenue = 450`.
   - On a reconciled order, `expectedSettlementAmount` remains `gross - discount` (does **not** decrease by `350`).

---

## E. Confirmed Defects vs Owner Decisions Required

### Confirmed Implementation Defects
1. `SalesLedgerService.voidManualPosSale`, `recordManualRefund`, and `correctManualPosSale` lack `sourceOrder == null` guards.
2. `voidManualPosSale` checks `VOIDED`/`CANCELLED` before `idempotencyKey`, breaking idempotent retries.
3. `recordManualRefund` and `correctManualPosSale` look up `idempotencyKey` by `shopId` without verifying `salesEntryId`.
4. `correctManualPosSale` allows reducing `grossAmount` below `collectedAmount` and mutating `VOIDED`/`CANCELLED` entries.
5. `createManualPosSale` lacks `taxAmount >= 0` validation (risking 500 `DataIntegrityViolationException`).
6. `OwnerPosController` / `OwnerSalesLedgerController` use `validateDashboardAccess` instead of `getValidShopForOwner`; `OwnerRefundController` skips `SUSPENDED` checks.

### Owner Decisions Required
1. **Reconciled `grossAmount`:** Should `reconcileOrder` use `order.getTotalAmount()` (latest payable including adjustments) rather than `order.getSubtotal()`?
2. **`deliveryCharge` in `netRevenue`:** Should `deliveryCharge` be included in `SalesEntry.netRevenue` or kept separate?
3. **Tax semantics:** Is `taxAmount` always tax-exclusive (stored separately) or tax-inclusive for POS?
4. **Refunds in `expectedSettlementAmount`:** Should `recomputeProjections` subtract `totalRefunds` from `expectedSettlementAmount`?
5. **COD vs Online Gateway settlement:** Should COD collections have `expectedSettlementAmount = 0` (like Manual POS) since the bakery collects cash directly?
6. **Fee provenance:** Are `platformFeeAmount` / `gatewayFeeAmount` meant to remain `0.00` until gateway settlement integration?
7. **`CORRECTION_REVERSAL` in `reconcileOrder`:** Should `reconcileOrder` subtract `CORRECTION_REVERSAL` transactions from `collectedAmount`?

---

## F. Stage C Readiness

**Conclusion:** **PARTIALLY READY**

- **Safe to proceed now (technical/security fixes):** `sourceOrder == null` guards, `idempotencyKey` scoping & retry order, `VOIDED`/`CANCELLED` mutation blocks, `grossAmount >= collectedAmount` check, `taxAmount >= 0` validation, and Stage D controller/webhook security fixes.
- **Blocked pending Owner Decisions:** Any changes to `reconcileOrder` (`subtotal` vs `totalAmount`, `CORRECTION_REVERSAL`) or `recomputeProjections` (`deliveryCharge` in `netRevenue`, `totalRefunds` in `expectedSettlementAmount`, COD settlement treatment).

Waiting for your review and decisions before starting Stage C.
