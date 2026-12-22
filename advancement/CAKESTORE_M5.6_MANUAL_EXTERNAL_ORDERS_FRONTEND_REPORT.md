# CakeStore — M5.6: Manual External Orders Frontend Implementation Report

**Date:** 2026-12-22  
**Milestone:** M5 — External Sales Imports & Manual External Orders  
**Stage:** M5.6 — Manual External Orders Frontend Implementation  
**Branch:** `development` (all existing uncommitted M4/M5 changes preserved)

---

## 1. Files Inspected

- **Backend DTOs & Services (Read-Only):**
  - [ExternalOrderDtos.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/dto/ExternalOrderDtos.java)
  - [ExternalPrepStatus.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/ExternalPrepStatus.java)
  - [ExternalOrderService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/ExternalOrderService.java)
  - [OwnerExternalOrderController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerExternalOrderController.java)
- **Existing Frontend Patterns:**
  - `frontend_v2/app/dashboard/owner/sales-ledger/page.tsx`, `frontend_v2/app/dashboard/owner/pos/page.tsx`, `frontend_v2/lib/api/pos.ts`, `frontend_v2/lib/api/salesLedger.ts`, `frontend_v2/types/pos.ts`, `frontend_v2/__tests__/components/owner/OwnerPos.spec.tsx`

---

## 2. Files Created or Modified

### Created
1. [externalOrders.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/types/externalOrders.ts) — Exact TypeScript types matching `ExternalOrderDtos` and `ExternalPrepStatus`.
2. [externalOrders.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/externalOrders.ts) — Authenticated API client (`externalOrdersApi`) + `getExternalOrderErrorMessage()`.
3. [ExternalOrderDetailModal.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/owner/external-orders/ExternalOrderDetailModal.tsx) — Order detail & preparation status transition modal.
4. [page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/external-orders/page.tsx) — Owner External Orders portal (`Orders & Prep` list + `New External Order` form).
5. [OwnerExternalOrders.spec.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/OwnerExternalOrders.spec.tsx) — Focused Vitest component tests.

### Modified
1. [layout.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/layout.tsx) — Added `External Orders` navigation link (`/dashboard/owner/external-orders`) in the owner sidebar.

---

## 3. Screens & Workflows Implemented

- **Paginated External Orders List & Filters (`/dashboard/owner/external-orders` -> `Orders & Prep` tab):**
  - Filter by `channel` (`ZOMATO`, `SWIGGY`, `WHATSAPP`, `PHONE`, `WALK_IN`, `OTHER`), `prepStatus` (`NEW`, `ACCEPTED`, `PREPARING`, `READY`, `COMPLETED`, `CANCELLED`), `from`, and `to` dates.
  - Displays loading, empty, and error states with retry/reset controls.
  - Shows order ID/reference, channel badge, prep status badge, customer name/phone, independent collection source & payment method breakdown, and server-returned `customerPayable` / `netRevenue`.
- **Manual External Order Creation (`New External Order` tab):**
  - Supports all 3 backend entry modes: `QUICK_TOTAL` ("Summary / Quick Total"), `ITEMIZED_CATALOG` (selects existing catalog products/variants via `posApi.listProducts()`), and `ITEMIZED_CUSTOM` (`customItemName`, `unitPrice`, `quantity`, `discountAmount`).
  - Independent `collectionSource` (`BAKERY_DIRECT`, `ZOMATO`, `SWIGGY`, `ONLINE_GATEWAY`, `AGGREGATOR`, `OTHER_AGGREGATOR`) and `paymentMethod` (`CASH`, `UPI`, `CARD`, `OTHER`) per split collection row.
  - Client-side structural validation, per-attempt `idempotencyKey`, and server-authoritative summary banner upon creation.
- **Order Detail & Preparation Status Modal (`ExternalOrderDetailModal`):**
  - Renders customer details, fulfillment type/notes, itemized lines or summary entry, collection source & payment method table, and server-computed financial summary (`grossAmount`, `discountAmount`, `deliveryCharge`, `taxAmount`, `customerPayable`, `platformFeeAmount`, `gatewayFeeAmount`, `netRevenue`, `collectedAmount`, `expectedSettlementAmount`).
  - Enforces valid preparation status transitions (`NEW -> ACCEPTED|CANCELLED`, `ACCEPTED -> PREPARING|CANCELLED`, `PREPARING -> READY|CANCELLED`, `READY -> COMPLETED|CANCELLED`) with optional reason and clear inline + toast server error display.

---

## 4. Backend Endpoints Integrated

- `POST /api/owner/sales-ledger/external-orders`
- `GET /api/owner/sales-ledger/external-orders`
- `GET /api/owner/sales-ledger/external-orders/{salesEntryId}`
- `PATCH /api/owner/sales-ledger/external-orders/{salesEntryId}/preparation-status`
- `GET /api/owner/pos/products` (read-only catalog option lookup for `ITEMIZED_CATALOG`)

---

## 5. API Contract Notes & Assumptions

- **`SUMMARY_TOTAL` vs `QUICK_TOTAL`:** `ExternalOrderService.normalizeOrderEntryMode()` strictly accepts `"ITEMIZED_CATALOG"`, `"ITEMIZED_CUSTOM"`, and `"QUICK_TOTAL"` (not `"SUMMARY_TOTAL"`). The UI labels `"QUICK_TOTAL"` as `"Summary / Quick Total (QUICK_TOTAL)"` and transmits `"QUICK_TOTAL"` so requests match the backend contract without modifying backend code.
- **No client-side authoritative financial math:** All displayed totals (`customerPayable`, `netRevenue`, `expectedAggregatorSettlement`, etc.) come strictly from `ExternalOrderResponse`.

---

## 6. Tests Executed & Exact Results

1. **TypeScript validation (`npx tsc --noEmit` in `frontend_v2`):**
   - Exit code `0` (`0` errors).
2. **Full Vitest suite (`npx vitest run --pool=forks --poolOptions.forks.singleFork`):**
   - **Test Files:** `27 passed (27)`
   - **Tests:** `126 passed (126)` (`0` failed, `0` skipped, `46.45s`)
   - Includes all 3 tests in `OwnerExternalOrders.spec.tsx` covering listing/filtering, detail rendering, prep status update, 409 server error display, validation, `QUICK_TOTAL`, `ITEMIZED_CATALOG`, `ITEMIZED_CUSTOM`, and independent `collectionSource`/`paymentMethod` payloads.

---

## 7. Remaining Limitations

- Playwright browser E2E tests for `/dashboard/owner/external-orders` and Next.js production build (`npm run build`) were not run in this stage.
- Catalog item add-on multi-select UI is omitted in the initial form (passes `addonIds: []`), while product and variant selection is supported.

---

## 8. Confirmation of Restrictions

- Zero backend Java files, Flyway migrations (`V66`–`V68`), M4 code, or E2E/production databases were modified.
- No commits, pushes, merges, deployments, or service restarts were performed.
