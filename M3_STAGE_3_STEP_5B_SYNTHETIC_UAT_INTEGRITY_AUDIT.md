# CakeStore — M3 Stage 3 Step 5B: Synthetic UAT Seeding Integrity Audit

**Mode:** Strictly Read-Only Audit (zero DB writes, zero DDL, zero source edits, zero service restarts)  
**Target Database:** `cake_platform_e2e` (`localhost:5434`, Flyway **V68**)  
**Final Verdict:** **`APPROVED FOR LIVE BROWSER UAT`**

---

## 1. Explanation of Contradictory Step 5 Statuses

There were **two sequential Step 5 attempts** (no rollback occurred during the committed seed):
1. **Attempt 1 (`BLOCKED — PRE-SEEDING CHECKS FAILED`):** Stopped immediately before any `INSERT` because both `cake-platform-db` (`Exited (255)`) and the `e2e` backend (port `8082`) were down following a server restart.
2. **Step 5A:** Restored existing `cake-platform-db` (`5434->5432`) and started the `e2e` backend (`8082`, verified `isolated: true`, Flyway `V68`).
3. **Attempt 2 (`SUCCESS — SYNTHETIC UAT DATA SEEDED AND VERIFIED`):** Ran a single atomic `BEGIN; ... COMMIT;` script guarded by `current_database() = 'cake_platform_e2e'` and `ON_ERROR_STOP=1`, emitted `SEED_OK owner_a=255 owner_b=256 shop_a=7 shop_b=8 sub_a=22 sub_b=23 s1=1 s2=2 s3=3 s4=4 s6=5 s7=6 s8=7 b_s1=1 b_s2_1=2 b_s2_2=3 b_s3=4 b_s8=5`, and replaced `M3_STAGE_3_STEP_5_SYNTHETIC_UAT_SEEDING_REPORT.md` with the final verified result.

---

## 2. Actual Database Record Verification (`cake_platform_e2e`)

Verified directly via read-only SQL (`current_database() = cake_platform_e2e`, `current_user = postgres`):
- **`users`:** `255` (`SHOP_OWNER`, `ACTIVE`, `is_deleted = f`), `256` (`SHOP_OWNER`, `ACTIVE`, `is_deleted = f`).
- **`shops`:** `7` (`UAT-M3-Shop-A`, `owner_id = 255`, `ACTIVE`, `VERIFIED`, `Asia/Kolkata`, `is_deleted = f`), `8` (`UAT-M3-Shop-B`, `owner_id = 256`, `ACTIVE`, `VERIFIED`, `Asia/Kolkata`, `is_deleted = f`).
- **`subscriptions`:** `22` (`shop_id = 7`, `plan_id = 3`, `ACTIVE`, `₹999.00`, `started = t`, `not_expired = t`), `23` (`shop_id = 8`, `plan_id = 3`, `ACTIVE`, `₹999.00`, `started = t`, `not_expired = t`).
- **Exact table counts (zero unexpected/extra UAT rows):**
  - `sales_entries = 7` (IDs `1–7`), `sales_entry_collections = 9` (IDs `1–9`), `sales_ledger_adjustments = 3` (IDs `1–3`), `sales_settlement_batches = 5` (IDs `1–5`), `sales_settlement_allocations = 5` (IDs `1–5`), `sales_import_batches = 0`, `sales_import_rows = 0`, `external_order_fulfillments = 0`.
- **Cross-tenant & integrity checks (all `0` mismatches):**
  - `tenant_col_mismatch = 0`, `tenant_adj_mismatch = 0`, `tenant_alloc_batch_mismatch = 0`, `tenant_alloc_entry_mismatch = 0`.
  - `alloc_on_unknown_legacy = 0` (`S4` and `S7` have `0` allocations).
  - **S5 absence confirmed:** `s5_source_orders = 0`, `s5_opt_shop7_8 = 0`, `s5_orders_shop7_8 = 0`.

---

## 3. Direct SQL vs. Application Service Comparison

Because `OwnerSalesLedgerController` does not expose REST endpoints for `createSettlementBatch` or `allocateToSale`, Step 5 seeded via a guarded transactional SQL script. Every bypassed service-layer check was independently audited against persisted rows:

| Application Service Invariant | Enforced by DB? | Persisted Data Satisfies Invariant? |
| :--- | :--- | :--- |
| `SalesLedgerService.recomputeProjections()` cached projections | Partial (`CHECK >= 0`) | **Yes** — independently recalculated values match cached columns on all 7 entries. |
| `SalesSettlementService.validateFeeAttributionSafety()` (`UNKNOWN_LEGACY` guard) | No | **Yes** — `alloc_on_unknown_legacy = 0` (`S4` and `S7` have `0` allocations). |
| Allocation category/provider compatibility | Partial (`CHECK` on enum) | **Yes** — `S1` = `CARD_POS`/`CARD_ACQUIRER`, `S2`/`S3`/`S8` = `ZOMATO`/`SWIGGY` / `AGGREGATOR`. |
| Allocation amount cap (`<= remainingEligible` & `<= remainingBatch`) | No | **Yes** — `S1` `480 == 480`, `S2` `500 + 260 = 760 == 760`, `S3` `720 == 720`, `S8` `450 == 450`; all 5 batches `discrepancy_amount = 0.00`, `MATCHED`. |
| Settlement recovery cap (`<= cumulative deductions`) | No | **Yes** — `S2` `recoveries (40.00) <= deductions (100.00)`. |
| Refund metadata (`BAKERY_DIRECT`/`OWNER`/`UPI`, `refunded_at`) | **Yes** (`chk_sla_refund_required_metadata`) | **Yes** — `S2` refund `₹200.00` has all required metadata. |
| Settlement adjustment metadata (`category`, `provider`, `reason`) | **Yes** (`chk_sla_settlement_adj_metadata`) | **Yes** — `S2` deduction/recovery satisfy CHECK constraint. |
| Idempotency keys & uniqueness | **Yes** (unique partial indexes) | **Yes** — every seeded row has a unique `UAT-M3-` key. |

---

## 4. Independent Financial Recalculation

| Scenario | Shop | Raw Formula Verification | Cached Projection | Allocations Sum | Status |
| :--- | :---: | :--- | :--- | ---: | :--- |
| **S1** | `7` | `card_acquirer`: `500 - 20 = 480.00` | `exp_card = 480.00`, `exp_comb = 480.00` | `480.00` | ✅ Exact |
| **S2** | `7` | `agg`: `1000 - 100 + 40 - 150 - 30 = 760.00` (refund `200` separate) | `exp_agg = 760.00`, `exp_comb = 760.00` | `760.00` (`500+260`) | ✅ Exact |
| **S3** | `7` | `agg`: `800 - 80 = 720.00` | `exp_agg = 720.00`, `exp_comb = 720.00` | `720.00` | ✅ Exact |
| **S4** | `7` | `UNKNOWN_LEGACY`: fees `60 + 15`, `exp = 0.00` | `exp = 0.00` | `0.00` | ✅ Exact |
| **S6** | `7` | `2026-12-10T18:45:00Z` = `2026-12-11 00:15 IST`, `CASH 250.00` | `exp = 0.00` | `0.00` | ✅ Exact |
| **S7** | `8` | `UNKNOWN_LEGACY`: fee `99`, `exp = 0.00`, isolated to Shop B | `exp = 0.00` | `0.00` | ✅ Exact |
| **S8** | `8` | `agg`: `500 - 50 = 450.00`, isolated to Shop B | `exp_agg = 450.00`, `exp_comb = 450.00` | `450.00` | ✅ Exact |

---

## 5. API Verification Evidence

Cross-checked against the actual live `GET http://localhost:8082/api/owner/dashboard/daily` outputs recorded in Step 5 across all 5 windows (`Dec 10`, `Dec 11`, `Dec 12`, `Dec 13`, `Dec 10–13`):
- **Shop A (`Dec 10–13`):** `bd = 1750.00`, `cardSub = 500.00`, `agg = 1800.00`, `unk = 600.00`, `totCol = 4150.00`, `expAgg = 1480.00`, `expCard = 480.00`, `exp = 1960.00`, `actAgg = 1480.00`, `actCard = 480.00`, `act = 1960.00`, `out* = 0.00`, `ov* = 0.00`, `legCnt = 1`, `ref = 200.00`.
- **Payout-only days (`Dec 12`, `Dec 13`):** `ov* = 0.00` (no false over-settlement alerts).
- **Shop B (`Dec 10–13`):** `agg = 500.00`, `unk = 9999.00`, `totCol = 10499.00`, `expAgg = 450.00`, `actAgg = 450.00`, `out* = 0.00`, `ov* = 0.00`, `legCnt = 1`.
- **Note:** Re-authenticating owners via API was not repeated in Step 5B because the temporary scratch password file was intentionally deleted at the end of Step 5 for credential hygiene.

---

## 6. Protected Data Integrity & Remaining Risks

- **Protected records intact:** `protected_users_orig = 7` (`1,2,5,52,87,88,89`), `protected_shops_1_6 = 6`, `protected_orders_shop1 = 145`, `orders_total = 145`.
- **Totals match manifest:** `users_total = 256` (`254 + 2`), `shops_total = 8` (`6 + 2`).
- **Remaining note:** The random synthetic password used for Step 5 API login was deleted immediately after verification, so live browser login as `uat-m3-owner-a@e2e.cakestore.test` / `uat-m3-owner-b@e2e.cakestore.test` will require setting a known temporary E2E password (or using the standard `E2E_OWNER_PASSWORD` hash) only when browser UAT is authorized.

---

## 7. Final Verdict

**`APPROVED FOR LIVE BROWSER UAT`**

All persisted records, tenant boundaries, financial calculations, fee-attribution guards, and protected baseline counts in `cake_platform_e2e` are verified intact and consistent with Step 4F. Stopping here — zero records were modified or cleaned up.
