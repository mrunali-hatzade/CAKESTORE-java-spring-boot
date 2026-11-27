package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.payment.audit.LegacyPaymentAuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Controlled Backfill Execution Service (Slice 2C-3 / 2C-4).
 * NOT exposed via any REST controller, scheduled job, or startup listener.
 * Persists durable batch lifecycle and append-only record audit rows.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BackfillExecutionService {

    public static final int MAX_BATCH_SIZE = 50;
    private static final String MECHANISM_VERSION = "SLICE_2C_4_V1";

    private final BackfillExecutionGate executionGate;
    private final LegacyPaymentAuditService auditService;
    private final BackfillRecordProcessor recordProcessor;
    private final BackfillAuditPersistenceService auditPersistenceService;

    public BackfillBatchExecutionResult executeBatch(
            BackfillApprovalManifest manifest,
            BackfillExecutionMode mode,
            int attempt) {

        if (manifest == null) {
            throw new IllegalArgumentException("Approval manifest is required");
        }
        if (mode == null) {
            throw new IllegalArgumentException("Execution mode is required");
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("Execution attempt must be >= 1");
        }
        if (mode == BackfillExecutionMode.CONTROLLED_EXECUTION) {
            executionGate.assertExecutionPermitted();
        }
        if (!manifest.hasValidChecksum()) {
            throw new IllegalStateException("Manifest checksum validation failed; manifest may have been tampered with or expanded");
        }
        // [2C-4.2 M-4] Reject empty manifests before creating any batch row.
        if (manifest.getEntries().isEmpty()) {
            throw new IllegalArgumentException("Manifest must contain at least one approved entry");
        }
        // [2C-4.2 M-3] Enforce manifest expiration before any batch work.
        if (manifest.isExpired()) {
            throw new IllegalStateException("Manifest " + manifest.getManifestId() + " has expired and cannot be executed");
        }
        if (manifest.getEntries().size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("Batch size " + manifest.getEntries().size() + " exceeds MAX_BATCH_SIZE=" + MAX_BATCH_SIZE);
        }

        // [2C-4.2 M-2] Upfront per-entry validation before creating any batch row.
        // Ensures rejected entries never create a summary/detail count discrepancy.
        for (ApprovedBackfillEntry entry : manifest.getEntries()) {
            if (!Objects.equals(manifest.getShopId(), entry.getShopId())) {
                throw new IllegalArgumentException(
                        "Cross-shop entry detected before batch creation: manifest.shopId=" + manifest.getShopId()
                        + ", entry.shopId=" + entry.getShopId() + ", orderId=" + entry.getOrderId());
            }
            if (entry.getOrderId() == null) {
                throw new IllegalArgumentException("Manifest entry missing orderId");
            }
            if (entry.getPaymentId() == null) {
                throw new IllegalArgumentException("Manifest entry missing paymentId for orderId=" + entry.getOrderId());
            }
            if (!"APPROVED".equalsIgnoreCase(entry.getApprovalStatus())) {
                throw new IllegalArgumentException(
                        "Entry for orderId=" + entry.getOrderId() + " is not APPROVED (actual: " + entry.getApprovalStatus() + ")");
            }
            if (entry.getApprovedMapping() == null) {
                throw new IllegalArgumentException(
                        "Entry for orderId=" + entry.getOrderId() + " has no approvedMapping");
            }
            if (entry.getApprovedAmount() == null || entry.getApprovedAmount().compareTo(java.math.BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException(
                        "Entry for orderId=" + entry.getOrderId() + " has invalid approvedAmount: " + entry.getApprovedAmount());
            }
        }

        Set<Long> seenOrderIds = new HashSet<>();
        for (ApprovedBackfillEntry entry : manifest.getEntries()) {
            if (entry.getOrderId() != null && !seenOrderIds.add(entry.getOrderId())) {
                throw new IllegalArgumentException("Duplicate orderId in manifest: " + entry.getOrderId());
            }
        }

        String batchRef = "BFILL-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        Instant startedAt = Instant.now();

        BackfillExecutionBatchEntity batchEntity =
                auditPersistenceService.createBatch(batchRef, manifest, mode, MECHANISM_VERSION);
        auditPersistenceService.transitionBatchStatus(
                batchEntity.getId(), BackfillBatchStatus.APPROVAL_VALIDATED,
                null, null, null, null, null, null, null, null);
        auditPersistenceService.transitionBatchStatus(
                batchEntity.getId(), BackfillBatchStatus.EXECUTION_ATTEMPTED,
                null, null, null, null, null, null, null, null);

        LegacyPaymentAuditService.ShopAuditIndex shopAuditIndex =
                auditService.buildShopAuditIndex(manifest.getShopId());

        List<BackfillExecutionAuditRecord> auditRecords = new ArrayList<>();
        int executed = 0;
        int simulated = 0;
        int skipped = 0;
        int rejected = 0;
        int failed = 0;

        for (ApprovedBackfillEntry entry : manifest.getEntries()) {
            BackfillExecutionAuditRecord record;
            try {
                record = recordProcessor.processSingleRecord(
                        batchEntity.getId(), batchRef, manifest.getShopId(), entry, attempt, mode, shopAuditIndex);
            } catch (Exception ex) {
                log.warn("Backfill record rolled back: batchRef={}, shopId={}, orderId={}, reason={}",
                        batchRef, manifest.getShopId(), entry.getOrderId(), ex.getMessage());
                if (entry.getOrderId() != null && entry.getPaymentId() != null) {
                    try {
                        auditPersistenceService.recordRolledBackFailureAudit(
                                batchEntity.getId(), batchRef, manifest.getShopId(),
                                entry, attempt, ex.getMessage(), MECHANISM_VERSION);
                    } catch (Exception auditEx) {
                        log.error("Failed to persist failure audit record for orderId={}: {}",
                                entry.getOrderId(), auditEx.getMessage());
                    }
                }
                record = BackfillExecutionAuditRecord.builder()
                        .batchId(batchRef)
                        .shopId(manifest.getShopId())
                        .orderId(entry.getOrderId())
                        .paymentId(entry.getPaymentId())
                        .approvedFingerprint(entry.getPreviewFingerprint())
                        .idempotencyKey(entry.getDeterministicIdempotencyKey())
                        .executionAttempt(attempt)
                        .executionResult(BackfillExecutionStatus.FAILED_EXECUTION_ROLLED_BACK)
                        .executionTimestamp(Instant.now())
                        .revalidationResult("ERROR")
                        .failureReason(ex.getMessage())
                        .executionMechanismVersion(MECHANISM_VERSION)
                        .build();
            }

            auditRecords.add(record);
            switch (record.getExecutionResult()) {
                case EXECUTED -> executed++;
                case SIMULATED_READY -> simulated++;
                case SKIPPED_ALREADY_IN_LEDGER, SKIPPED_DUPLICATE_IDEMPOTENCY -> skipped++;
                case REJECTED_REVALIDATION_FAILED, REJECTED_MANIFEST_INVALID -> rejected++;
                case FAILED_EXECUTION_ROLLED_BACK -> failed++;
            }

            log.info("BACKFILL_AUDIT batchRef={} shopId={} orderId={} paymentId={} result={} revalidation={} txRef={}",
                    batchRef, manifest.getShopId(), record.getOrderId(), record.getPaymentId(),
                    record.getExecutionResult(), record.getRevalidationResult(), record.getCreatedLedgerTransactionRef());
        }

        BackfillBatchStatus finalStatus;
        if (failed > 0 && executed == 0 && simulated == 0 && skipped == 0) {
            finalStatus = BackfillBatchStatus.FAILED;
        } else if (failed > 0 || rejected > 0) {
            finalStatus = (executed == 0 && simulated == 0 && skipped == 0)
                    ? BackfillBatchStatus.REJECTED
                    : BackfillBatchStatus.COMPLETED_WITH_FAILURES;
        } else {
            finalStatus = BackfillBatchStatus.COMPLETED;
        }

        Instant completedAt = Instant.now();
        String summary = String.format("executed=%d, simulated=%d, skipped=%d, rejected=%d, failed=%d",
                executed, simulated, skipped, rejected, failed);
        auditPersistenceService.transitionBatchStatus(
                batchEntity.getId(), finalStatus,
                executed, simulated, skipped, rejected, failed,
                summary, failed > 0 ? "Batch had rolled-back failures" : null, completedAt);

        return BackfillBatchExecutionResult.builder()
                .batchId(batchRef)
                .manifestId(manifest.getManifestId())
                .shopId(manifest.getShopId())
                .mode(mode)
                .startedAt(startedAt)
                .completedAt(completedAt)
                .totalRequested(manifest.getEntries().size())
                .executedCount(executed)
                .simulatedCount(simulated)
                .skippedCount(skipped)
                .rejectedCount(rejected)
                .failedCount(failed)
                .records(List.copyOf(auditRecords))
                .build();
    }
}
