# CakeStore — Phase 2.10.8D — Slice 2C-3
## Controlled Backfill Execution Infrastructure (Execution Disabled) Report

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Phase:** Phase 2.10.8D — Slice 2C-3  
**Mode:** INFRASTRUCTURE IMPLEMENTATION & ISOLATED TESTING ONLY (OPERATIONAL EXECUTION DISABLED)  
**Status:** **IMPLEMENTED & VERIFIED**

---

## 1. Architecture Review

- **Existing Ledger Write Architecture:** `OrderPaymentLedgerService` enforces canonical pessimistic locking (`orderRepository.findByIdAndShopIdWithLock`), inserts immutable `OrderPaymentTransaction` rows (`trg_opt_immutable` prevents `UPDATE`/`DELETE`), creates a `MATCHED` `OrderPaymentReconciliation` row, and recomputes/persists `orders.financial_status`.
- **Existing Idempotency & DB Constraints (V60):**
  - `order_payment_transactions.idempotency_key` has a `UNIQUE` constraint.
  - `uq_opt_provider_payment` enforces uniqueness on `(gateway_provider, gateway_payment_id)` for `COLLECTION` rows.
  - `fk_opt_order_shop` enforces composite tenant integrity `(order_id, shop_id) -> orders(id, shop_id)`.
- **Risks & Transaction Boundary:** Operational backfill must never run in a single giant transaction across a shop; each approved record must acquire a pessimistic order lock, revalidate all underlying records in `Propagation.REQUIRES_NEW`, and roll back atomically on failure.

---

## 2. Files Changed

### Modified
- [`OrderPaymentLedgerService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java#L517-L580) — Added `recordBackfillVerifiedGatewayCollection(...)` for controlled `LEGACY_VERIFIED_GATEWAY` / `ONLINE_GATEWAY` ledger writes.
- [`LegacyPaymentAuditService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditService.java) — Made `ShopAuditIndex` and matching helpers `public`, and replaced `LinkedHashSet<Payment>` with `Map<Long, Payment>` to prevent detached proxy hashing across `REQUIRES_NEW` boundaries.
- [`PaymentRepository.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/PaymentRepository.java#L58-L59) — Added `JOIN FETCH p.shop` to `findRetailPaymentsByShopId`.

### Created
- [`BackfillExecutionMode.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionMode.java) — `DRY_RUN_SIMULATION`, `CONTROLLED_EXECUTION`.
- [`BackfillExecutionStatus.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionStatus.java) — `SIMULATED_READY`, `EXECUTED`, `SKIPPED_ALREADY_IN_LEDGER`, `SKIPPED_DUPLICATE_IDEMPOTENCY`, `REJECTED_REVALIDATION_FAILED`, `REJECTED_MANIFEST_INVALID`, `FAILED_EXECUTION_ROLLED_BACK`.
- [`ApprovedBackfillEntry.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/ApprovedBackfillEntry.java) — Explicit per-record approval entry.
- [`BackfillApprovalManifest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillApprovalManifest.java) — Immutable, SHA-256 checksum-sealed manifest.
- [`BackfillExecutionAuditRecord.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionAuditRecord.java) — Immutable per-record execution audit DTO (zero PII).
- [`BackfillBatchExecutionResult.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillBatchExecutionResult.java) — Bounded batch result summary.
- [`BackfillExecutionGate.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionGate.java) — Explicit execution-disabled safeguard.
- [`BackfillRecordProcessor.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillRecordProcessor.java) — Atomic `REQUIRES_NEW` per-record revalidation and execution.
- [`BackfillExecutionService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionService.java) — Bounded batch orchestrator (`MAX_BATCH_SIZE = 50`).
- [`BackfillExecutionSafeguardTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionSafeguardTest.java) — Safeguard & manifest tampering unit tests.
- [`BackfillExecutionPostgresIntegrationTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionPostgresIntegrationTest.java) — Isolated PostgreSQL 16 Testcontainers integration tests.

---

## 3–10. Infrastructure & Safety Design Summary

- **Approval Manifest (`BackfillApprovalManifest`):** Immutable `List.copyOf(entries)` sealed with a SHA-256 `manifestChecksum` over `manifestId`, `manifestVersion`, `shopId`, `createdAt`, `approvedByUserId`, and every entry's IDs, fingerprint, idempotency key, amount, and approval status. Any post-approval modification or silent expansion invalidates `hasValidChecksum()` and aborts the batch.
- **Per-Record Revalidation (`BackfillRecordProcessor`):** Under pessimistic `SELECT ... FOR UPDATE` on `orders(id, shop_id)`, revalidates shop ownership, `OrderPaymentTransaction` absence, `OrderPaymentIntent` absence, `OrderPriceAdjustment` absence, retail `Payment` existence and non-subscription status, `LegacyPaymentClassifier` (`VERIFIED_GATEWAY_PAYMENT`, `HIGH`), `BackfillEligibilityEvaluator` (`ELIGIBLE_FOR_PREVIEW`), and exact match of `previewFingerprint`, `deterministicIdempotencyKey`, `approvedAmount`, and `approvedMapping`.
- **Idempotency & Locking:** Uses `OrderRepository.findByIdAndShopIdWithLock` (`PESSIMISTIC_WRITE`) + V60 `UNIQUE(idempotency_key)` + partial unique index `uq_opt_provider_payment`. Concurrent attempts on the same order serialize on the `orders` row lock; the second attempt observes the inserted transaction and returns `SKIPPED_DUPLICATE_IDEMPOTENCY` or `SKIPPED_ALREADY_IN_LEDGER`.
- **Transactional Execution & Failure Handling:** Each record runs in `Propagation.REQUIRES_NEW`. Any exception rolls back the single record's ledger insert, reconciliation row, and `financial_status` update completely; `BackfillExecutionService` catches the failure and records `FAILED_EXECUTION_ROLLED_BACK` without affecting other valid records in the batch.
- **Execution Audit Design:** `BackfillExecutionAuditRecord` captures `batchId`, `shopId`, `orderId`, `paymentId`, `approvedFingerprint`, `idempotencyKey`, `executionAttempt`, `executionResult`, `executionTimestamp`, `revalidationResult`, `failureReason`, `createdLedgerTransactionRef`, and `executionMechanismVersion` (zero customer PII), emitted via structured `BACKFILL_AUDIT` logs and returned in `BackfillBatchExecutionResult`.

---

## 11–12. Execution-Disabled Safeguard & API Surface Review

- `BackfillExecutionGate` defaults `cakestore.backfill.execution-enabled` to `false` and **permanently blocks** any active profile containing `prod`, `supabase`, or `azure`.
- **No REST controller**, **no `@Scheduled` job**, and **no startup listener** exposes or invokes `BackfillExecutionService`.

---

## 13–17. Test Results & PostgreSQL Verification

Executed in `D:\PROJECTS\CAKE SAAs1\backend`:

```powershell
$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; cd backend; mvn test "-Dtest=LegacyPaymentAuditTest,BackfillPreviewTest,LegacyPaymentAuditReadOnlyPostgresIntegrationTest,BackfillExecutionSafeguardTest,BackfillExecutionPostgresIntegrationTest" -DargLine="-Dapi.version=1.44" -s "C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml"
```

- `BackfillExecutionPostgresIntegrationTest`: **Tests run: 3, Failures: 0, Errors: 0, Skipped: 0** (verified dry-run simulation, controlled execution + `SETTLED` projection, idempotency retry, drift/price-adjustment/intent/cross-shop revalidation rejection, and `CountDownLatch` concurrent execution producing exactly 1 ledger transaction).
- `BackfillExecutionSafeguardTest`: **Tests run: 2, Failures: 0, Errors: 0, Skipped: 0**
- `BackfillPreviewTest`: **Tests run: 5, Failures: 0, Errors: 0, Skipped: 0**
- `LegacyPaymentAuditReadOnlyPostgresIntegrationTest`: **Tests run: 1, Failures: 0, Errors: 0, Skipped: 0**
- `LegacyPaymentAuditTest`: **Tests run: 9, Failures: 0, Errors: 0, Skipped: 0**
- **Aggregate:** **Tests run: 20, Failures: 0, Errors: 0, Skipped: 0** — **`BUILD SUCCESS`**

---

## 18–19. Known Limitations & Required Schema Changes Not Implemented

- **Required Future Schema Change (Not Implemented in Slice 2C-3):** V60 does not include persistent append-only backfill audit tables. Before Slice 2C-4 operational execution, a future migration (e.g., `V61`) should add `backfill_execution_batches` and `backfill_execution_audit_records` (protected by `fn_ledger_immutable`) so audit records persist in PostgreSQL independently of application logs.

---

## 20–22. Explicit Confirmations

- **No actual historical backfill occurred:** Confirmed — only disposable Testcontainers PostgreSQL rows were used during automated tests.
- **No production database accessed:** Confirmed — no Supabase or Azure production database was accessed.
- **No deployment, commit, or push occurred:** Confirmed.
