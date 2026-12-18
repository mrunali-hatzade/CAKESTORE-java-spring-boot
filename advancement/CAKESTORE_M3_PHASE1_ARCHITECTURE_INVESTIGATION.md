# CakeStore M3 — Daily Sales Dashboard: Phase 1 Architecture & Product Scope Investigation

**Date:** 18 December 2026  
**Baseline Commit:** `6d6d6ed` (`feat(cakestore): complete M2 manual POS and financial ledger stabilization`)  
**Mode:** Strictly Read-Only Investigation (No source, migration, or contract changes)

---

## 1. Current Dashboard Architecture

### Backend
- **`OwnerDashboardService`** (`shop/service/OwnerDashboardService.java`): Computes `totalRevenue` and `todayRevenue` exclusively from `OrderPaymentTransaction` (`COLLECTION - CORRECTION_REVERSAL - REFUND`), and `pendingCodAmount` from `OrderRepository`. **Excludes all Manual POS (`sales_entries`).**
- **`AnalyticsService`** (`shop/service/AnalyticsService.java`): Computes `netCollections` from `OrderPaymentTransaction`, `totalGrossSales` / `periodRevenue` / `dailyData` from `OrderRepository` (`orders.totalAmount`), and `topProductsDetails` from `order_items`. **Excludes all Manual POS.**
- **`DailyOperationsService`** (`shop/service/DailyOperationsService.java`, `/api/owner/operations`): Powers `DailyKpiGrid.tsx` for a selected date, reading `orders` only.
- **`OwnerSalesLedgerController`** (`salesledger/OwnerSalesLedgerController.java`, `/api/owner/sales-ledger`): Exposes `getSummary`, `listSalesEntries`, `getSupportedChannels`, `listSettlements`, and `reconcileOrders` over `sales_entries` (includes both reconciled orders and Manual POS).
- **`OwnerPosController`** (`salesledger/OwnerPosController.java`, `/api/owner/pos`): Exposes POS creation, collections, void, refund, correction, and history.

### Frontend (`frontend_v2/`)
- **`app/dashboard/owner/page.tsx`**: Owner Overview page combining `OwnerContext.dashboardStats`, `ownerApi.getDashboardAnalytics`, `DailyOperationsToolbar`, `DailyKpiGrid`, and `DailyFulfillmentList`.
- **`components/dashboard/DailyKpiGrid.tsx`**: Displays 5 KPI cards; cards 4 & 5 still render `"Phase 2.10.8B / Ledger integration pending"` and `"Advance ledger pending"` placeholders when `paymentCollectionSupported` / `outstandingBalanceSupported` are false.
- **`app/dashboard/owner/sales-ledger/page.tsx`** & **`app/dashboard/owner/pos/page.tsx`**: Already consume `salesLedgerApi` and `posApi` (`SalesLedgerSummaryDTO` including `overSettledAmount`).

---

## 2. Metric-to-Database Mapping & FR-01–FR-10 Compliance

| Metric | Definition & Formula | Source Tables & Service | Support Status | Known Limitations |
|---|---|---|---|---|
| **Gross Sales** | `SUM(SalesEntry.grossAmount)` | `sales_entries` (`SalesLedgerService`) | **Supported** | Online orders must be reconciled into `sales_entries` first. |
| **Product Discounts** | `SUM(SalesEntry.discountAmount)` | `sales_entries` | **Supported** | — |
| **Delivery Income** | `SUM(SalesEntry.deliveryCharge)` | `sales_entries` | **Supported** (FR-02) | Kept separate from `netRevenue`. |
| **Tax** | `knownTaxTotal = SUM(taxAmount != null)`; `unknownTaxCount = COUNT(taxAmount == null)` | `sales_entries` | **Partially Supported** (FR-03) | No `tax_treatment` (`INCLUSIVE`/`EXCLUSIVE`) column. |
| **Refunds** | `SUM(SalesEntry.refundAmount)` | `sales_entries` / `sales_ledger_adjustments` | **Partially Supported** (FR-04) | No `delivery_refund_amount` or POS `CARD` refund attribution. |
| **Net Product Revenue** | `SUM(SalesEntry.netRevenue)` (`max(0, gross - discount - refund)`) | `sales_entries` | **Supported** (FR-10) | Excludes `deliveryCharge` and `taxAmount`. |
| **Total / Method Collections** | `CASH`, `UPI`/`MANUAL_UPI`, `CARD`/`CARD_POS`, `ONLINE_GATEWAY` | `sales_entry_collections` + `order_payment_transactions` | **Supported** (FR-05, FR-09) | Must query both tables without double-counting reconciled orders. |
| **Expected Gateway Settlement** | `SUM(SalesEntry.expectedSettlementAmount)` | `sales_entries` (`recomputeProjections`) | **Supported** (FR-06) | `UNKNOWN_LEGACY` excluded (`0.00`). |
| **Actual Settlement** | `SUM(SalesEntry.actualSettlementAmount)` | `sales_entries` / `sales_settlement_allocations` | **Supported** | `SalesSettlementService` has no write API yet. |
| **Outstanding / Over-Settled** | `max(0, expected - actual)` / `max(0, actual - expected)` | `OwnerSalesLedgerController.getSummary` | **Supported** | — |
| **Sales by Channel** | Group `sales_entries` by `sourceChannel` (`CAKESTORE_ONLINE`, `CAKESTORE_COD`, `WALK_IN`, `WHATSAPP`, `PHONE`) | `sales_entries` | **Supported** | Requires reconciled online orders. |
| **Sales by Product** | `OrderItem` + `SalesEntryItem` | `order_items` + `sales_entry_items` | **Partially Supported** | `QUICK_TOTAL` POS entries have no `SalesEntryItem` rows. |
| **Correction Reversals** | `SUM(SalesLedgerAdjustment WHERE adjustmentType = 'CORRECTION')` | `sales_ledger_adjustments` | **Supported** (FR-08) | Separate from `refundAmount`. |

---

## 3. Data Integrity, Security & Performance

- **Tenant & Access Security:** All new M3 dashboard endpoints must use `ShopAccessValidator.validateDashboardAccess(ownerId)` (allowing `EXPIRED` owners to view their historical dashboard while blocking `SUSPENDED` shops).
- **Double-Counting Risk:** Never sum `orders` + `sales_entries` together for the same order. Use `sales_entries` as the unified sales view (auto-reconciling or querying `orders` where `source_order_id` is not yet in `sales_entries`, or ensuring `reconcileOrder` runs).
- **Performance:** `sales_entries` already has `idx_sales_entries_shop_date` and `idx_sales_entries_shop_channel_date`; `sales_entry_collections` has `idx_sales_entry_collections_shop_collected`. A dedicated `OwnerDailyDashboardService` using aggregate JPQL/SQL queries on `sales_entries` + `sales_entry_collections` + `order_payment_transactions` (no new tables or migrations needed) will be fast and clean.

---

## 4. Recommended M3 Implementation Stages

1. **M3.1 — Backend Unified Daily Dashboard Aggregation:** Add `OwnerDailyDashboardService` + `GET /api/owner/dashboard/daily` (date-range + shop timezone aware, combining `sales_entries` + collection method breakdown + settlement summary, guarded by `validateDashboardAccess`).
2. **M3.2 — Frontend Daily Sales Dashboard UI:** Replace `DailyKpiGrid.tsx` placeholders with real unified KPIs (Gross, Discounts, Refunds, Net Product Revenue, Delivery, Tax, Collections by Method, Settlement Overview, Channel Breakdown) following CakeStore V2's light premium design system.
3. **M3.3 — Verification & Regression:** Backend unit/integration tests + frontend Vitest, `tsc --noEmit`, `lint`, `build`, and synthetic E2E verification.

**No migrations are required for M3.1–M3.3.**

Waiting for your review and explicit authorization before starting M3 implementation.
