# Financial Reconciliation Stage 2.2 — Read-Only Financial Classification Audit

**Mode:** Strictly Read-Only Audit  
**Status:** VERIFIED — Classification rules are consistent, hierarchical (`CARD_ACQUIRER ⊂ BAKERY_DIRECT`), and free of double-counting in `totalCollected` and `expectedSettlement`.

---

## 1. Exact Methods and Code Locations Inspected

1. **[SalesLedgerService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java)**
   - `isProviderMethod(String paymentMethod)` (lines 257–265)
   - `isBakeryDirectCollection(SalesEntryCollection col)` (lines 267–272)
   - `isAggregatorCollection(SalesEntryCollection col)` (lines 274–284)
   - `isCardAcquirerCollection(SalesEntryCollection col)` (lines 286–288)
   - `calculateBakeryDirectCollected`, `calculateAggregatorCollected`, `calculateCardAcquirerCollected` (lines 290–312)
   - `recomputeProjections(SalesEntry entry)` (lines 314–443)
2. **[OwnerDailyDashboardService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardService.java)**
   - `getDailyDashboard(...)`: `expectedAggregatorSettlement` / `expectedCardAcquirerSettlement` aggregation (lines 163–175), `SalesEntryCollection` classification loop (lines 303–326), `SalesSettlementAllocation` loop (lines 331–342), and reconciliation formulas (lines 344–355).
3. **[DailyDashboardDto.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/shop/dto/DailyDashboardDto.java)**
   - `DailyDashboardResponse` record (lines 11–62).
4. **[OwnerDailyDashboardServiceTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/shop/service/OwnerDailyDashboardServiceTest.java)**
   - `stage2_2_categorySplitCollectionsSettlementsAndLegacyVisibility` (lines 636–807).

---

## 2. Bakery-Direct & Card-Acquirer Relationship and Classification Rules

From `SalesLedgerService.java` (lines 257–288):

| Category | Predicate | Allowed `collectionSource` | Allowed `paymentMethod` |
| :--- | :--- | :--- | :--- |
| **BAKERY_DIRECT** | `isBakeryDirectCollection(col)` | `BAKERY_DIRECT` (case-insensitive) | All (`CASH`, `UPI`, `CARD`, `CARD_POS`, `ONLINE_GATEWAY`, `OTHER`) |
| **CARD_ACQUIRER** | `isCardAcquirerCollection(col)` | `BAKERY_DIRECT` (via `isBakeryDirectCollection`) | `CARD`, `CARD_POS`, `ONLINE_GATEWAY` (via `isProviderMethod`) |
| **AGGREGATOR** | `isAggregatorCollection(col)` | `ZOMATO`, `SWIGGY`, `AGGREGATOR`, `OTHER_AGGREGATOR`, `ONLINE_GATEWAY` | All |
| **UNKNOWN_LEGACY** | `OwnerDailyDashboardService` `else if` branch | `UNKNOWN_LEGACY` (case-insensitive) | All |

**Conclusion:** **`CARD_ACQUIRER` is a strict hierarchical subset of `BAKERY_DIRECT`** (`isCardAcquirerCollection` requires `isBakeryDirectCollection(col) && isProviderMethod(col.getPaymentMethod())`), whereas `BAKERY_DIRECT`, `AGGREGATOR`, and `UNKNOWN_LEGACY` are mutually exclusive.

*(Note: In PostgreSQL V65 `sales_entry_collections_payment_method_check`, persisted `SalesEntryCollection.payment_method` values are constrained to `'CASH', 'UPI', 'CARD', 'OTHER'`, while `isProviderMethod()` defensively supports `CARD`, `CARD_POS`, and `ONLINE_GATEWAY`.)*

---

## 3. Double-Counting Verification (Hypothetical Dataset)

Given:
- Bakery-direct `CASH`: ₹1,000
- Bakery-direct `UPI`: ₹2,000
- Bakery-direct `CARD`: ₹3,000
- Bakery-direct `CARD_POS`: ₹1,500
- Bakery-direct `ONLINE_GATEWAY`: ₹2,500
- `ZOMATO`: ₹4,000
- `SWIGGY`: ₹3,000

Exact outputs from `OwnerDailyDashboardService.java` (lines 308–329):
- **`bakeryDirectCollected`:** `1,000 + 2,000 + 3,000 + 1,500 + 2,500` = **₹10,000**
- **`aggregatorCollected`:** `4,000 + 3,000` = **₹7,000**
- **`cardAcquirerCollected`:** `3,000 + 1,500 + 2,500` = **₹7,000**
- **`unknownLegacyCollected`:** **₹0**
- **`totalCollected`:** `1,000 + 2,000 + 3,000 + 1,500 + 2,500 + 4,000 + 3,000` = **₹17,000**

**Metric relationship:**
- `bakeryDirectCollected`, `aggregatorCollected`, and `unknownLegacyCollected` are **mutually exclusive and additive** (`10,000 + 7,000 + 0 = 17,000 = totalCollected`).
- `cardAcquirerCollected` is **hierarchical** (the card/acquirer subset of `bakeryDirectCollected`).
- **No double counting in `totalCollected`:** `totalCollected` sums `collectionByMethod.values()`, where `collectionByMethod.merge(method, amt, BigDecimal::add)` executes **once** per `SalesEntryCollection` row (line 312), independent of the category branches (lines 314–325).

---

## 4. Expected Settlement Consistency

- In `SalesLedgerService.recomputeProjections(entry)` (lines 375–431):
  - `aggregator` uses `calculateAggregatorCollected(posCollections)` (`isAggregatorCollection`).
  - `cardAcquirer` uses `calculateCardAcquirerCollected(posCollections)` (`isCardAcquirerCollection`).
  - `expectedAggregatorSettlement` is derived from `aggregator` minus `AGGREGATOR` deductions/fees plus `AGGREGATOR` recoveries.
  - `expectedCardAcquirerSettlement` is derived from `cardAcquirer` minus `CARD_ACQUIRER` deductions/fees plus `CARD_ACQUIRER` recoveries.
  - Direct `CASH` and `UPI` collections satisfy `isBakeryDirectCollection = true` and `isProviderMethod = false`, so they are **never** included in `cardAcquirer` or `expectedCardAcquirerSettlement`, nor in `aggregator` or `expectedAggregatorSettlement`.
  - Because `isAggregatorCollection` and `isCardAcquirerCollection` are mutually exclusive on `collectionSource`, no collection is ever included in both `expectedAggregatorSettlement` and `expectedCardAcquirerSettlement`.
- **No mismatch** exists between dashboard collection classification and persisted expected settlement classification (both call the exact same `SalesLedgerService` predicates).

---

## 5. `ONLINE_GATEWAY` Classification

- **Direct bakery `ONLINE_GATEWAY`** (`collectionSource = "BAKERY_DIRECT"`, `paymentMethod = "ONLINE_GATEWAY"`):
  - `isBakeryDirectCollection` -> `true` (`bakeryDirectCollected`)
  - `isCardAcquirerCollection` -> `true` (`cardAcquirerCollected`)
  - `isAggregatorCollection` -> `false`
- **Aggregator `ONLINE_GATEWAY`** (`collectionSource = "ONLINE_GATEWAY"`):
  - `isBakeryDirectCollection` -> `false`
  - `isCardAcquirerCollection` -> `false`
  - `isAggregatorCollection` -> `true` (`aggregatorCollected`)

Classification is governed by `collectionSource` (plus `paymentMethod` only *within* `BAKERY_DIRECT`), never by `paymentMethod` alone.

---

## 6. Existing Financial Totals & Test Evidence

- `totalCollected` and `collectionsByMethod` are computed via `collectionByMethod` identically to Stage 2.1.
- Combined `expectedSettlement`, `actualSettlement`, `outstandingSettlement`, `overSettledAmount`, and `pendingReconciliationGatewayAmount` are untouched by the new category-split fields.
- **Test evidence (observed in Stage 2.2 run):**
  - `mvn -f backend/pom.xml -B test "-Dtest=OwnerDailyDashboardServiceTest,FinancialReconciliationStage1IntegrationTest,SalesLedgerServiceIntegrationTest"` -> **Tests run: 20, Failures: 0, Errors: 0, Skipped: 0** (`BUILD SUCCESS`), including `OwnerDailyDashboardServiceTest.stage2_2_categorySplitCollectionsSettlementsAndLegacyVisibility` (verifying `bakeryDirectCollected = 500`, `cardAcquirerCollected = 250`, `aggregatorCollected = 1000`, `unknownLegacyCollected = 75`, and `totalCollected = 1575`).
