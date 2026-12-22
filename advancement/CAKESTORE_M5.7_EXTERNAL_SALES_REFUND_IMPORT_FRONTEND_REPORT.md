# CakeStore — M5.7: External Sales & Refund CSV Import Frontend Report

**Date:** 2026-12-22  
**Milestone:** M5 — External Sales Imports & Manual External Orders  
**Stage:** M5.7 — External Sales & Refund CSV Import Frontend  
**Branch:** `development` (all existing uncommitted M4/M5.6 changes preserved)

---

## 1. Files Inspected

- **Backend Contracts & Parser (Read-Only):**
  - [ExternalSalesImportDtos.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/dto/ExternalSalesImportDtos.java)
  - [SalesImportBatchStatus.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesImportBatchStatus.java)
  - [SalesImportRowStatus.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesImportRowStatus.java)
  - [SalesImportType.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesImportType.java)
  - [ExternalSalesCsvParser.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/ExternalSalesCsvParser.java)
  - [ExternalSalesImportService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportService.java)
  - [OwnerExternalSalesImportController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerExternalSalesImportController.java)
- **Frontend Patterns:** `frontend_v2/lib/api/client.ts`, `frontend_v2/app/dashboard/owner/layout.tsx`, `frontend_v2/app/dashboard/owner/external-orders/page.tsx`

---

## 2. Files Created or Modified

### Created
1. [externalSalesImport.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/types/externalSalesImport.ts) — TypeScript types for `ImportPreviewResponse`, `ConfirmImportResponse`, `ParsedSaleRowPayload`, `ParsedRefundRowPayload`, `SalesImportType`, `SalesImportBatchStatus`, and `SalesImportRowStatus`.
2. [externalSalesImport.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/externalSalesImport.ts) — Authenticated API client (`externalSalesImportApi`) + `getImportErrorMessage()`.
3. [page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/sales-imports/page.tsx) — Owner CSV Import workflow page (`/dashboard/owner/sales-imports`).
4. [OwnerExternalSalesImport.spec.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/OwnerExternalSalesImport.spec.tsx) — Focused Vitest coverage.

### Modified
1. [layout.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/layout.tsx) — Added `Sales Imports` navigation link (`/dashboard/owner/sales-imports`).

---

## 3. Workflows Implemented

- **Separated Mode Switcher:** Dedicated tabs distinguishing **External Sales Import (`SALES`)** from **External Refund Import (`REFUNDS`)**, with an explicit amber ledger-adjustment warning banner for refunds (no automatic gateway payouts).
- **Template Download & Column Guidance:** Downloads `cakestore-external-sales-template.csv` or `cakestore-external-refunds-template.csv` via authenticated `GET`, and documents the exact backend required/optional columns and limits (UTF-8 `.csv`, max 5 MB, max 2,000 rows).
- **CSV Upload & Client Pre-Checks:** Rejects non-`.csv` files, empty files, and `> 5 MB` files before upload; shows upload progress/loading state and server errors.
- **Preview & Validation Display:** Shows batch ID, status (`PREVIEW`), expiry timestamp, total/valid/duplicate/invalid counts, and per-row status badges (`VALID`, `DUPLICATE_IN_FILE`, `DUPLICATE_EXISTING`, `INVALID`), external references, refund references (`REFUNDS` mode), parsed backend amounts, and validation messages.
- **Idempotent Confirmation & Retry:** Enables confirmation only when `status === 'PREVIEW'` and `previewValidRows > 0`. Generates a per-batch `idempotencyKey`, blocks duplicate in-flight clicks, surfaces `409` conflicts clearly, and preserves the exact `idempotencyKey` on `5xx`/transient failures with a `Retry Confirmation` action.
- **Partial Success & Failure Outcome Display:** Displays terminal batch status (`COMPLETED`, `PARTIAL_SUCCESS`, `FAILED`), `importedRows`, `skippedRows`, `failedRows`, `confirmedAt`, created ledger IDs (`Sale #...` / `Adjustment #...`), and row-level errors.

---

## 4. Backend Endpoints Integrated

- `GET /api/owner/sales-ledger/imports/template?type=SALES|REFUNDS`
- `POST /api/owner/sales-ledger/imports/preview` (`multipart/form-data`: `file`, `sourceChannel`, `importType`)
- `POST /api/owner/sales-ledger/imports/{batchId}/confirm` (`application/json`: `{ idempotencyKey }`)

---

## 5. Backend Contract & Status Mappings

- **`SalesImportType`:** `SALES`, `REFUNDS`
- **`SalesImportBatchStatus`:** `PREVIEW`, `CONFIRMING`, `COMPLETED`, `PARTIAL_SUCCESS`, `FAILED`, `EXPIRED`
- **`SalesImportRowStatus`:** `VALID`, `DUPLICATE_IN_FILE`, `DUPLICATE_EXISTING`, `INVALID`, `IMPORTED`, `SKIPPED`, `FAILED`
- **Channels:** `ZOMATO`, `SWIGGY`, `WHATSAPP`, `PHONE`, `WALK_IN`, `OTHER`

---

## 6. Test Commands & Exact Results

1. **TypeScript validation:**
   ```
   npx tsc --noEmit
   ```
   Result: Exit code `0` (`0` errors).
2. **Focused Vitest suite:**
   ```
   npx vitest run __tests__/components/owner/OwnerExternalSalesImport.spec.tsx
   ```
   Result: **1 test file passed, 4 tests passed** (`0` failed, `0` skipped).
3. **Full frontend Vitest suite:**
   ```
   npx vitest run --pool=forks --poolOptions.forks.singleFork
   ```
   Result: **28 test files passed (28), 130 tests passed (130)** (`0` failed, `0` skipped, `68.88s`).

---

## 7. Known Limitations

- **No Import Batch History Screen:** `OwnerExternalSalesImportController` does not expose `GET /api/owner/sales-ledger/imports` or `GET /api/owner/sales-ledger/imports/{batchId}` endpoints, so batch history lookup across reloads is not available in the UI without backend support.
- **CSV Only:** Excel (`.xlsx`/`.xls`) and interactive column mapping are intentionally not implemented per backend scope.
- **Playwright E2E:** Browser E2E specs for `/dashboard/owner/sales-imports` were not run in this stage.

---

## 8. Confirmation of Restrictions

- Zero backend Java files, Flyway migrations (`V66`–`V68`), M4 code, M5.6 files, or E2E/production databases were modified.
- No commits, pushes, merges, deployments, or service restarts were performed.
