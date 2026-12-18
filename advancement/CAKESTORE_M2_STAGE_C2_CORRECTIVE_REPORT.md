# CakeStore — Stage C2 Corrective Pass Completion Report

**Date:** 17 December 2026  
**Milestone:** M2 Stabilization — Stage C2 Corrective Pass  
**Status:** Complete — Awaiting Review (M3 NOT started; no commit, push, merge, or deploy)

---

## 1. Files Changed
1. [SalesLedgerService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java) — Added `recomputeProjections(entry)` at the end of `createManualPosSale` (after initial `SalesEntryCollection` rows are persisted) and `recordManualCollectionInternal` (after `collectedAmount` is updated).
2. [ManualPosServiceIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/ManualPosServiceIntegrationTest.java) — Added `stageC2_posCardSettlementAndSubsequentCollection` (Mixed `CARD ₹1,000 + CASH ₹500 + UPI ₹200` → `expectedSettlementAmount = ₹1,000`; subsequent `CARD ₹300` collection + idempotent retry).
3. [SalesLedgerServiceIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/SalesLedgerServiceIntegrationTest.java) — Added `stageC2_overSettlementOverReversalAndRefundAttribution` (over-settlement discrepancy `expected ₹800 / actual ₹900` + allocation rejection; gateway refund `₹100` vs direct cash refund `₹150`).

---

## 2. Old vs. New Behavior
- **Old:** `createManualPosSale` hardcoded `expectedSettlementAmount = 0.00` and `recordManualCollectionInternal` did not call `recomputeProjections(entry)`, leaving Manual POS `CARD` collections with `expectedSettlementAmount = 0.00`.
- **New:** Both `createManualPosSale` and `recordManualCollectionInternal` call `recomputeProjections(entry)` after persisting `SalesEntryCollection` rows, so `CARD` collections immediately contribute to `expectedSettlementAmount` while `CASH` and `UPI` contribute `0.00`.

---

## 3. Test Results (Executed Outside Sandbox)
- `OwnerRefundControllerTest`: **9/9 Passed**
- `ManualPosServiceIntegrationTest`: **6/6 Passed** (including `stageC2_posCardSettlementAndSubsequentCollection`)
- `OwnerPosControllerTest`: **3/3 Passed**
- `OwnerSalesLedgerControllerTest`: **4/4 Passed**
- `SalesLedgerServiceIntegrationTest`: **5/5 Passed** (including `stageC2_overSettlementOverReversalAndRefundAttribution`)
- **Not Executed:** Full `mvn -B test` suite and frontend checks (no frontend files were modified in this corrective pass).

---

## 4. Confirmations
- Flyway migrations `V1`–`V65` remain unchanged.
- Stage A, Stage B, and Stage C1 behavior remains intact.
- Manual POS `CARD` refund settlement attribution remains deferred.
- No commit, push, merge, or deployment occurred; M3 was not started.
