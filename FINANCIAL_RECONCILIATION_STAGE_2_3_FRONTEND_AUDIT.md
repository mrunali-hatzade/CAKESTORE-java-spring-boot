# Financial Reconciliation Stage 2.3 — Frontend Contract Audit & Dashboard UI Plan

**Mode:** Strictly Read-Only Audit  
**Status:** Audit complete; awaiting approval before frontend implementation.

---

## 1. Exact Files Inspected

1. [frontend_v2/types/dailyDashboard.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/types/dailyDashboard.ts) — TypeScript interfaces (`DailyDashboardResponse`, `CollectionMethodItem`, `ChannelBreakdownItem`, `ProductPerformanceItem`)
2. [frontend_v2/lib/api/dailyDashboard.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/dailyDashboard.ts) — API service (`dailyDashboardApi.getDailyDashboard`)
3. [frontend_v2/lib/api/client.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/client.ts) — Centralized `apiClient`
4. [frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx) — Owner daily dashboard UI component
5. [frontend_v2/app/dashboard/owner/page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/page.tsx) — Owner dashboard page mounting `<UnifiedDailySalesSection />` (lines 24, 360)
6. [backend/src/main/java/com/cakeplatform/api/modules/shop/dto/DailyDashboardDto.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/dto/DailyDashboardDto.java) — Authoritative Stage 2.2 backend DTO

---

## 2. Current Dashboard Component Structure

`OwnerDashboardPage` (`app/dashboard/owner/page.tsx:360`) renders `<UnifiedDailySalesSection />`. Inside `UnifiedDailySalesSection.tsx`:
- **State & Fetching:** Manages `fromDate`, `toDate` (initialized from `shop?.timezone` via `getTodayInTimezone`), `rangeError` (`fromDate > toDate` or `> 366` days), `isLoading`, `error`, `data`, and race-safe `fetchSeqRef`.
- **UI States:** Renders loading card, error card with `Retry` button, `rangeError` alert, and empty-sales notice when `data.activeTransactionCount === 0`.
- **Sections:**
  1. **Header:** Title, timezone label (`data?.timezone`), `From` / `To` date inputs, and `Refresh` button.
  2. **A. Daily Sales Overview (`grid-cols-2 lg:grid-cols-4`):** `Product Gross Sales`, `Net Product Revenue`, `Delivery & Tax`, `Total Collected`.
  3. **D. Refund & Discrepancy Notice:** Amber alert for `!data.refundComponentAttributionSupported` or `data.overRefundDiscrepancyAmount > 0`.
  4. **B & C (`grid-cols-1 lg:grid-cols-2`):** `Collections by Method` card and `Settlement Overview` card (`Distinct Date Bases` badge).
  5. **E & F (`grid-cols-1 lg:grid-cols-2`):** `Sales by Channel` card and `Product Performance` card.

---

## 3. Existing API Integration & TypeScript Contract

- `dailyDashboardApi.getDailyDashboard` (`lib/api/dailyDashboard.ts:9-18`) calls `apiClient.get<DailyDashboardResponse>('/api/owner/dashboard/daily?...')`.
- `apiClient` parses and returns JSON directly with **no** field stripping or transformation; all 13 Stage 2.2 backend fields are already present in the HTTP response.
- `DailyDashboardResponse` in `frontend_v2/types/dailyDashboard.ts` is **manually maintained** (not auto-generated).
- No Vitest tests currently exist for `UnifiedDailySalesSection` or `dailyDashboardApi`.

---

## 4. Missing Frontend Fields

All 13 Stage 2.2 fields from `DailyDashboardDto.DailyDashboardResponse` are missing from `frontend_v2/types/dailyDashboard.ts`:
- **Collections:** `bakeryDirectCollected`, `aggregatorCollected`, `cardAcquirerCollected`, `unknownLegacyCollected`
- **Expected Settlements:** `expectedAggregatorSettlement`, `expectedCardAcquirerSettlement`
- **Actual Settlements:** `actualAggregatorSettlement`, `actualCardAcquirerSettlement`
- **Outstanding Settlements:** `outstandingAggregatorSettlement`, `outstandingCardAcquirerSettlement`
- **Over-Settled:** `overSettledAggregatorAmount`, `overSettledCardAcquirerAmount`
- **Legacy Warning:** `unresolvedLegacyFeeEntryCount`

**Null/undefined safety:** `UnifiedDailySalesSection.tsx` already formats numbers safely via `formatInr(value ?? 0)`. All new fields should be defaulted with `?? 0` in the UI so missing/null values render safely as `₹0.00` / `0`.

---

## 5. Proposed UI Layout

Preserve the existing header, 4 top KPI cards, date filters, loading/error/empty states, `Collections by Method`, `Sales by Channel`, and `Product Performance` cards:

1. **A. Collection Overview (inside/paired with Collections card):**
   - Retain `Total Collected` (`data.totalCollected`) in the top KPI card and show collection-source breakdown:
     - `Bakery-Direct Collected` (`data.bakeryDirectCollected`)
     - Nested/indented secondary line under Bakery-Direct: `Includes Card-Acquirer (subset)` (`data.cardAcquirerCollected`)
     - `Aggregator Collected` (`data.aggregatorCollected`)
     - `Unknown Legacy Collected` (`data.unknownLegacyCollected`, shown only when `(data.unknownLegacyCollected ?? 0) > 0`)
     - `Total Collected` summary line (`data.totalCollected`)
   - Retain existing `Collections by Method` (`data.collectionsByMethod`).

2. **B. Settlement Overview:**
   - Retain the existing Combined Settlement lines (`Expected`, `Actual`, `Outstanding`, `Over-Settled Amount`, `Pending Reconciliation Gateway`).
   - Add two visually separated category sub-sections inside/below the Settlement card:
     - **Aggregator Settlement:** Expected (`expectedAggregatorSettlement`), Actual (`actualAggregatorSettlement`), Outstanding (`outstandingAggregatorSettlement`), and Over-Settled (`overSettledAggregatorAmount`, when `> 0`).
     - **Card-Acquirer Settlement:** Expected (`expectedCardAcquirerSettlement`), Actual (`actualCardAcquirerSettlement`), Outstanding (`outstandingCardAcquirerSettlement`), and Over-Settled (`overSettledCardAcquirerAmount`, when `> 0`).

3. **C. Legacy Fee Warning:**
   - When `(data.unresolvedLegacyFeeEntryCount ?? 0) > 0`, display an amber warning banner alongside/below the existing notice area stating how many sales entries have unresolved historical fee attribution (`UNKNOWN_LEGACY`) and that those amounts are not confirmed net receivables.

---

## 6. Visual Representation of `cardAcquirerCollected` Subset

- Render `cardAcquirerCollected` **indented beneath `Bakery-Direct Collected`** with muted styling (`pl-3 border-l-2 border-owner-border text-[11px] text-owner-muted`) and explicit label `Includes Card-Acquirer (subset)`.
- Never place `cardAcquirerCollected` as a peer additive row next to `bakeryDirectCollected` and `aggregatorCollected`, and show a divider above `Total Collected` so owners clearly see `Bakery-Direct + Aggregator (+ Unknown Legacy if > 0) = Total Collected`.

---

## 7. Legacy Warning Behavior

- Trigger condition: `(data.unresolvedLegacyFeeEntryCount ?? 0) > 0`.
- Uses the existing `AlertTriangle` amber banner style (`bg-amber-50/80 border-amber-200 text-amber-900`).
- Copy explicitly notes that `unresolvedLegacyFeeEntryCount` historical entry/entries have `UNKNOWN_LEGACY` fee attribution and are **not** confirmed net receivables (and payout allocation is blocked until fees are attributed).

---

## 8. Currency and Date Handling

- **Date handling:** Preserves `getTodayInTimezone(shop?.timezone)` (`en-CA`, fallback `Asia/Kolkata`), `fromDate <= toDate`, and `<= 366` days validation.
- **Currency handling:** `UnifiedDailySalesSection.tsx` currently uses a local `formatInr` (`₹` + `en-IN` locale), and no shared `formatCurrency` helper was found in `frontend_v2/lib`. Keep `formatInr` (or optionally read `shop?.currency` if present on `OwnerContext`, falling back to `INR` / `₹`) consistently across all new and existing fields.

---

## 9. Responsive Design Considerations

- Preserve `grid-cols-2 lg:grid-cols-4` for the top KPI row and `grid-cols-1 lg:grid-cols-2` for the Collections / Settlement / Channel / Product cards so mobile viewports stack cleanly with no horizontal overflow.
- Use `flex-wrap` / `justify-between gap-2` inside breakdown rows for narrow screens.

---

## 10. Exact Files Expected to Change During Implementation

1. [frontend_v2/types/dailyDashboard.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/types/dailyDashboard.ts)
2. [frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/dashboard/UnifiedDailySalesSection.tsx)
3. New Vitest unit/component test file for `UnifiedDailySalesSection` (e.g., `frontend_v2/__tests__/UnifiedDailySalesSection.test.tsx`).

---

## 11. Risks and Unresolved Questions

1. **Configurable currency:** Confirm whether `OwnerContext` (`shop`) exposes a configurable `currency` field that should be formatted via `Intl.NumberFormat` instead of `formatInr`, or if `INR` (`₹`) remains standard for this view.
2. **Card placement:** Confirm whether `Collections by Source` should be rendered as a sub-section inside the existing `Collections by Method` card or as a separate card above/beside it.

---

## 12. Recommended Implementation Sequence

1. Extend `DailyDashboardResponse` in `frontend_v2/types/dailyDashboard.ts` with all 13 Stage 2.2 fields.
2. Update `UnifiedDailySalesSection.tsx` to render Collection Source hierarchy (with `cardAcquirerCollected` nested under `bakeryDirectCollected`), Aggregator & Card-Acquirer settlement breakdowns alongside the combined summary, and the `unresolvedLegacyFeeEntryCount` warning banner.
3. Add Vitest tests verifying subset rendering, conditional `unknownLegacyCollected` and `overSettled*` visibility, `unresolvedLegacyFeeEntryCount > 0` warning, and zero/empty states.
4. Run `npx tsc --noEmit`, ESLint, and Vitest.
