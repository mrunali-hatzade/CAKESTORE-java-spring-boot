# CakeStore — Stage C2 Completion Report (Financial Logic Implementation)

**Date:** 17 December 2026  
**Milestone:** M2 Stabilization — Stage C2 Only  
**Status:** Complete — Awaiting Review (M3 NOT started; no commit, push, merge, or deploy)

---

## 1. Files Changed
1. [SalesLedgerService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java) — C2-A & C2-B (`reconcileOrder`, `recomputeProjections`, `isProviderMethod`).
2. [SalesLedgerDtos.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/dto/SalesLedgerDtos.java) — C2-C (`overSettledAmount` added to `SalesLedgerSummaryDTO`).
3. [OwnerSalesLedgerController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerSalesLedgerController.java) — C2-C (`overSettledAmount = max(0, actualSettlement - expectedSettlement)` in `getSummary`).
4. [SalesLedgerServiceIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/SalesLedgerServiceIntegrationTest.java) — Updated settlement test to use `ONLINE_GATEWAY` collections + added `stageC2_gatewaySettlementAndCorrectionReversals`.
5. [OwnerSalesLedgerControllerTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/OwnerSalesLedgerControllerTest.java) — Updated `orderA` setup to include `ONLINE_GATEWAY` collection (`550.00`).

---

## 2. Old vs. New Settlement Formulas

- **Old (`recomputeProjections`):**
  `expectedSettlementAmount = max(0, grossAmount - discountAmount - platformFeeAmount - gatewayFeeAmount)` (used total sale gross regardless of collection method, and ignored refunds).
- **New (`recomputeProjections` + `isProviderMethod`):**
  - **Provider methods:** `ONLINE_GATEWAY`, `CARD_POS`, `CARD`.
  - **Direct / Unclassified methods (`0` expected settlement):** `CASH`, `MANUAL_UPI`, `UPI`, `UNKNOWN_LEGACY`, `OTHER`.
  - **Formula:**
    `expectedSettlementAmount = max(0, providerCollections - attributableProviderRefunds - providerCorrectionReversals - platformFeeAmount - gatewayFeeAmount)`
  - **`overSettledAmount` (`SalesLedgerSummaryDTO`):** `max(0, actualSettlement - expectedSettlement)`
  - **`outstandingSettlement` (`SalesLedgerSummaryDTO`):** `max(0, expectedSettlement - actualSettlement)`

---

## 3. Correction Reversals (`reconcileOrder`)
- Resolves `CORRECTION_REVERSAL` via `originalCollectionId` against `collectionsById` on the same order & shop (throws `IllegalStateException` if missing/cross-order).
- Subtracts reversal from `collectedAmount` and throws `IllegalStateException` if cumulative reversals make `collectedAmount < 0` (never silently clamps).
- Records `SalesLedgerAdjustment(adjustmentType="CORRECTION")` idempotently via `TXN_REVERSAL_<id>` (never inflates `refundAmount`).

---

## 4. Test Results (Executed Outside Sandbox)
- `ManualPosServiceIntegrationTest`: **Passed**
- `OwnerPosControllerTest`: **3/3 Passed**
- `SalesLedgerServiceIntegrationTest` (4/4, including `stageC2_gatewaySettlementAndCorrectionReversals`): **Passed**
- `OwnerSalesLedgerControllerTest`: **4/4 Passed** (`BUILD SUCCESS`)
- *(Full backend suite & frontend Vitest/build were not re-run in Stage C2; no frontend files were modified.)*

---

## 5. Deferred Limitations & Confirmations
- **Deferred (Schema-Dependent):** Manual POS `CARD` refund settlement attribution, `delivery_refund_amount`, `tax_treatment` (`INCLUSIVE`/`EXCLUSIVE`), and `OrderPriceAdjustment` component-level deltas.
- **Confirmed:** Flyway migrations (`V1`–`V65`) unchanged; Stage A/B/C1 behavior intact; no commit, push, merge, or deploy; M3 not started.
