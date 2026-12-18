# CakeStore — Stage C1 Completion Report (Technical & Security Remediation)

**Date:** 17 December 2026  
**Milestone:** M2 Stabilization — Stage C1 Only  
**Status:** Complete — Awaiting Review (Stage C2 & M3 NOT started)

---

## A. Git Change Summary
- **Branch:** `development` (uncommitted; no commit, push, merge, or deploy performed).
- **Modified in Stage C1:**
  - `backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerPosController.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/salesledger/OwnerSalesLedgerController.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerRefundController.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/order/controller/WebhookController.java`
  - `backend/src/test/java/com/cakeplatform/api/modules/salesledger/ManualPosServiceIntegrationTest.java`
  - `backend/src/test/java/com/cakeplatform/api/modules/payment/controller/OwnerRefundControllerTest.java`
- **Preserved:** All existing M2 Manual POS files, Stage A/B changes, Flyway migrations (`V1`–`V65`), and `reconcileOrder` / `recomputeProjections` financial formulas.

---

## B. Fix-by-Fix Report (C1-A through C1-F)

### C1-A — Sales Ledger Null Safety (`SalesLedgerService.java`)
- **Problem:** `voidManualPosSale`, `recordManualRefund`, and `correctManualPosSale` did not check `entry.getSourceOrder() != null`, allowing Manual POS mutations on order-linked `SalesEntry` rows.
- **Fix:** Added `if (entry.getSourceOrder() != null) { throw new IllegalStateException(...); }` to all three methods, matching `recordManualCollectionInternal`.

### C1-B — Idempotency Corrections (`SalesLedgerService.java`)
- **Problem:** `voidManualPosSale` checked `VOIDED`/`CANCELLED` before `idempotencyKey` (breaking retries), and `recordManualRefund` / `correctManualPosSale` / `voidManualPosSale` queried `findByShopIdAndIdempotencyKey` without verifying `salesEntryId`.
- **Fix:** Extracted `isIdempotentRetryForEntry(shopId, salesEntryId, idempotencyKey)` which verifies `existing.get().getSalesEntry().getId().equals(salesEntryId)` (throwing `IllegalArgumentException` on cross-entry reuse) and is invoked *before* terminal-status checks.

### C1-C — Invalid Financial State Transitions (`SalesLedgerService.java`)
- **Problem:** `correctManualPosSale` allowed reducing `grossAmount` below `collectedAmount` and mutating `VOIDED`/`CANCELLED` entries; `recordManualRefund` allowed refunding `VOIDED`/`CANCELLED` entries.
- **Fix:** Rejected `VOIDED`/`CANCELLED` mutations in both methods and rejected `newGross < collectedAmount` in `correctManualPosSale`.

### C1-D — Tax Input Validation (`SalesLedgerService.java`)
- **Problem:** `createManualPosSale` did not validate `taxAmount >= 0`, risking a 500 `DataIntegrityViolationException`.
- **Fix:** Added `if (cmd.taxAmount() != null && cmd.taxAmount().compareTo(BigDecimal.ZERO) < 0) { throw new IllegalArgumentException("Tax amount must not be negative"); }` while preserving `NULL` for unknown tax.

### C1-E — Tenant & Subscription Access Security
- **Fix:**
  - `OwnerPosController` (8 endpoints) & `OwnerSalesLedgerController` (7 endpoints): switched `validateDashboardAccess` → `getValidShopForOwner`.
  - `OwnerRefundController` (8 endpoints): switched `getShopByOwnerId` → `validateOrderFulfillmentAccess` (enforces `SUSPENDED` check).

### C1-F — Webhook & Payment Security (`WebhookController.java`)
- **Fix:**
  - Caught `DataIntegrityViolationException` around `webhookEventRepository.saveAndFlush(webhookEvent)` to return `200 OK` idempotently on concurrent duplicate webhooks.
  - Rejected `amountObj == null` with `400 Bad Request` (`"Missing payment amount"`) in Case A (Customer Order Payment).
  - Added shop-ownership check in `savePaymentRecordIdempotent` (`payment.getShop() != null && !payment.getShop().getId().equals(order.getShop().getId())`).

---

## C. Test Results

Executed outside sandbox (`BypassSandbox: true`) in `backend/`:
1. `mvn -B test "-Dtest=ManualPosServiceIntegrationTest,OwnerPosControllerTest,OwnerSalesLedgerControllerTest,OwnerRefundControllerTest,WebhookControllerIntegrationTest"`:
   - `WebhookControllerIntegrationTest`: **Passed**
   - `ManualPosServiceIntegrationTest` (including new `stageC1_guardsAndIdempotency` test): **Passed**
   - `OwnerPosControllerTest`: **3/3 Passed**
   - `OwnerSalesLedgerControllerTest`: **4/4 Passed**
   - `OwnerRefundControllerTest`: Initially 8/9 failed due to mock stubbing `getShopByOwnerId` instead of `validateOrderFulfillmentAccess`; updated mock in `OwnerRefundControllerTest.java` and re-ran.
2. `mvn -B test "-Dtest=OwnerRefundControllerTest"`: **9/9 Passed** (`BUILD SUCCESS`).

*(Full backend suite and frontend tests were not re-run in C1; no frontend files were modified.)*

---

## D. Deferred Issues & Stage C2 Readiness

- **Deferred to Stage C2 (Not Started):** `SalesLedgerService.reconcileOrder` (`Order.totalAmount` + `OrderPriceAdjustment` + `CORRECTION_REVERSAL`), `recomputeProjections` (`deliveryCharge` separation, `totalRefunds` in `expectedSettlementAmount`, COD vs online gateway settlement classification), and `SubscriptionService` / `OwnerDashboardService` multi-subscription fixes.
- **Stage C2 Readiness:** Ready to plan/implement once you review Stage C1 and authorize Stage C2.
