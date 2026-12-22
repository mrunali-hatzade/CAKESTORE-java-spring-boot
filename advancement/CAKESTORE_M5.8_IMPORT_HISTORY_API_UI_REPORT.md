# CakeStore — M5.8: External Sales Import History API & UI Report

**Date:** 2026-12-22  
**Milestone:** M5 — External Sales Imports & Manual External Orders  
**Stage:** M5.8 — External Sales Import History API & UI  
**Branch:** `development` (all existing uncommitted M4/M5 changes preserved)

---

## 1. Files Inspected

- **Backend:** `SalesImportBatch.java`, `SalesImportRow.java`, `SalesImportBatchRepository.java`, `SalesImportRowRepository.java`, `ExternalSalesImportDtos.java`, `ExternalSalesImportService.java`, `OwnerExternalSalesImportController.java`
- **Frontend:** `frontend_v2/app/dashboard/owner/sales-imports/page.tsx`, `frontend_v2/lib/api/externalSalesImport.ts`, `frontend_v2/types/externalSalesImport.ts`, `frontend_v2/__tests__/components/owner/OwnerExternalSalesImport.spec.tsx`

---

## 2. Files Created or Modified

### Backend
1. [SalesImportBatchRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesImportBatchRepository.java) — Added `JpaSpecificationExecutor<SalesImportBatch>`.
2. [ExternalSalesImportDtos.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/dto/ExternalSalesImportDtos.java) — Added `ImportBatchSummaryDTO`, `ImportBatchRowDetailDTO`, `ImportBatchDetailResponse`.
3. [ExternalSalesImportService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportService.java) — Added `listImportBatches(...)` and `getImportBatchDetail(...)` (`@Transactional(readOnly = true)`).
4. [OwnerExternalSalesImportController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerExternalSalesImportController.java) — Added `GET /api/owner/sales-ledger/imports` and `GET /api/owner/sales-ledger/imports/{batchId}`.
5. [ExternalSalesImportHistoryIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportHistoryIntegrationTest.java) — New PostgreSQL 16 Testcontainers integration suite.

### Frontend
1. [externalSalesImport.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/types/externalSalesImport.ts) — Added `ImportBatchSummaryDTO`, `ImportBatchRowDetailDTO`, `ImportBatchDetailResponse`, `ImportBatchListParams`.
2. [externalSalesImport.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/externalSalesImport.ts) — Added `listImportBatches()` and `getImportBatchDetail()`.
3. [ImportBatchDetailModal.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/owner/sales-imports/ImportBatchDetailModal.tsx) — New modal displaying batch summary and row-level outcomes.
4. [page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/sales-imports/page.tsx) — Added Import History section (filters, paginated table, refresh, loading/empty/error states, link from confirmation result).
5. [OwnerExternalSalesImport.spec.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/OwnerExternalSalesImport.spec.tsx) — Added Vitest coverage for history listing, filtering, and detail modal.

---

## 3. API Contracts

- **`GET /api/owner/sales-ledger/imports`**
  - Query params: `page` (default `0`), `size` (default `20`, max `100`), `importType` (`SALES`/`REFUNDS`), `status`, `channel`, `from` (ISO-8601), `to` (ISO-8601).
  - Returns `Page<ImportBatchSummaryDTO>` sorted by `createdAt DESC, id DESC`.
  - Excludes internal `processingToken`, `leaseExpiresAt`, `fileSha256`, and `idempotencyKey`.
- **`GET /api/owner/sales-ledger/imports/{batchId}`**
  - Returns `ImportBatchDetailResponse` (`batch` summary + ordered `rows` with `rowNumber`, `externalReference`, `validationStatus`, `errorMessage`, `salesEntryId`, `adjustmentId`, and safe `grossAmount`/`collectedAmount`/`refundAmount`/`externalRefundReference`).

---

## 4. Tenant Isolation Evidence

- Both endpoints enforce `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")` and resolve the owner's single shop via `shopAccessValidator.getValidShopForOwner(ownerUserId)`.
- `listImportBatches` binds `Specification` strictly to `shop.getId()`.
- `getImportBatchDetail` queries `batchRepository.findByIdAndShopId(batchId, shop.getId())` and `rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(batchId, shop.getId())`, returning `404 ResourceNotFoundException` for both missing and cross-tenant batch IDs.
- Verified in `ExternalSalesImportHistoryIntegrationTest.enforcesTenantIsolationAndEmptyHistory()`.

---

## 5. Frontend Screens & Workflows

Extended `/dashboard/owner/sales-imports`:
- **Import History Table:** Paginated batch list with `SALES`/`REFUNDS` badges, channel, status badge, imported/skipped/failed counts, created/confirmed timestamps, and `View` button.
- **Filters:** `Import Type`, `Batch Status`, `Channel`, `From Date`, `To Date`, `Reset Filters`, and `Refresh History`.
- **Batch Detail Modal:** Displays batch summary, row-level statuses, validation/processing errors, external references, refund references, amounts, and ledger IDs (`Sale #...` / `Adjustment #...`).
- **Continuity:** Confirmation results include `Inspect Batch #... in History` and automatically refresh the history table.

---

## 6. Test Commands & Exact Results

### Backend (PostgreSQL 16 Testcontainers)
```
mvn -f backend/pom.xml test "-Dtest=ExternalSalesImportHistoryIntegrationTest,ExternalSalesImportConfirmationIntegrationTest"
```
- **Tests run:** `17` (`2` in `ExternalSalesImportHistoryIntegrationTest`, `15` in `ExternalSalesImportConfirmationIntegrationTest`)
- **Failures:** `0`, **Errors:** `0`, **Skipped:** `0` — **`BUILD SUCCESS`**

### Frontend
- `npx tsc --noEmit`: Exit code `0` (`0` errors)
- `npx vitest run --pool=forks --poolOptions.forks.singleFork`:
  - **Test Files:** `28 passed (28)`
  - **Tests:** `131 passed (131)` (`0` failed, `0` skipped, `71.74s`)

---

## 7. Migration Impact

None. Zero Flyway migrations or DDL changes were created (`V66`–`V68` untouched).

---

## 8. Known Limitations

- Row `parsedPayloadJson` is cleared by the backend upon `IMPORTED` or `FAILED` confirmation; for `FAILED` rows, financial amounts are `null` in history detail (only `errorMessage` and `externalReference` remain, as designed in `V66`).

---

## 9. Confirmation of Restrictions

- Import parsing, CSV validation, confirmation, refund, idempotency, and lease-recovery logic were not modified.
- M4, `V66`–`V68`, E2E/production databases, and external notifications were untouched.
- No commits, pushes, merges, deployments, or service restarts were performed.
