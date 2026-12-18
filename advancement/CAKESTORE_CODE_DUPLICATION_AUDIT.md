# CakeStore — Read-Only Code Duplication & Architecture Audit

**Date:** 11 December 2026  
**Scope:** M1 Unified Sales Ledger + M2 Manual POS (Backend & Frontend)  
**Mode:** Read-Only Audit (no source code, tests, or schema modified)

---

## 1. Executive Summary

The CakeStore M1 + M2 codebase is **architecturally sound**:
- All financial mutations and projections are centralized in `SalesLedgerService` and `SalesSettlementService` (no financial logic is duplicated in controllers or in the frontend).
- Tenant isolation is consistently enforced via `ShopAccessValidator.validateDashboardAccess(userDetails.getId())` and `shopId`-scoped repository queries.
- The duplication that exists is **low-to-medium** (mostly small formatting/parsing helpers and error-message mappers repeated across `sales-ledger` and `pos` modules), with **zero HIGH-severity financial or security duplications**.

**Overall Verdict:** **NEEDS MINOR CLEANUP** *(safe to proceed to M3, with optional low-risk helper extraction)*

---

## 2. Backend Findings

### B-1 (`LOW`) — Repeated `parseInstant`, `blankToNull`, and `nonNull` helpers
- **Files:**
  - [OwnerSalesLedgerController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerSalesLedgerController.java#L352-L367)
  - [OwnerPosController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerPosController.java#L273-L289)
- **Explanation:** Both controllers define identical private `parseInstant(String)`, `blankToNull(String)`, and `nonNull(BigDecimal)` helpers.
- **Harm:** Low maintenance overhead; no financial or security risk.
- **Recommended Action:** Extract a package-private `SalesLedgerControllerSupport` or `SalesLedgerValueUtils` helper if more controllers are added in M3.
- **Risk of Change:** Very low; covered by `OwnerSalesLedgerControllerTest` (`4/4`) and `OwnerPosControllerTest` (`3/3`).

### B-2 (`ACCEPTABLE`) — Separate `searchByShopId` vs. `searchPosByShopId` JPQL queries
- **File:** [SalesEntryRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntryRepository.java#L31-L82)
- **Explanation:** `searchByShopId` joins `sourceOrder` for all-channel Sales Ledger queries, while `searchPosByShopId` filters `s.sourceOrder IS NULL AND s.sourceChannel IN ('WALK_IN', 'WHATSAPP', 'PHONE')` for POS history.
- **Why Acceptable:** Keeping them separate prevents POS history from leaking reconciled online/COD orders and keeps query plans simple.

---

## 3. Frontend Findings

### F-1 (`LOW`) — Repeated `formatInr`, `formatDate` / `formatDateShort`, and `getStatusVariant`
- **Files:**
  - [sales-ledger/page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/sales-ledger/page.tsx#L28-L62)
  - [pos/page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/pos/page.tsx#L41-L65)
  - [SalesLedgerDetailModal.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/owner/sales-ledger/SalesLedgerDetailModal.tsx#L20-L56)
  - [SettlementBatchDetailModal.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/owner/sales-ledger/SettlementBatchDetailModal.tsx#L20-L54)
  - [PosSaleDetailModal.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/owner/pos/PosSaleDetailModal.tsx#L25-L60)
- **Explanation:** `formatInr` (`Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })`), date formatting, and `Badge` status-variant mapping are repeated across 5 files.
- **Harm:** Minor cosmetic duplication; if currency formatting or status badge colors change, 5 files must be updated.
- **Recommended Action:** Extract `frontend_v2/lib/utils/formatters.ts` (`formatInr`, `formatDateTimeInr`, `formatDateShortInr`).
- **Risk of Change:** Very low; covered by `OwnerSalesLedger.spec.tsx` (`5/5`) and `OwnerPos.spec.tsx` (`4/4`).

### F-2 (`LOW`) — Repeated `cleanParams` and `get*ErrorMessage` in API clients
- **Files:**
  - [salesLedger.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/salesLedger.ts#L14-L53)
  - [pos.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/pos.ts#L13-L43)
  - [refunds.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/refunds.ts#L10-L42)
- **Explanation:** `cleanParams` and `401`/`403`/`404`/`500` `ApiError` message mapping follow the same pattern across API modules.
- **Recommended Action:** Optional extraction into `lib/api/client.ts` (`cleanQueryParams`, `mapApiErrorMessage`).
- **Risk of Change:** Low; covered by `client.spec.ts` (`7/7`), `refundsApi.spec.ts` (`3/3`), `OwnerSalesLedger.spec.tsx`, and `OwnerPos.spec.tsx`.

---

## 4. Financial Integrity Findings

- **No Duplicate Financial Engines:** `SalesLedgerService` is the single authoritative service for both M1 order reconciliation and M2 manual POS sales, collections, refunds, voids, and corrections.
- **No Frontend Financial Authority:** `pos/page.tsx` computes a live preview only; `SalesLedgerService` recomputes and persists authoritative `BigDecimal` totals on the backend.

---

## 5. Files That Should Remain Untouched
- `V64__unified_sales_ledger_foundation.sql` and `V65__manual_pos_domain_foundation.sql` (applied Flyway migrations)
- `SalesLedgerService.java` & `SalesSettlementService.java` financial calculation and locking paths
- `ShopAccessValidator.java`

---

## 6. Prioritized Recommendations (Optional Before M3)
1. **Low:** Extract `formatInr` and date formatters into `frontend_v2/lib/utils/formatters.ts`.
2. **Low:** Extract `parseInstant` / `blankToNull` / `nonNull` into a shared backend helper in `com.cakeplatform.api.modules.salesledger`.
