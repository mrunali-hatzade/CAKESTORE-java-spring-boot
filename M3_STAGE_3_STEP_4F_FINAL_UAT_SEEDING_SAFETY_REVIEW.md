# CakeStore — M3 Stage 3 Step 4F: Final Synthetic UAT Seeding Safety Review

**Mode:** Strictly Read-Only (zero DB writes, zero DDL, zero Flyway, zero service starts/stops, zero source edits)  
**Target Database:** `cake_platform_e2e` (Flyway **V68**)  
**Final Verdict:** **`SAFE TO AUTHORIZE SEEDING`** *(with recommended omission of S5 for 100% clean teardown; if S5 is retained, verdict becomes **`SAFE WITH PERMANENT SYNTHETIC RECORDS`**)*

---

## 1. PostgreSQL Triggers & Append-Only Protections (Verified Across `V1–V68`)

| Table | Immutability / Guard Triggers | Update/Delete Allowed? |
| :--- | :--- | :--- |
| `order_payment_transactions` | **`trg_opt_immutable`** (`BEFORE UPDATE OR DELETE`, `fn_ledger_immutable()` in [V60:220-230](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql#L220-L230)); `trg_opt_capacity` (`BEFORE INSERT`) | **NO** — raises PostgreSQL exception on any `UPDATE` or `DELETE` |
| `sales_settlement_adjustments` | *(Table does not exist; actual table is `sales_ledger_adjustments`)* | N/A |
| `sales_ledger_adjustments` | **None** | Yes (subject to `fk_sir_adj_shop` `ON DELETE RESTRICT` if linked by `sales_import_rows`) |
| `sales_settlement_allocations` | **None** | Yes (subject to `uq_settlement_allocation_batch_entry`, `uq_ssa_shop_idem`) |
| `sales_settlement_batches` | **None** | Yes (must delete child `sales_settlement_allocations` first) |
| `sales_entries` | **None** | Yes (must delete child adjustments, allocations, import rows first; `sales_entry_collections` & `external_order_fulfillments` cascade) |
| `sales_entry_collections` | **None** | Yes (`fk_sec_entry_shop` `ON DELETE CASCADE` from `sales_entries`) |

---

## 2. Decisions & Evidence

### A. Native Payment Transaction Scenario (S5)
- **`order_payment_transactions` immutability:** **Confirmed prohibited.** `trg_opt_immutable` blocks `UPDATE` and `DELETE`, and `fk_opt_order_shop` (`orders(id, shop_id) ON DELETE RESTRICT`) blocks deleting the parent `orders` row.
- **Can S5 be safely omitted?** **Yes.** `NATIVE_GATEWAY` isolation and combined-total reconciliation are already verified against real PostgreSQL in `OwnerDailyDashboardServiceTest` (`stage3_4d_cohortReconciliation_partialFullAndPayoutOnlyDays` and `stage3_4d_cohortReconciliation_genuineOverSettlementAndCategoryIsolation`). Omitting S5 from `cake_platform_e2e` live seeding preserves all primary UAT objectives (`BAKERY_DIRECT`, `CARD_ACQUIRER` subset, `ZOMATO`, `SWIGGY`, `UNKNOWN_LEGACY` collection & unresolved fee warning, deductions, capped recoveries, bakery-funded refund, partial/full cohort payouts, `Asia/Kolkata` midnight boundary, and Shop A/B tenant isolation) while allowing **zero-trace, trigger-free cleanup**.
- **If S5 is retained:** Its `order_payment_transactions` row, `orders` row, `sales_entries` row, `UAT-M3-Shop-A`, and `UAT-M3-Owner-A` must remain **permanently** in the isolated `cake_platform_e2e` database. **Never disable `trg_opt_immutable` for cleanup.**

### B. Settlement Adjustments (`sales_ledger_adjustments`)
- **Immutability:** No immutability trigger exists on `sales_ledger_adjustments` (only on `order_payment_transactions` and `order_price_adjustments`).
- **Exact cleanup rule:** Delete strictly by recorded synthetic IDs and `shop_id IN (<uat_shop_a_id>, <uat_shop_b_id>)`, **after** confirming `0` referencing rows in `sales_import_rows` (`fk_sir_adj_shop` is `ON DELETE RESTRICT`). Because S2's `SETTLEMENT_DEDUCTION`, `SETTLEMENT_RECOVERY`, and `REFUND` are not tied to `order_payment_transactions`, they delete cleanly without violating any trigger.

---

## 3. Dependency-Ordered Cleanup Plan (Exact Synthetic IDs & `UAT-M3-` Only)

**Pre-cleanup read-only check (mandatory):**
- Confirm `current_database() = 'cake_platform_e2e'`.
- Confirm target IDs `<uat_shop_a_id>`, `<uat_shop_b_id>` are NOT in `(1,2,3,4,5,6)` and `<uat_owner_a_id>`, `<uat_owner_b_id>` are NOT in `(1,2,5,52,87,88,89)`.
- Confirm existing counts: `shops (1..6) = 6`, `orders (shop_id = 1) = 145`.
- Confirm `sales_import_rows` count referencing `<uat_shop_a_id>, <uat_shop_b_id>` is `0`.

**Cleanup order (for recommended S5-omitted dataset):**
1. `DELETE FROM sales_settlement_allocations WHERE shop_id IN (<A>, <B>) AND id IN (<recorded_alloc_ids>);`
2. `DELETE FROM sales_settlement_batches WHERE shop_id IN (<A>, <B>) AND id IN (<recorded_batch_ids>);`
3. `DELETE FROM sales_ledger_adjustments WHERE shop_id IN (<A>, <B>) AND id IN (<recorded_adj_ids>);`
4. `DELETE FROM sales_entry_collections WHERE shop_id IN (<A>, <B>) AND id IN (<recorded_col_ids>);`
5. `DELETE FROM sales_entries WHERE shop_id IN (<A>, <B>) AND id IN (<recorded_entry_ids>) AND source_order_id IS NULL;`
6. `DELETE FROM subscriptions WHERE shop_id IN (<A>, <B>) AND id IN (<recorded_sub_ids>);`
7. `DELETE FROM shops WHERE id IN (<A>, <B>) AND id NOT IN (1,2,3,4,5,6) AND business_name LIKE 'UAT-M3-%';`
8. `DELETE FROM users WHERE id IN (<owner_A>, <owner_B>) AND id NOT IN (1,2,5,52,87,88,89) AND email LIKE 'uat-m3-%@e2e.cakestore.test';`

**Protected permanently:** Users `1,2,5,52,87,88,89`, shops `1–6`, and all `145` existing orders on `shop_id = 1`.

*(If S5 is retained, steps 5, 7, and 8 cannot delete Shop A's linked `sales_entries` / `orders` / `order_payment_transactions` / `shops` / `users` rows — they remain permanently isolated in `cake_platform_e2e`.)*

---

## 4. Final Confirmed Seed Dataset

- **Dedicated synthetic owners/shops:** `UAT-M3-Shop-A` (`uat-m3-owner-a@e2e.cakestore.test`, `ACTIVE`, `Asia/Kolkata`, active synthetic subscription) and `UAT-M3-Shop-B` (`uat-m3-owner-b@e2e.cakestore.test`, `ACTIVE`, `Asia/Kolkata`, active synthetic subscription).
- **Recommended dataset (S1, S2, S3, S4, S6 on Shop A; S7 + optional S8 on Shop B; S5 omitted for clean teardown):**
  - **S1 (A):** `WALK_IN`, `EXPLICIT`, sale `Dec 10`, col `Dec 11` (`CASH ₹400` + `UPI ₹600` + `CARD ₹500`), card fee `₹20` → `expectedCardAcquirer = ₹480`, payout `Dec 12` `CARD_ACQUIRER ₹480`.
  - **S2 (A):** `ZOMATO`, `EXPLICIT`, sale `Dec 10`, col `Dec 11` (`ZOMATO ₹1,000`), `agg_platform_fee ₹150`, `agg_gateway_fee ₹30`, `SETTLEMENT_DEDUCTION ₹100`, `SETTLEMENT_RECOVERY ₹40`, `REFUND` (`BAKERY_DIRECT`/`OWNER`/`UPI`) `₹200` → `expectedAggregator = ₹760` (cap strictly enforced). Payouts: `Dec 12` `₹500` + `Dec 13` `₹260` = `₹760` total.
  - **S3 (A):** `SWIGGY`, `EXPLICIT`, sale `Dec 10`, col `Dec 11` (`SWIGGY ₹800`), `agg_platform_fee ₹80` → `expectedAggregator = ₹720`, payout `Dec 13` `₹720`.
  - **S4 (A):** `ZOMATO`, `UNKNOWN_LEGACY`, sale `Dec 10`, col `Dec 11` (`UNKNOWN_LEGACY ₹600`), `platform_fee ₹60`, `gateway_fee ₹15` → **NO allocation** (blocked by Stage 1.2 guard), `unresolvedLegacyFeeEntryCount = 1`.
  - **S6 (A):** `WALK_IN`, `EXPLICIT`, sale & col `Dec 11 00:15 IST` (`2026-12-10T18:45:00Z`), `CASH ₹250` → excluded from `Dec 10`, included in `Dec 11`.
  - **S7 (B):** `ZOMATO`, `UNKNOWN_LEGACY`, sale `Dec 10`, col `Dec 11` (`UNKNOWN_LEGACY ₹9,999`), `platform_fee ₹99` → **NO allocation** (blocked by Stage 1.2 guard), `unresolvedLegacyFeeEntryCount = 1` on Shop B only.
  - **Optional S8 (B):** `SWIGGY`, `EXPLICIT`, sale `Dec 10`, col `Dec 11` (`SWIGGY ₹500`), `agg_platform_fee ₹50`, payout `Dec 12` `₹450` (proves Shop B payouts never leak into Shop A).

### Expected Shop A Dashboard Totals (S5 Omitted, Unbounded Cohort Reconciliation)

| Window (IST) | `bakeryDirect` / `cardSubset` | `aggregator` / `unknownLegacy` | `totalCollected` | `expected Agg / Card / Comb` | `actual (payout) Agg / Card / Comb` | `outstanding (cohort) Agg / Card / Comb` | `overSettled Agg / Card / Comb` | `unresolvedLegacy` |
| :--- | :--- | :--- | ---: | :--- | :--- | :--- | :--- | ---: |
| **`Dec 10`** | `₹0 / ₹0` | `₹0 / ₹0` | `₹0` | `₹1,480 / ₹480 / ₹1,960` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` *(after all payouts)* | `₹0 / ₹0 / ₹0` | **`1`** |
| **`Dec 11`** | `₹1,750 / ₹500` | `₹1,800 / ₹600` | `₹4,150` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | `0` |
| **`Dec 12`** | `₹0 / ₹0` | `₹0 / ₹0` | `₹0` | `₹0 / ₹0 / ₹0` | `₹500 / ₹480 / ₹980` | `₹0 / ₹0 / ₹0` | **`₹0 / ₹0 / ₹0`** | `0` |
| **`Dec 13`** | `₹0 / ₹0` | `₹0 / ₹0` | `₹0` | `₹0 / ₹0 / ₹0` | `₹980 / ₹0 / ₹980` | `₹0 / ₹0 / ₹0` | **`₹0 / ₹0 / ₹0`** | `0` |
| **`Dec 10–13`** | `₹1,750 / ₹500` | `₹1,800 / ₹600` | `₹4,150` | `₹1,480 / ₹480 / ₹1,960` | `₹1,480 / ₹480 / ₹1,960` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | **`1`** |

*(If S5 is retained: `Dec 10` `expectedSettlement` adds `+₹490`, `Dec 11` `totalCollected` adds `+₹500`, `Dec 13` `actualSettlement` adds `+₹490` — and Shop A's S5 records become permanent in `cake_platform_e2e`.)*

---

## 5. Safety Confirmation & Final Verdict

- Strictly read-only: zero SQL writes, DDL, Flyway execution, service starts/stops, source/test edits, or Git operations.
- **Final Verdict:** **`SAFE TO AUTHORIZE SEEDING`** *(using the recommended S5-omitted dataset for clean zero-trace teardown; retaining S5 converts the verdict to **`SAFE WITH PERMANENT SYNTHETIC RECORDS`**).*

Stopping here and awaiting your authorization to begin seeding.
