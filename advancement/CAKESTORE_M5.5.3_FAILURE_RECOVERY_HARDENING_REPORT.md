# CakeStore — M5.5.3: External Sales Import Failure-Recovery Hardening Report

**Date:** 2026-12-22  
**Milestone:** M5 — External Sales Imports & Manual External Orders  
**Mode:** Read-Only Verification & Stop-Condition Report (Section 7)  
**Branch:** `development` (all existing uncommitted M4/M5 changes preserved untouched)

---

## 1. Initial Code Inspection & Stop-Condition Finding

During the mandatory pre-implementation review of [ExternalSalesImportService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportService.java), **the broad `catch (Exception ex)` risk reported in the M5.5.2 audit was NOT reproduced because it has already been fixed in the current working tree** (from the prior M5.5.2 Focused Exception Handling Correction).

Per **Section 7 (Stop conditions)**:
> *"Stop without implementing if: The reported issue is already fixed."*

Accordingly, **zero source, test, configuration, or migration files were modified**. The existing implementation and Testcontainers integration suite were verified read-only.

---

## 2. Root Cause (Previously Resolved)

The historical M5.5.2 issue was a broad `catch (Exception ex)` block inside `ExternalSalesImportService.confirmImport()` that caught transient database/infrastructure exceptions alongside row validation errors and called `markRowFailed(...)`, clearing `parsedPayloadJson`. That broad catch has already been replaced with narrow deterministic exception handling and `hasTransientCause(...)` inspection.

---

## 3. Exact Files Changed

**None.** No source files, tests, migrations, or configurations were modified in this stage. Only this investigation report (`advancement/CAKESTORE_M5.5.3_FAILURE_RECOVERY_HARDENING_REPORT.md`) was created.

---

## 4. Exception Classification — Before vs After (Verified in Current Code)

In `ExternalSalesImportService.confirmImport()` (lines 367–389):

| Exception Category | Current Behavior (Verified) |
|---|---|
| `RowValidationException`, `IllegalArgumentException` | Caught -> `markRowFailed(...)` marks row `FAILED` and clears `parsedPayloadJson`. |
| `DataIntegrityViolationException` with `hasTransientCause(ex) == true` | **Re-thrown** without calling `markRowFailed(...)`. |
| `DataIntegrityViolationException` with `hasTransientCause(ex) == false` | Caught -> `markRowFailed(...)` using most-specific-cause message. |
| `TransientDataAccessException` (incl. `CannotAcquireLockException`, `QueryTimeoutException`), `DataAccessException`, `TransactionException`, unexpected `RuntimeException`, `DuplicateResourceException` | **Not caught** in the row loop -> propagates cleanly without marking row `FAILED` or clearing `parsedPayloadJson`. |

`hasTransientCause(Throwable ex)` (lines 814–828) walks the entire causal chain checking for `TransientDataAccessException` and `SQLException` SQLStates starting with `"08"`, `"40"`, or equal to `"57014"`.

---

## 5. Transaction and Rollback Behavior

- `confirmImport()` orchestrates three short `TransactionTemplate` phases:
  1. `claimBatchForConfirmation(...)` — acquires `PESSIMISTIC_WRITE` lock on `SalesImportBatch`, validates idempotency key & lease ownership/expiry, sets `processingToken` & `leaseExpiresAt`.
  2. Per-row `processSingleRow(...)` — runs in its own `TransactionTemplate` transaction; any transient/runtime exception rolls back that row's financial writes (`SalesEntry`, `SalesEntryItem`, `SalesEntryCollection`, `SalesLedgerAdjustment`) without affecting previously committed rows.
  3. `finalizeConfirmedBatch(...)` — verifies `processingToken` lease ownership before computing final counts and terminal batch status.

---

## 6. Recovery Behavior and Payload Preservation

- When a transient failure propagates out of `confirmImport()`, the row remains `VALID` with `parsedPayloadJson` intact.
- After `leaseExpiresAt` elapses, a subsequent `confirmImport()` call reclaims the stale lease with a new `processingToken`, skips already-`IMPORTED` rows, and processes remaining `VALID` rows safely.
- Fence checks on `processingToken` prevent an old worker from mutating rows or finalizing a batch after lease takeover.

---

## 7. Tests Executed & Exact Counts

Executed read-only against isolated PostgreSQL 16 Testcontainers (`cake_platform_m552_test`):

```
mvn -f backend/pom.xml test "-Dtest=ExternalSalesImportConfirmationIntegrationTest"
```

| Result | Count |
|---|---|
| **Tests run** | **13** |
| **Failures** | **0** |
| **Errors** | **0** |
| **Skipped** | **0** |
| **Outcome** | **BUILD SUCCESS** (68.76 s test execution, 79 s total) |

Verified existing tests in [ExternalSalesImportConfirmationIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/salesledger/ExternalSalesImportConfirmationIntegrationTest.java) include:
- `transientInfrastructureFailurePreservesValidRowAndRecoversViaStaleLease` — **PASS**
- `oldWorkerCannotMutateOrFinalizeAfterLeaseTakeover` — **PASS**
- `enforcesIdempotencyAndActiveLeaseConflict` — **PASS**
- `recoversStaleLeaseAndEnforcesValidZeroGuard` — **PASS**
- `concurrentConfirmationsAllowSingleWinner` — **PASS**
- `concurrentDuplicateExternalRefundReferenceAcrossDifferentSalesProtectedByDbConstraint` — **PASS**
- `enforcesTenantIsolationRoleAndExpiredPreview` — **PASS**

---

## 8. Database and Migration Impact

None. `V66__external_sales_import_foundation.sql` and all shared/E2E databases remain untouched.

---

## 9. Tenant-Isolation and Idempotency Verification

Verified by existing integration tests (`enforcesTenantIsolationRoleAndExpiredPreview`, `enforcesIdempotencyAndActiveLeaseConflict`, `concurrentConfirmationsAllowSingleWinner`), all passing in this run.

---

## 10. Remaining Risks or Missing Coverage

- Implementation of failure-recovery hardening is verified complete; however, full M5 acceptance still depends on remaining M5 stages outside this task scope (do not treat this verification as complete M5 sign-off).

---

## 11. Final Verdict

**`PASS`** *(Stop condition met: reported M5.5.2 broad-catch risk was already fixed in the working tree; no code changes required, and all 13 PostgreSQL Testcontainers confirmation & recovery tests pass.)*
