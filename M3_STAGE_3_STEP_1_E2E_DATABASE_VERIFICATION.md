# CakeStore — M3 Stage 3 Step 1: Isolated E2E PostgreSQL Verification Report

**Mode:** Authorized `docker start cake-platform-db` + Strictly Read-Only SQL Verification  
**Isolation Status:** **ESTABLISHED** (existing local `cake-platform-db` container on port `5434`, database `cake_platform_e2e`)  
**UAT Execution Readiness:** **Pending V66–V68 Migrations & Synthetic Financial Ledger Data** (currently at Flyway V65 with 0 `sales_entries` / collections / settlements)

---

## 1. Pre-Start Container Configuration

Inspected existing container `cake-platform-db` prior to startup (credentials excluded):
- **Container ID:** `be4ceebf1847043a740b608efaba24d92e5dab042eabb2e3d0c44af61923ca32`
- **Name:** `/cake-platform-db`
- **Image:** `postgres:16-alpine`
- **Pre-start status:** `exited`
- **Volume mount:** `cakesaas1_cake-db-data` (`/var/lib/docker/volumes/cakesaas1_cake-db-data/_data`) → `/var/lib/postgresql/data` (`rw`)
- **Port binding:** `5432/tcp` → host port `5434`
- **Init env (non-secret):** `POSTGRES_USER=postgres`, `POSTGRES_DB=cake_platform`, `PGDATA=/var/lib/postgresql/data`
- **Port 5434 availability:** No active listener prior to start.

Confirmed as the existing container (not recreated).

---

## 2. PostgreSQL Startup Result

- Executed: `docker start cake-platform-db` (no `docker compose up`, no other containers started).
- Readiness check: `docker exec cake-platform-db pg_isready -U postgres` → `/var/run/postgresql:5432 - accepting connections`.
- Health status: `Up 42 seconds (healthy)`.

---

## 3. Verified Database Identity

Read-only query against `cake_platform_e2e`:
- **`current_database()`:** `cake_platform_e2e` (confirmed NOT `cake_platform`)
- **`current_user`:** `postgres`
- **`inet_server_addr()` / `inet_server_port()`:** Empty (expected for local Unix-socket `docker exec ... psql` connection inside container; host TCP port mapping is `0.0.0.0:5434->5432/tcp`, `[::]:5434->5432/tcp`)
- **PostgreSQL version:** `PostgreSQL 16.15 on x86_64-pc-linux-musl, compiled by gcc (Alpine 15.2.0) 15.2.0, 64-bit`

---

## 4. Flyway Migration History (Read-Only)

- **Latest applied version:** **`65`** (`manual pos domain foundation`, `success = t`, installed `2026-12-18 18:05:14.265553`)
- **Failed migration count:** `0`
- **V66, V67, V68 applied?** **NO** (`0 rows` in `flyway_schema_history` for versions `66`, `67`, `68`)
- **Pending migration files on disk:**
  - `V66__external_sales_import_foundation.sql`
  - `V67__financial_reconciliation_separation.sql`
  - `V68__settlement_allocation_and_fee_attribution.sql`

*(No Flyway migrate, validate, repair, or clean commands were executed.)*

---

## 5. Financial Table & Column Verification

**Existing tables (`9/9` checked present):**
- `flyway_schema_history`, `users`, `shops`, `orders`, `sales_entries`, `sales_entry_collections`, `sales_settlement_batches`, `sales_settlement_allocations`, `sales_ledger_adjustments`.

**Foreign keys on `sales_settlement_allocations` (`3/3` present):**
- `sales_settlement_allocations_sales_entry_id_fkey`: `FOREIGN KEY (sales_entry_id) REFERENCES sales_entries(id)`
- `sales_settlement_allocations_settlement_batch_id_fkey`: `FOREIGN KEY (settlement_batch_id) REFERENCES sales_settlement_batches(id)`
- `sales_settlement_allocations_shop_id_fkey`: `FOREIGN KEY (shop_id) REFERENCES shops(id)`

**Columns present vs. missing (because V66–V68 are not yet applied):**
- **`sales_entries` present:** `expected_settlement_amount` (`numeric`, NOT NULL), `actual_settlement_amount` (`numeric`, NOT NULL).
- **`sales_entries` missing (added in V67/V68):** `bakery_direct_collected`, `aggregator_collected`, `card_acquirer_collected`, `expected_aggregator_settlement`, `expected_card_acquirer_settlement`, `aggregator_platform_fee_amount`, `aggregator_gateway_fee_amount`, `card_acquirer_fee_amount`, `fee_attribution_status`.
- **`sales_entry_collections` missing (added in V66):** `collection_source`.
- **`sales_settlement_allocations` present (`6` columns):** `id`, `shop_id`, `settlement_batch_id`, `sales_entry_id`, `allocated_amount`, `created_at` (missing `settlement_category` and `idempotency_key` added in V68).

---

## 6. UAT Data Availability (Aggregate Counts Only — No PII)

| Table / Subset | Row Count |
| :--- | ---: |
| `users` | `254` |
| `users` (`role = 'SHOP_OWNER'`) | `6` |
| `users` (`%@e2e.cakestore.test` synthetic) | `19` |
| `shops` | `6` |
| `orders` | `145` |
| `sales_entries` | **`0`** |
| `sales_entry_collections` | **`0`** |
| `sales_settlement_batches` | **`0`** |
| `sales_settlement_allocations` | **`0`** |
| `sales_ledger_adjustments` | **`0`** |

- Classification breakdown queries (`collection_source`, `fee_attribution_status`, `settlement_category`) could not execute because V66–V68 have not yet been applied.
- **Data gap:** Synthetic owner/shop accounts and orders exist, but **zero financial ledger, collection, settlement, or adjustment records** currently exist in `cake_platform_e2e`.

---

## 7. Isolation Assessment

- Active database verified as `cake_platform_e2e` (distinct from `cake_platform`).
- Running inside the existing local `cake-platform-db` container bound to host port `5434`.
- No production database target involved.
- **Isolation verdict:** **ESTABLISHED / SAFE**.

---

## 8. Final Container States

| Container | Status |
| :--- | :--- |
| `cake-platform-db` | `Up 42 seconds (healthy)` (`0.0.0.0:5434->5432/tcp`) |
| `cake-platform-redis` | `Exited (255)` *(untouched)* |
| `cake-platform-api` | `Exited (1)` *(untouched)* |
| `jenkins` | `Exited (255)` *(untouched)* |
| `chemistry_coaching_db` | `Exited (0)` *(untouched)* |
| `hms-postgres` | `Exited (0)` *(untouched)* |
| `peaceful_cartwright` | `Exited (1)` *(untouched)* |

Backend and frontend processes remain stopped.

---

## 9. Blockers

1. **Pending migrations (V66–V68):** `cake_platform_e2e` is currently at Flyway V65. Stage 1–2.2 backend code requires V66, V67, and V68 (which will run automatically when the `e2e` backend starts with `flyway.enabled: true`, once authorized).
2. **No financial ledger UAT data:** `sales_entries`, `sales_entry_collections`, `sales_settlement_batches`, `sales_settlement_allocations`, and `sales_ledger_adjustments` are all empty (`0` rows). Realistic Stage 3 Owner Dashboard UAT will require synthetic financial test data seeded after V66–V68 are applied.

---

## 10. Recommendation for Next Step (Upon Approval)

1. Authorize starting the backend with `--spring.profiles.active=e2e` on port `8082` targeting `jdbc:postgresql://localhost:5434/cake_platform_e2e` so Flyway applies pending migrations **V66, V67, and V68** to `cake_platform_e2e` only (confirming `E2eDatabaseGuard` passes and `/actuator/info` reports `e2e.database = cake_platform_e2e` and `e2e.isolated = true`).
2. After V66–V68 succeed, seed synthetic Stage 3 financial ledger records (direct cash/UPI/card, aggregator Zomato/Swiggy, settlement deductions/recoveries, `UNKNOWN_LEGACY` fee entries, and payout-date allocations) exclusively in `cake_platform_e2e` for Owner Dashboard UAT.
3. Start the standalone frontend on port `3100` targeting `http://localhost:8082` and execute live dashboard UAT.
