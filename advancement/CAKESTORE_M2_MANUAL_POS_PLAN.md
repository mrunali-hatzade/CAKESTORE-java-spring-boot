# CakeStore — M2 Manual POS Implementation Plan

**Status:** Planning Only (Implementation NOT Authorized)  
**Target Milestone:** M2 — Manual POS (Walk-In & Offline Sales Entry)  
**Authoritative Financial Foundation:** M1 Unified Sales Ledger (`sales_entries`, `sales_ledger_adjustments`, `SalesLedgerService`)

---

## 1. Objectives & Scope

Enable verified bakery owners (`ROLE_SHOP_OWNER`) to record offline/walk-in sales directly into the Unified Sales Ledger without creating fake CakeStore customer orders (`orders` table) and without building a separate POS accounting system.

### In Scope
1. **Quick-total sale entry** (amount-only, no fabricated product details).
2. **Item-wise product sale entry** (selecting existing shop products/variants/add-ons, computing subtotal/discounts/total).
3. **Walk-in customer handling** (optional customer name/phone, no forced CakeStore account/OTP).
4. **Payment methods** (`CASH`, `UPI`, `CARD`, `OTHER` — recorded as customer collection, never confused with bakery settlement).
5. **Sale history & details** (reusing `/dashboard/owner/sales-ledger` + POS recent-sales view).
6. **Cancellation & correction workflows** (append-only `sales_ledger_adjustments` + status transitions, preserving full audit history).
7. **Source-channel identification** (`WALK_IN`, `WHATSAPP`, `PHONE` — controlled backend channel definitions).
8. **Idempotency & tenant isolation** (client-generated `idempotencyKey` + `ShopAccessValidator`).

### Out of Scope (Deferred)
- Automatic inventory deduction (M6).
- External CSV/Excel imports (M5).
- Daily sales dashboard / charts (M3).
- Subscription cancellation (M4).
- AI assistant (M7).

---

## 2. Proposed Implementation Stages

- **M2.1 — Database & Domain Model:**
  - Flyway migration `V65__manual_pos_sales_items.sql`:
    - `sales_entry_items` table (`id`, `sales_entry_id` FK, `shop_id`, `product_id` nullable FK, `variant_id` nullable FK, `item_name`, `quantity`, `unit_price`, `line_total`, `created_at`).
    - Optional customer metadata columns on `sales_entries` (`customer_name`, `customer_phone`, `payment_method`, `entry_mode` `'QUICK_TOTAL' | 'ITEM_WISE'`).
  - `SalesEntryItem` entity & `SalesEntryItemRepository`.
- **M2.2 — Backend Services & Financial Integration:**
  - Extend `SalesLedgerService` with:
    - `createManualPosSale(shopId, request, actorUser)` — idempotent via `(shop_id, idempotency_key)` partial unique index.
    - `cancelManualPosSale(shopId, entryId, reason, actorUser)` — sets status `CANCELLED`, `net_revenue = 0`, records `CANCELLATION` adjustment.
    - `correctManualPosSale(shopId, entryId, amountDelta, reason, actorUser)` — append-only `CORRECTION` adjustment.
  - Reuse `BigDecimal` financial rules: `netRevenue = grossAmount - discountAmount - refundAmount`, `taxAmount` remains `NULL` unless explicitly provided (never fabricated as `0`).
- **M2.3 — Backend APIs & Integration Tests:**
  - `OwnerPosController` under `/api/owner/pos`:
    - `POST /api/owner/pos/sales` (create quick-total or item-wise sale, idempotent).
    - `POST /api/owner/pos/sales/{id}/cancel` (cancel manual sale with reason).
    - `POST /api/owner/pos/sales/{id}/correct` (record correction adjustment with reason).
    - `GET /api/owner/pos/products` (shop-scoped active products/variants for item-wise POS).
  - Update `OwnerSalesLedgerController.getSupportedChannels()` to include `WALK_IN`, `WHATSAPP`, `PHONE`.
  - PostgreSQL integration tests (`OwnerPosControllerTest`).
- **M2.4 — Owner POS Frontend & Responsive UX:**
  - Route: `/dashboard/owner/pos` + sidebar link `Manual POS`.
  - Mode toggle: `Quick Total` | `Item-Wise`.
  - Payment method selector (`CASH`, `UPI`, `CARD`, `OTHER`) & channel selector (`WALK_IN`, `WHATSAPP`, `PHONE`).
  - Optional walk-in customer name/phone.
  - Idempotency key generated per form submission attempt (prevents double-click/retry duplicates).
  - Recent POS sales list with quick link to `/dashboard/owner/sales-ledger` detail modal, plus Cancel / Correction actions with `ConfirmDialog`.
  - Responsive: desktop split-pane (catalog left, cart/checkout right); mobile stacked tabs.
  - Vitest component tests (`OwnerPosPage.spec.tsx`).
- **M2.5 — Integrated QA & M2 Closure:**
  - Backend + Frontend + Build + Playwright E2E verification.

---

## 3. Financial & Security Safeguards

1. **Single Source of Truth:** All manual POS sales write directly to `sales_entries` and `sales_entry_items` via `SalesLedgerService`. No separate POS ledger table.
2. **No Fabricated Tax:** If the owner does not enter tax, `tax_amount` is stored as `NULL` (displayed as `Unknown`).
3. **Collection vs. Settlement:** `collected_amount` records cash/UPI/card received from the walk-in customer; `actual_settlement_amount` remains `0` unless settled via a `SalesSettlementBatch`.
4. **No Inventory Deduction:** Creating a POS sale does not mutate product stock (deferred to M6).
5. **No Fabricated Product Details:** Quick-total sales have zero `sales_entry_items` rows and `entry_mode = 'QUICK_TOTAL'`.
6. **Auditability:** Cancellations and corrections require a non-blank `reason` and append to `sales_ledger_adjustments` with `created_by_user_id`.
7. **Idempotency:** Duplicate `POST /api/owner/pos/sales` with the same `idempotencyKey` returns the existing `SalesEntry` without creating a duplicate.
8. **Tenant Isolation:** `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")` + `ShopAccessValidator.validateDashboardAccess(userDetails.getId())`; all product/sale lookups scoped by `shop.getId()`.

---

## 4. Acceptance Criteria & Test Plan

- **Backend:** Quick-total creation, item-wise creation, idempotent retry, cross-tenant `404`/`403`, cancellation & correction audit trail, `NULL` tax preservation.
- **Frontend:** Vitest tests for Quick Total, Item-Wise cart math, idempotency key reuse on retry, Cancel/Correction dialogs, mobile layout, `tsc --noEmit`, `npm run lint`, `npm run build`.

---

## 5. Dependencies & Unresolved Decisions

1. **Completed M1:** M1.1–M1.5 is complete and provides `sales_entries`, `sales_ledger_adjustments`, and `SalesLedgerService`.
2. **Open Decision:** Confirm whether `WALK_IN` cash sales should default `expected_settlement_amount` to `0` (cash already in hand) or `net_revenue` (for uniform settlement tracking).
