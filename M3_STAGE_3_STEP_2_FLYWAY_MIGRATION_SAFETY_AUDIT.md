# CakeStore — M3 Stage 3 Step 2: Flyway V66–V68 Migration Safety Audit

**Mode:** Strictly Read-Only Inspection  
**Target Database:** `cake_platform_e2e` on `localhost:5434` (currently at Flyway **V65**, `0` failed migrations)  
**Final Verdict:** **`SAFE TO AUTHORIZE`**

---

## 1. Migration Dependency & Execution Order

Pending migrations on disk execute sequentially after V65:
1. [V66__external_sales_import_foundation.sql](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V66__external_sales_import_foundation.sql) (261 lines)
2. [V67__financial_reconciliation_separation.sql](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V67__financial_reconciliation_separation.sql) (59 lines) — depends on V66 (`sales_entry_collections.collection_source`)
3. [V68__settlement_allocation_and_fee_attribution.sql](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V68__settlement_allocation_and_fee_attribution.sql) (54 lines) — depends on V67 (`sales_entries.aggregator_collected`, `card_acquirer_collected`)

All three files are clean, ordered, and contain **zero** `DROP`, `DELETE`, or `TRUNCATE` statements.

---

## 2. Per-Migration Risk Assessment

### V66 — `external_sales_import_foundation`
- **Purpose:** External sales import batches/rows, `collection_source` separation, refund attribution metadata, and external order fulfillment tracking.
- **Schema changes:**
  - `CREATE TABLE`: `sales_import_batches`, `sales_import_rows`, `external_order_fulfillments` (verified none of the 3 currently exist in `cake_platform_e2e`).
  - `ALTER TABLE sales_entries`: adds `imported_at TIMESTAMPTZ`, `uq_sales_entries_id_shop_id`, composite FK `fk_sales_entries_import_batch_shop (import_batch_id, shop_id) -> sales_import_batches(id, shop_id) ON DELETE RESTRICT`, `chk_sales_entries_source_channel`, partial index `idx_sales_entries_import_batch`.
  - `ALTER TABLE sales_entry_collections`: adds `collection_source VARCHAR(32)` (`NOT NULL` after backfill), `settlement_provider VARCHAR(32)`, `chk_sec_collection_source`, composite FK `fk_sec_entry_shop` (`ON DELETE CASCADE`).
  - `ALTER TABLE sales_ledger_adjustments`: adds `refund_responsibility`, `issued_by`, `refund_payment_method`, `refunded_at`, `external_refund_reference`, `is_goodwill_override NOT NULL DEFAULT FALSE`, `uq_sales_adjustments_id_shop_id`, CHECK constraints (`chk_sla_refund_required_metadata` is **`NOT VALID`**, preserving any historical `LEGACY_UNKNOWN` + `NULL refunded_at` rows), composite FK `fk_sla_entry_shop`, unique partial index `uq_sales_adj_shop_ext_refund`.
- **Data changes (backfills):**
  - `UPDATE sales_entry_collections` (non-fabricating `BAKERY_DIRECT` / `ONLINE_GATEWAY` / `UNKNOWN_LEGACY` classification).
  - `UPDATE sales_ledger_adjustments` (backfills missing refund metadata as `LEGACY_UNKNOWN`, preserves `NULL refunded_at`).
  - In `cake_platform_e2e`, both tables have **`0` rows**, so both UPDATEs touch 0 rows.
- **Destructive-operation risk:** **None.**
- **Compatibility / lock risk:** **Minimal.** No collisions with existing V65 columns/constraints; existing `users` (`254`), `shops` (`6`), and `orders` (`145`) are untouched (only referenced by FKs).
- **Recommendation:** **Safe to apply.**

### V67 — `financial_reconciliation_separation`
- **Purpose:** Separated collection and expected-settlement projection columns on `sales_entries`, plus `settlement_category`/`settlement_provider` metadata on `sales_ledger_adjustments`.
- **Schema changes:**
  - `ALTER TABLE sales_entries`: adds `bakery_direct_collected`, `aggregator_collected`, `card_acquirer_collected`, `expected_aggregator_settlement`, `expected_card_acquirer_settlement` (all `NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (>= 0)`).
  - `ALTER TABLE sales_ledger_adjustments`: adds `settlement_category`, `settlement_provider`, `chk_sla_settlement_category`, `chk_sla_settlement_adj_metadata`.
- **Data changes (backfill):** 1 `UPDATE sales_entries` aggregating explicit `sales_entry_collections.collection_source` for `source_order_id IS NULL` (touches **`0` rows** in `cake_platform_e2e`).
- **Destructive-operation risk:** **None.**
- **Compatibility / lock risk:** **Minimal.** Non-fabricating; zero collisions with V65/V66.
- **Recommendation:** **Safe to apply.**

### V68 — `settlement_allocation_and_fee_attribution`
- **Purpose:** Category-aware settlement allocation tracking, allocation idempotency, and explicit fee attribution on `sales_entries`.
- **Schema changes:**
  - `ALTER TABLE sales_settlement_batches`: adds `settlement_category VARCHAR(32)` + `chk_ssb_settlement_category` (allows `NULL`, `AGGREGATOR`, `CARD_ACQUIRER`, `NATIVE_GATEWAY`, `LEGACY_UNSPECIFIED`).
  - `ALTER TABLE sales_settlement_allocations`: adds `settlement_category VARCHAR(32)`, `idempotency_key VARCHAR(128)`, `chk_ssa_settlement_category`, unique partial index `uq_ssa_shop_idem`.
  - `ALTER TABLE sales_entries`: adds `aggregator_platform_fee_amount`, `aggregator_gateway_fee_amount`, `card_acquirer_fee_amount` (all `NOT NULL DEFAULT 0.00 CHECK (>= 0)`), `fee_attribution_status VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN_LEGACY' CHECK (IN ('EXPLICIT', 'UNKNOWN_LEGACY'))`.
- **Data changes (backfill):** 3 `UPDATE sales_entries` statements setting `EXPLICIT` only for zero-fee or unambiguously single-category rows; mixed/unclassified rows remain `UNKNOWN_LEGACY` (touches **`0` rows** in `cake_platform_e2e`).
- **Destructive-operation risk:** **None.**
- **Compatibility / lock risk:** **Minimal.** Zero collisions with V65–V67.
- **Recommendation:** **Safe to apply.**

---

## 3. Current V65 Schema Compatibility (Read-Only Check)

Verified directly in `cake_platform_e2e`:
- `sales_import_batches`, `sales_import_rows`, `external_order_fulfillments`: **0 of 3 exist** (no collision).
- `sales_entries` (`27` columns), `sales_entry_collections` (`10` columns), `sales_ledger_adjustments` (`10` columns), `sales_settlement_batches` (`14` columns), `sales_settlement_allocations` (`6` columns): all referenced columns (`shop_id`, `source_channel`, `source_order_id`, `import_batch_id`, `status`, `platform_fee_amount`, `gateway_fee_amount`, `payment_method`, `amount`, `adjustment_type`, `reason`) **exist**; none of the new V66–V68 column or constraint names exist yet.
- Existing financial ledger row counts remain `0` across all 5 tables (`sales_entries`, `sales_entry_collections`, `sales_settlement_batches`, `sales_settlement_allocations`, `sales_ledger_adjustments`).
- Existing `users`, `shops`, and `orders` rows are **not** modified by any statement in V66–V68.

---

## 4. Application Compatibility & `E2eDatabaseGuard`

Inspected [application-e2e.yml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-e2e.yml) and [E2eDatabaseGuard.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/config/E2eDatabaseGuard.java):
- **Fail-closed guard:** `E2eDatabaseGuard` (`@Profile("e2e")`) checks:
  1. Active Spring profiles include `e2e`.
  2. `spring.datasource.url` parses specifically to `cake_platform_e2e`.
  3. Live SQL `SELECT current_database()` returns `cake_platform_e2e`.
- **Flyway safety wrapper:** `@Primary FlywayMigrationStrategy` runs `verifyIsolatedE2eDatabase(environment, dataSource)` **before** calling `flyway.migrate()`.
- **External isolation:** `application-e2e.yml` binds port `8082`, clears `razorpay.*`, `mail.resend.api-key`, and `twilio.*`, sets `app.rate-limit.enabled: false`, `app.demo-data.enabled: false`, and `app.cors.allowed-origins: http://localhost:3100`.
- **Actuator identity:** Exposes `/actuator/info` with `e2e.profileActive=true`, `e2e.database=cake_platform_e2e`, `e2e.isolated=true`.
- **Note for next step:** Provide `E2E_DB_PASSWORD` explicitly when launching the `e2e` backend (do not rely on `backend/.env` or default profile).

---

## 5. Final Verdict

**`SAFE TO AUTHORIZE`**

V66, V67, and V68 are strictly additive/non-fabricating, have zero destructive DDL, zero collisions with the live V65 schema, touch zero rows in `users`/`shops`/`orders` (and zero existing financial ledger rows in `cake_platform_e2e`), and are gated fail-closed by `E2eDatabaseGuard` against `cake_platform_e2e` only.

*(No migrations were executed, and the backend was not started.)*
