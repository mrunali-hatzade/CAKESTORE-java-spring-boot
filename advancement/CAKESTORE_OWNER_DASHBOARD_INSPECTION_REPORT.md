# CakeStore — Existing Owner Dashboard Comprehensive Inspection Report

**Date:** 11 December 2026  
**Mode:** Read-Only Inspection (no source code, migrations, or APIs modified)  
**Route Inspected:** `/dashboard/owner`

---

## 1. Executive Summary

The existing CakeStore Owner Dashboard (`/dashboard/owner`) is a feature-rich, light-theme Next.js App Router workspace backed by Spring Boot APIs. However, it currently operates on **two disconnected financial & operational tracks**:
1. **Legacy Order-Based Dashboard (`/dashboard/owner`):** Uses `OwnerContext` (`GET /api/shops/my-shop`), `ownerApi.getDailyOperationsSummary`, `ownerApi.getDailyFulfillment`, `ownerApi.getAnalytics()`, and `ordersApi.getOwnerOrders(...)`. Two of its five Daily KPI cards (`Payments Collected` and `Outstanding Balance`) still display **"Phase 2.10.8B / Ledger integration pending"** and **"Advance ledger pending"** placeholders.
2. **M1 Unified Sales Ledger (`/dashboard/owner/sales-ledger`) & M2 Manual POS (`/dashboard/owner/pos`):** Already implemented with `BigDecimal` source-of-truth projections (`sales_entries`, `sales_entry_collections`, `sales_ledger_adjustments`), but **not yet wired** into `/dashboard/owner` overview KPIs or charts.

---

## 2. Existing Dashboard Architecture & Component Map

- **Layout & Navigation:** [layout.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/layout.tsx)
  - Maroon sidebar (`navItems`): `Overview`, `Products`, `Cake Gallery`, `Orders`, `Refunds`, `Custom Cakes`, `Delivery Slots`, `Storefront Website`, `Analytics`, `Sales Ledger`, `Manual POS`, `Coupons`, `Customers`, `Store Inquiries`, `Reviews`, `Store Settings`, `Subscription`.
  - Top bar: Subscription status pill, `Ctrl+K` / `/` Command Palette (`OwnerCommandPalette`), `NotificationBell`, `Refresh`, `BAKERY: Open/Closed` toggle, `Share Shop`, `View Store`.
  - Locked-dashboard preview: Grayed-out, non-interactive background with floating subscription prompt when `isDashboardLocked` is true.
- **Overview Page:** [page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/page.tsx)
  - `OwnerGreeting`, `SetupChecklist`, `DailyOperationsToolbar`, `DailyKpiGrid`, `DailyFulfillmentList`, Recent Orders, Weekly Sales Velocity, Top Selling Cakes, Today's Deliveries, Attention Required.

---

## 3. Complete KPI Inventory & Data-Source Mapping

| KPI | Component | Backend Source | Uses M1 Sales Ledger? | Status |
| :--- | :--- | :--- | :--- | :--- |
| **Orders Booked** | `DailyKpiGrid.tsx` | `ownerApi.getDailyOperationsSummary(selectedDate)` | No (uses `orders`) | Implemented |
| **Scheduled Fulfillment** | `DailyKpiGrid.tsx` | `ownerApi.getDailyOperationsSummary(selectedDate)` | No (uses `orders`) | Implemented |
| **Fulfilled Value** | `DailyKpiGrid.tsx` | `ownerApi.getDailyOperationsSummary(selectedDate)` | No (uses `orders`) | Implemented |
| **Payments Collected** | `DailyKpiGrid.tsx` | `summary.paymentsCollectedSupported` | **No** | **Placeholder** (`Ledger integration pending` / `Phase 2.10.8B`) |
| **Outstanding Balance** | `DailyKpiGrid.tsx` | `summary.outstandingBalanceSupported` | **No** | **Placeholder** (`Advance ledger pending`) |
| **Active Cakes / Pending Action / Total Orders / Today's Revenue / Realized Revenue** | `page.tsx` (`stats` from `OwnerContext`) | `GET /api/shops/my-shop` / `OwnerDashboardStats` | No (uses `orders` & `products`) | Implemented (overlaps with `DailyKpiGrid`) |
| **Weekly Sales Velocity & Top Selling Cakes** | `page.tsx` | `ownerApi.getAnalytics()` | No (uses `orders`) | Implemented (online orders only; excludes Manual POS) |

---

## 4. Financial Integration Findings

- **Placeholder Gap:** `DailyKpiGrid.tsx` lines 106–148 explicitly render `Ledger integration pending` and `Advance ledger pending` because `getDailyOperationsSummary` was built before M1 Unified Sales Ledger.
- **Channel Blind Spot:** `Weekly Sales Velocity` and `Top Selling Cakes` only reflect `orders` (online/COD), excluding `WALK_IN`, `PHONE`, and `WHATSAPP` sales recorded in `sales_entries`.
- **Metric Separation:** M1 `/api/owner/sales-ledger/summary` already separates `netRevenue`, `customerCollections`, `expectedSettlement`, `actualSettlement`, and `outstandingSettlement`.

---

## 5. Existing Order & POS Workflow Analysis

- **Online/COD Orders (`/dashboard/owner/orders`):** Stored in `orders` with `order_status` (`PENDING`, `CONFIRMED`, `PREPARING`, `READY`, `DELIVERED`, `CANCELLED`) and `delivery_date` / `delivery_slot`.
- **Manual POS (`/dashboard/owner/pos`):** Stored in `sales_entries` (`source_order_id IS NULL`, `source_channel IN ('WALK_IN', 'WHATSAPP', 'PHONE')`), with `entry_mode` (`QUICK_TOTAL` vs `ITEM_WISE`) and `sales_entry_items` snapshots.
- **Unified Order-Management Feasibility:**
  - `QUICK_TOTAL` sales are financial-only entries and should **not** appear in a kitchen/fulfillment queue.
  - `ITEM_WISE` POS sales (`PHONE`, `WHATSAPP`, `WALK_IN`) *can* represent operational orders if a future `fulfillment_status` / `scheduled_date` is added, without creating fake `orders` rows.

---

## 6. Dashboard Section-by-Section Assessment

1. **Daily Fulfillment Command Center (`DailyOperationsToolbar` + `DailyKpiGrid` + `DailyFulfillmentList`):** Date-scoped, clean loading/empty states, but 2 of 5 KPIs are placeholders.
2. **Recent Orders (`page.tsx`):** Shows latest 10 `orders`; links to `/dashboard/owner/orders`.
3. **Weekly Sales Velocity & Top Selling Cakes (`page.tsx`):** Powered by `ownerApi.getAnalytics()`; excludes Manual POS.
4. **Today's Deliveries & Attention Required (`page.tsx`):** Operational lists for deliveries, pending custom cakes, and low/pending items.

---

## 7. UI/UX & Duplication Findings

- **Overlap:** `DailyKpiGrid` (`Orders Booked`, `Fulfilled Value`) and the secondary `stats` cards (`Total Orders`, `Today's Revenue`, `Realized Revenue`) present overlapping order-value concepts on the same page.
- **Brand & Theme:** Maroon sidebar + light-theme cards (`bg-white`, `border-owner-border`, `shadow-soft`) are clean, readable, and consistent.

---

## 8. Browser Testing Evidence & Limitations

- Live Playwright/browser viewport inspection (`1440×900`, `768×1024`, `390×844`) was **not** executed during this read-only code inspection.

---

## 9. Recommended Implementation Sequence (Not Executed)

1. **M3.1 — Wire M1/M2 Sales Ledger into Dashboard Overview:** Replace `Payments Collected` and `Outstanding Balance` placeholders in `DailyKpiGrid` / `OwnerOverviewPage` with authoritative `sales_entries` + `sales_entry_collections` data.
2. **M3.2 — Unified Daily Sales Dashboard & Channel Analytics:** Extend `Weekly Sales Velocity` and channel breakdown to include `CAKESTORE_ONLINE`, `CAKESTORE_COD`, `WALK_IN`, `PHONE`, and `WHATSAPP` from `sales_entries`.
3. **M3.3 — Optional Unified Operations Queue:** Surface `ITEM_WISE` `PHONE`/`WHATSAPP` orders alongside `orders` in fulfillment views without duplicating financial records.

*(Read-only inspection complete. No files were modified. Stopped for your approval.)*
