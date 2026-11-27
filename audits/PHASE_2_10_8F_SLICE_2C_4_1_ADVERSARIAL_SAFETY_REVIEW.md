# CakeStore — Phase 2.10.8F — Slice 2C-4.1
## Adversarial Safety Review of Backfill Infrastructure

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Phase:** Phase 2.10.8F — Slice 2C-4.1 (Review-Only)  
**Mode:** ADVERSARIAL CODE, SCHEMA, & CONFIGURATION REVIEW (NO PRODUCTION CODE MODIFIED)

---

## 1. Executive Verdict

**VERDICT: CONDITIONAL HOLD — NOT READY FOR OPERATIONAL EXECUTION WITHOUT REMEDIATING HIGH-RISK FINDINGS.**

The core financial ledger (`V60`), persistent audit foundation (`V61`), pessimistic order locking, deterministic idempotency keys, and operational isolation (no REST execution endpoint, no `@Scheduled` job, no startup listener) provide strong baseline protection. However, adversarial code-level inspection identified **3 High-Risk**, **4 Medium-Risk**, and **3 Low-Risk** findings — most notably that `BackfillExecutionGate` uses a datasource URL **blacklist** instead of a strict local/test **allowlist**, and that `BackfillRecordProcessor` / `OrderPaymentLedgerService` do not independently enforce `BackfillExecutionGate` if invoked directly.

Per Slice 2C-4.1 rules, **no production code or gate logic was modified** during this review.

---

## 2. Files Inspected

- [`BackfillExecutionGate.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionGate.java)
- [`BackfillExecutionService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionService.java)
- [`BackfillRecordProcessor.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillRecordProcessor.java)
- [`BackfillAuditPersistenceService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillAuditPersistenceService.java)
- [`BackfillAuditQueryService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillAuditQueryService.java)
- [`BackfillApprovalManifest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillApprovalManifest.java)
- [`ApprovedBackfillEntry.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/ApprovedBackfillEntry.java)
- [`OrderPaymentLedgerService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java)
- [`LegacyPaymentAuditService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditService.java)
- [`LegacyPaymentAuditController.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditController.java)
- [`LegacyPaymentClassifier.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentClassifier.java)
- [`BackfillEligibilityEvaluator.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/BackfillEligibilityEvaluator.java)
- [`V60__retail_payment_ledger_foundation.sql`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql)
- [`V61__backfill_execution_audit_foundation.sql`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V61__backfill_execution_audit_foundation.sql)
- `backend/src/main/resources/application.yml` & `application-prod.yml`

---

## 3. Critical Vulnerabilities or Bypasses

**None discovered** that allow unauthenticated/HTTP/scheduled/startup backfill execution in the current codebase:
- `Select-String` across `backend/src/main/java` confirmed **zero** `@RestController`, `@Scheduled`, `CommandLineRunner`, `ApplicationRunner`, or `@EventListener` pathways invoking `BackfillExecutionService`, `BackfillRecordProcessor`, or `recordBackfillVerifiedGatewayCollection`.

---

## 4. High-Risk Findings

### H-1: Datasource URL Validation Uses a Blacklist Instead of a Strict Allowlist
- **Location:** [`BackfillExecutionGate.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionGate.java#L78-L82) (`isRemoteCloudDatasource()`)
- **Risk:** `isRemoteCloudDatasource()` only rejects URLs containing `"supabase"`, `"azure"`, or `"rds.amazonaws.com"`.
- **Realistic Bypass Scenario:** If an operator launches the application with `--spring.profiles.active=test`, `--cakestore.backfill.execution-enabled=true`, and `--cakestore.backfill.isolated-test-mode=true` while `DB_URL` points to a custom production domain (e.g., `jdbc:postgresql://db.cakestore.in:5432/prod`), a private VPC IP (`10.0.1.50`), Neon, or GCP Cloud SQL, `isRemoteCloudDatasource()` returns `false` and permits execution against that external database.
- **Severity:** **HIGH**
- **Recommended Remediation:** Replace the blacklist with a strict allowlist requiring `spring.datasource.url` to be non-blank and match local/disposable test prefixes only (e.g., `jdbc:postgresql://localhost:`, `jdbc:postgresql://127.0.0.1:`, `jdbc:tc:postgresql:`, or `jdbc:h2:mem:`).

### H-2: Direct Invocation of `BackfillRecordProcessor` or `OrderPaymentLedgerService` Bypasses `BackfillExecutionGate`
- **Location:** [`BackfillRecordProcessor.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillRecordProcessor.java#L47) (`processSingleRecord`) and [`OrderPaymentLedgerService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java#L521) (`recordBackfillVerifiedGatewayCollection`)
- **Risk:** `BackfillExecutionGate.assertExecutionPermitted()` is only called inside `BackfillExecutionService.executeBatch(...)`. Both `BackfillRecordProcessor` and `OrderPaymentLedgerService` are `public` Spring `@Service` beans.
- **Realistic Bypass Scenario:** A future controller, admin utility, or background job that injects `BackfillRecordProcessor` or `OrderPaymentLedgerService` and calls `processSingleRecord(..., CONTROLLED_EXECUTION, ...)` or `recordBackfillVerifiedGatewayCollection(...)` directly will write backfill ledger entries even when `cakestore.backfill.execution-enabled=false` or `prod` profile is active.
- **Severity:** **HIGH**
- **Recommended Remediation:** Call `executionGate.assertExecutionPermitted()` inside `BackfillRecordProcessor.processSingleRecord(...)` (when `mode == CONTROLLED_EXECUTION`) and inside `OrderPaymentLedgerService.recordBackfillVerifiedGatewayCollection(...)`.

### H-3: `BackfillApprovalManifest` Checksum Omits Approval Metadata and `approvedMapping`
- **Location:** [`BackfillApprovalManifest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillApprovalManifest.java#L76-L97) (`computeChecksum`)
- **Risk:** `computeChecksum(...)` hashes `shopId`, `orderId`, `paymentId`, `previewFingerprint`, `deterministicIdempotencyKey`, `approvedAmount`, and `approvalStatus`, but omits `approvedMapping`, `evidenceReferences`, `entry.approvedByUserId`, and `entry.approvedAt`.
- **Realistic Failure Scenario:** Although `BackfillRecordProcessor` independently recomputes `ProposedLedgerMapping` and rejects mapping drift at runtime, tampering with `entry.approvedByUserId`, `entry.approvedAt`, or `evidenceReferences` after sealing would not be caught by `manifest.hasValidChecksum()`.
- **Severity:** **HIGH**
- **Recommended Remediation:** Include `approvedMapping` fields, `approvedByUserId`, `approvedAt`, and `evidenceReferences` in `computeChecksum(...)`.

---

## 5. Medium-Risk Findings

### M-1: `backfill_execution_audit_records.payment_id` Lacks Composite `(payment_id, shop_id)` Foreign Key
- **Location:** [`V61__backfill_execution_audit_foundation.sql`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V61__backfill_execution_audit_foundation.sql#L46)
- **Risk:** `order_id` and `batch_ref` use composite `(..., shop_id)` foreign keys, but `payment_id` uses single-column `REFERENCES payments(id)`.
- **Realistic Failure Scenario:** Runtime code enforces `paymentRepository.findByIdAndShopId`, but direct SQL or a buggy future caller could insert an audit record pairing `shopA` with a `payment_id` belonging to `shopB`.
- **Severity:** **MEDIUM**
- **Recommended Remediation:** Add `UNIQUE (id, shop_id)` on `payments` and `FOREIGN KEY (payment_id, shop_id) REFERENCES payments(id, shop_id) ON DELETE RESTRICT` in a future migration.

### M-2: Cross-Shop or Missing-Entity Manifest Entries Increment `batch.rejected_count` Without Persisting a Child Audit Row
- **Location:** [`BackfillRecordProcessor.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillRecordProcessor.java#L60-L87) (`processSingleRecord`)
- **Risk:** When `entry.shopId != manifestShopId` or `order`/`payment` does not exist in `manifestShopId`, `processSingleRecord` returns `buildAuditDto(...)` without inserting into `backfill_execution_audit_records` (because `fk_bear_order_shop` requires a valid `(order_id, shop_id)`).
- **Realistic Failure Scenario:** `backfill_execution_batches.rejected_count` will report `1`, while `backfill_execution_audit_records` has `0` rows for that batch, creating a summary-vs-detail count discrepancy.
- **Severity:** **MEDIUM**
- **Recommended Remediation:** Validate `entry.shopId == manifest.shopId` and non-null `orderId`/`paymentId` in `BackfillExecutionService.executeBatch(...)` *before* creating the batch row (rejecting the entire manifest upfront).

### M-3: No Manifest Expiration (TTL) Enforcement
- **Location:** [`BackfillApprovalManifest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillApprovalManifest.java)
- **Risk:** A sealed manifest never expires.
- **Realistic Failure Scenario:** An old approved manifest could be replayed months later if underlying order/payment columns happened not to change.
- **Severity:** **MEDIUM**
- **Recommended Remediation:** Add an `expiresAt` field to `BackfillApprovalManifest` (included in `manifestChecksum`) and reject expired manifests before execution.

### M-4: Empty Manifests (`0` Entries) Are Accepted
- **Location:** [`BackfillExecutionService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionService.java#L47-L49) and [`V61`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/db/migration/V61__backfill_execution_audit_foundation.sql#L26) (`batch_size >= 0`)
- **Risk:** An empty manifest creates a `COMPLETED` batch row with `batch_size = 0`.
- **Severity:** **MEDIUM**
- **Recommended Remediation:** Reject `manifest.getEntries().isEmpty()` in `BackfillExecutionService.executeBatch(...)`.

---

## 6. Low-Risk Findings

- **L-1 (`BackfillExecutionService`):** `shopAuditIndex` is built once before per-record `REQUIRES_NEW` locks (`executeBatch` line 70); concurrent mid-batch edits to other shop orders/payments would not refresh `shopAuditIndex` until the next batch (mitigated by per-record `PESSIMISTIC_WRITE` order locking and `REQUIRES_NEW` ledger/intent/adjustment/payment queries).
- **L-2 (`BackfillExecutionAuditRecordEntity`):** `failureReason` stores `ex.getMessage()` truncated to 500 chars; ensure future exceptions never include raw SQL or customer data.
- **L-3 (`BackfillExecutionService`):** `DRY_RUN_SIMULATION` writes `backfill_execution_batches` / `EXECUTION_SIMULATED` rows without checking `BackfillExecutionGate`; harmless for financial state (zero ledger writes), but worth gating if even audit-table writes should be restricted in production.

---

## 7. Verified Safety Controls

- **Zero Operational Execution Pathways:** Confirmed via codebase search (`Select-String`) that no `@RestController`, `@Scheduled`, `ApplicationRunner`, `CommandLineRunner`, or `@EventListener` invokes `BackfillExecutionService`, `BackfillRecordProcessor`, or `recordBackfillVerifiedGatewayCollection`.
- **Database Immutability & Lifecycle Enforcement (V60 & V61):**
  - `trg_bear_immutable` blocks all `UPDATE`/`DELETE` on `backfill_execution_audit_records`.
  - `trg_beb_guard` blocks `DELETE`, immutable metadata `UPDATE`, and invalid/terminal `batch_status` transitions on `backfill_execution_batches`.
  - `chk_bear_tx_consistency` enforces at the PostgreSQL level that `EXECUTION_SUCCESSFUL` rows always reference a non-null `created_ledger_transaction_id` & `created_ledger_transaction_ref`, and non-successful rows always have `created_ledger_transaction_id IS NULL`.
- **Atomicity & Rollback:** Successful ledger collection + `MATCHED` reconciliation + `orders.financial_status = 'SETTLED'` + `EXECUTION_SUCCESSFUL` audit row commit together in `REQUIRES_NEW`. Rolled-back failures leave zero partial ledger/projection state and persist `EXECUTION_FAILED_ROLLED_BACK` in an independent `REQUIRES_NEW` transaction.
- **Concurrency & Idempotency:** Pessimistic `orders` row lock (`findByIdAndShopIdWithLock`), `UNIQUE(idempotency_key)`, and `uq_opt_provider_payment` serialize concurrent attempts and prevent duplicate collections.
- **Privacy:** Zero customer PII and zero gateway secrets in DTOs, entities, or `BACKFILL_AUDIT` logs.

---

## 8. Unverified Assumptions

- Operational owner/admin authentication and UI/workflow for constructing and signing `BackfillApprovalManifest` in a future Slice 2C-5 do not yet exist and remain unverified.
- Performance on very large single-shop `payments` tables (where `findRetailPaymentsByShopId` loads all retail payments for one shop into memory) has not been benchmarked at scale.

---

## 9. Tests Performed & Actual Results

All tests were executed against disposable PostgreSQL 16 Testcontainers + Flyway V61 (`task-1327`, zero code modified):
```powershell
$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; cd backend; mvn test "-Dtest=LegacyPaymentAuditTest,BackfillPreviewTest,LegacyPaymentAuditReadOnlyPostgresIntegrationTest,BackfillExecutionSafeguardTest,BackfillExecutionPostgresIntegrationTest,RetailPaymentLedgerPostgresIntegrationTest" -DargLine="-Dapi.version=1.44" -s "C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml"
```
- **Tests run:** `24`, **Failures:** `0`, **Errors:** `0`, **Skipped:** `0` — **`BUILD SUCCESS`** (`Flyway` applied 61 migrations cleanly).

---

## 10. Recommended Corrective Actions (Ordered by Risk)

1. **[HIGH]** Replace `isRemoteCloudDatasource()` blacklist in `BackfillExecutionGate` with a strict local/Testcontainers datasource URL allowlist.
2. **[HIGH]** Enforce `executionGate.assertExecutionPermitted()` inside `BackfillRecordProcessor.processSingleRecord(...)` and `OrderPaymentLedgerService.recordBackfillVerifiedGatewayCollection(...)`.
3. **[HIGH]** Include `approvedMapping`, `approvedByUserId`, `approvedAt`, and `evidenceReferences` in `BackfillApprovalManifest.computeChecksum(...)`.
4. **[MEDIUM]** Reject empty manifests (`entries.isEmpty()`) and cross-shop/null-ID manifest entries upfront in `BackfillExecutionService.executeBatch(...)` before creating a batch row.
5. **[MEDIUM]** Add `expiresAt` TTL validation to `BackfillApprovalManifest`.
6. **[MEDIUM]** Add `UNIQUE (id, shop_id)` on `payments` and composite `fk_bear_payment_shop` on `backfill_execution_audit_records` in a future migration.
