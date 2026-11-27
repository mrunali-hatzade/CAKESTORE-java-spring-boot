# CakeStore — Phase 2.10.8G — Slice 2C-4.2
## Backfill Safety Vulnerability Remediation Report

**Date:** 2026-11-27  
**Branch:** `development`  
**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Phase:** 2.10.8G — Slice 2C-4.2 Remediation  
**Status:** COMPLETED — ALL FINDINGS REMEDIATED & VERIFIED  

---

## Executive Summary

Phase 2.10.8G (Slice 2C-4.2) remediated all three High-risk (H-1, H-2, H-3) and four Medium-risk (M-1, M-2, M-3, M-4) safety vulnerabilities identified during the code-level adversarial review of the historical retail payment backfill infrastructure (Slice 2C-4.1).

**Strict Safety Adherence:**
- **Zero actual historical backfill executed:** The execution mechanism remains operationally disabled.
- **Zero production or remote database access:** All database validation was executed exclusively against isolated, disposable Testcontainers (`postgres:16-alpine`) instances. Neither Supabase nor Azure databases were accessed.
- **Zero operational endpoints introduced:** No REST controllers, schedulers, or operational administrative interfaces were added.
- **Zero deployment, commit, or push:** All changes remain local on branch `development`.

---

## 1. Findings Confirmed

Prior to code modification, all 7 findings were confirmed against the actual repository source:

| Finding | Severity | Description | Confirmation Finding |
|---|---|---|---|
| **H-1** | HIGH | Datasource URL blacklist allowed unlisted remote/cloud hosts | Confirmed in `BackfillExecutionGate.java` (lines 78–82). Only checked for substrings `"supabase"`, `"azure"`, `"rds.amazonaws.com"`. Any custom VPC, private IP, or unlisted cloud provider URL would pass. |
| **H-2** | HIGH | Direct invocation of `BackfillRecordProcessor` or `OrderPaymentLedgerService` bypassed the execution gate | Confirmed. Both classes are public Spring beans. Neither `processSingleRecord` nor `recordBackfillVerifiedGatewayCollection` asserted `BackfillExecutionGate.assertExecutionPermitted()`. |
| **H-3** | HIGH | `BackfillApprovalManifest.computeChecksum()` omitted critical security fields | Confirmed in `BackfillApprovalManifest.java` (lines 76–97). Checksum excluded `approvedMapping` subfields, `approvedByUserId`, `approvedAt`, and `evidenceReferences`. Post-sealing mutation of proposed mappings was possible without checksum invalidation. |
| **M-1** | MEDIUM | Audit records lacked composite `(payment_id, shop_id)` referential integrity | Confirmed in `V61__backfill_execution_audit_foundation.sql`. `backfill_execution_audit_records.payment_id` referenced `payments(id)` alone, permitting cross-shop payment references. `payments` lacked `UNIQUE(id, shop_id)`. |
| **M-2** | MEDIUM | Invalid/cross-shop manifest entries created batch records before rejection | Confirmed in `BackfillExecutionService.executeBatch()`. Entry validation occurred during sequential iteration inside the batch loop, causing batch headers to record rejected counts for entries that could not be legally persisted in the audit table. |
| **M-3** | MEDIUM | Manifest expiration was not enforced | Confirmed. `BackfillApprovalManifest` lacked an `expiresAt` timestamp and `executeBatch()` had no expiration check, allowing indefinitely valid approval manifests. |
| **M-4** | MEDIUM | Empty manifests (0 entries) were accepted | Confirmed. `executeBatch()` accepted manifests with `entries.isEmpty()`, creating useless batch headers. |

---

## 2. Remediations Implemented

| Finding | Remediation Architecture | Key Code Changes |
|---|---|---|
| **H-1** | Replaced blacklist with strict fail-closed allowlist | `BackfillExecutionGate.isDatasourceSafeForExecution()` validates JDBC URLs against `SAFE_DATASOURCE_PREFIXES` (`jdbc:postgresql://localhost:`, `jdbc:postgresql://127.0.0.1:`, `jdbc:tc:`, `jdbc:h2:mem:`). Null, blank, or non-matching URLs are rejected. |
| **H-2** | Multi-layer execution gate enforcement | Injected `BackfillExecutionGate` into `BackfillRecordProcessor` (guards `processSingleRecord` under `CONTROLLED_EXECUTION`) and into `OrderPaymentLedgerService` (guards `recordBackfillVerifiedGatewayCollection`). Direct bean calls cannot bypass safety checks. |
| **H-3** | Complete canonical manifest checksum | `computeChecksum(...)` now includes: `manifestId`, `manifestVersion`, `shopId`, `createdAt`, `expiresAt`, `approvedByUserId`, and for each entry: `shopId`, `orderId`, `paymentId`, `approvalStatus`, `previewFingerprint`, `deterministicIdempotencyKey`, `approvedAmount`, `approvedByUserId`, `approvedAt`, sorted `evidenceReferences`, and all 11 `approvedMapping` subfields. |
| **M-1** | Composite foreign key migration (V62) | Created Flyway migration `V62__backfill_audit_composite_payment_fk.sql`. Added `UNIQUE(id, shop_id)` on `payments`, dropped simple FK on audit records, and added composite `FOREIGN KEY (payment_id, shop_id) REFERENCES payments(id, shop_id) ON DELETE RESTRICT`. |
| **M-2** | Upfront pre-batch entry validation | In `BackfillExecutionService.executeBatch()`, all entries are validated for cross-shop mismatches, null IDs, non-APPROVED status, missing mappings, and invalid amounts *before* calling `auditPersistenceService.createBatch()`. Invalid entries throw `IllegalArgumentException` with zero database writes. |
| **M-3** | Manifest expiration enforcement | Added `expiresAt` (Instant) to `BackfillApprovalManifest`, sealed into the SHA-256 checksum, with `isExpired()` helper. `executeBatch()` rejects expired manifests before batch creation. |
| **M-4** | Rejection of empty manifests | Added early check `if (manifest.getEntries().isEmpty()) throw new IllegalArgumentException(...)` in `executeBatch()` before batch creation. |

---

## 3. Files Modified and Created

### Created Files:
1. `backend/src/main/resources/db/migration/V62__backfill_audit_composite_payment_fk.sql`
   - Flyway migration adding `uq_payments_id_shop_id` and composite foreign key `fk_bear_payment_shop`.
2. `backend/src/test/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillManifestIntegrityTest.java`
   - Comprehensive unit test suite (17 tests) proving checksum invalidation for every covered field.
3. `PHASE_2_10_8G_SLICE_2C_4_2_REMEDIATION_REPORT.md`
   - This implementation deliverable report.

### Modified Production Files:
1. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionGate.java`
   - Replaced `isRemoteCloudDatasource()` with strict allowlist `isDatasourceSafeForExecution()`.
   - Updated `assertExecutionPermitted()` and `isExecutionEnabled()` to enforce allowlist.
2. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillApprovalManifest.java`
   - Added `expiresAt` field and `isExpired()` method.
   - Expanded `computeChecksum(...)` to cover all approver metadata, timestamps, evidence references, and mapping subfields with canonical null-safe serialization.
3. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillRecordProcessor.java`
   - Injected `BackfillExecutionGate`.
   - Added per-record gate assertion for `CONTROLLED_EXECUTION` mode at the start of `processSingleRecord(...)`.
4. `backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java`
   - Injected `BackfillExecutionGate`.
   - Added gate assertion at the entry point of `recordBackfillVerifiedGatewayCollection(...)`.
5. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionService.java`
   - Added M-4 empty manifest validation.
   - Added M-3 expired manifest validation.
   - Added M-2 upfront per-entry validation before batch creation.

### Modified Test Files:
1. `backend/src/test/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionSafeguardTest.java`
   - Updated to test H-1 allowlist (external domains, private IPs, cloud URLs, blank/null URLs vs. permitted localhost/127.0.0.1/tc/h2 URLs).
   - Added M-3 expiration tests, M-4 empty manifest tests, and M-2 upfront entry validation tests.
2. `backend/src/test/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionPostgresIntegrationTest.java`
   - Updated all `createSealed(...)` invocations to include `expiresAt`.
   - Added `v62_compositePaymentFk_blocksCrossShopPaymentReference` to verify PostgreSQL composite FK rejection.
   - Added `m2_crossShopEntry_rejectedBeforeBatchCreation` to verify that invalid manifests create zero batch records.

---

## 4. Flyway Migration Details

**File:** `V62__backfill_audit_composite_payment_fk.sql`  
**Applied Version:** 62  

```sql
-- Step 1: Add UNIQUE(id, shop_id) on payments to support composite FK references.
ALTER TABLE payments
    ADD CONSTRAINT uq_payments_id_shop_id UNIQUE (id, shop_id);

-- Step 2: Drop the existing simple FK on payment_id -> payments(id).
ALTER TABLE backfill_execution_audit_records
    DROP CONSTRAINT IF EXISTS backfill_execution_audit_records_payment_id_fkey;

-- Step 3: Add composite FK (payment_id, shop_id) -> payments(id, shop_id).
ALTER TABLE backfill_execution_audit_records
    ADD CONSTRAINT fk_bear_payment_shop
        FOREIGN KEY (payment_id, shop_id)
        REFERENCES payments (id, shop_id)
        ON DELETE RESTRICT;
```

**Verification:**  
Migration applies cleanly on PostgreSQL 16. In `v62_compositePaymentFk_blocksCrossShopPaymentReference`, an attempt to insert an audit record for `shopA` pointing to a payment belonging to `shopB` threw `DataIntegrityViolationException`, confirming that PostgreSQL enforces shop co-location at the database constraint level.

---

## 5. Execution Gate Changes (H-1 & H-2)

### H-1 Allowlist Logic:
```java
private static final List<String> SAFE_DATASOURCE_PREFIXES = List.of(
        "jdbc:postgresql://localhost:",
        "jdbc:postgresql://127.0.0.1:",
        "jdbc:tc:",
        "jdbc:h2:mem:"
);

public boolean isDatasourceSafeForExecution() {
    if (environment == null) return false;
    String url = environment.getProperty("spring.datasource.url");
    if (url == null || url.isBlank()) return false;
    String lower = url.toLowerCase();
    return SAFE_DATASOURCE_PREFIXES.stream().anyMatch(lower::startsWith);
}
```

### H-2 Defense-in-Depth Gate Checks:
1. **Orchestrator Level:** `BackfillExecutionService.executeBatch(...)` checks `executionGate.assertExecutionPermitted()` when `mode == CONTROLLED_EXECUTION`.
2. **Record Processor Level:** `BackfillRecordProcessor.processSingleRecord(...)` checks `executionGate.assertExecutionPermitted()` when `mode == CONTROLLED_EXECUTION`.
3. **Ledger Service Level:** `OrderPaymentLedgerService.recordBackfillVerifiedGatewayCollection(...)` checks `backfillExecutionGate.assertExecutionPermitted()` unconditionally. Standard manual collections (`recordManualCollection`) do not call this method and are unaffected.

---

## 6. Manifest Integrity Changes (H-3 & M-3)

The manifest checksum computation was upgraded to canonical SHA-256 over:
1. `manifestId | manifestVersion | shopId | createdAt | expiresAt | approvedByUserId`
2. Per entry:
   - `shopId : orderId : paymentId : approvalStatus : previewFingerprint : deterministicIdempotencyKey : approvedAmount`
   - `approvedByUserId : approvedAt : sortedJoined(evidenceReferences)`
   - `previewFingerprint : deterministicIdempotencyKey : proposedEntryType : proposedTransactionAmount : proposedCurrency : proposedPaymentMethod : proposedCollectionPurpose : proposedGatewayProvider : proposedGatewayOrderId : proposedGatewayPaymentId : proposedProvenance`

**Determinism & Null-Safety:**
- Null values are serialized as the string `"null"`.
- Evidence references are sorted alphabetically before joining with `,`.
- Money amounts are formatted using `BigDecimal.toPlainString()`.

---

## 7. Validation and Expiration Changes (M-2, M-3, M-4)

In `BackfillExecutionService.executeBatch(...)`, the following validation pipeline runs before batch row creation:
1. `manifest.getEntries().isEmpty()` $\rightarrow$ throws `IllegalArgumentException` (M-4).
2. `manifest.isExpired()` $\rightarrow$ throws `IllegalStateException` (M-3).
3. `manifest.hasValidChecksum()` $\rightarrow$ throws `IllegalStateException` (H-3).
4. Per-entry upfront validation:
   - `!Objects.equals(manifest.getShopId(), entry.getShopId())` $\rightarrow$ throws `IllegalArgumentException` (M-2).
   - `entry.getOrderId() == null || entry.getPaymentId() == null` $\rightarrow$ throws `IllegalArgumentException`.
   - `!"APPROVED".equalsIgnoreCase(entry.getApprovalStatus())` $\rightarrow$ throws `IllegalArgumentException`.
   - `entry.getApprovedMapping() == null` $\rightarrow$ throws `IllegalArgumentException`.
   - `entry.getApprovedAmount() <= 0` $\rightarrow$ throws `IllegalArgumentException`.
   - Duplicate `orderId` detection $\rightarrow$ throws `IllegalArgumentException`.

---

## 8. Database Integrity Changes (M-1)

- Unique index `uq_payments_id_shop_id` created on `payments(id, shop_id)`.
- Foreign key `fk_bear_payment_shop` created on `backfill_execution_audit_records(payment_id, shop_id)` referencing `payments(id, shop_id)` with `ON DELETE RESTRICT`.
- Guarantees referential integrity between audit records and payment records within tenant boundaries.

---

## 9. Regression and Adversarial Test Matrix

| Test Suite Class | Tests | Type | Coverage Areas |
|---|---|---|---|
| `BackfillExecutionSafeguardTest` | 6 | Unit | Allowlist rejection of external/cloud/private IPs; profile checks; gate enforcement; M-3 expired manifest rejection; M-4 empty manifest rejection; M-2 upfront entry rejection |
| `BackfillManifestIntegrityTest` | 17 | Unit | Baseline checksum validity; tampering of amount, status, shop, order, payment, approver, timestamp, evidence references, mapping subfields (fingerprint, amount, provider payment ID, provenance), expiry timestamp, entry addition, and entry reordering |
| `BackfillPreviewTest` | 5 | Unit | Preview eligibility, deterministic preview fingerprinting, idempotency keys, summary stats |
| `LegacyPaymentAuditTest` | 9 | Unit | Legacy classification, manual review flags, confidence scoring, collision detection |
| `LegacyPaymentAuditReadOnlyPostgresIntegrationTest` | 1 | Integration (PG) | Read-only audit verification against real PostgreSQL |
| `BackfillExecutionPostgresIntegrationTest` | 6 | Integration (PG) | Dry-run vs controlled execution; idempotency; drift rejection; concurrent execution safety; V61 audit persistence & immutability triggers; rollback audit persistence; V62 composite payment FK enforcement; M-2 upfront rejection with zero batch records |
| `RetailPaymentLedgerPostgresIntegrationTest` | 3 | Integration (PG) | Slice 2B ledger transaction creation, balance projections, and refund constraints |

---

## 10. Actual Test Results

All 47 tests across 7 test suites were executed and verified against PostgreSQL 16 (via Testcontainers):

```
===============================================================================
TEST EXECUTION SUMMARY
===============================================================================
1. BackfillManifestIntegrityTest:                      17 run,  0 failed,  0 skipped
2. BackfillExecutionSafeguardTest:                      6 run,  0 failed,  0 skipped
3. BackfillPreviewTest:                                 5 run,  0 failed,  0 skipped
4. LegacyPaymentAuditTest:                              9 run,  0 failed,  0 skipped
5. LegacyPaymentAuditReadOnlyPostgresIntegrationTest:   1 run,  0 failed,  0 skipped
6. BackfillExecutionPostgresIntegrationTest:            6 run,  0 failed,  0 skipped
7. RetailPaymentLedgerPostgresIntegrationTest:          3 run,  0 failed,  0 skipped
-------------------------------------------------------------------------------
TOTAL TESTS RUN:                                       47
FAILURES:                                               0
ERRORS:                                                 0
SKIPPED:                                                0
BUILD RESULT:                                          BUILD SUCCESS
FLYWAY MIGRATIONS APPLIED:                             V1 through V62
===============================================================================
```

---

## 11. Remaining Limitations & Architectural Boundaries

1. **Controlled Execution Remains Operationally Disabled:** Default configuration (`cakestore.backfill.execution-enabled=false`) prevents execution in all standard runtime profiles.
2. **Approval Workflow Not Implemented:** Manifest creation and digital signature mechanisms remain an offline/administrative concern; no operational endpoints exist.
3. **Execution Gate Bound to Spring Context:** The gate relies on Spring `@Component` lifecycle and environment properties. It does not replace PostgreSQL database triggers, which act as the final immutable layer.
4. **Idempotency Key Scope:** The composite FK ensures shop-level alignment of payments, but ledger uniqueness continues to rely on `uq_opt_idempotency_key` and `uq_opt_provider_payment`.

---

## 12. Safety Confirmations

- [x] **No actual historical backfill executed:** Confirmed. Zero historical shop payments were mutated or backfilled.
- [x] **No production or cloud database accessed:** Confirmed. No network connections to Supabase, Azure, or AWS RDS were initiated.
- [x] **No deployment, commit, or push executed:** Confirmed. Workspace remains on local branch `development`.
- [x] **Execution gate fail-closed default preserved:** Confirmed. Default properties set `execution-enabled: false` and `isolated-test-mode: false`.

---

## 13. Stop Condition Verification

Phase 2.10.8G (Slice 2C-4.2) remediation is fully completed. All High-risk and Medium-risk vulnerabilities from Slice 2C-4.1 have been resolved and verified with 47 passing tests. In accordance with instructions:
- Work has stopped.
- No progress has been made toward Slice 2C-5.
- Operational backfill execution remains disabled.
- Standing by for independent architectural review.
