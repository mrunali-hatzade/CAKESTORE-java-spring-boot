# Financial Reconciliation Stage 2.2 — Completion Report

**Status:** PASSED (Stage 2.2 acceptance criteria met)  
**Scope:** Category-Split Financial Aggregation & `DailyDashboardDto` Extension (Backend Only)

---

## 1. Exact Files Changed

1. [DailyDashboardDto.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/dto/DailyDashboardDto.java)
2. [OwnerDailyDashboardService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardService.java)
3. [OwnerDailyDashboardServiceTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardServiceTest.java)

*(No frontend files, no Flyway migrations, no entity changes, and no repository changes were needed.)*

---

## 2. New DTO Fields and JSON Names

Appended to `DailyDashboardResponse` in [DailyDashboardDto.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/dto/DailyDashboardDto.java), initialized to `BigDecimal.ZERO` / `0L`:
- `bakeryDirectCollected`
- `aggregatorCollected`
- `cardAcquirerCollected`
- `unknownLegacyCollected`
- `expectedAggregatorSettlement`
- `expectedCardAcquirerSettlement`
- `actualAggregatorSettlement`
- `actualCardAcquirerSettlement`
- `outstandingAggregatorSettlement`
- `outstandingCardAcquirerSettlement`
- `overSettledAggregatorAmount`
- `overSettledCardAcquirerAmount`
- `unresolvedLegacyFeeEntryCount`

All existing combined fields (`expectedSettlement`, `actualSettlement`, `outstandingSettlement`, `overSettledAmount`, `pendingReconciliationGatewayAmount`, `totalCollected`, `collectionsByMethod`, etc.) remain present, in original order, and semantically unchanged.

---

## 3. Classification Logic

`OwnerDailyDashboardService` reuses the authoritative `SalesLedgerService` classification helpers on `SalesEntryCollection` (`se.sourceOrder IS NULL`, filtered by `collectedAt`):
- **BAKERY_DIRECT (`bakeryDirectCollected`):** `salesLedgerService.isBakeryDirectCollection(col)` (`collectionSource = "BAKERY_DIRECT"` across `CASH`, `UPI`, `CARD`, `OTHER` — never inferred from payment method alone).
- **CARD_ACQUIRER (`cardAcquirerCollected`):** `salesLedgerService.isCardAcquirerCollection(col)` (`isBakeryDirectCollection(col) && isProviderMethod(col.getPaymentMethod())`, i.e., `CARD`, `CARD_POS`, `ONLINE_GATEWAY` under `BAKERY_DIRECT`).
- **AGGREGATOR (`aggregatorCollected`):** `salesLedgerService.isAggregatorCollection(col)` (`collectionSource` in `ZOMATO`, `SWIGGY`, `AGGREGATOR`, `OTHER_AGGREGATOR`, `ONLINE_GATEWAY`). Disjoint from `BAKERY_DIRECT`.
- **UNKNOWN_LEGACY (`unknownLegacyCollected`):** `collectionSource = "UNKNOWN_LEGACY"` — never silently placed into `BAKERY_DIRECT`, `AGGREGATOR`, or `CARD_ACQUIRER`.

---

## 4. Expected and Actual Settlement Formulas

- **Expected Settlements (Sale-Date Basis, active `SalesEntry` rows in `windowEntries`):**
  - Reuses persisted `SalesEntry.expectedAggregatorSettlement` and `SalesEntry.expectedCardAcquirerSettlement` computed by `SalesLedgerService.recomputeProjections(entry)` (incorporating Stage 1 settlement deductions, recoveries, explicit fees, and excluding `NATIVE_GATEWAY` / `VOIDED` / `CANCELLED` entries).
- **Actual Settlements (Payout-Date Basis, `SalesSettlementAllocation` joined to `SalesSettlementBatch.payoutDate`):**
  - `actualAggregatorSettlement`: sum of `allocatedAmount` where `settlementCategory = "AGGREGATOR"`.
  - `actualCardAcquirerSettlement`: sum of `allocatedAmount` where `settlementCategory = "CARD_ACQUIRER"`.
- **Category-Split Reconciliation:**
  - `outstandingAggregatorSettlement = max(0, expectedAggregatorSettlement - actualAggregatorSettlement)`
  - `overSettledAggregatorAmount = max(0, actualAggregatorSettlement - expectedAggregatorSettlement)`
  - `outstandingCardAcquirerSettlement = max(0, expectedCardAcquirerSettlement - actualCardAcquirerSettlement)`
  - `overSettledCardAcquirerAmount = max(0, actualCardAcquirerSettlement - expectedCardAcquirerSettlement)`

---

## 5. Date-Basis Verification

- `SalesEntry` expected metrics (`expectedAggregatorSettlement`, `expectedCardAcquirerSettlement`, `unresolvedLegacyFeeEntryCount`): `SalesEntry.saleDate` in `[startInstant, endInstant)` in the shop's timezone (`operatingHoursService.resolveZoneId(shop.getTimezone())`).
- `SalesEntryCollection` (`bakeryDirectCollected`, `aggregatorCollected`, `cardAcquirerCollected`, `unknownLegacyCollected`): `SalesEntryCollection.collectedAt` in `[startInstant, endInstant)`.
- `SalesSettlementAllocation` (`actualAggregatorSettlement`, `actualCardAcquirerSettlement`): `SalesSettlementBatch.payoutDate` in `[startInstant, endInstant)`.
- Native `Order`: canonical UTC `Order.createdAt` in `[startUtc, endUtc)`.

---

## 6. Historical `NULL` and `NATIVE_GATEWAY` Handling

- Allocations with `settlementCategory = NULL` or `"NATIVE_GATEWAY"` contribute **only** to combined `actualSettlement` and are excluded from `actualAggregatorSettlement` and `actualCardAcquirerSettlement`.
- Native `Order` `SalesEntry` rows (`sourceOrder != null`) contribute `0` to `expectedAggregatorSettlement` and `expectedCardAcquirerSettlement`.

---

## 7. `UNKNOWN_LEGACY` Count Methodology

- `unresolvedLegacyFeeEntryCount` counts distinct active `SalesEntry` records (`sourceOrder == null`, not `VOIDED`/`CANCELLED`) in `windowEntries` where `feeAttributionStatus = "UNKNOWN_LEGACY"` and `(platformFeeAmount > 0 || gatewayFeeAmount > 0)`, matching `SalesSettlementService.validateFeeAttributionSafety(...)`.
- Entries with `UNKNOWN_LEGACY` and zero fees are excluded.

---

## 8. Voided / Cancelled Collection Handling

- `SalesEntryCollectionRepository.findPosAndExternalCollectionsInWindow(...)` preserves collections attached to `VOIDED`/`CANCELLED` `SalesEntry` records in `totalCollected`, `collectionsByMethod`, and category collection totals without silently discarding real money movements or fabricating refunds.
- *(Limitation note: `DailyDashboardDto` does not add a separate `voidedCollected` field in Stage 2.2 per the locked DTO field list; the Stage 2.1/2.2 aggregation preserves these collections cleanly.)*

---

## 9. Tenant Isolation & Backward Compatibility

- All queries remain strictly scoped to `shopId` resolved from `shopAccessValidator.validateDashboardAccess(ownerId)`.
- Verified in `OwnerDailyDashboardServiceTest.stage2_2_categorySplitCollectionsSettlementsAndLegacyVisibility` that overlapping Shop B sales, collections, allocations, and legacy fee entries do not leak into Shop A.
- All existing combined DTO metrics and Stage 1 / Stage 2.1 tests continue to pass unchanged.

---

## 10. Performance & Schema Impact

- **Performance:** Preserves all Stage 2.1 date-bounded and bulk queries with zero N+1 loops and zero full-history table loads.
- **Database / Migrations:** None. No Flyway migrations or schema modifications were made.

---

## 11. Exact Test Commands and Results

- `mvn -f backend/pom.xml -B test "-Dtest=OwnerDailyDashboardServiceTest,FinancialReconciliationStage1IntegrationTest,SalesLedgerServiceIntegrationTest"`
  - **Result:** `Tests run: 20, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`), including 8/8 in `OwnerDailyDashboardServiceTest`.

*(Note: Targeted dashboard, Stage 1, and SalesLedger integration suites ran and passed; the full 1,378+ test suite was not run in this stage.)*

---

## 12. Remaining Risks & Acceptance Status

- **Remaining decisions:** Frontend Stage 2 UI consumption of the new `DailyDashboardResponse` fields (when authorized) and whether a future UI badge should surface `voidedCollected` separately.
- **Acceptance Status:** **PASSED.**
