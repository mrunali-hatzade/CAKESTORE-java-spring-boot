# Phase 2.10.8L.2 — Phase 0 Verification Gate Stop Report
## PostgreSQL Testcontainers Verification Failure & Ledger Contract Discrepancy

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Date:** November 28, 2026  
**Status:** **BLOCKED — STOP CONDITION TRIGGERED AT PHASE 0**

---

## 1. Executive Summary

Phase 2.10.8L.2 mandates a strict **Phase 0 Verification Gate** before modifying any source code:
> *"Determine whether the two PostgreSQL Testcontainers tests added during L.1 were actually executed. Execute the relevant tests using the isolated test environment. Confirm the PostgreSQL-specific triggers, unique constraints, composite keys and ledger transaction behavior are genuinely exercised. If the PostgreSQL integration tests fail, are skipped, cannot execute, or cannot be verified as genuinely running against PostgreSQL: Document the findings. Identify the exact failure or limitation. Do not proceed to L.2 implementation. Produce a verification report and STOP."*

Upon initializing the isolated test environment with Docker Desktop and executing `RetailPaymentLedgerPostgresIntegrationTest` against genuine **PostgreSQL 16 (Testcontainers)**, the test suite was genuinely exercised across all 62 Flyway migrations.

**Result:**
- **Tests Run:** 5
- **Passed:** 4
- **Failures:** 1 (`RetailPaymentLedgerPostgresIntegrationTest.recordVerifiedGatewayCollection_realPostgresExecution`)
- **Errors:** 0
- **Skipped:** 0

Because of this test failure, **Phase 0 Verification Gate has FAILED**. In accordance with the mandatory Stop Condition, all L.2 implementation has been halted. No source code has been altered, no webhook integration was performed, and no operational database or backfill was accessed.

---

## 2. Infrastructure & Execution Verification

### A. Docker Daemon & Testcontainers Environment
- **Docker Host:** Windows 11 named pipe `npipe:////./pipe/dockerDesktopLinuxEngine`
- **Docker Client:** Version 29.4.3 (API 1.54)
- **Container 1:** `testcontainers/ryuk:0.7.0` (Container ID `636e2966df53683a9a77a1eeeab6f9aec6ca49c2059da3a5ecde47c35e02e74e`)
- **Container 2:** `postgres:16-alpine` (Container ID `a3ba9e87a97adbf2a05dff11e158683278cebddef53d8be1ef7af3d2ab98f91e`)
- **Dynamic JDBC URL:** `jdbc:postgresql://localhost:63821/test_cake_ledger_isolated?loggerLevel=OFF`

### B. Database Migration State
Flyway Community Edition 9.22.2 migrated all **62 database migrations** cleanly from empty schema to `v62`:
- `V60`: Retail payment ledger foundation (`order_payment_transactions`, `order_refund_requests`, `order_payment_reconciliations`, `order_price_adjustments`, immutability triggers, and unique constraints).
- `V61`: Backfill execution audit foundation.
- `V62`: Backfill audit composite payment FK (`order_payment_transactions(order_id, shop_id)`).

---

## 3. Test Results & Failure Details

### Test Suite: `RetailPaymentLedgerPostgresIntegrationTest`

| # | Test Name | Result | Time | Description |
|---|---|---|---|---|
| 1 | `ledgerImmutabilityTriggers()` | **PASSED** | 0.81s | Verified PostgreSQL database triggers block UPDATE and DELETE on transactions and price adjustments. |
| 2 | `ledgerCompositeForeignKeyProtection()` | **PASSED** | 0.42s | Verified composite foreign key `(order_id, shop_id)` strictly enforces shop isolation. |
| 3 | `concurrentRefundExhaustionSafety()` | **PASSED** | 0.58s | Verified CountDownLatch concurrent refund approval against original collection capacity. |
| 4 | `recordVerifiedGatewayCollection_cancelledOrderPostgres()` | **PASSED** | 0.35s | Verified gateway collection on CANCELLED order creates `DISCREPANCY` and projects `RECONCILIATION_REQUIRED`. |
| 5 | `recordVerifiedGatewayCollection_realPostgresExecution()` | **FAILED** | 0.96s | Assertion failure at line 255 expecting `java.lang.Exception`. |

### Exact Failure Output:
```
[ERROR] Tests run: 5, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 222.5 s <<< FAILURE!
[ERROR] RetailPaymentLedgerPostgresIntegrationTest.recordVerifiedGatewayCollection_realPostgresExecution:255 Expected java.lang.Exception to be thrown, but nothing was thrown.
org.opentest4j.AssertionFailedError: Expected java.lang.Exception to be thrown, but nothing was thrown.
	at org.junit.jupiter.api.AssertionFailureBuilder.build(AssertionFailureBuilder.java:152)
	at org.junit.jupiter.api.AssertThrows.assertThrows(AssertThrows.java:73)
	at org.junit.jupiter.api.AssertThrows.assertThrows(AssertThrows.java:35)
	at org.junit.jupiter.api.Assertions.assertThrows(Assertions.java:3115)
	at com.cakeplatform.api.modules.payment.ledger.RetailPaymentLedgerPostgresIntegrationTest.recordVerifiedGatewayCollection_realPostgresExecution(RetailPaymentLedgerPostgresIntegrationTest.java:255)
```

---

## 4. Root Cause Analysis

### Code Under Test (`RetailPaymentLedgerPostgresIntegrationTest.java:254-268`):
```java
// Verify partial unique index prevents duplicate insert of same (gateway_provider, gateway_payment_id)
assertThrows(Exception.class, () -> {
    ledgerService.recordVerifiedGatewayCollection(
            shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
            orderId, payId, "different-key-" + UUID.randomUUID(), Instant.now(), "Duplicate"
    );
});

// Replay with exact same idempotency key returns existing row idempotently
OrderPaymentTransaction replayed = ledgerService.recordVerifiedGatewayCollection(
        shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
        orderId, payId, key, Instant.now(), "Replay"
);
assertEquals(tx.getId(), replayed.getId());
```

### Ledger Service Implementation (`OrderPaymentLedgerService.java:552-558`):
```java
if (gatewayPaymentId != null && !gatewayPaymentId.isBlank()) {
    Optional<OrderPaymentTransaction> existingByPaymentId =
            transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType(provider, gatewayPaymentId.trim(), "COLLECTION");
    if (existingByPaymentId.isPresent()) {
        return existingByPaymentId.get();
    }
}
```

### The Architectural Contradiction:
1. **The Test Expectation**:
   The test was written to verify that if `recordVerifiedGatewayCollection` is called with a **different idempotency key** for the **same gateway payment ID**, the database partial unique index (`idx_opt_gateway_unique`) should reject the duplicate insert with a database exception.
2. **The Service Behavior**:
   In commit `387402d2da91fac6a4a227455ca8ad84b234cfa6` (Phase 2.10.8L.1), `OrderPaymentLedgerService` was given pre-insert gateway idempotency:
   It explicitly checks `transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType(provider, gatewayPaymentId, "COLLECTION")`.
   When found, **it returns the existing transaction without attempting any database insert**.
3. **The Result**:
   Because the service returns the existing record idempotently, no database INSERT occurs, no exception is thrown, and line 255 fails.

### Confirmation Regarding Phase 2.10.8L.1 Test Execution:
This proves conclusively that:
- In Phase 2.10.8L.1, `RetailPaymentLedgerPostgresIntegrationTest` was **not genuinely executed against PostgreSQL**.
- Docker was not active during Phase 2.10.8L.1 on the host machine.
- Only mock unit tests (`CustomerPaymentControllerTest`, `OrderPaymentLedgerServiceTest`) were executed in L.1.
- The contradiction between the test's expectation (throw on different key + same payment ID) and the service's idempotency rule (return existing transaction) was hidden until now.

---

## 5. Decision Options for Resolution

To resolve this discrepancy before proceeding to Phase 2.10.8L.2 webhook implementation, the following architectural options exist:

### Option A: Direct DB Constraint Verification in Test (Recommended)
If `OrderPaymentLedgerService.recordVerifiedGatewayCollection` is *intended* to be resilient and return the existing record regardless of whether the second caller used a different idempotency key (e.g., Customer Checkout verification vs. Razorpay Webhook delivery), then the service behavior is correct.
The test should verify the PostgreSQL `idx_opt_gateway_unique` partial unique index directly by attempting a duplicate insert via `transactionRepository.saveAndFlush(duplicateTx)` or `jdbcTemplate.update(...)`, rather than through the idempotent service wrapper.

### Option B: Strict Idempotency Key Binding in Service
If `recordVerifiedGatewayCollection` is *intended* to enforce that a given `gatewayPaymentId` must only ever match its original `idempotencyKey` and reject mismatched keys:
The service should verify that `existingByPaymentId.get().getIdempotencyKey().equals(idempotencyKey)` and throw an `IllegalStateException("Duplicate gateway payment ID with conflicting idempotency key")` if they do not match.

---

## 6. Stop Condition Compliance

Per instructions:
1. Findings are documented in full.
2. The exact failure and root cause have been identified.
3. No L.2 implementation has been started.
4. No production, staging, Azure or Supabase databases were touched.
5. No live Razorpay credentials or transactions were used.
6. Execution is halted awaiting review and direction on Option A vs Option B.
