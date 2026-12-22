# CakeStore — M5.5.5: Final M5 Regression & Acceptance Audit

**Date:** 2026-12-22  
**Milestone:** M5 — External Sales Imports & Manual External Orders  
**Mode:** Read-Only Audit & Verification  
**Branch:** `development` (all uncommitted M4/M5 changes preserved untouched)

---

## 1. Documentation & Implementation Reviewed

- **Advancement reports:** `advancement/M5.5.1_CSV_PARSER_PREVIEW_IMPLEMENTATION_REPORT.md`, `advancement/M5.5.2_IMPORT_CONFIRMATION_AND_REFUNDS_REPORT.md`, `advancement/CAKESTORE_M5.5.3_FAILURE_RECOVERY_HARDENING_REPORT.md`, `advancement/CAKESTORE_M5.5.4_FINANCIAL_CONCURRENCY_PROJECTION_TEST_REPORT.md`
- **Backend implementation:** `OwnerExternalSalesImportController.java`, `OwnerExternalOrderController.java`, `ExternalSalesImportService.java`, `ExternalOrderService.java`, `ExternalSalesCsvParser.java`, `SalesLedgerService.java`, `SalesEntry.java`, `SalesEntryCollection.java`, `SalesLedgerAdjustment.java`, `SalesImportBatch.java`, `SalesImportRow.java`, `ExternalOrderFulfillment.java`, `V66`–`V68` migrations
- **Frontend & E2E:** `frontend_v2/app/dashboard/owner/sales-ledger/page.tsx`, `frontend_v2/app/dashboard/owner/pos/page.tsx`, `frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx`, `frontend_v2/e2e/specs/`

---

## 2. M5 Acceptance Checklist

| Area | Item | Status | Notes |
|---|---|---|---|
| **A. Manual external sales** | Entry modes (`ITEMIZED_CATALOG`, `ITEMIZED_CUSTOM`, `SUMMARY_TOTAL`) | **PASS** | Implemented & tested in `ExternalOrderService` / `ExternalOrderCreationIntegrationTest`. |
| | Channels (`ZOMATO`, `SWIGGY`, `WHATSAPP`, `PHONE`, `WALK_IN`, `OTHER`) | **PASS** | Enforced by `V66` CHECK constraint & service validation. |
| | Payment method & collection source separation | **PASS** | Separate `paymentMethod` and `collectionSource` on `SalesEntryCollection`. |
| | Optional customer info, notes, financial calculations | **PASS** | Server-side catalog pricing, no normal `Order` rows or customer notifications created. |
| **B. CSV/Excel import** | CSV upload, validation, preview, duplicate detection | **PASS** | 5 MB / 2,000-row limits, UTF-8/BOM/NUL/quoting checks, template download (`SALES`/`REFUNDS`). |
| | Excel (`.xlsx`/`.xls`) upload & column mapping UI | **FAIL** | Backend parser is CSV-only (`ExternalSalesCsvParser`); no interactive column mapping. |
| | Confirmation, partial success, idempotency, stale-lease recovery | **PASS** | Verified in `ExternalSalesImportConfirmationIntegrationTest` (`15/15`). |
| | Import history endpoint (`GET /imports` / `GET /imports/{batchId}`) | **FAIL** | `OwnerExternalSalesImportController` exposes only `template`, `preview`, `confirm`. |
| **C. Refund imports** | Eligibility, cumulative limits, `VOIDED`/`CANCELLED` guards | **PASS** | Enforces `min(customerPayable, netEligibleCollections) - cumulativeRefunds`. |
| | External refund reference uniqueness & concurrent protection | **PASS** | `PESSIMISTIC_WRITE` lock + `uq_sales_adj_shop_ext_refund` partial unique index. |
| | Refund metadata (`BAKERY_DIRECT`, `OWNER`, method, `refundedAt`) & rollback | **PASS** | Verified against PostgreSQL 16 Testcontainers. |
| **D. Financial integrity** | Gross, discounts, refunds, net revenue | **PASS** | Verified in `SalesLedgerService.recomputeProjections()`. |
| | Category-split collections & expected settlements | **PASS** | `BAKERY_DIRECT` (`CASH`/`UPI`/`CARD`), `AGGREGATOR`, `OTHER_AGGREGATOR`, `ONLINE_GATEWAY`, `CARD_ACQUIRER`. |
| | Customer refunds vs aggregator receivables & `UNKNOWN_LEGACY` | **PASS** | Refunds reduce `netRevenue` without altering aggregator receivables; `UNKNOWN_LEGACY` excluded. |
| | Native CakeStore order compatibility & no double counting | **PASS** | Verified in `FinancialReconciliationStage1IntegrationTest` & `SalesLedgerPersistenceTest`. |
| **E. Security & tenant isolation** | Shop-scoped APIs, `ROLE_SHOP_OWNER`, cross-tenant rejection | **PASS** | `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")` + `ShopAccessValidator` + composite FKs. |
| | Processing-token & lease fencing, idempotency-key isolation | **PASS** | Verified by concurrency and old-worker fencing tests. |
| **F. Frontend & E2E** | Manual external order & CSV/refund import UI screens | **FAIL** | Zero references to `/api/owner/sales-ledger/imports` or `/external-orders` exist in `frontend_v2`. |
| | M5 Playwright E2E coverage | **FAIL** | No Playwright spec exists for external sales import or manual external orders. |

---

## 3. Existing Functionality Verified (Backend)

- **External Sales Import API (`/api/owner/sales-ledger/imports`):** `GET /template`, `POST /preview`, `POST /{batchId}/confirm`.
- **Manual External Orders API (`/api/owner/sales-ledger/external-orders`):** `POST`, `GET` (paged/filtered), `GET /{salesEntryId}`, `PATCH /{salesEntryId}/preparation-status`.
- **Owner Daily Dashboard & Sales Ledger (`V66`–`V68`):** Category-split metrics, settlement-cohort reconciliation, `UNKNOWN_LEGACY` guard.

---

## 4. Backend Test Results

Command executed (isolated PostgreSQL 16 Testcontainers + unit tests):
```
mvn -f backend/pom.xml test "-Dtest=ExternalSalesCsvParserTest,ExternalSalesImportPreviewIntegrationTest,ExternalSalesImportConfirmationIntegrationTest,ExternalOrderCreationIntegrationTest,ExternalOrderPreparationIntegrationTest,FinancialReconciliationStage1IntegrationTest,V66MigrationAndBackfillTest,V66PersistenceAndConcurrencyTest,V68MigrationAndBackfillTest,ManualPosPersistenceTest,SalesLedgerPersistenceTest,OwnerDailyDashboardServiceTest"
```

| Metric | Count |
|---|---|
| **Tests run** | **64** |
| **Failures** | **0** |
| **Errors** | **0** |
| **Skipped** | **0** |
| **Outcome** | **BUILD SUCCESS** (5m 20s) |

*(Note: The full backend test suite across non-M5 modules was not run in this M5.5.5 cycle.)*

---

## 5. Frontend Test Results

- **TypeScript (`npx tsc --noEmit` in `frontend_v2`):** Exit code `0` (`0` errors).
- **Vitest (`npx vitest run --pool=forks --poolOptions.forks.singleFork`):**
  - **Test files:** `26 passed (26)`
  - **Tests:** `123 passed (123)` (`0` failures, `0` skipped, `46.77s`)
  - *(Note: Existing tests cover POS, Sales Ledger, UnifiedDailySalesSection, Admin, Auth, Refunds, and Subscription — none cover M5 external-order or CSV-import UI because those UI screens do not exist yet.)*

---

## 6. Playwright Results

- **Not executed for M5:** Inspection of `frontend_v2/e2e/specs/` confirmed **0 Playwright specs** exist for M5 external sales imports or manual external orders (because the corresponding `frontend_v2` UI screens are not implemented yet).

---

## 7. Financial Integrity Assessment

Backend financial integrity is **PASS**:
- Server-authoritative calculations for gross sales, discounts, refunds, net revenue, and expected settlements (`AGGREGATOR` vs `CARD_ACQUIRER` vs `BAKERY_DIRECT`).
- Customer refunds (`BAKERY_DIRECT` / `OWNER`) reduce `netRevenue` without reducing aggregator receivables, capped at `min(customerPayable, netEligibleCollections) - cumulativeRefunds`.
- `UNKNOWN_LEGACY` stays excluded from provider settlements and allocation-guarded.

---

## 8. Tenant Isolation & Security Assessment

**PASS** on all implemented backend endpoints:
- `ROLE_SHOP_OWNER` enforced at controller level; `ShopAccessValidator` binds every call to the authenticated owner's single shop.
- Composite tenant FKs in `V66` (`(import_batch_id, shop_id)`, `(batch_id, shop_id)`, `(sales_entry_id, shop_id)`).
- Idempotency keys scoped per shop; `processingToken` + `leaseExpiresAt` fence out stale workers.

---

## 9. Database & Migration Impact

- No migrations or DDL were created or modified (`V66`–`V68` remain intact).
- `cake_platform_e2e` and production databases were not modified.

---

## 10. Remaining Defects and Limitations

| Severity | Item | Impact |
|---|---|---|
| **High** | **Missing Frontend M5 UI (`frontend_v2`)** | No owner UI exists for CSV/refund upload, preview, mapping, partial-success/failed-row display, import history, or manual external orders. |
| **High** | **Missing M5 Playwright E2E Coverage** | No browser E2E verification of M5 user journeys. |
| **Medium** | **Missing Import Batch History API (`GET /imports`, `GET /imports/{batchId}`)** | `OwnerExternalSalesImportController` lacks read endpoints for listing past batches and viewing batch rows. |
| **Medium** | **No Excel (`.xlsx`/`.xls`) or Column-Mapping Parser** | `ExternalSalesCsvParser` only parses fixed-schema CSV templates. |

---

## 11. Unverified Areas

- Full end-to-end browser workflows for M5 External Sales Imports, Refund Imports, and Manual External Orders (blocked by missing UI & E2E specs).
- Full non-M5 backend regression suite execution in this specific M5.5.5 run.

---

## 12. Final Recommendation

**`ACCEPT WITH CONDITIONS`**

- **Backend M5 Core (API, Persistence, Concurrency, Financial Integrity, Security):** **READY / ACCEPTED** (`64/64` tests passing on PostgreSQL 16 Testcontainers).
- **Full-Stack User-Facing M5 Acceptance Conditions:**
  1. Implement the `frontend_v2` UI for External Sales/Refund Imports and Manual External Orders (or explicitly defer UI to a separate milestone).
  2. Expose `GET /api/owner/sales-ledger/imports` & `/{batchId}` if import history UI is required.
  3. Clarify whether Excel (`.xlsx`) & interactive column mapping are required in M5 or deferred.
  4. Add and pass Playwright E2E specs for the M5 owner UI journeys.
