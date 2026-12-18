# CakeStore — Stage C Technical Verification (TV-01 to TV-06)

**Date:** 17 December 2026  
**Milestone:** M2 Stabilization  
**Scope:** Read-only technical verification against [CAKESTORE_FINANCIAL_RULES_AND_OWNER_DECISIONS.md](file:///d:/PROJECTS/CAKE%20SAAs1/advancement/CAKESTORE_FINANCIAL_RULES_AND_OWNER_DECISIONS.md).

---

## TV-01 — Order Price Adjustment Mapping
- **Current Code:** `OrderPaymentLedgerService.recordPriceAdjustment` (`:458-517`) updates `Order.totalAmount` and writes an immutable `OrderPriceAdjustment` (`previousPayable`, `adjustedPayable`, `netChange`, `adjustmentType`). `Order.subtotal`, `Order.discountAmount`, and `Order.deliveryCharge` remain untouched.
- **Gap:** `SalesLedgerService.reconcileOrder` (`:63-69`) reads `order.getSubtotal()` and `order.getDiscountAmount()` and ignores `OrderPriceAdjustment`. If an owner adjusts `Order.totalAmount` via `OrderPriceAdjustment`, `SalesEntry` will not reflect the adjustment.
- **Migration Needed?** **No** — `order_price_adjustments` already exists (`V60`). `reconcileOrder` can read `OrderPriceAdjustmentRepository.findByOrderIdAndShopIdOrderBySequenceNoAsc` (or compute product-level delta) without schema changes.

## TV-02 — Tax Data Representation
- **Current Schema:** `sales_entries.tax_amount NUMERIC(12, 2) NULL` (`V64`). `orders` has **no** tax column.
- **Gap:** Neither `sales_entries` nor `orders` has a `tax_treatment` / `is_tax_inclusive` column to distinguish tax-inclusive vs tax-exclusive pricing. `tax_amount = NULL` represents unknown tax, and `tax_amount >= 0` represents a known tax amount, but inclusivity cannot be persisted without a new column.
- **Migration Needed?** **Yes, if tax-inclusive vs tax-exclusive must be persisted** (e.g., `tax_treatment VARCHAR(20)`). Without a migration, `tax_amount` can only be stored as-is (`NULL` when unknown) and excluded from `netRevenue`.

## TV-03 — Refund Attribution
- **Current Schema:**
  - `order_payment_transactions` (`V60`): `REFUND` rows have `original_collection_id` and `refund_request_id` (`OrderRefundRequest`).
  - `sales_ledger_adjustments` (`V64`): `REFUND` rows have `sales_entry_id` and optional `source_transaction_id`.
- **Gap:** `SalesLedgerService.recomputeProjections` (`:240-244`) does **not** subtract `totalRefunds` from `expectedSettlementAmount`, and `SalesSettlementService.allocateToSale` (`:85`) allocates against `expectedSettlementAmount`.
- **Migration Needed?** **No** — `SalesLedgerService.recomputeProjections` can subtract `totalRefunds` (for gateway-settled entries) without schema changes.

## TV-04 — Collection Reversal Linkage
- **Current Schema:** `order_payment_transactions` (`V60`) enforces `original_collection_id IS NOT NULL` for `CORRECTION_REVERSAL` via `chk_opt_linkage` and `fk_opt_orig_collection`.
- **Gap:** `SalesLedgerService.reconcileOrder` (`:84-102`) ignores `CORRECTION_REVERSAL` transactions when computing `collectedAmount` and does not create a `CORRECTION` adjustment in `sales_ledger_adjustments`.
- **Migration Needed?** **No** — `sales_ledger_adjustments` already supports `CORRECTION` and `source_transaction_id`.

## TV-05 — Settlement Allocation
- **Current Schema & Code:** `SalesSettlementService` (`createSettlementBatch`, `allocateToSale`) is service-only (no write endpoints). `SalesEntry.expectedSettlementAmount` is `0.00` for Manual POS, and `gross - discount - platformFee - gatewayFee` for reconciled orders (including `CAKESTORE_COD`!).
- **Gap:** Under **FR-05 & FR-06**, `CAKESTORE_COD` (direct bakery collection) should have `expectedSettlementAmount = 0.00`, whereas only `CAKESTORE_ONLINE` (gateway collection) should have `expectedSettlementAmount > 0`. Currently `recomputeProjections` treats `CAKESTORE_COD` and `CAKESTORE_ONLINE` identically.
- **Migration Needed?** **No** — `recomputeProjections` can check `sourceChannel` (`CAKESTORE_ONLINE` vs `CAKESTORE_COD` / POS).

## TV-06 — Existing Ledger Compatibility
- **Verified:** All Stage C1 (technical/security guards) and Stage C2 (reconciliation/projection fixes) can be implemented within the existing `orders`, `order_payment_transactions`, `sales_entries`, `sales_entry_collections`, and `sales_ledger_adjustments` tables without creating a duplicate ledger, changing subscription accounting, or enabling live gateway/payouts.

---

## Summary of Findings & Authorization Request

| Item | Status |
|---|---|
| **TV-01, TV-03, TV-04, TV-05, TV-06** | Verified — **no DB migration required**; fixable in Java service/controller layer. |
| **TV-02 (Tax inclusivity flag)** | Schema gap documented: `sales_entries` has `tax_amount` (nullable) but no `tax_treatment` column. |

**Ready for Stage C1 & Stage C2** (preserving `tax_amount` as-is without adding a migration). Waiting for your explicit authorization to begin Stage C.
