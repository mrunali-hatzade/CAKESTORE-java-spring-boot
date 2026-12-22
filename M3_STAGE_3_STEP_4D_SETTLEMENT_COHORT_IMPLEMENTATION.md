# CakeStore — M3 Stage 3 Step 4D: Settlement-Cohort Reconciliation Implementation Report

**Status:** COMPLETE (awaiting approval before synthetic UAT data seeding or Step 4E)  
**Implemented Decision:** **Option B — Unbounded Settlement-Cohort Reconciliation**

---

## 1. Files Inspected and Changed

**Modified files (exact scope):**
1. [SalesSettlementAllocationRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesSettlementAllocationRepository.java)
2. [OwnerDailyDashboardService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardService.java)
3. [OwnerDailyDashboardServiceTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardServiceTest.java)
4. [UnifiedDailySalesSection.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx)

**Inspected (unchanged):**
- [UnifiedDailySalesSection.spec.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/components/owner/UnifiedDailySalesSection.spec.tsx)
- [DailyDashboardDto.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/dto/DailyDashboardDto.java) — zero DTO or JSON contract changes.

---

## 2. Repository Query Implementation

Added to [SalesSettlementAllocationRepository.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesSettlementAllocationRepository.java#L48-L60):

```java
@Query("""
        SELECT a.settlementCategory, COALESCE(SUM(a.allocatedAmount), 0)
        FROM SalesSettlementAllocation a
        JOIN a.settlementBatch b
        WHERE a.shop.id = :shopId
          AND b.shop.id = :shopId
          AND a.salesEntry.id IN :entryIds
        GROUP BY a.settlementCategory
        """)
List<Object[]> sumAllocatedBySalesEntryIdsGroupedByCategory(
        @Param("shopId") Long shopId,
        @Param("entryIds") java.util.Collection<Long> entryIds
);
```

- Single bulk tenant-scoped aggregate query (no N+1, no full-history scan, no cross-tenant join leakage).
- Guarded in `OwnerDailyDashboardService` by `if (!activeWindowEntryIds.isEmpty())` so empty windows (including payout-only days) never issue an invalid `IN ()` query.
- **Unbounded cohort semantics:** No `payoutDate` or `toDate` filter is applied, answering *"how much of the settlement obligation for sales in this selected period has been settled so far?"*.

---

## 3. Before / After Reconciliation Formulas

- **Unchanged — Sale-Date Expected Obligations:** `expectedSettlement`, `expectedAggregatorSettlement`, `expectedCardAcquirerSettlement` summed from active `windowEntries` (`saleDate` in `[startInstant, endInstant)`).
- **Unchanged — Payout-Date Cash Received:** `actualSettlement`, `actualAggregatorSettlement`, `actualCardAcquirerSettlement` summed from `findAllocationsByPayoutDateWindow` (`batch.payoutDate` in `[startInstant, endInstant)`).
- **Changed — Cohort-Matched Outstanding & Over-Settled:**

| Metric | Before (Cross-Basis Bug) | After (Option B Unbounded Cohort) |
| :--- | :--- | :--- |
| `outstandingSettlement` | `max(0, expectedSettlement - actualSettlement)` | `max(0, expectedSettlement - cohortAllocatedCombined)` |
| `overSettledAmount` | `max(0, actualSettlement - expectedSettlement)` | `max(0, cohortAllocatedCombined - expectedSettlement)` |
| `outstandingAggregatorSettlement` | `max(0, expectedAggregatorSettlement - actualAggregatorSettlement)` | `max(0, expectedAggregatorSettlement - cohortAllocatedAggregator)` |
| `overSettledAggregatorAmount` | `max(0, actualAggregatorSettlement - expectedAggregatorSettlement)` | `max(0, cohortAllocatedAggregator - expectedAggregatorSettlement)` |
| `outstandingCardAcquirerSettlement` | `max(0, expectedCardAcquirerSettlement - actualCardAcquirerSettlement)` | `max(0, expectedCardAcquirerSettlement - cohortAllocatedCardAcquirer)` |
| `overSettledCardAcquirerAmount` | `max(0, actualCardAcquirerSettlement - expectedCardAcquirerSettlement)` | `max(0, cohortAllocatedCardAcquirer - expectedCardAcquirerSettlement)` |

- **UI clarity ([UnifiedDailySalesSection.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx#L332-L370)):** Preserved exact primary labels and added descriptive `title` tooltips plus an inline note: *"Expected = sales obligations in this period · Actual = payouts received in this period · Outstanding / Over-settled = current status of sales made in this period."*

---

## 4. Confirmation of Unbounded Cohort Semantics & Financial Invariants

- **Unbounded cohort:** Every allocation linked to active `windowEntries` (`VOIDED` and `CANCELLED` excluded) is included regardless of `payoutDate`.
- **Financial invariants preserved:**
  - `BAKERY_DIRECT` vs. `AGGREGATOR` classification untouched.
  - `CARD_ACQUIRER ⊂ BAKERY_DIRECT` untouched.
  - `UNKNOWN_LEGACY` never fabricated or silently allocated.
  - `NULL` and `NATIVE_GATEWAY` allocations contribute **only** to `cohortAllocatedCombined` / `actualSettlement`, never to `AGGREGATOR` or `CARD_ACQUIRER` totals.
  - Customer refunds remain separate from settlement deductions; recovery caps, fee attribution guards, and voided/cancelled collections remain unchanged.

---

## 5. Test Scenarios and Results

Added two comprehensive tests in [OwnerDailyDashboardServiceTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardServiceTest.java):
1. `stage3_4d_cohortReconciliation_partialFullAndPayoutOnlyDays`
   - **Partial cohort (`Dec 10` after `Dec 12` payout only):** `expectedAgg = ₹1,480`, `outstandingAgg = ₹980`, `outstandingCard = ₹0`, `outstandingComb = ₹1,470`, all `overSettled* = ₹0`.
   - **Payout-only day 1 (`Dec 12`):** `actualAgg = ₹500`, `actualCard = ₹480`, `actualComb = ₹980`, all `outstanding* = ₹0`, all `overSettled* = ₹0` *(no false alert)*.
   - **Payout-only day 2 (`Dec 13`):** `actualAgg = ₹980`, `actualCard = ₹0`, `actualComb = ₹1,470`, all `outstanding* = ₹0`, all `overSettled* = ₹0` *(no false alert)*.
   - **Fully settled cohort (`Dec 10` after `Dec 12` + `Dec 13` payouts):** all `outstanding* = ₹0`, all `overSettled* = ₹0`.
   - **Tenant isolation:** Shop B overlapping `SWIGGY` `₹450` payout on `Dec 12` excluded from Shop A.
2. `stage3_4d_cohortReconciliation_genuineOverSettlementAndCategoryIsolation`
   - Genuine `+₹50` aggregator over-settlement produces `overSettledAggregatorAmount = ₹50` and `overSettledAmount = ₹50`.
   - Historical `NULL` (`₹100`) and `NATIVE_GATEWAY` (`₹400`) allocations stay strictly out of `AGGREGATOR` and `CARD_ACQUIRER` cohort totals (`outstandingCardAcquirerSettlement = ₹100`).

---

## 6. Exact Validation Commands and Results

### Backend
- `mvn -f backend/pom.xml -B test "-Dtest=OwnerDailyDashboardServiceTest,FinancialReconciliationStage1IntegrationTest,SalesLedgerServiceIntegrationTest"`
  - **Result:** **`Tests run: 22, Failures: 0, Errors: 0, Skipped: 0`** (`BUILD SUCCESS`), including **10/10** in `OwnerDailyDashboardServiceTest` (including existing `stage2_2_categorySplitCollectionsSettlementsAndLegacyVisibility` and `stage2_1_bulkQueriesDoNotScaleNPlusOne`).
  - *(Note: The full 1,378+ backend test suite was not re-executed in this step.)*

### Frontend
- `npx tsc --noEmit` → **Exit code 0** (0 errors).
- `npm run lint` → **Exit code 0** (pre-existing warnings only in unrelated files: `app/admin/reviews/page.tsx`, `components/customer/marketplace/BakeryMap.tsx`, `components/owner/InteractiveLocationMap.tsx`).
- `npx vitest run __tests__/UnifiedDailySalesSection.spec.tsx __tests__/components/owner/UnifiedDailySalesSection.spec.tsx` → **Test Files: 2 passed (2), Tests: 11 passed (11)**.
- `npm run build` → **Exit code 0** (`✓ Generating static pages (49/49)`).

---

## 7. Remaining Risks / Limitations

- `a.salesEntry.id IN :entryIds` assumes active sales entries per shop in a single 366-day window remain below PostgreSQL's bind-parameter limit (~32,767). For very high-volume shops exceeding that threshold, a SQL subquery joining `sales_entries` on `(shop_id, sale_date)` would be preferable.
- Full 1,378+ backend test suite was not run in this step (only targeted dashboard, Stage 1, and SalesLedger integration suites).

---

## 8. Safety Confirmation

Confirmed:
- **No Flyway migrations or database schema changes** were made.
- **No database writes, synthetic UAT seeding, or changes to existing financial records** were performed.
- **No external payment integrations, deployments, commits, pushes, or merges** were performed.
- **No services were started or stopped** (existing uncommitted changes remain preserved).

Stopping here and awaiting further authorization before synthetic UAT data seeding or Step 4E.
