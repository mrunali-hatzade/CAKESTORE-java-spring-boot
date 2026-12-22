# CakeStore — M3 Stage 3 Step 4C: Daily Settlement Reconciliation Semantics Audit

**Mode:** Strictly Read-Only Audit (zero code, test, migration, or database changes; no services started/stopped)  
**Target Context:** `cake_platform_e2e`, Flyway **V68**  
**Final Verdict:** **`DESIGN CHANGE REQUIRED`**

---

## 1. Existing Implementation Findings

### Backend Calculation & Date Filtering
In [OwnerDailyDashboardService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardService.java):
- **Sale-Date Basis (`[startInstant, endInstant)` on `SalesEntry.saleDate`, lines 173–176):**
  - `expectedSettlement = Σ windowEntries.expectedSettlementAmount`
  - `expectedAggregatorSettlement = Σ windowEntries.expectedAggregatorSettlement`
  - `expectedCardAcquirerSettlement = Σ windowEntries.expectedCardAcquirerSettlement`
  - *(All three persisted values are computed by `SalesLedgerService.recomputeProjections(entry)` using `SalesLedgerService` category predicates, explicit fees, deductions, and capped recoveries; `NATIVE_GATEWAY` sets `expectedAggregatorSettlement = 0` and `expectedCardAcquirerSettlement = 0`.)*
- **Payout-Date Basis (`[startInstant, endInstant)` on `SalesSettlementBatch.payoutDate`, lines 328–339):**
  - `actualSettlement = Σ payoutAllocations.allocatedAmount` (all categories incl. `NULL` and `NATIVE_GATEWAY`)
  - `actualAggregatorSettlement = Σ payoutAllocations.allocatedAmount` where `settlementCategory = 'AGGREGATOR'`
  - `actualCardAcquirerSettlement = Σ payoutAllocations.allocatedAmount` where `settlementCategory = 'CARD_ACQUIRER'`
- **Cross-Basis Subtraction (lines 341–350):**
  - `outstandingSettlement = max(0, expectedSettlement - actualSettlement)`
  - `overSettledAmount = max(0, actualSettlement - expectedSettlement)`
  - `outstandingAggregatorSettlement = max(0, expectedAggregatorSettlement - actualAggregatorSettlement)`
  - `overSettledAggregatorAmount = max(0, actualAggregatorSettlement - expectedAggregatorSettlement)`
  - `outstandingCardAcquirerSettlement = max(0, expectedCardAcquirerSettlement - actualCardAcquirerSettlement)`
  - `overSettledCardAcquirerAmount = max(0, actualCardAcquirerSettlement - expectedCardAcquirerSettlement)`

### Frontend Labeling
In [UnifiedDailySalesSection.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx#L325-L420):
- The combined card labels `Expected Settlement (Sales-Date Basis)` and `Actual Settlement (Payout-Date Basis)` with a `Distinct Date Bases` badge.
- However, `Outstanding Settlement` and `Over-Settled Amount` — and all rows in `Aggregator Settlement` and `Card-Acquirer Settlement` (`Expected`, `Actual`, `Outstanding`, `Over-settled`) — carry **no** date-basis warning and trigger amber `Over-settled` alerts whenever `actual > expected` inside the selected date window.

### Root Cause
`OwnerDailyDashboardService` subtracts **two metrics filtered on completely different date columns** (`SalesEntry.saleDate` vs. `SalesSettlementBatch.payoutDate`). Whenever a sale and its payout land on different calendar days (the normal real-world case for Zomato, Swiggy, Razorpay, and card acquirers), the formula produces **false `Over-settled` alerts on payout days** and **misleading `Outstanding` values on sale days** even when every single transaction is legitimately and accurately settled.

---

## 2. Reproduced Date-Window Behavior (Step 4B Primary S1–S6 Dataset)

In Step 4B's primary service-valid dataset (Shop A, **zero genuine over-settlement anywhere in the database**):
- **S1 (`CARD_ACQUIRER`):** sale `Dec 10`, expected `₹480`, payout `Dec 12` `₹480` (fully settled).
- **S2 (`AGGREGATOR`):** sale `Dec 10`, expected `₹760`, payout `Dec 12` `₹500` + `Dec 13` `₹260` (fully settled; `₹200` bakery-funded refund does not reduce receivable).
- **S3 (`AGGREGATOR`):** sale `Dec 10`, expected `₹720`, payout `Dec 13` `₹720` (fully settled).
- **S4 (`UNKNOWN_LEGACY`):** sale `Dec 10`, expected `₹0`, unresolved fee count `1`, no allocation.
- **S5 (`NATIVE_GATEWAY`):** sale `Dec 10`, expected `₹490`, payout `Dec 13` `₹490` (fully settled).
- **S6 (`WALK_IN CASH`):** sale/col `Dec 11 00:15 IST`, no settlement.

### Actual Current Dashboard Output Across Windows

| Window (IST) | `expected Agg / Card / Combined` | `actual Agg / Card / Combined` | Current `outstanding Agg / Card / Combined` | Current `overSettled Agg / Card / Combined` | Accounting Reality |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`Dec 10` (Sale Day)** | `₹1,480 / ₹480 / ₹2,450` | `₹0 / ₹0 / ₹0` | `₹1,480 / ₹480 / ₹2,450` | `₹0 / ₹0 / ₹0` | Correct *only before* any payout occurs |
| **`Dec 11` (Collection Day)** | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | Uninformative |
| **`Dec 12` (Payout Day 1)** | `₹0 / ₹0 / ₹0` | `₹500 / ₹480 / ₹980` | `₹0 / ₹0 / ₹0` | **`₹500 / ₹480 / ₹980` (FALSE)** | S2 still owes `₹260`; S1 is settled; **zero** over-settlement exists |
| **`Dec 13` (Payout Day 2)** | `₹0 / ₹0 / ₹0` | `₹980 / ₹0 / ₹1,470` | `₹0 / ₹0 / ₹0` | **`₹980 / ₹0 / ₹1,470` (FALSE)** | Final settlement of Dec 10 sales; **zero** over-settlement exists |
| **`Dec 10–13` (Full Window)** | `₹1,480 / ₹480 / ₹2,450` | `₹1,480 / ₹480 / ₹2,450` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | Accurate *only by coincidence* because all sales & payouts share the window |

**Why the bug fires on payout-only windows:** On `Dec 12` and `Dec 13`, `windowEntries` contains **no** `Dec 10` sales, so `expected* = ₹0.00`, while `findAllocationsByPayoutDateWindow` returns `Dec 12`/`Dec 13` payouts (`₹980` / `₹1,470`). Subtracting `actual - 0` misreports every single normal payout as an `Over-settled` discrepancy.

---

## 3. Comparison of Reconciliation Models

| Dimension | Option A: Relabel Existing Subtraction | Option B: Settlement-Cohort Reconciliation *(+ Period Payouts)* | Option C: Cumulative-to-Date Reconciliation |
| :--- | :--- | :--- | :--- |
| **Financial correctness** | **Poor.** Still computes mathematically meaningless `expected(saleDay) - actual(payoutDay)` and displays false amber `Over-settled` alerts. | **High.** Matches `expected*` of sales in `[start, end)` strictly against allocations linked to *those same `SalesEntry` IDs* (`cohortActual*`), eliminating false over-settlements while preserving period payout totals. | **High for balance-sheet view.** Answers "total unsettled receivable as of `toDate`", immune to cross-day timing mismatches. Less clear for diagnosing a specific sale day. |
| **Query complexity** | None. | **Low (1 extra bulk tenant-scoped `GROUP BY` query):** `SalesSettlementAllocation` filtered by `shop.id = :shopId` and `salesEntry.id IN :entryIds` (zero N+1, no full-history scan). | **Low–Medium.** Requires SQL `SUM(...)` aggregates over all historical rows `<= endInstant` (must guard `UNKNOWN_LEGACY` entries from inflating receivable balance). |
| **Historical data implications** | None. | None; `NULL` / `NATIVE_GATEWAY` allocations naturally stay scoped to their linked `sales_entry_id`. | Must carefully handle pre-V68 `UNKNOWN_LEGACY` rows with unresolved fees and historical `NULL` categories. |
| **API / DTO changes** | None. | Cleanest if **cohort** metrics (`outstanding*`, `overSettled*`, optional `settledAgainstPeriodSales*`) are clearly defined; preserves `expected*` (sale-date) and `actual*` (payout-date) fields untouched. | Would require new `cumulative*` DTO fields to avoid breaking existing period metrics. |
| **Frontend implications** | Copy-only tweak; leaves confusing amber alert. | Small label clarification (`Period Payouts Received` vs `Cohort Status for Selected Sales`); **never** triggers false `Over-settled` banner on payout-only days. | Requires a separate "As of `toDate` Balance" card/label. |
| **Backward compatibility** | Preserves buggy behavior. | Existing `expected*` and `actual*` JSON fields remain identical; only cross-basis `outstanding*` / `overSettled*` stop producing false positives (verify existing callers expecting cohort semantics). | Fully additive if new fields are introduced. |

---

## 4. Recommended Model

**Recommend Option B — Settlement-Cohort Reconciliation for `outstanding*` / `overSettled*`, while keeping `actual*` strictly on Payout-Date Basis and `expected*` strictly on Sale-Date Basis.**

*(Option C can be added separately later as a dedicated "All-Time Unsettled Receivables as of `toDate`" summary metric if owners want a balance-sheet figure.)*

### Exact Cohort Rules (Preserving All Approved Financial Rules)
1. **Sale-Date Expected Obligations (unchanged):** `expectedAggregatorSettlement`, `expectedCardAcquirerSettlement`, `expectedSettlement` summed over `windowEntries` (`saleDate` in `[startInstant, endInstant)`).
2. **Payout-Date Cash Received (unchanged):** `actualAggregatorSettlement`, `actualCardAcquirerSettlement`, `actualSettlement` summed over `payoutAllocations` (`batch.payoutDate` in `[startInstant, endInstant)`).
3. **Cohort Allocated (new internal / optional DTO values):** For `windowEntries` (`saleDate` in `[startInstant, endInstant)`), execute **one** bulk tenant-scoped aggregate query on `SalesSettlementAllocation`:
   - `cohortAllocatedCombined` = sum of all `allocatedAmount` linked to active `windowEntries` (incl. `NULL` and `NATIVE_GATEWAY`).
   - `cohortAllocatedAggregator` = sum where `settlementCategory = 'AGGREGATOR'`.
   - `cohortAllocatedCardAcquirer` = sum where `settlementCategory = 'CARD_ACQUIRER'`.
   - *(Optionally filter `b.payoutDate < :endInstant` if reporting "settled as of `toDate`"; otherwise unbounded `payoutDate` answers "settled to date for these sales". Decision to lock during design approval.)*
4. **Reconciliation (cohort-matched, zero false over-settlement):**
   - `outstandingAggregatorSettlement = max(0, expectedAggregatorSettlement - cohortAllocatedAggregator)`
   - `overSettledAggregatorAmount = max(0, cohortAllocatedAggregator - expectedAggregatorSettlement)`
   - `outstandingCardAcquirerSettlement = max(0, expectedCardAcquirerSettlement - cohortAllocatedCardAcquirer)`
   - `overSettledCardAcquirerAmount = max(0, cohortAllocatedCardAcquirer - expectedCardAcquirerSettlement)`
   - `outstandingSettlement = max(0, expectedSettlement - cohortAllocatedCombined)`
   - `overSettledAmount = max(0, cohortAllocatedCombined - expectedSettlement)`
5. **All Stage 1–2.2 invariants preserved:** `BAKERY_DIRECT` vs `AGGREGATOR`, `CARD_ACQUIRER ⊂ BAKERY_DIRECT`, `UNKNOWN_LEGACY` never fabricated, customer refunds separate from settlement deductions, capped recoveries, `NATIVE_GATEWAY` and `NULL` allocations isolated to combined totals only.

---

## 5. Exact Test Scenarios & Expected Results (Under Option B, Unbounded Cohort Settlement)

| Scenario / Window | `expected Agg / Card / Comb` | `actual (payout-date) Agg / Card / Comb` | `outstanding (cohort) Agg / Card / Comb` | `overSettled (cohort) Agg / Card / Comb` |
| :--- | :--- | :--- | :--- | :--- |
| **Sale Day (`Dec 10`) — after payouts exist** | `₹1,480 / ₹480 / ₹2,450` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` *(fully settled as of today)* | `₹0 / ₹0 / ₹0` |
| **Sale Day (`Dec 10`) — `asOf = Dec 12` (partial)** | `₹1,480 / ₹480 / ₹2,450` | `₹0 / ₹0 / ₹0` | `₹980 / ₹0 / ₹1,470` *(S2 rem `₹260` + S3 `₹720` + S5 `₹490`)* | `₹0 / ₹0 / ₹0` |
| **Collection Day (`Dec 11`)** | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` |
| **First Payout Day (`Dec 12`)** | `₹0 / ₹0 / ₹0` | `₹500 / ₹480 / ₹980` | `₹0 / ₹0 / ₹0` | **`₹0 / ₹0 / ₹0` (NO false alert!)** |
| **Second Payout Day (`Dec 13`)** | `₹0 / ₹0 / ₹0` | `₹980 / ₹0 / ₹1,470` | `₹0 / ₹0 / ₹0` | **`₹0 / ₹0 / ₹0` (NO false alert!)** |
| **Full Window (`Dec 10–13`)** | `₹1,480 / ₹480 / ₹2,450` | `₹1,480 / ₹480 / ₹2,450` | `₹0 / ₹0 / ₹0` | `₹0 / ₹0 / ₹0` |
| **Genuine Over-Settlement (Test B `+₹50` on S2)** | `₹1,480 / ₹480 / ₹2,450` | `₹1,530 / ₹480 / ₹2,500` | `₹0 / ₹0 / ₹0` | **`₹50 / ₹0 / ₹50` (TRUE alert)** |
| **Tenant Isolation (Shop A vs Shop B)** | Shop A excludes all Shop B values | Shop A excludes all Shop B values | Cohort query filters `a.shop.id = :shopId AND b.shop.id = :shopId` | No leakage |

### Existing Test Coverage vs. Gaps
- **Already covered** in [OwnerDailyDashboardServiceTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardServiceTest.java):
  - `unifiesSalesCollectionsSettlementAndIsolatesTenants` (same-day unification & tenant isolation).
  - `stage2_2_categorySplitCollectionsSettlementsAndLegacyVisibility` (asserted `expected*` on `saleDay`, `actual*` on `payoutDay`, and `outstanding*`/`overSettled*` **only** on `fullRes` `[saleDay..payoutDay]`).
- **Missing tests that allowed the bug to stay hidden:**
  1. Asserting `overSettledAggregatorAmount == 0`, `overSettledCardAcquirerAmount == 0`, and `overSettledAmount == 0` on a **payout-only day** (`Dec 12` and `Dec 13`).
  2. Asserting partial settlement status (`outstandingAggregatorSettlement == 980`) when `asOf = Dec 12` (or before final payout).
  3. Asserting genuine over-settlement (`+₹50`) triggers `overSettledAggregatorAmount == 50` on the sale's cohort **without** triggering false alerts on payout-only days.

---

## 6. Risks & Implementation Scope (If Option B Is Approved)

- **Decision required before implementing:** Should cohort allocations be bounded by `b.payoutDate < :endInstant` (**as-of-`toDate` historical snapshot**) or **unbounded** (**current settlement status of the selected sales**)?
- **Backend scope (no migrations needed):**
  1. `SalesSettlementAllocationRepository.java`: 1 bulk tenant-scoped cohort query (`a.shop.id = :shopId AND b.shop.id = :shopId AND a.salesEntry.id IN :entryIds`, optional `b.payoutDate < :endInstant`).
  2. `OwnerDailyDashboardService.java`: compute `outstanding*` and `overSettled*` from cohort allocations instead of cross-basis subtraction (preserving `expected*` and `actual*` date bases).
  3. `OwnerDailyDashboardServiceTest.java`: add payout-only-day and partial-cohort tests (and verify `stage2_2_...` `fullRes` still passes).
- **Frontend scope:** Update labels/tooltips in `UnifiedDailySalesSection.tsx` so owners clearly understand `Actual` = payouts received *in this period*, while `Outstanding` / `Over-settled` = cohort settlement status *for sales in this period*.

---

## 7. Final Verdict

**`DESIGN CHANGE REQUIRED`**

The current cross-basis subtraction (`expected(sale-date window) - actual(payout-date window)`) generates false `Over-settled` alerts on ordinary payout days. Implement Option B (settlement-cohort reconciliation for `outstanding*`/`overSettled*` while preserving sale-date `expected*` and payout-date `actual*`) before running final Stage 3 live UAT sign-off.

*(Strictly read-only audit complete. No source, test, migration, or database changes were made, and no services were started or stopped.)*
