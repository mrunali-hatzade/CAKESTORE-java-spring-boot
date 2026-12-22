# CakeStore M5.1 — External Sales Imports: Architecture & Requirements Audit

**Mode:** STRICTLY READ-ONLY  
**Milestone:** M5 — External Sales Imports  
**Stage:** M5.1 — Existing Architecture Audit and Implementation Planning  
**Baseline:** M4.5 complete (Playwright 45/45 passing; Flyway at `V65`)

---

## 1. Executive Summary

CakeStore's Unified Sales Ledger (`V64__unified_sales_ledger_foundation.sql` + `V65__manual_pos_domain_foundation.sql`) **already contains the core table and index primitives** needed for external sales imports: `sales_entries` includes `source_channel` (`VARCHAR(32)`), `external_reference` (`VARCHAR(128)`), `import_batch_id` (`BIGINT`), `platform_fee_amount`, `gateway_fee_amount`, `delivery_charge`, `tax_amount`, `discount_amount`, `gross_amount`, `net_revenue`, `collected_amount`, `expected_settlement_amount`, `actual_settlement_amount`, and the partial unique index `uq_sales_entries_shop_channel_extref (shop_id, source_channel, external_reference) WHERE external_reference IS NOT NULL`.

However, **no external import workflow exists today**:
- `OwnerSalesLedgerController` is read-only for sales/settlements (plus internal `Order` reconciliation).
- `OwnerPosController` / `SalesLedgerService.createManualPosSale` strictly restricts channels to `WALK_IN`, `WHATSAPP`, `PHONE` and does not accept `externalReference`, `deliveryCharge`, `platformFeeAmount`, or `gatewayFeeAmount`.
- `SalesSettlementService` has batch/allocation logic, but only read-only `GET` endpoints exist.
- `pom.xml` has no CSV/Excel parser dependency, and `frontend_v2` has no CSV upload/preview/history UI.
- Several existing financial/projection defects (detailed in Section 10) must be classified and isolated so M5 does not inherit them or silently distort `expectedSettlementAmount` / `OwnerDailyDashboardService`.

A **manual-first CSV import workflow** (channel selection -> template download -> CSV upload & validation -> preview -> explicit confirmation -> batch persistence -> import history & downloadable error report) is **architecturally feasible** on top of `sales_entries` without creating duplicate `orders` or a second ledger, **subject to owner sign-off on 8 unresolved business decisions (Section 12)**.

---

## 2. Actual Current Implementation Inventory

| Area | Implemented in Repository | Not Implemented / Missing |
|---|---|---|
| **Unified Sales Ledger (`sales_entries`, `sales_entry_items`, `sales_entry_collections`, `sales_ledger_adjustments`)** | Entities, repositories, `SalesLedgerService` (`reconcileOrder`, `createManualPosSale`, `recordManualCollection`, `recomputeProjections`), `OwnerSalesLedgerController` (`GET /sales`, `GET /sales/{id}`, `GET /summary`, `GET /channels`, `POST /reconcile-orders`). | No external-sale creation API; `importBatchId`, `platformFeeAmount`, `gatewayFeeAmount` have no write paths; `getSupportedChannels()` only returns `CAKESTORE_ONLINE` and `CAKESTORE_COD`. |
| **Settlements (`sales_settlement_batches`, `sales_settlement_allocations`)** | `SalesSettlementService` (`createSettlementBatch`, `allocateToSale`, `getRemainingBatchPayout`, `getRemainingSaleSettlement`, `getAllocationsForSale`), `OwnerSalesLedgerController` (`GET /settlements`, `GET /settlements/{id}`). | No `POST` endpoints to create settlement batches or allocate payouts; `recomputeProjections()` for `sourceOrder == null` ignores `REFUND` adjustments. |
| **Manual POS (`OwnerPosController`)** | `POST /api/owner/pos/sales` (`QUICK_TOTAL` & `ITEM_WISE`), `POST /sales/{id}/collections`, `POST /sales/{id}/cancel`, `POST /sales/{id}/refund`, `POST /sales/{id}/correct`, `GET /sales`, `GET /sales/{id}`. | Channels restricted to `WALK_IN`, `WHATSAPP`, `PHONE`; no `externalReference` or `deliveryCharge` input; `voidManualPosSale` does not call `recomputeProjections()`. |
| **Daily Dashboard & Analytics** | `OwnerDailyDashboardService.getDailyDashboard()` includes **all** `SalesEntry` rows (no channel filter) and `SalesEntryCollection` rows where `sourceOrder == null`. | `AnalyticsService.getDashboardAnalytics()` queries only `Order` / `OrderPaymentTransaction` and excludes all POS/external `SalesEntry` rows. |
| **Import Batches & CSV** | `sales_entries.import_batch_id` (`BIGINT` column in `V64` / `SalesEntry.java:80`). | No `sales_import_batches` or `sales_import_rows` tables, no CSV parser in `pom.xml`, no upload/preview/confirm/history endpoints or UI. |

---

## 3. Existing APIs and Database Structures

### A. Flyway Schema (`V64` & `V65` — latest migration is `V65`)
- **`sales_entries` (`V64__unified_sales_ledger_foundation.sql:4-47`, `V65__manual_pos_domain_foundation.sql:4-13`):**
  - Core columns: `id`, `shop_id` (`FK -> shops`), `source_channel VARCHAR(32)` (no DB `CHECK`), `source_order_id` (`FK -> orders`), `external_reference VARCHAR(128)`, `idempotency_key VARCHAR(128)`, `sale_date TIMESTAMPTZ`, `status VARCHAR(32)` (default `'RECORDED'`), `entry_mode VARCHAR(32)` (`CHECK (entry_mode IS NULL OR entry_mode IN ('QUICK_TOTAL', 'ITEM_WISE'))`).
  - Financial columns: `gross_amount`, `discount_amount`, `tax_amount` (nullable), `delivery_charge`, `refund_amount`, `platform_fee_amount`, `gateway_fee_amount`, `net_revenue`, `collected_amount`, `expected_settlement_amount`, `actual_settlement_amount`, `currency VARCHAR(10) DEFAULT 'INR'`.
  - Import/audit columns: `import_batch_id BIGINT NULL` (no FK yet), `created_by_user_id BIGINT REFERENCES users(id)`, `created_at`, `updated_at`.
  - Unique indexes:
    - `uq_sales_entries_shop_order (shop_id, source_order_id) WHERE source_order_id IS NOT NULL`
    - `uq_sales_entries_shop_channel_extref (shop_id, source_channel, external_reference) WHERE external_reference IS NOT NULL`
    - `uq_sales_entries_shop_idempotency (shop_id, idempotency_key) WHERE idempotency_key IS NOT NULL`
  - Query indexes: `idx_sales_entries_shop_date`, `idx_sales_entries_shop_channel_date`.
- **`sales_entry_items` (`V65:15-33`):** `sales_entry_id` (`ON DELETE CASCADE`), `shop_id`, `product_id`, `variant_id`, `product_name_snapshot`, `variant_name_snapshot`, `addons_snapshot`, `quantity > 0`, `unit_price >= 0`, `discount_amount >= 0`, `line_total >= 0`.
- **`sales_entry_collections` (`V65:35-56`):** `shop_id`, `sales_entry_id` (`ON DELETE CASCADE`), `payment_method CHECK (payment_method IN ('CASH', 'UPI', 'CARD', 'OTHER'))`, `amount > 0`, `payment_reference`, `collected_at`, `recorded_by_user_id`, `idempotency_key` (`uq_sales_entry_collections_shop_idem`).
- **`sales_ledger_adjustments` (`V64:49-65`):** `shop_id`, `sales_entry_id`, `adjustment_type`, `amount >= 0`, `source_transaction_id`, `reason`, `idempotency_key` (`uq_sales_adjustments_shop_idempotency`).
- **`sales_settlement_batches` & `sales_settlement_allocations` (`V64:67-104`):** `uq_settlement_batches_shop_channel_ref (shop_id, source_channel, payout_reference)`, `uq_settlement_allocation_batch_entry (settlement_batch_id, sales_entry_id)`.

### B. Existing Endpoints
- `OwnerSalesLedgerController` (`/api/owner/sales-ledger`, `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")`, uses `ShopAccessValidator.getValidShopForOwner`):
  - `GET /sales`, `GET /sales/{id}`, `GET /summary`, `GET /channels`, `GET /settlements`, `GET /settlements/{id}`, `POST /reconcile-orders`.
- `OwnerPosController` (`/api/owner/pos`, uses `ShopAccessValidator.getValidShopForOwner`):
  - `POST /sales`, `GET /sales`, `GET /sales/{id}`, `POST /sales/{id}/collections`, `POST /sales/{id}/cancel`, `POST /sales/{id}/refund`, `POST /sales/{id}/correct`.

---

## 4. Reusable Services and Components

- **`ShopAccessValidator.getValidShopForOwner(ownerId)`** (`ShopAccessValidator.java:48-87`): Enforces tenant isolation, non-suspended shop, active unexpired subscription, and `ShopStatus.ACTIVE`.
- **`OperatingHoursService.resolveZoneId(shop.getTimezone())`** (`OwnerDailyDashboardService.java:62`): Resolves shop timezone with safe fallback for converting imported local sale dates to UTC `TIMESTAMPTZ`.
- **`SalesLedgerService.recomputeProjections(entry)`** (`SalesLedgerService.java:259-316`): Reusable for `netRevenue`, `refundAmount`, `actualSettlementAmount` (and `expectedSettlementAmount` once `sourceOrder == null` / collection method semantics are clarified).
- **`SalesEntryRepository`**: Already exposes `findByShopIdAndSourceChannelAndExternalReference(shopId, sourceChannel, externalReference)` (`line 19`) and `findByShopIdAndIdempotencyKey(shopId, idempotencyKey)` (`line 21`).
- **`SalesSettlementService`**: Can already link any `SalesEntry` (including external imports) to `SalesSettlementBatch` via `allocateToSale()` (`lines 63-105`), provided `expectedSettlementAmount > 0`.
- **Frontend patterns**: `apiClient` `FormData` upload handling (`frontend_v2/lib/api/client.ts:101, 212-227`) and `sales-ledger` / `pos` UI components under `frontend_v2/app/dashboard/owner/sales-ledger/`.

---

## 5. External Import Feasibility

**CSV-first manual import is feasible and sufficient for M5.**
- **Why CSV over XLSX for initial release:** CSV is universally exported by Zomato, Swiggy, and spreadsheet tools, avoids Apache POI memory/XML-bomb complexity (XXE/zip-bomb risks), streams cleanly with bounded memory, and requires only a lightweight parser (e.g., Apache Commons CSV) or strict RFC-4180 parser.
- **No live Zomato/Swiggy APIs needed:** Both platforms have partner-gated APIs; CSV export/upload delivers immediate value without external credentials or webhook dependencies.

---

## 6. Proposed CSV Workflow (Target Architecture)

1. **Channel Selection:** Owner selects target `sourceChannel` (e.g. `ZOMATO`, `SWIGGY`, `WHATSAPP`, `PHONE`, `WALK_IN`, `OTHER`).
2. **Template Download:** Owner downloads a CakeStore standard CSV template (with sample headers and format hints).
3. **Upload & Structural Validation:** Owner uploads CSV (`multipart/form-data`). Backend enforces size limit (e.g. 5 MB), row-count cap (e.g. 2,000 rows), UTF-8 decoding, content validation (non-binary), and header normalization.
4. **Row Validation & Duplicate Detection:** Backend parses rows, resolves shop timezone via `OperatingHoursService.resolveZoneId`, validates decimals/dates/channels, checks intra-file duplicates **and** existing DB `(shop_id, source_channel, external_reference)` collisions, and persists a `PREVIEW` import batch + parsed row staging records.
5. **Preview:** Owner reviews summary counts (`valid`, `duplicate`, `invalid`) and row-level errors/warnings in the UI.
6. **Explicit Confirmation:** Owner clicks Confirm (`POST /confirm` with batch ID and idempotency key). Backend acquires a shop/batch lock, writes valid rows into `sales_entries` (setting `import_batch_id`), optional `sales_entry_items` / `sales_entry_collections`, marks batch `COMPLETED` or `PARTIAL_SUCCESS`, and updates counts.
7. **Import History & Error Report:** Owner views past batches and downloads a formula-injection-safe CSV error report for invalid/skipped rows.

---

## 7. Data Mapping and Financial Correctness Analysis

| Field | Classification | Target Ledger Field & Validation | Notes / Mismatches |
|---|---|---|---|
| `external_reference` | **Required** (for aggregator/external imports) | `SalesEntry.externalReference` (`<= 128` chars) | Essential for `uq_sales_entries_shop_channel_extref` deduplication. |
| `source_channel` | **Required** (batch-level or row-level) | `SalesEntry.sourceChannel` (`<= 32` chars) | Must be whitelisted (e.g. `ZOMATO`, `SWIGGY`, `WHATSAPP`, `PHONE`, `WALK_IN`, `OTHER`). |
| `sale_date` | **Required** | `SalesEntry.saleDate` (`TIMESTAMPTZ`) | Parsed in shop timezone (`OperatingHoursService.resolveZoneId`) -> UTC `Instant`. |
| `gross_amount` | **Required** | `SalesEntry.grossAmount` (`>= 0`, scale 2) | Product gross before discounts. |
| `discount_amount` | Optional (default `0.00`) | `SalesEntry.discountAmount` (`>= 0`) | Subtracted in `netRevenue`. |
| `tax_amount` | Optional (nullable) | `SalesEntry.taxAmount` (`>= 0` or `NULL`) | Preserves M3 unknown-tax (`NULL`) semantics. |
| `delivery_charge` | Optional (default `0.00`) | `SalesEntry.deliveryCharge` (`>= 0`) | Separate from `netRevenue` (`gross - discount - refund`). |
| `platform_fee_amount` | Optional (default `0.00`) | `SalesEntry.platformFeeAmount` (`>= 0`) | Deducted in `expectedSettlementAmount`. |
| `gateway_fee_amount` | Optional (default `0.00`) | `SalesEntry.gatewayFeeAmount` (`>= 0`) | Deducted in `expectedSettlementAmount`. |
| `currency` | Optional / Derived (`INR`) | `SalesEntry.currency` | Must match shop/platform currency (`INR`). |
| `collected_amount` / `payment_method` | **Requires Decision** | `SalesEntry.collectedAmount` & `SalesEntryCollection` | **Mismatch:** `V65` restricts `sales_entry_collections.payment_method` to `CASH | UPI | CARD | OTHER`, whereas `SalesLedgerService.isProviderMethod()` only treats `CARD`/`CARD_POS`/`ONLINE_GATEWAY` as provider-settled! |
| `items` | Optional | `SalesEntryItem` (`ITEM_WISE` vs `QUICK_TOTAL`) | Quick-total (`QUICK_TOTAL`) requires no item rows; item-wise requires `product_name`, `qty > 0`, `unit_price >= 0`. |
| `refund_amount` / `status` | **Requires Decision** | `SalesLedgerAdjustment` (`REFUND`) / `status` | Separate refund rows vs inline refund column must be clarified (Section 12). |

**Critical Formula Alignment (`SalesLedgerService.recomputeProjections`, lines 259–316):**
- `netRevenue = max(0, grossAmount - discountAmount - refundAmount)` (0 if `CANCELLED`/`VOIDED`).
- `expectedSettlementAmount` for `sourceOrder == null` currently computes `max(0, sum(CARD collections) - platformFeeAmount - gatewayFeeAmount)`. For Zomato/Swiggy orders where the aggregator collects from the customer and owes the bakery `gross + tax + delivery - discount - commission - gatewayFee`, **existing `SalesEntryCollection` (`CARD`-only) does NOT model aggregator receivables** unless either a dedicated collection/settlement rule or `ONLINE_GATEWAY`/aggregator handling is defined.

---

## 8. Duplicate Prevention and Batch Idempotency

1. **Tenant + Channel + External Reference:** Leverage `uq_sales_entries_shop_channel_extref (shop_id, source_channel, external_reference) WHERE external_reference IS NOT NULL` (`V64:35-37`).
2. **Intra-file Duplicates:** Detect duplicate `(source_channel, external_reference)` within the uploaded CSV during preview; mark subsequent occurrences as `DUPLICATE_IN_FILE`.
3. **Cross-file / Re-upload Duplicates:** Check `SalesEntryRepository.findByShopIdAndSourceChannelAndExternalReference()` during preview and again under transaction on confirm (catching `DataIntegrityViolationException` per row/savepoint if concurrent).
4. **Confirm & Batch Idempotency:** Each import batch uses a unique `idempotency_key` (`(shop_id, idempotency_key)`), plus `PESSIMISTIC_WRITE` lock on the batch record during `confirm` so concurrent/double-clicks cannot import the same batch twice.
5. **Auditability:** Never delete and re-import confirmed financial rows as a correction mechanism; use `SalesLedgerAdjustment` (`CORRECTION` / `REFUND`) or `VOIDED` status.

---

## 9. Tenant Security and File Safety

- **Shop Resolution:** Always resolve `shop` from `@AuthenticationPrincipal CustomUserDetails` via `ShopAccessValidator.getValidShopForOwner(userDetails.getId())`. Never accept `shopId` from request params/body/CSV.
- **Batch Ownership:** Scope all batch/row/error-report queries by `findByIdAndShopId(batchId, shop.getId())`.
- **File Validation:** Reject empty files, enforce max size (e.g., 5 MB) and max rows (e.g., 2,000), validate UTF-8 text (reject binary/magic-byte executables/archives), and do not trust `Content-Type` or filename extension alone.
- **CSV Formula Injection Prevention:** In generated error-report CSVs and template exports, prefix any cell starting with `=`, `+`, `-`, `@`, `\t`, or `\r` with a single quote (`'`) per OWASP CSV injection guidance.
- **PII & Logging:** Never log raw CSV rows containing customer names/phones or payment references.

---

## 10. Existing Defects and M5 Dependencies

| Finding & Location | Classification | Impact on M5 |
|---|---|---|
| `OwnerSalesLedgerController.getChannels()` (`lines 222-229`) returns only `CAKESTORE_ONLINE`, `CAKESTORE_COD` | **Direct M5 Dependency** | Must be extended (or new channel endpoint added) so imported channels appear in Sales Ledger filter UI. |
| `SalesLedgerService.recomputeProjections()` (`lines 302-310`) only sums `CARD` `SalesEntryCollection`s for `sourceOrder == null` and ignores `REFUND` adjustments | **Direct M5 Dependency** | Affects `expectedSettlementAmount` for imported aggregator/external sales and manual refunds. |
| `SalesEntryCollection` DB `CHECK` (`V65:40`) allows only `CASH | UPI | CARD | OTHER` | **Direct M5 Dependency** | Blocks recording `ONLINE_GATEWAY` or `AGGREGATOR` collections on imported sales unless mapped or migrated. |
| `SalesLedgerService.voidManualPosSale()` (`lines 545-547`) skips `recomputeProjections()`; `OwnerDailyDashboardService` (`lines 275-290`) sums collections without filtering `VOIDED`/`CANCELLED` entries | **Existing Unrelated Defect** (fixable in parallel/hardening) | Can overstate `expectedSettlementAmount` / daily collections for voided non-order sales. |
| `OwnerSalesLedgerController.getSalesEntryDetail()` (`lines 97-115`) returns empty `collections` when `sourceOrder == null` | **M5 Dependency** (UI detail modal) | Imported sales with collections won't display collection breakdown in Sales Ledger detail modal until fixed. |
| `SalesLedgerService.reconcileOrder()` price adjustments & `CORRECTION_REVERSAL` ordering | **Existing Unrelated Defect** | Does not block CSV external imports (`sourceOrder == null`). |
| `AnalyticsService` excludes `SalesEntry` rows | **Deferred / Separate Scope** | `OwnerDailyDashboardService` already includes all `SalesEntry` rows; `AnalyticsService` alignment can follow separately. |
| Inventory / stock deduction on imported sales | **Deferred to M6** | Out of M5 scope unless explicitly requested. |

---

## 11. Proposed Phased Implementation Plan (Not Yet Authorized)

- **M5.1 (Current):** Architecture & requirements audit.
- **M5.2 — Import Domain & Batch Persistence:**
  - Migration `V66__external_sales_import_batches.sql`: `sales_import_batches` (`shop_id`, `source_channel`, `file_name`, `status` [`PREVIEW`, `CONFIRMING`, `COMPLETED`, `PARTIAL_SUCCESS`, `FAILED`], `total_rows`, `valid_rows`, `duplicate_rows`, `invalid_rows`, `imported_rows`, `idempotency_key`, `created_by_user_id`, timestamps), `sales_import_rows` (staged parsed payload, validation status, error message, linked `sales_entry_id`), and FK `sales_entries.import_batch_id -> sales_import_batches(id)`.
  - Entities & repositories (`SalesImportBatch`, `SalesImportRow`, repositories).
- **M5.3 — CSV Parsing, Validation, Preview & Duplicate Detection:**
  - Add `org.apache.commons:commons-csv` to `pom.xml`.
  - `ExternalSalesCsvParser`, `ExternalSalesImportService.previewImport(...)`, template download endpoint, `ShopAccessValidator` gating.
- **M5.4 — Confirmed Import & Unified Ledger Integration:**
  - `ExternalSalesImportService.confirmImport(...)` with `PESSIMISTIC_WRITE` on batch, per-row `SalesEntry` (+ optional `SalesEntryItem` / `SalesEntryCollection`) creation, `recomputeProjections()`, and `uq_sales_entries_shop_channel_extref` enforcement.
- **M5.5 — Import History, Error Reporting & Owner UI:**
  - Endpoints for batch list, batch detail, and formula-safe CSV error report download.
  - Frontend `/dashboard/owner/sales-ledger/import` (or modal/tab in `sales-ledger/page.tsx`) with channel selector, template download, upload, preview table, confirm action, history table, and error CSV download.
- **M5.6 — Integration Testing & Full Regression:**
  - Backend Testcontainers integration tests (duplicate detection, concurrency, tenant isolation, formula-injection sanitization, financial totals in `OwnerDailyDashboardService`) + frontend Vitest & Playwright E2E.
- **Future M5.x / M7 (Out of Initial Scope):** Live Zomato/Swiggy API/webhook connectors.

---

## 12. Business Decisions Requiring Owner Clarification

1. **Initial Platforms:** Which channels should launch first—aggregator-focused (`ZOMATO`, `SWIGGY`, `OTHER`) or all non-CakeStore channels (`ZOMATO`, `SWIGGY`, `WHATSAPP`, `PHONE`, `WALK_IN`, `OTHER`)? *(Recommendation: support all 6 in `source_channel` whitelist with a standard CakeStore CSV template first.)*
2. **Column Mapping:** Fixed CakeStore CSV template only in M5, or interactive user column-mapping / platform-specific presets (Zomato/Swiggy raw export headers)? *(Recommendation: fixed CakeStore template in M5.3, presets in a follow-up.)*
3. **Existing `external_reference` Behavior:** Skip duplicate rows during import (default safe behavior), or fail the entire batch? *(Recommendation: skip duplicates in preview & confirm, reporting them clearly in batch summary.)*
4. **Post-Import Corrections:** Should owners correct imported sales via `SalesLedgerAdjustment` (`CORRECTION`/`REFUND`), or are imported sales immutable once confirmed? *(Recommendation: allow `CORRECTION`/`REFUND`/`VOID` adjustments only, never delete.)*
5. **Historical Date Window:** Should imports allow arbitrary past dates (e.g., last 12–24 months) or enforce a cutoff?
6. **Aggregator Collection & Receivable Semantics:** For Zomato/Swiggy prepaid orders where the aggregator collects from the customer and settles net of commission to the bakery, should M5 record `collectedAmount = 0` until payout allocation, or record `collectedAmount = customerPayable` with a provider collection method (`ONLINE_GATEWAY` / `AGGREGATOR`) so `expectedSettlementAmount` reflects aggregator receivables? *(Requires `V65` `payment_method` check update if stored in `sales_entry_collections`.)*
7. **Payout Statement Imports:** Should `SalesSettlementBatch` creation/allocation UI or payout CSV import be included in M5 or deferred? *(Recommendation: defer payout CSV import to a dedicated M5.x/M6 stage.)*
8. **Subsequent Refund Imports:** If a refund for a previously imported `external_reference` appears in a later CSV, should M5 support appending a `REFUND` `SalesLedgerAdjustment` or flag it as a duplicate for manual adjustment?

---

## 13. Risks and Rejected Alternatives

- **Rejected — Creating synthetic `orders` rows for external sales:** Pollutes customer order fulfillment queues, notifications, and `OrderPaymentTransaction` invariants.
- **Rejected — Separate external-sales ledger table:** Fragments `OwnerDailyDashboardService` and settlement reporting.
- **Rejected — Deleting and re-importing rows on error:** Violates financial auditability and breaks `sales_settlement_allocations` foreign keys.
- **Key Risks:** Aggregator settlement/collection semantic mismatch (Decision #6), unindexed/large CSV memory spikes (mitigated via 5 MB / 2,000-row limits + streaming parser), and `OwnerDailyDashboardService` N+1/full-scan latency as imported row volume grows.

---

## 14. Exact Files Likely to Change in Future Stages (Not Modified Now)

- **M5.2:** `backend/src/main/resources/db/migration/V66__external_sales_import_batches.sql` (new), `modules/salesledger/SalesImportBatch.java` (new), `SalesImportRow.java` (new), repositories (new).
- **M5.3–M5.5 Backend:** `backend/pom.xml` (`commons-csv`), `ExternalSalesCsvParser.java` (new), `ExternalSalesImportService.java` (new), `OwnerExternalSalesImportController.java` (new), `OwnerSalesLedgerController.java` (`getChannels`, `getSalesEntryDetail` collections fix), `SalesLedgerService.java` (projection/channel helper reuse).
- **M5.5 Frontend:** `frontend_v2/lib/api/salesLedger.ts` (or `externalImports.ts`), `frontend_v2/types/salesLedger.ts`, `frontend_v2/app/dashboard/owner/sales-ledger/page.tsx`, new import/preview/history components under `frontend_v2/components/owner/sales-ledger/`.
- **M5.6 Tests:** Backend integration tests under `backend/src/test/java/com/cakeplatform/api/modules/salesledger/`, frontend Vitest + Playwright specs.

---

## 15. Test and Acceptance Criteria (For Future M5 Implementation)

- Backend Testcontainers tests verifying: CSV parsing & malformed row rejection, intra-file & DB `(shop_id, source_channel, external_reference)` deduplication, concurrent confirm idempotency, tenant isolation (`403`/`404` across owners), formula-injection escaping on error CSV download, and `OwnerDailyDashboardService` totals reflecting imported sales without double counting.
- Frontend Vitest + Playwright E2E verifying: template download, preview counts, confirmation, history view, and error CSV download.

---

## 16. Final Recommendation

**BLOCKED — ADDITIONAL DECISIONS REQUIRED**

The repository architecture is **technically ready** for M5.2 planning on top of `sales_entries`, `SalesLedgerService`, and `ShopAccessValidator`, **but implementation planning must not lock schemas or financial formulas until the owner resolves the 8 business decisions in Section 12** (especially Decision #6 on aggregator `collectedAmount` vs `expectedSettlementAmount` and `sales_entry_collections.payment_method` semantics).
