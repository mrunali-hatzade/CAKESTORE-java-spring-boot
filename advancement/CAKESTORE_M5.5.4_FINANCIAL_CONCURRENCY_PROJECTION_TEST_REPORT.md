# CakeStore — M5.5.4: Financial Concurrency & Projection Test Closure Report

**Date:** 2026-12-22  
**Milestone:** M5 — External Sales Imports & Manual External Orders  
**Mode:** Read-Only Audit + Targeted Test Addition Only  
**Branch:** `development` (all existing uncommitted M4/M5 changes preserved)

---

## 1. Initial Read-Only Findings

Inspection of [ExternalSalesImportService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportService.java) (`processRefundRow`), `SalesEntryRepository.findByShopIdAndSourceChannelAndExternalReferenceWithLock`, [SalesLedgerService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java) (`isProviderCollection`, `isProviderMethod`, `recomputeProjections`), and [ExternalSalesImportConfirmationIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportConfirmationIntegrationTest.java) showed:
- No production financial or concurrency defects exist in the inspected code.
- Most M5.5.4 scenarios were already covered by real PostgreSQL 16 Testcontainers tests in `ExternalSalesImportConfirmationIntegrationTest` and `FinancialReconciliationStage1IntegrationTest`.
- Four narrow test-coverage gaps remained in `ExternalSalesImportConfirmationIntegrationTest`:
  1. Refund attempt against a `VOIDED` sale (only `CANCELLED` was tested in the import spec).
  2. Refundable cap when `customerPayable < netEligibleCollections` (discount lowering `customerPayable` below collected cash).
  3. Explicit assertion on `SalesLedgerAdjustment.refundedAt` being persisted.
  4. Explicit `BAKERY_DIRECT` + `UPI` and category-split (`bakeryDirectCollected`, `aggregatorCollected`, `cardAcquirerCollected`, `expectedAggregatorSettlement`, `expectedCardAcquirerSettlement`) assertions in the import confirmation suite.

---

## 2. Existing Coverage Reused

- **3A (Concurrent refunds against same sale):** `concurrentRefundBatchesAgainstSameSaleEnforceRemainingRefundable` (`ExternalSalesImportConfirmationIntegrationTest`) — uses `CountDownLatch` + real PostgreSQL `PESSIMISTIC_WRITE` lock.
- **3B (Duplicate external refund references):** `concurrentDuplicateExternalRefundReferenceAcrossDifferentSalesProtectedByDbConstraint` (`ExternalSalesImportConfirmationIntegrationTest`) — uses `CountDownLatch` + `uq_sales_adj_shop_ext_refund` partial unique index.
- **3C (Collection sources):** `recomputeProjectionsClassifiesAllCollectionSourcesAccurately` (`OTHER_AGGREGATOR`, `AGGREGATOR`, `ONLINE_GATEWAY`, `BAKERY_DIRECT`+`CARD`, `BAKERY_DIRECT`+`CASH`, `UNKNOWN_LEGACY`+`CARD`) + `FinancialReconciliationStage1IntegrationTest`.
- **3D (Refund eligibility):** `confirmsRefundImportAndPreservesAggregatorSettlement`, `enforcesRefundEligibilityAndDuplicateGuards`.

---

## 3. Missing Coverage Identified & Tests Added

Added **2 focused integration tests** in [ExternalSalesImportConfirmationIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportConfirmationIntegrationTest.java):
1. `rejectsVoidedSaleRefundAndCapsAtCustomerPayableWhenLowerThanCollections()`
2. `verifiesBakeryDirectUpiAndCategorySplitProjections()`

No existing tests were duplicated or weakened, and zero production files were modified.

---

## 4. Exact Concurrency Test Scenarios & Outcomes

Executed against real PostgreSQL 16 Testcontainers (`postgres:16-alpine`):
- `concurrentRefundBatchesAgainstSameSaleEnforceRemainingRefundable`: 2 concurrent threads each attempting ₹600 refund against a ₹1,000 sale (`CountDownLatch`) -> serialized on DB lock; `1` imported, `1` failed; `refundAmount = 600.00`, `netRevenue = 400.00`, `1` `SalesLedgerAdjustment` row persisted. **PASS**
- `concurrentDuplicateExternalRefundReferenceAcrossDifferentSalesProtectedByDbConstraint`: 2 concurrent threads refunding different sales with the same `external_refund_reference` (`RFND-SHARED-1`) -> `uq_sales_adj_shop_ext_refund` (`SQLState 23505`) blocked duplicate; `1` imported, `1` failed. **PASS**

---

## 5. Collection-Source Projection Results

Verified via `recomputeProjectionsClassifiesAllCollectionSourcesAccurately` + `verifiesBakeryDirectUpiAndCategorySplitProjections`:
- `BAKERY_DIRECT` + `UPI`: `bakeryDirectCollected = 400.00`, `aggregatorCollected = 0.00`, `cardAcquirerCollected = 0.00`, `expectedAggregatorSettlement = 0.00`, `expectedCardAcquirerSettlement = 0.00`, `expectedSettlementAmount = 0.00`. **PASS**
- `BAKERY_DIRECT` + `CASH`: `bakeryDirectCollected = 300.00`, `aggregatorCollected = 0.00`, `expectedAggregatorSettlement = 0.00`. **PASS**
- `BAKERY_DIRECT` + `CARD`: `bakeryDirectCollected = 500.00`, `aggregatorCollected = 0.00`, `cardAcquirerCollected = 500.00`, `expectedAggregatorSettlement = 0.00`, `expectedCardAcquirerSettlement = 500.00`. **PASS**
- `OTHER_AGGREGATOR` / `AGGREGATOR` / `ONLINE_GATEWAY`: `aggregatorCollected` and `expectedAggregatorSettlement` populated; `bakeryDirectCollected = 0.00`. **PASS**
- `UNKNOWN_LEGACY` (even with `CARD`): `expectedSettlementAmount = 0.00` (no payment-method fallback). **PASS**

---

## 6. Refund Eligibility & Cap Results

- `VOIDED` sale refund attempt -> rejected (`PARTIAL_SUCCESS`, `failedRows = 2` with over-cap row). **PASS**
- `CANCELLED` sale refund attempt -> rejected. **PASS**
- `customerPayable < netEligibleCollections` (`gross=1000, discount=400 -> payable=600`, `collected=800`) -> ₹650 rejected, ₹600 accepted. **PASS**
- Cumulative partial refunds exceeding remaining refundable -> rejected. **PASS**
- Refund metadata -> `refundResponsibility = BAKERY_DIRECT`, `issuedBy = OWNER`, `refundPaymentMethod = UPI`, `refundedAt != null`. **PASS**
- Customer refunds reduce `netRevenue` without reducing `expectedSettlementAmount` (aggregator receivable). **PASS**

---

## 7. Exact Regression Test Results

Command executed against isolated PostgreSQL 16 Testcontainers:
```
mvn -f backend/pom.xml test "-Dtest=ExternalSalesImportConfirmationIntegrationTest,FinancialReconciliationStage1IntegrationTest,V66PersistenceAndConcurrencyTest,ExternalSalesImportPreviewIntegrationTest"
```

| Metric | Count |
|---|---|
| **Tests run** | **28** |
| **Failures** | **0** |
| **Errors** | **0** |
| **Skipped** | **0** |
| **Outcome** | **BUILD SUCCESS** (2m 53s) |

*(Note: Full backend suite was not run in this targeted stage — only the 4 relevant M5 sales-ledger/import integration suites listed above were executed.)*

---

## 8. Files Changed & Migration/Database Impact

- **Files changed:** [ExternalSalesImportConfirmationIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportConfirmationIntegrationTest.java) (+2 tests), plus this report.
- **Production code changes:** None (0 defects required fixing).
- **Migrations / DDL / Production DB impact:** None.

---

## 9. Remaining Gaps, Risks & Scope Distinction

- **Test coverage completion:** M5.5.4 concurrency, refund eligibility, and collection-source projection test coverage is complete.
- **Implementation defect fixes:** None required.
- **Full M5 acceptance:** Separate from M5.5.4; full backend regression and any remaining M5 UI/E2E gates remain outside this stage.

---

## Final Verdict

**`PASS`**
