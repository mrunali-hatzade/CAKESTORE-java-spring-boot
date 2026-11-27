package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Manages durable batch lifecycle transitions and independent failure audit persistence.
 */
@Service
@RequiredArgsConstructor
public class BackfillAuditPersistenceService {

    private final BackfillExecutionBatchRepository batchRepository;
    private final BackfillExecutionAuditRecordRepository auditRecordRepository;
    private final ShopRepository shopRepository;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BackfillExecutionBatchEntity createBatch(
            String batchRef,
            BackfillApprovalManifest manifest,
            BackfillExecutionMode mode,
            String mechanismVersion) {
        BackfillExecutionBatchEntity batch = new BackfillExecutionBatchEntity();
        batch.setBatchRef(batchRef);
        batch.setShop(shopRepository.getReferenceById(manifest.getShopId()));
        batch.setManifestId(manifest.getManifestId());
        batch.setManifestVersion(manifest.getManifestVersion());
        batch.setManifestChecksum(manifest.getManifestChecksum());
        batch.setExecutionMode(mode.name());
        batch.setBatchStatus(BackfillBatchStatus.CREATED);
        batch.setExecutionMechanismVersion(mechanismVersion);
        if (manifest.getApprovedByUserId() != null) {
            batch.setApprovedByUser(userRepository.getReferenceById(manifest.getApprovedByUserId()));
        }
        batch.setApprovalTimestamp(manifest.getCreatedAt());
        batch.setBatchSize(manifest.getEntries().size());
        return batchRepository.saveAndFlush(batch);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BackfillExecutionBatchEntity transitionBatchStatus(
            Long batchId,
            BackfillBatchStatus targetStatus,
            Integer executedCount,
            Integer simulatedCount,
            Integer skippedCount,
            Integer rejectedCount,
            Integer failedCount,
            String resultSummary,
            String failureSummary,
            Instant completedAt) {
        BackfillExecutionBatchEntity batch = batchRepository.findById(batchId)
                .orElseThrow(() -> new IllegalArgumentException("Batch not found: " + batchId));
        if (!batch.getBatchStatus().canTransitionTo(targetStatus)) {
            throw new IllegalStateException("Invalid batch lifecycle transition from "
                    + batch.getBatchStatus() + " to " + targetStatus);
        }
        batch.setBatchStatus(targetStatus);
        if (executedCount != null) batch.setExecutedCount(executedCount);
        if (simulatedCount != null) batch.setSimulatedCount(simulatedCount);
        if (skippedCount != null) batch.setSkippedCount(skippedCount);
        if (rejectedCount != null) batch.setRejectedCount(rejectedCount);
        if (failedCount != null) batch.setFailedCount(failedCount);
        if (resultSummary != null) batch.setBatchResultSummary(truncate(resultSummary, 500));
        if (failureSummary != null) batch.setBatchFailureSummary(truncate(failureSummary, 500));
        if (completedAt != null) batch.setCompletedAt(completedAt);
        return batchRepository.saveAndFlush(batch);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BackfillExecutionAuditRecordEntity recordRolledBackFailureAudit(
            Long batchId,
            String batchRef,
            Long shopId,
            ApprovedBackfillEntry entry,
            int attempt,
            String failureReason,
            String mechanismVersion) {
        BackfillExecutionAuditRecordEntity entity = new BackfillExecutionAuditRecordEntity();
        entity.setBatch(batchRepository.getReferenceById(batchId));
        entity.setBatchRef(batchRef);
        entity.setShop(shopRepository.getReferenceById(shopId));
        entity.setOrder(orderRepository.getReferenceById(entry.getOrderId()));
        entity.setPayment(paymentRepository.getReferenceById(entry.getPaymentId()));
        entity.setApprovedFingerprint(nonBlankOrDefault(entry.getPreviewFingerprint(), "MISSING_FINGERPRINT"));
        entity.setIdempotencyKey(nonBlankOrDefault(entry.getDeterministicIdempotencyKey(), "MISSING_IDEMPOTENCY_KEY"));
        entity.setApprovedAmount(entry.getApprovedAmount() != null && entry.getApprovedAmount().compareTo(BigDecimal.ZERO) > 0
                ? entry.getApprovedAmount() : new BigDecimal("0.01"));
        entity.setExecutionAttempt(attempt);
        entity.setExecutionStatus(BackfillRecordLifecycleStatus.EXECUTION_FAILED_ROLLED_BACK);
        entity.setRevalidationStatus("ERROR");
        entity.setExecutionTimestamp(Instant.now());
        entity.setFailureReason(truncate(failureReason, 500));
        entity.setExecutionMechanismVersion(mechanismVersion);
        return auditRecordRepository.saveAndFlush(entity);
    }

    private String truncate(String val, int max) {
        if (val == null) return null;
        return val.length() <= max ? val : val.substring(0, max);
    }

    private String nonBlankOrDefault(String val, String fallback) {
        return (val != null && !val.isBlank()) ? val : fallback;
    }
}
