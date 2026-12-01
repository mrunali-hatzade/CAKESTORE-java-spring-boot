# CakeStore — Phase 2.10.8L.2 Completion Report
## Razorpay Webhook → Immutable Retail Payment Ledger Integration

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Stack:** Spring Boot 3.3.2, Java 17, PostgreSQL 16, Flyway, Razorpay  
**Date:** November 28, 2026  
**Status:** COMPLETE & VERIFIED

---

## 1. Executive Summary

Phase 2.10.8L.2 successfully integrates the asynchronous Razorpay webhook payment capture pathway (`payment.captured`) into CakeStore's modern, immutable retail payment ledger (`V60__retail_payment_ledger_foundation.sql`). 

Following the integration of customer-facing payment verification in Phase 2.10.8L.1 and the test contract remediation in Phase 2.10.8L.2-0R, this phase establishes multi-path payment convergence:
1. Online retail payments arriving either via the customer checkout verification flow or via the Razorpay asynchronous webhook converge on the exact same canonical ledger collection method: `OrderPaymentLedgerService.recordVerifiedGatewayCollection(...)`.
2. Both pathways share the identical deterministic idempotency key format: `GATEWAY_VERIFY_<transactionId>`.
3. Replays from either pathway (e.g., customer verification completing first, followed by webhook delivery, or duplicate webhook deliveries) resolve idempotently to the existing ledger collection record without data duplication, mutation, or constraint violation.
4. Payments captured for previously `CANCELLED` orders retain the `CANCELLED` order status to prevent kitchen slot overbooking, record the captured funds into the modern ledger, flag an immutable `DISCREPANCY` in the reconciliation ledger, and project the order's financial status to `RECONCILIATION_REQUIRED`.
5. Strict financial sanity checks (amount verification in paise vs INR, currency matching for `INR`, and COD order online hijacking prevention) reject non-compliant webhooks prior to ledger entry.

All 65 unit and integration tests across the retail payment and webhook modules passed, including 6/6 tests executed on a genuine PostgreSQL 16 Testcontainers container.

---

## 2. Phase 0 Verification Gate & Historical Context

In Phase 0, previous test assertions were reconciled with the immutable ledger contract:
- **Contract Discrepancy Resolved in Phase 2.10.8L.2-0R:** The service method `OrderPaymentLedgerService.recordVerifiedGatewayCollection(...)` was updated to perform consistent replay validation (`validateConsistentGatewayReplay`). A consistent duplicate gateway collection resolves idempotently and returns the existing transaction, while conflicting attributes throw an `IllegalStateException`.
- **Database Unique Constraint Verified:** Direct JDBC insertion tests verified that PostgreSQL partial unique index `uq_opt_provider_payment` strictly blocks duplicate rows with identical `(gateway_provider, gateway_payment_id)` for `COLLECTION` entries.
- **Pre-Implementation Verification:** Prior to implementing the webhook ledger integration, the codebase and Testcontainers suite were independently inspected and verified clean.

---

## 3. Implementation Details

### 3.1 WebhookController Integration (`WebhookController.java`)

1. **Dependency Injection:**
   - Injected `OrderPaymentLedgerService ledgerService` via the primary `@Autowired` constructor.
   - Preserved the existing 10-argument constructor as a `@Deprecated` legacy constructor for complete backwards compatibility.

2. **Canonical Ledger Collection for Pending Orders:**
   - When a `payment.captured` event arrives for a pending customer order:
     ```java
     OrderPaymentTransaction ledgerTx = ledgerService.recordVerifiedGatewayCollection(
             order.getShop().getId(),
             order.getId(),
             order.getTotalAmount(),
             "INR",
             "RAZORPAY",
             razorpayOrderId,
             transactionId,
             "GATEWAY_VERIFY_" + transactionId,
             order.getPaymentMethod() != null ? order.getPaymentMethod() : "ONLINE_GATEWAY"
     );
     ```
   - Retained the legacy `Payment` record and updated `Order` fields (`paymentStatus = PAID`, `orderStatus = CONFIRMED`, `financialStatus = SETTLED`).

3. **Multi-Path Idempotency & Already-Paid Orders:**
   - If an order is already marked `PAID` (e.g., customer verification succeeded before the webhook arrived), the webhook handler invokes `recordVerifiedGatewayCollection(...)` with the shared idempotency key `GATEWAY_VERIFY_<transactionId>`.
   - The ledger service locates the existing collection and safely returns it without creating a duplicate record or throwing an exception.
   - The webhook returns HTTP 200 with an acknowledgement of duplicate processing.

4. **Captured Payment on Cancelled Orders (`DISCREPANCY` Handling):**
   - If `wasCancelled == true` (`CANCELLED.equalsIgnoreCase(order.getOrderStatus())`):
     - The order status **remains `CANCELLED`** to prevent auto-confirming an order whose production slot has been cancelled or reallocated.
     - `order.setPaymentStatus("PAID")` and `order.setFinancialStatus("RECONCILIATION_REQUIRED")` are recorded.
     - The captured payment is recorded into the modern ledger via `recordVerifiedGatewayCollection(...)`.
     - The corresponding reconciliation record is updated to `DISCREPANCY` with reason `"Payment captured on cancelled order via webhook"`.
     - Both bakery owner notifications and platform admin notifications are dispatched to prompt immediate operational and financial reconciliation.

5. **Financial Integrity & Tampering Safeguards:**
   - **Amount Mismatch:** Webhook payload `amount` (in paise) is compared against `order.getTotalAmount() * 100`. Mismatches reject the request with HTTP 400 without modifying order or ledger state.
   - **Currency Mismatch:** Webhook payload `currency` must be `INR`. Deviations reject with HTTP 400.
   - **COD Hijacking Protection:** If `order.getPaymentMethod() == "COD"` and no online payment was initiated (`order.getRazorpayOrderId() == null` and notes do not match), the webhook is rejected with HTTP 400.

---

## 4. Test Suite Implementation & Database Immutability Hardening

### 4.1 Test Isolation with Database Triggers (`WebhookControllerIntegrationTest.java`)

CakeStore's modern retail payment ledger is protected by PostgreSQL trigger `trg_opt_immutable` calling `fn_ledger_immutable()`, which blocks all `UPDATE` and `DELETE` operations on `order_payment_transactions`. Furthermore, foreign key constraints restrict deleting referenced `orders` or `shops`.

`WebhookControllerIntegrationTest.java` was hardened to respect database immutability:
- Removed all `deleteAll()` invocations on `transactionRepository`, `reconciliationRepository`, `orderRepository`, and `shopRepository`.
- Each test now generates unique entity references using `UUID` and timestamps (`testShop`, `orderNumber`, `eventId`, `transactionId`).
- Assertions were transitioned from global table counts (`count() == 0`) to precise, scoped entity assertions:
  ```java
  transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
  ```

### 4.2 Webhook Integration Tests (11 Tests)

| Test Method | Scenario / Invariant Verified | Result |
| :--- | :--- | :--- |
| `testValidSignatureFirstDeliveryProcessesOrder` | Processes valid `payment.captured`, sets order `PAID`/`CONFIRMED`/`SETTLED`, records ledger collection with `GATEWAY_VERIFY_<txId>` and provenance `VERIFIED_GATEWAY`. | **PASS** |
| `testInvalidSignatureNoDatabaseChanges` | Forged or invalid webhook signature rejected with HTTP 400; zero database mutations. | **PASS** |
| `testDuplicateDeliveryIsIdempotent` | Sequential duplicate deliveries acknowledged via `WebhookEvent` without duplicate ledger or payment entries. | **PASS** |
| `testProcessingFailureRollsBackAllChanges` | Forced downstream failure rolls back order updates, legacy payment, ledger transaction, and webhook event. | **PASS** |
| `testPaymentOnCancelledOrderPreservesCancelledStatusAndRecordsDiscrepancy` | Webhook capture on cancelled order keeps order `CANCELLED`, records ledger collection, marks reconciliation as `DISCREPANCY`, and sets financial status `RECONCILIATION_REQUIRED`. | **PASS** |
| `testOrderAlreadyPaidByCustomerVerificationReplaysIdempotentlyInLedger` | Simulates customer verification finishing first, followed by webhook delivery; verifies consistent idempotent ledger replay with exactly 1 collection remaining. | **PASS** |
| `testAmountMismatchRejectsAndDoesNotRecordInLedger` | Webhook amount differing from order total rejected with HTTP 400; zero ledger records. | **PASS** |
| `testCurrencyMismatchRejectsAndDoesNotRecordInLedger` | Non-INR currency rejected with HTTP 400; zero ledger records. | **PASS** |
| `testCodWithoutOnlineInitiationRejectsAndDoesNotRecordInLedger` | Webhook attempting to capture payment for a COD order without online intent rejected with HTTP 400. | **PASS** |
| `testRetryAfterFailureSucceeds` | Transient failure followed by retry processes order and ledger collection successfully. | **PASS** |
| `testConcurrentDuplicateDeliveryOnlyOneProcessing` | Multi-threaded concurrent webhook deliveries processed safely with single payment/event record. | **PASS** |

---

## 5. Test Execution Results

All relevant test suites were executed in the local environment and passed:

1. **`WebhookControllerIntegrationTest`**
   - **Command:** `mvn test "-Dtest=WebhookControllerIntegrationTest"`
   - **Result:** `Tests run: 11, Failures: 0, Errors: 0, Skipped: 0` (BUILD SUCCESS, 179.5s)

2. **`RetailPaymentLedgerPostgresIntegrationTest`**
   - **Environment:** Genuine PostgreSQL 16 Testcontainers (`tc.postgres:16-alpine`), Flyway migrations V1–V62
   - **Command:** `$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; mvn test "-Dtest=RetailPaymentLedgerPostgresIntegrationTest" -DargLine="-Dapi.version=1.44"`
   - **Result:** `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0` (BUILD SUCCESS, 244.7s)

3. **`CustomerPaymentControllerTest`**
   - **Command:** `mvn test "-Dtest=CustomerPaymentControllerTest"`
   - **Result:** `Tests run: 31, Failures: 0, Errors: 0, Skipped: 0` (BUILD SUCCESS, 112.6s)

4. **`OrderPaymentLedgerServiceTest`**
   - **Command:** `mvn test "-Dtest=OrderPaymentLedgerServiceTest"`
   - **Result:** `Tests run: 13, Failures: 0, Errors: 0, Skipped: 0` (BUILD SUCCESS, 1.185s)

5. **`Slice1CustomerPaymentContainmentTest`**
   - **Command:** `mvn test "-Dtest=Slice1CustomerPaymentContainmentTest"`
   - **Result:** `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0` (BUILD SUCCESS, 1.570s)

**Total Tests Verified:** **65 Tests Passed / 0 Failures / 0 Errors**

---

## 6. Safety Confirmations & Commitments

In accordance with strict financial integrity and project isolation rules:
- **No Operational Backfill Executed:** Zero historical backfill scripts, migration backfills, or backfill flags were executed or modified.
- **No Production / Live Gateway Interaction:** No real Razorpay API calls, live webhooks, or production/staging credentials were used.
- **Isolated Testing:** All PostgreSQL integration tests ran in isolated, disposable Testcontainers or local test instances.
- **Single Report Mandate:** Exactly one report file created (`audits/PHASE_2_10_8L_2_RAZORPAY_WEBHOOK_LEDGER_INTEGRATION_REPORT.md`).
- **No Git Mutations:** No commits, pushes, or deployments were performed.

---

## 7. Conclusion

Phase 2.10.8L.2 is **COMPLETE**. Both primary payment intake pathways for customer orders — immediate customer checkout verification and asynchronous Razorpay webhooks — are now fully converged and recorded in the immutable retail payment ledger with guaranteed idempotency and concurrency safety.
