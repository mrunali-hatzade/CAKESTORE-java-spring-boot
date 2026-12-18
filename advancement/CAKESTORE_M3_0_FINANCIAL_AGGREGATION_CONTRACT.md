# CakeStore M3.0 — Financial Aggregation Contract (READ-ONLY)

**Date:** 18 December 2026  
**Baseline Commit:** `6d6d6ed`  
**Mode:** Strictly Read-Only Clarification (No source, migration, API, or Git changes)

---

## 1. Collection Lifecycle & Canonical Source of Truth

```mermaid
flowchart LR
  O[Online / COD Order] -->|OrderPaymentLedgerService| OPT[(order_payment_transactions)]
  O -.->|reconcileOrder| SE[(sales_entries: source_order_id != NULL)]
  POS[Manual POS Sale] -->|SalesLedgerService| SE2[(sales_entries: source_order_id IS NULL)]
  POS -->|SalesLedgerService| SEC[(sales_entry_collections)]
```

- **Mutually Exclusive Storage:**
  - `order_payment_transactions` stores **only** Order-linked collections, refunds, and correction reversals (`order_id` is `NOT NULL`).
  - `sales_entry_collections` stores **only** Manual POS collections (`SalesLedgerService.recordManualCollectionInternal` rejects `entry.getSourceOrder() != null`).
  - **Zero overlap:** An economic collection **cannot** exist in both tables.
- **Canonical Collection Aggregation Rule (No Double-Counting):**
  - Sum `order_payment_transactions` (`entry_type = 'COLLECTION'` minus `'CORRECTION_REVERSAL'`) **UNION ALL** `sales_entry_collections` (`amount`), scoped by `shop_id` and date window.
  - **Pseudocode:**
    ```sql
    -- Direct & Provider Collections in [startInstant, endInstant)
    SELECT payment_method, SUM(amount) FROM order_payment_transactions
      WHERE shop_id = :shopId AND entry_type = 'COLLECTION' AND effective_at >= :start AND effective_at < :end
    UNION ALL
    SELECT payment_method, SUM(amount) FROM sales_entry_collections
      WHERE shop_id = :shopId AND collected_at >= :start AND collected_at < :end
    ```

---

## 2. Date Semantics Table

| Financial Event | Authoritative Timestamp | Timezone Basis | Cross-Day Behavior |
|---|---|---|---|
| **Sales (Gross, Discounts, Net, Delivery, Tax)** | `sales_entries.sale_date` | Shop timezone (`operatingHoursService.resolveZoneId(shop.getTimezone())`, default `Asia/Kolkata`) | Sale appears on its `sale_date` day. |
| **Collections** | `order_payment_transactions.effective_at` & `sales_entry_collections.collected_at` | Shop timezone | Advance/subsequent collection appears on the day money is collected. |
| **Refunds** | `order_payment_transactions.effective_at` (orders) & `sales_ledger_adjustments.created_at` (POS) | Shop timezone | Refund appears on the day it is recorded/settled. |
| **Correction Reversals** | `order_payment_transactions.effective_at` | Shop timezone | Reversal reduces collections on its `effective_at` day. |
| **Settlement Allocations** | `sales_settlement_batches.payout_date` | Shop timezone | Settlement appears on batch `payout_date`. |

---

## 3. Refunds & Corrections Mapping
- **Customer Refunds:** `OrderPaymentTransaction(entryType='REFUND')` + `SalesLedgerAdjustment(adjustmentType='REFUND' AND source_transaction_id IS NULL)` (POS refunds). *Never sum both `OrderPaymentTransaction(REFUND)` and reconciled `SalesLedgerAdjustment(REFUND)` for the same order.*
- **Correction Reversals:** `OrderPaymentTransaction(entryType='CORRECTION_REVERSAL')` — reduces collections, **never** added to `refundAmount`.
- **POS Voids (`VOID`) & Corrections (`CORRECTION`):** `SalesLedgerAdjustment` (`VOID` zeroes `netRevenue`; `CORRECTION` adjusts `grossAmount`).
- **Delivery Refunds & POS `CARD` Refund Attribution:** **Unsupported** in current schema (deferred).

---

## 4. Revenue Aggregation Formula
- `SalesLedgerService.recomputeProjections` clamps `netRevenue = max(0, grossAmount - discountAmount - totalRefunds)` **per entry**.
- **Aggregate Formula:** `SUM(SalesEntry.netRevenue)` for active (`RECORDED`) entries in `[start, end)` (`VOIDED`/`CANCELLED` entries have `netRevenue = 0`).

---

## 5. Product Performance Feasibility
- **Unification:** `OrderItem` (`order_items`) and `SalesEntryItem` (`sales_entry_items`) both store `product_id` (nullable if deleted), `product_name_snapshot`, `quantity`, and `total_price`/`line_total`.
- **Aggregation:** Group by `COALESCE(CAST(product_id AS VARCHAR), product_name_snapshot)` across `order_items` (non-cancelled/non-refunded orders) + `sales_entry_items` (non-voided POS entries).
- **`QUICK_TOTAL` POS Entries:** Have **no** `SalesEntryItem` rows; report separately as `"Unitemized Quick-Total POS"` (never allocate to products).

---

## 6. Security, Timezone & Unsupported Metrics
- **Access Control:** `ShopAccessValidator.validateDashboardAccess(ownerId)` blocks `SUSPENDED` (`403`) and allows `ACTIVE` and `EXPIRED` owners to view their dashboard.
- **Timezone:** `operatingHoursService.resolveZoneId(shop.getTimezone())` (defaults to `Asia/Kolkata`).
- **Date-Range Validation:** Reject `from > to` with `400 Bad Request` and cap max range (e.g., 366 days).
- **Unsupported Metrics:** Tax-inclusive vs exclusive split, delivery-specific refunds, POS `CARD` refund attribution, and `UNKNOWN_LEGACY` gateway classification.

---

## 7. Unresolved Decisions Requiring Owner Approval
1. **Unreconciled Online Orders:** Should `OwnerDailyDashboardService` auto-reconcile or query `orders` not yet in `sales_entries` so today's online orders appear immediately without manual `reconcile-orders`?
2. **Authorization:** Approve proceeding to **M3.1 (Backend Unified Daily Dashboard Aggregation)**?
