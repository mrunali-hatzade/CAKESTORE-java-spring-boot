# CakeStore — Phase 2.10.8C — Slice 2C-1 Verification Amendment
## Classification Safety Review & Read-Only Proof

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Phase:** Phase 2.10.8C — Slice 2C-1 (Verification & Corrective Amendment)  
**Mode:** STRICTLY READ-ONLY AUDIT — NO BACKFILL / NO SCHEMA CHANGES  
**Status:** **VERIFIED & AMENDED**

---

## 1. Actual Files Inspected

- [`LegacyPaymentClassifier.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentClassifier.java)
- [`LegacyPaymentAuditService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditService.java)
- [`LegacyPaymentAuditController.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditController.java)
- [`LegacyPaymentAuditTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditTest.java)
- [`PaymentRepository.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/PaymentRepository.java)
- [`Order.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/order/Order.java)
- [`Payment.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/Payment.java)
- [`RetailPaymentLedgerPostgresIntegrationTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/ledger/RetailPaymentLedgerPostgresIntegrationTest.java)
- [`SubscriptionPlan.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionPlan.java)

---

## 2. Findings & Identified Risks

1. **Overly Permissive `LEGACY_COD` Auto-Approval Risk:**
   - **Finding:** `LegacyPaymentClassifier` previously set `requiresManualReview = false` and `recommendedNextAction = "Backfill as LEGACY_COD_RECORDED (subject to reconciliation)"` whenever `order.paidAt != null`, `order.transactionId == "CASH_COLLECTED"`, or `order.paymentNotes` was non-blank.
   - **Risk:** Legacy COD markers (`paidAt`, `paymentNotes`, `CASH_COLLECTED`) are self-reported or status-derived and do **not** constitute independent proof of actual cash collection. Auto-approving them for backfill would risk recording uncollected cash as settled ledger revenue.

2. **Amount Conflict & Partial Advance Handling:**
   - **Finding:** Matched `Payment` records with `amount == null` were grouped into `DUPLICATE_OR_CONFLICTING_EVIDENCE` instead of `INSUFFICIENT_EVIDENCE`. Additionally, `ADVANCE_PAID` orders with a genuine partial gateway `Payment` (`0 < payment.amount < order.totalAmount`) were flagged as `DUPLICATE_OR_CONFLICTING_EVIDENCE` before reaching the `LEGACY_ADVANCE_AMBIGUOUS` rule.
   - **Risk:** Conflated missing data with confirmed conflict, and obscured partial-advance custom orders behind a duplicate/conflict label.

3. **Payment Linkage, Collision & Defense-in-Depth Gaps:**
   - **Finding:**
     - `LegacyPaymentAuditService` checked duplicate `Order.transactionId` across orders, but did **not** check duplicate `Order.razorpayOrderId` or whether the same `Payment.id` was matched by multiple orders in the shop.
     - `LegacyPaymentClassifier` did not defensively filter out cross-shop or subscription `Payment` records (`subscription != null || plan != null`) if passed directly outside the repository query.
     - `VERIFIED_GATEWAY_PAYMENT` did not check `refundedPayments.isEmpty()`, nor did it distinguish direct gateway linkage (`Order.transactionId == providerPaymentId` or `Order.razorpayOrderId == providerOrderId`) from indirect `failureReason = 'ORDER:' + orderNumber` linkage.

---

## 3. Changes Made

### [`LegacyPaymentClassifier.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentClassifier.java)
- **COD Safety:** Preserved `LEGACY_COD` classification and `MEDIUM`/`LOW` confidence distinction, but enforced **`requiresManualReview = true` for all `LEGACY_COD` items** and updated `recommendedNextAction` to explicitly require owner verification before backfill.
- **Amount Discrepancy Refinement:**
  - `Payment.amount == null` now classifies as `INSUFFICIENT_EVIDENCE` (`requiresManualReview = true`).
  - `ADVANCE_PAID` orders with a matched partial `Payment` (`0 < amount < order.totalAmount`) classify as `LEGACY_ADVANCE_AMBIGUOUS` (`requiresManualReview = true`) with both amounts recorded in `evidenceSummary`.
  - All other `Payment.amount != order.totalAmount` discrepancies remain `DUPLICATE_OR_CONFLICTING_EVIDENCE` (`NONE`, `requiresManualReview = true`) with clearer diagnostic wording.
- **Linkage & Defense-in-Depth:**
  - Defensively excludes `Payment` objects with `subscription != null`, `plan != null`, or mismatched `shop.id`, and sorts matched payments deterministically by `Payment.id`.
  - Flags mixed `COMPLETED` + `REFUNDED` payments on the same order as `DUPLICATE_OR_CONFLICTING_EVIDENCE`.
  - Requires direct gateway ID linkage (`Order.transactionId == providerPaymentId` or `Order.razorpayOrderId == providerOrderId`) for `HIGH`-confidence `VERIFIED_GATEWAY_PAYMENT` (`requiresManualReview = false`). Indirect `ORDER:<orderNumber>` linkage without gateway IDs on `Order` is downgraded to `MEDIUM` confidence with `requiresManualReview = true`.

### [`LegacyPaymentAuditService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditService.java)
- Added `rzpOrderIdCounts` and `paymentMatchCounts` in the first bounded scan (`BATCH_SIZE = 200`) to detect colliding `razorpayOrderId` references and `Payment` records matched by more than one `Order`.
- Extracted deterministic `matchPaymentsForOrder(...)` sorted by `Payment.id`.

---

## 4. Tests Added & Updated

- **Updated [`LegacyPaymentAuditTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditTest.java)** (9 unit tests total):
  - Updated `classify_codVariants` to assert `requiresManualReview == true` even when `paidAt` and `CASH_COLLECTED` are present.
  - Added `classify_partialAdvanceAndNullAmount` (verifies `ADVANCE_PAID` partial payment -> `LEGACY_ADVANCE_AMBIGUOUS` and `null` amount -> `INSUFFICIENT_EVIDENCE`).
  - Added `classify_crossShopSubscriptionAndIndirectLinkage` (verifies defensive exclusion of cross-shop/subscription `Payment`s and `requiresManualReview == true` for indirect `ORDER:`-note-only linkage).
  - Added `runDryRunAudit_collisionAndSentinelHandling` (verifies `Payment` collision across orders flags `DUPLICATE_OR_CONFLICTING_EVIDENCE` while `CASH_COLLECTED` sentinel across COD orders does not).
- **Created [`LegacyPaymentAuditReadOnlyPostgresIntegrationTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditReadOnlyPostgresIntegrationTest.java)** (1 Testcontainers PostgreSQL integration test):
  - Exercises the full `LegacyPaymentAuditController` -> `LegacyPaymentAuditService` -> `PaymentRepository` / `OrderRepository` / `OrderPaymentTransactionRepository` -> `LegacyPaymentClassifier` call chain against a real Flyway-migrated PostgreSQL 16 V60 schema.

---

## 5. Exact Executed Test Results

Command executed in `D:\PROJECTS\CAKE SAAs1\backend`:

```powershell
$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; cd backend; mvn test "-Dtest=LegacyPaymentAuditTest,LegacyPaymentAuditReadOnlyPostgresIntegrationTest" -DargLine="-Dapi.version=1.44" -s "C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml"
```

Observed results:
- `LegacyPaymentAuditReadOnlyPostgresIntegrationTest`: **Tests run: 1, Failures: 0, Errors: 0, Skipped: 0**
- `LegacyPaymentAuditTest`: **Tests run: 9, Failures: 0, Errors: 0, Skipped: 0**
- **Aggregate:** **Tests run: 10, Failures: 0, Errors: 0, Skipped: 0** — **`BUILD SUCCESS`**

---

## 6. Read-Only Verification Evidence

In `LegacyPaymentAuditReadOnlyPostgresIntegrationTest.auditEndpoint_isStrictlyReadOnlyAndTenantIsolated`:
- Seeded `shopA` (verified gateway order with an existing V60 `order_payment_transactions` row, COD order with `paidAt` + `CASH_COLLECTED`, and a shop subscription `Payment`) plus `shopB` (cross-shop order).
- Executed `LegacyPaymentAuditController.getLegacyPaymentDryRunAudit(...)` as `ownerA` with `ROLE_SHOP_OWNER` authentication context.
- Verified:
  - `shopB` orders and `shopA` subscription `Payment` were excluded (`totalRecordsExamined == 2`, `alreadyInLedgerCount == 1`).
  - `LEGACY_COD` item had `requiresManualReview == true`.
  - Pre- and post-execution row counts were identical across `orders`, `payments`, `order_payment_transactions`, `order_payment_intents`, `order_refund_requests`, and `order_price_adjustments`, and `SELECT id, payment_status, order_status, financial_status, total_amount FROM orders ORDER BY id` was identical before and after execution.

---

## 7. Remaining Limitations & Scope Confirmation

- **Remaining Limitations:**
  - `LegacyPaymentAuditService` loads retail `Payment` records for a single shop into hash maps during the shop audit; while orders are scanned in `BATCH_SIZE = 200` pages, shops with unusually large retail `payments` tables could still allocate memory proportional to that shop's `payments` count.
  - Historical orders edited after payment (e.g., total increased/decreased without an `order_price_adjustments` row) cannot be automatically distinguished from genuine payment mismatches using legacy columns alone and will continue to require manual review.
- **Scope Confirmation:** No backfill, ledger writes, schema changes, Flyway migrations, frontend edits, production/Supabase access, or git commits/pushes were performed. Slice 2C-2 was not started.
