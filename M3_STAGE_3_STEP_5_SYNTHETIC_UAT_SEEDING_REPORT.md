# CakeStore — M3 Stage 3 Step 5: Synthetic Financial UAT Seeding Report

**Final Status:** **`SUCCESS — SYNTHETIC UAT DATA SEEDED AND VERIFIED`**  
**Target Database:** `cake_platform_e2e` (`localhost:5434`, Flyway **V68**)  
**Dataset Seeded:** **S1, S2, S3, S4, S6, S7, S8** (**S5 explicitly omitted**)  
**Manifest:** [M3_STAGE_3_STEP_5_UAT_SEED_MANIFEST.md](file:///d:/PROJECTS/CAKE%20SAAs1/M3_STAGE_3_STEP_5_UAT_SEED_MANIFEST.md)

---

## 1. Pre-Seeding Safety Checks (All Passed)

- `current_database() = cake_platform_e2e`, `current_user = postgres`.
- Flyway latest version: **`68`** (`success = t`), `failed_migrations = 0`.
- Backend `/actuator/info`: `{"e2e":{"database":"cake_platform_e2e","isolated":true,"profileActive":true}}`; `/actuator/health`: **`UP`**.
- Pre-seed counts: `users = 254`, `shops = 6`, `orders = 145`, `orders_shop1 = 145`, `sales_entries = 0`, `uat_m3_users = 0`, `uat_m3_shops = 0`.
- Protected IDs verified: users `1, 2, 5, 52, 87, 88, 89`; shops `1–6`; synthetic plan `id = 3` (`E2E Synthetic Plan`, `₹999.00`, `365` days, `ACTIVE`).

---

## 2. Created Synthetic Identities & IDs

- **Shop A:** `UAT-M3-Shop-A` (`shop_id = 7`, `owner_id = 255`, `uat-m3-owner-a@e2e.cakestore.test`, `subscription_id = 22`, `ACTIVE`, `Asia/Kolkata`).
- **Shop B:** `UAT-M3-Shop-B` (`shop_id = 8`, `owner_id = 256`, `uat-m3-owner-b@e2e.cakestore.test`, `subscription_id = 23`, `ACTIVE`, `Asia/Kolkata`).
- **Post-seed totals:** `users = 256`, `shops = 8`, `orders = 145` (unchanged), `orders_shop1 = 145` (unchanged), `sales_entries = 7`, `sales_entry_collections = 9`, `sales_ledger_adjustments = 3`, `sales_settlement_batches = 5`, `sales_settlement_allocations = 5`.
- **Passwords & JWTs:** Fresh synthetic BCrypt (`$2a$10$...`) hash generated in scratch memory, never printed; temporary scratch credential/SQL files deleted immediately after API verification.

---

## 3. Seeded Scenarios & Settlement Allocations

- **S1** (`sales_entry_id = 1`, Shop A): `WALK_IN`, `CASH ₹400` + `UPI ₹600` + `CARD ₹500`, card fee `₹20`, `CARD_ACQUIRER` payout `₹480` on `Dec 12` (`batch = 1`, `alloc = 1`).
- **S2** (`sales_entry_id = 2`, Shop A): `ZOMATO ₹1,000`, `EXPLICIT`, fees `₹150 + ₹30`, `SETTLEMENT_DEDUCTION ₹100`, `SETTLEMENT_RECOVERY ₹40`, `REFUND ₹200` (`BAKERY_DIRECT`/`OWNER`/`UPI`). Expected `AGGREGATOR = ₹760`. Payouts: `₹500` on `Dec 12` (`batch = 2`, `alloc = 2`) + `₹260` on `Dec 13` (`batch = 3`, `alloc = 3`) = **`₹760` exact**.
- **S3** (`sales_entry_id = 3`, Shop A): `SWIGGY ₹800`, fee `₹80`, `AGGREGATOR` payout `₹720` on `Dec 13` (`batch = 4`, `alloc = 4`).
- **S4** (`sales_entry_id = 4`, Shop A): `UNKNOWN_LEGACY ₹600`, unresolved fees `₹60 + ₹15`, **0 allocations**.
- **S5:** **OMITTED** (`0` orders, `0` `order_payment_transactions`).
- **S6** (`sales_entry_id = 5`, Shop A): `WALK_IN`, `CASH ₹250`, `2026-12-10T18:45:00Z` (`2026-12-11 00:15 IST`).
- **S7** (`sales_entry_id = 6`, Shop B): `UNKNOWN_LEGACY ₹9,999`, unresolved fee `₹99`, **0 allocations**.
- **S8** (`sales_entry_id = 7`, Shop B): `SWIGGY ₹500`, fee `₹50`, `AGGREGATOR` payout `₹450` on `Dec 12` (`batch = 5`, `alloc = 5`).

*(Deviation / note: Because `OwnerSalesLedgerController` does not expose `POST /settlements` or `POST /settlements/allocate` REST endpoints, the dataset was seeded via a single `BEGIN; ... COMMIT;` transactional SQL script guarded by `current_database() = 'cake_platform_e2e'`, honoring every PostgreSQL CHECK/FK constraint and approved financial rule.)*

---

## 4. Actual Live API Verification (`GET /api/owner/dashboard/daily`)

Authenticated both owners via `POST http://localhost:8082/api/auth/login` (no credentials/JWTs logged):

### Shop A (`UAT-M3-Shop-A`) — 100% Match with Step 4F

| Window | `bd` / `cardSub` | `agg` / `unk` | `totCol` | `expAgg` / `expCard` / `exp` | `actAgg` / `actCard` / `act` | `out*` | `ov*` | `legCnt` |
| :--- | :--- | :--- | ---: | :--- | :--- | :--- | :--- | ---: |
| **`Dec 10`** | `0 / 0` | `0 / 0` | `0` | `1480.00 / 480.00 / 1960.00` | `0 / 0 / 0` | `0 / 0 / 0` | `0 / 0 / 0` | **`1`** |
| **`Dec 11`** | `1750.00 / 500.00` | `1800.00 / 600.00` | `4150.00` | `0 / 0 / 0` | `0 / 0 / 0` | `0 / 0 / 0` | `0 / 0 / 0` | `0` |
| **`Dec 12`** | `0 / 0` | `0 / 0` | `0` | `0 / 0 / 0` | `500.00 / 480.00 / 980.00` | `0 / 0 / 0` | **`0 / 0 / 0`** | `0` |
| **`Dec 13`** | `0 / 0` | `0 / 0` | `0` | `0 / 0 / 0` | `980.00 / 0 / 980.00` | `0 / 0 / 0` | **`0 / 0 / 0`** | `0` |
| **`Dec 10–13`** | `1750.00 / 500.00` | `1800.00 / 600.00` | `4150.00` | `1480.00 / 480.00 / 1960.00` | `1480.00 / 480.00 / 1960.00` | `0 / 0 / 0` | `0 / 0 / 0` | **`1`** |

- `totalCustomerRefunds = 200.00` on `Dec 10` and `Dec 10–13` (`netRevenue = 3700.00` on `Dec 10`, `3950.00` on `Dec 10–13`). Does **not** reduce `expectedAggregatorSettlement` (`1480.00`).
- **S6 timezone boundary verified:** `active=4` on `Dec 10`, `active=1` (`250.00`) on `Dec 11`.

### Shop B (`UAT-M3-Shop-B`) — 100% Match & Tenant Isolated

| Window | `agg` / `unk` | `totCol` | `expAgg` / `exp` | `actAgg` / `act` | `out*` / `ov*` | `legCnt` |
| :--- | :--- | ---: | :--- | :--- | :--- | ---: |
| **`Dec 10`** | `0 / 0` | `0` | `450.00 / 450.00` | `0 / 0` | `0 / 0` | **`1`** |
| **`Dec 11`** | `500.00 / 9999.00` | `10499.00` | `0 / 0` | `0 / 0` | `0 / 0` | `0` |
| **`Dec 12`** | `0 / 0` | `0` | `0 / 0` | `450.00 / 450.00` | `0 / 0` | `0` |
| **`Dec 13`** | `0 / 0` | `0` | `0 / 0` | `0 / 0` | `0 / 0` | `0` |
| **`Dec 10–13`** | `500.00 / 9999.00` | `10499.00` | `450.00 / 450.00` | `450.00 / 450.00` | `0 / 0` | **`1`** |

- **Zero cross-tenant leakage** between Shop A and Shop B.

---

## 5. Safety Confirmation

- Zero production or `hms-postgres` (`5432`) access.
- Zero Flyway migrations, DDL, schema changes, or immutable transaction modifications.
- Zero source/test modifications, deployments, commits, pushes, or merges.
- Exact cleanup IDs preserved in [M3_STAGE_3_STEP_5_UAT_SEED_MANIFEST.md](file:///d:/PROJECTS/CAKE%20SAAs1/M3_STAGE_3_STEP_5_UAT_SEED_MANIFEST.md).

Stopping here and awaiting further authorization before live browser UAT, cleanup, or deployment.
