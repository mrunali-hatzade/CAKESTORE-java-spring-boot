# CakeStore — M1 Unified Sales Ledger: Detailed Technical Implementation Plan

**Date:** 10 December 2026 | **Branch:** `development` | **Status:** Planning Refinement — Implementation Not Authorized

---

## 1. Executive Summary
M1 establishes the canonical financial recording, settlement-allocation, and reconciliation architecture for CakeStore across CakeStore online/COD orders and future external/manual channels (`WALK_IN`, `WHATSAPP`, `PHONE`, `ZOMATO`, `SWIGGY`, `OTHER`) without duplicating `orders` or `order_payment_transactions`, and includes the full owner-facing `/dashboard/owner/sales-ledger` frontend.

---

## 2. Existing Architecture Findings (with File Evidence)
- **Orders (`Order.java`):** Stores `subtotal`, `deliveryCharge`, `discountAmount`, `totalAmount`, `fulfillmentMethod` (`HOME_DELIVERY` / `SELF_PICKUP`), `paymentMethod`, `paymentStatus`, and `status`.
- **Payment & Refund Ledger (`OrderPaymentTransaction.java`, `OrderPaymentLedgerService.java`, `OrderRefundRequest.java`):** Append-only ledger (`COLLECTION`, `REFUND`, `CORRECTION_REVERSAL`) with `idempotencyKey`, `externalReference`, `refundRequestId`, and `@Lock(PESSIMISTIC_WRITE)` concurrency control.
- **Analytics (`OwnerAnalyticsController.java`, `AnalyticsService.java`):** Currently exposes `GET /api/owner/analytics/dashboard?range=7d` scoped by `userDetails.getId()`.
- **Tenant Isolation (`ShopAccessValidator.java`):** Resolves `shop` from authenticated `ownerId` (`getShopByOwnerId`, `getValidShopForOwner`, `validateDashboardAccess`) — never trusting client-supplied `shopId`.

---

## 3. Recommended Architecture & Rejected Alternatives
- **Recommendation:** Normalized `sales_entries` + append-only `sales_ledger_adjustments` + dedicated many-to-many `sales_settlement_batches` & `sales_settlement_allocations` referencing `orders.id` and `order_payment_transactions.id`.
- **Why:** Preserves `orders` as the single source of truth for CakeStore orders (no fake orders for walk-in/Zomato/Swiggy), prevents duplicated independently editable totals, and supports many-to-many payouts.

---

## 4. Financial Architecture & Definitions
- **Authoritative vs. Derived Totals:** `sales_entries` stores canonical base sale amounts (`gross_amount`, `discount_amount`, `tax_amount`, `delivery_charge`, `platform_fee_amount`, `gateway_fee_amount`), while `sales_ledger_adjustments` and `sales_settlement_allocations` are the authoritative append-only event records. `net_revenue`, `refund_amount`, `collected_amount`, and `actual_settlement_amount` are derived from (or atomically synchronized with) those event records — never independently edited in two places.
- **Gross Sales (`gross_amount`):** Item selling total before discounts, taxes, or delivery charges.
- **Discounts (`discount_amount`):** Coupon + manual/item discounts (`Order.discountAmount`).
- **Tax (`tax_amount`) & Delivery Charges (`delivery_charge`):** Tracked separately; never silently counted as business revenue.
- **Refunds (`refund_amount`):** Sum of settled `REFUND` adjustments linked to `OrderRefundRequest` / `OrderPaymentTransaction`; original `gross_amount` is never erased.
- **Platform / Gateway Fees:** `platform_fee_amount` and `gateway_fee_amount` tracked separately from customer discounts.
- **Net Revenue (`net_revenue`):** `gross_amount - discount_amount - refund_amount`.
- **COD Collection vs. Bakery Settlement:** Customer COD collection (`collected_amount` via `COLLECTION`) is distinct from bakery/channel payout (`sales_settlement_allocations`). Unpaid/cancelled orders contribute `0` to `net_revenue` and `collected_amount`.
- **Expected vs. Actual Settlement:** `expected_settlement = gross_amount - discount_amount - platform_fee_amount - gateway_fee_amount`; `actual_settlement` is derived from `sales_settlement_allocations`; `outstanding_settlement = expected_settlement - actual_settlement`.

---

## 5. Logical Data Model (PostgreSQL, `NUMERIC(12,2)`)
1. **`sales_entries`:** `id` (PK), `shop_id` (FK -> `shops.id`, `NOT NULL`), `source_channel`, `source_order_id` (nullable FK -> `orders.id`), `external_reference` (nullable), `idempotency_key`, `sale_date`, `status` (`RECORDED`, `VOIDED`, `CANCELLED`), monetary fields (`gross_amount`, `discount_amount`, `tax_amount`, `delivery_charge`, `refund_amount`, `platform_fee_amount`, `gateway_fee_amount`, `net_revenue`, `collected_amount`, `expected_settlement_amount`, `actual_settlement_amount`), `currency` (`INR`), `import_batch_id`, `created_by_user_id`, `created_at`, `updated_at`.
2. **`sales_ledger_adjustments` (append-only):** `id` (PK), `shop_id` (FK), `sales_entry_id` (FK -> `sales_entries.id`), `adjustment_type` (`REFUND`, `VOID`, `CORRECTION`), `amount`, `source_transaction_id` (nullable FK -> `order_payment_transactions.id`), `reason`, `idempotency_key`, `recorded_by_user_id`, `created_at`.
3. **`sales_settlement_batches`:** `id` (PK), `shop_id` (FK), `source_channel`, `payout_reference` (nullable), `payout_date`, `gross_payout_amount`, `platform_fee_deducted`, `gateway_fee_deducted`, `net_payout_amount`, `discrepancy_amount`, `reconciliation_status` (`PENDING`, `MATCHED`, `DISCREPANCY`), `notes`, `created_by_user_id`, `created_at`.
4. **`sales_settlement_allocations`:** `id` (PK), `shop_id` (FK), `settlement_batch_id` (FK -> `sales_settlement_batches.id`), `sales_entry_id` (FK -> `sales_entries.id`), `allocated_amount` (`NUMERIC(12,2)`), `created_at`.
   - Supports one payout batch covering multiple sales, and one sale receiving multiple partial payouts.

---

## 6. Idempotency & Duplicate Prevention
- **CakeStore Orders:** Partial unique index `(shop_id, source_order_id) WHERE source_order_id IS NOT NULL`.
- **Manual Entries:** Partial unique index `(shop_id, idempotency_key) WHERE idempotency_key IS NOT NULL`.
- **External Imports:** Partial unique index `(shop_id, source_channel, external_reference) WHERE external_reference IS NOT NULL`.

---

## 7. Tenant Isolation
- Every query/mutation resolves `shop` via `ShopAccessValidator.validateDashboardAccess(userDetails.getId())` (Owner) or `ROLE_ADMIN` (Admin), filtering all queries by `shop.id`.

---

## 8. Proposed M1 APIs (Design Only — Not Implemented)
- `GET /api/owner/sales-ledger` (paginated, filterable by channel/status/date/search)
- `GET /api/owner/sales-ledger/{entryId}` (sale detail + adjustments + settlement allocations)
- `GET /api/owner/sales-ledger/summary` (KPI totals)
- `GET /api/owner/sales-ledger/channels` (channel breakdown)
- `GET /api/owner/sales-ledger/settlements` (payout batches & discrepancies)
- `POST /api/owner/sales-ledger/reconcile-orders` (idempotent CakeStore order backfill)

---

## 9. Analytics Integration
- `AnalyticsService.getDashboardAnalytics` will consume `sales_entries` in M3 to eliminate double-counting.

---

## 10. Concurrency & Consistency
- `@Transactional` + `@Lock(PESSIMISTIC_WRITE)` on `sales_entries` when applying refunds, COD collections, or settlement allocations.

---

## 11. Testing & Acceptance Criteria
- Unit, MockMvc, and PostgreSQL integration tests for 1:1 order mapping, COD vs. settlement, partial/full refunds, cancelled/unpaid exclusion, many-to-many settlement allocations, partial unique indexes, and tenant isolation.

---

## 12. M1 Implementation Stages (Backend + Frontend)
1. **M1.1 — Database and Persistence:** Flyway migration (`sales_entries`, `sales_ledger_adjustments`, `sales_settlement_batches`, `sales_settlement_allocations`, partial unique indexes) + JPA entities & repositories.
2. **M1.2 — Financial Services and Reconciliation:** `SalesLedgerService` & `SalesSettlementService` (order/refund/COD mapping, many-to-many settlement allocation, idempotent reconciliation, `@Transactional` + `PESSIMISTIC_WRITE`).
3. **M1.3 — Secure APIs and Integration Tests:** `OwnerSalesLedgerController` + `ShopAccessValidator` tenant-isolation & MockMvc/Postgres tests.
4. **M1.4 — Complete Owner Frontend and API Integration:**
   - **Route:** `/dashboard/owner/sales-ledger` (linked from owner sidebar) using CakeStore V2 light-theme tokens (`owner-*`, `brand-plum`, `Card`, `Badge`, `Modal`, `ToastProvider`).
   - **Screens:** Sales Overview KPIs, Paginated/Filterable/Searchable Sales Ledger, Individual Sale Detail Drawer/Modal (with payment & refund history), and Settlement & Reconciliation View (payout batches, allocations, discrepancies).
   - **Acceptance Criteria:** Responsive desktop/mobile layout, loading/empty/error states, zero secret leakage, and Vitest + RTL component tests.
5. **M1.5 — Integrated Testing, Regression and Final QA:** Full backend (`mvn -B test`), frontend (`npm test`, `vitest`, `tsc`, `lint`, `build`), and Playwright E2E regression against `cake_platform_e2e`.

---

## 13. Final Readiness Assessment
**PLAN UPDATED — AWAITING EXPLICIT APPROVAL** — Stopped per planning rules; no code, migrations, or DB changes were made.
