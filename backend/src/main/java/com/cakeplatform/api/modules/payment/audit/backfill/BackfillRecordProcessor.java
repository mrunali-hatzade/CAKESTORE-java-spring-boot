package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.audit.*;
import com.cakeplatform.api.modules.payment.ledger.*;
import com.cakeplatform.api.modules.shop.ShopRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Atomic per-record processor for Slice 2C-3/2C-4 controlled backfill.
 * Each record executes in its own REQUIRES_NEW transaction with pessimistic order locking,
 * full revalidation, idempotency checking, and persistent append-only audit recording.
 */
@Service
@RequiredArgsConstructor
public class BackfillRecordProcessor {

    private static final String MECHANISM_VERSION = "SLICE_2C_4_V1";

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final ShopRepository shopRepository;
    private final OrderPaymentTransactionRepository transactionRepository;
    private final OrderPaymentIntentRepository intentRepository;
    private final OrderPriceAdjustmentRepository priceAdjustmentRepository;
    private final OrderPaymentLedgerService ledgerService;
    private final LegacyPaymentAuditService auditService;
    private final LegacyPaymentClassifier classifier;
    private final BackfillEligibilityEvaluator evaluator;
    private final BackfillExecutionBatchRepository batchRepository;
    private final BackfillExecutionAuditRecordRepository auditRecordRepository;
    /** [2C-4.2 H-2] Gate injected to enforce execution safety at the per-record processor level. */
    private final BackfillExecutionGate executionGate;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BackfillExecutionAuditRecord processSingleRecord(
            Long batchId,
            String batchRef,
            Long manifestShopId,
            ApprovedBackfillEntry entry,
            int attempt,
            BackfillExecutionMode mode,
            LegacyPaymentAuditService.ShopAuditIndex shopAuditIndex) {

        Instant now = Instant.now();

        // [2C-4.2 H-2] Per-record gate assertion for CONTROLLED_EXECUTION mode.
        // Prevents direct invocation of processSingleRecord() from bypassing BackfillExecutionService's gate check.
        if (mode == BackfillExecutionMode.CONTROLLED_EXECUTION) {
            executionGate.assertExecutionPermitted();
        }

        if (entry == null || entry.getOrderId() == null || entry.getPaymentId() == null) {
            return buildAuditDto(batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_MANIFEST_INVALID, now,
                    "FAILED", "Manifest entry missing orderId or paymentId", null);
        }

        if (!Objects.equals(manifestShopId, entry.getShopId())) {
            return buildAuditDto(batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_MANIFEST_INVALID, now,
                    "FAILED", "Cross-shop entry: entry.shopId=" + entry.getShopId() + " != manifest.shopId=" + manifestShopId, null);
        }

        if (!"APPROVED".equalsIgnoreCase(entry.getApprovalStatus()) || entry.getApprovedMapping() == null) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_MANIFEST_INVALID,
                    BackfillRecordLifecycleStatus.REJECTED_INVALID_APPROVAL,
                    now, "FAILED", "Entry is not explicitly APPROVED or lacks approvedMapping", null);
        }

        // 1. Acquire pessimistic write lock on Order (serializes concurrent attempts on the same order)
        Optional<Order> lockedOrderOpt = orderRepository.findByIdAndShopIdWithLock(entry.getOrderId(), manifestShopId);
        if (lockedOrderOpt.isEmpty()) {
            return buildAuditDto(batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED, now,
                    "FAILED", "Order not found in shop " + manifestShopId, null);
        }
        Order order = lockedOrderOpt.get();

        // 2. Check idempotency key & existing ledger transactions first (under order lock)
        Optional<OrderPaymentTransaction> existingByKey =
                transactionRepository.findByIdempotencyKey(entry.getDeterministicIdempotencyKey());
        if (existingByKey.isPresent()) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.SKIPPED_DUPLICATE_IDEMPOTENCY,
                    BackfillRecordLifecycleStatus.SKIPPED_IDEMPOTENCY,
                    now, "SKIPPED_IDEMPOTENT", "Idempotency key already present in ledger", null,
                    existingByKey.get().getTransactionRef());
        }

        List<OrderPaymentTransaction> existingLedgerTxs =
                transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(order.getId(), manifestShopId);
        if (!existingLedgerTxs.isEmpty()) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.SKIPPED_ALREADY_IN_LEDGER,
                    BackfillRecordLifecycleStatus.SKIPPED_ALREADY_RECORDED,
                    now, "SKIPPED_ALREADY_IN_LEDGER", "Order already has ledger transaction(s)", null,
                    existingLedgerTxs.get(0).getTransactionRef());
        }

        // 3. Revalidate intents and price adjustments
        List<OrderPaymentIntent> intents = intentRepository.findByOrderIdAndShopIdOrderByCreatedAtDesc(order.getId(), manifestShopId);
        if (!intents.isEmpty()) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED,
                    BackfillRecordLifecycleStatus.REVALIDATION_REJECTED,
                    now, "FAILED", "Order has V60 OrderPaymentIntent records; cannot backfill as legacy", null);
        }

        List<OrderPriceAdjustment> adjustments = priceAdjustmentRepository.findByOrderIdAndShopIdOrderBySequenceNoAsc(order.getId(), manifestShopId);
        if (!adjustments.isEmpty()) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED,
                    BackfillRecordLifecycleStatus.REVALIDATION_REJECTED,
                    now, "FAILED", "Order has V60 OrderPriceAdjustment records; requires re-evaluation", null);
        }

        // 4. Load & revalidate Payment
        Optional<Payment> paymentOpt = paymentRepository.findByIdAndShopId(entry.getPaymentId(), manifestShopId);
        if (paymentOpt.isEmpty()) {
            return buildAuditDto(batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED, now,
                    "FAILED", "Legacy Payment #" + entry.getPaymentId() + " not found in shop " + manifestShopId, null);
        }
        Payment payment = paymentOpt.get();
        if (payment.getSubscription() != null || payment.getPlan() != null) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED,
                    BackfillRecordLifecycleStatus.REVALIDATION_REJECTED,
                    now, "FAILED", "Subscription payment cannot be backfilled into retail ledger", null);
        }

        // 5. Re-run deterministic classification & eligibility against current DB state
        List<Payment> matchedPayments = auditService.matchPaymentsForOrder(order, shopAuditIndex);
        boolean matchedContainsApproved = matchedPayments.stream().anyMatch(p -> Objects.equals(p.getId(), payment.getId()));
        if (!matchedContainsApproved) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED,
                    BackfillRecordLifecycleStatus.REVALIDATION_REJECTED,
                    now, "FAILED", "Payment linkage changed: approved Payment #" + payment.getId() + " no longer matches Order", null);
        }

        boolean collisionOrDup = auditService.hasCollisionOrDuplicate(order, matchedPayments, shopAuditIndex);
        LegacyOrderAuditItem revalidatedAudit = classifier.classify(order, matchedPayments, collisionOrDup, false);
        BackfillPreviewItem revalidatedPreview = evaluator.evaluate(manifestShopId, order, revalidatedAudit, matchedPayments, List.of());

        if (revalidatedPreview.getEligibilityOutcome() != BackfillEligibilityOutcome.ELIGIBLE_FOR_PREVIEW
                || revalidatedPreview.getProposedMapping() == null) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED,
                    BackfillRecordLifecycleStatus.REVALIDATION_REJECTED,
                    now, "FAILED", "Revalidation failed: outcome=" + revalidatedPreview.getEligibilityOutcome()
                            + " (" + revalidatedPreview.getEligibilityReasonCode() + ")", null);
        }

        ProposedLedgerMapping currentMapping = revalidatedPreview.getProposedMapping();
        if (!Objects.equals(entry.getPreviewFingerprint(), currentMapping.getPreviewFingerprint())
                || !Objects.equals(entry.getDeterministicIdempotencyKey(), currentMapping.getDeterministicIdempotencyKey())
                || entry.getApprovedAmount() == null
                || entry.getApprovedAmount().compareTo(currentMapping.getProposedTransactionAmount()) != 0
                || !Objects.equals(entry.getApprovedMapping(), currentMapping)) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED,
                    BackfillRecordLifecycleStatus.REVALIDATION_REJECTED,
                    now, "FAILED", "Manifest drift detected: fingerprint, amount, or mapping no longer matches current records", null);
        }

        // 6. Execute or simulate
        if (mode == BackfillExecutionMode.DRY_RUN_SIMULATION) {
            return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                    BackfillExecutionStatus.SIMULATED_READY,
                    BackfillRecordLifecycleStatus.EXECUTION_SIMULATED,
                    now, "PASSED", null, null);
        }

        Instant effectiveAt = payment.getPaidAt() != null
                ? payment.getPaidAt().toInstant(ZoneOffset.UTC)
                : (order.getPaidAt() != null ? order.getPaidAt().toInstant(ZoneOffset.UTC) : now);

        OrderPaymentTransaction saved = ledgerService.recordBackfillVerifiedGatewayCollection(
                manifestShopId,
                order.getId(),
                currentMapping.getProposedTransactionAmount(),
                currentMapping.getProposedGatewayProvider(),
                currentMapping.getProposedGatewayOrderId(),
                currentMapping.getProposedGatewayPaymentId(),
                currentMapping.getDeterministicIdempotencyKey(),
                effectiveAt,
                "Controlled backfill manifest=" + entry.getPreviewFingerprint()
        );

        return persistAndBuildAudit(batchId, batchRef, manifestShopId, entry, attempt,
                BackfillExecutionStatus.EXECUTED,
                BackfillRecordLifecycleStatus.EXECUTION_SUCCESSFUL,
                now, "PASSED", null, saved, saved.getTransactionRef());
    }

    private BackfillExecutionAuditRecord persistAndBuildAudit(
            Long batchId,
            String batchRef,
            Long shopId,
            ApprovedBackfillEntry entry,
            int attempt,
            BackfillExecutionStatus status,
            BackfillRecordLifecycleStatus lifecycleStatus,
            Instant timestamp,
            String revalidationResult,
            String reason,
            OrderPaymentTransaction createdTx) {
        return persistAndBuildAudit(batchId, batchRef, shopId, entry, attempt, status, lifecycleStatus,
                timestamp, revalidationResult, reason, createdTx,
                createdTx != null ? createdTx.getTransactionRef() : null);
    }

    private BackfillExecutionAuditRecord persistAndBuildAudit(
            Long batchId,
            String batchRef,
            Long shopId,
            ApprovedBackfillEntry entry,
            int attempt,
            BackfillExecutionStatus status,
            BackfillRecordLifecycleStatus lifecycleStatus,
            Instant timestamp,
            String revalidationResult,
            String reason,
            OrderPaymentTransaction createdTx,
            String displayTxRef) {
        if (batchId != null && batchRepository != null && auditRecordRepository != null) {
            BackfillExecutionAuditRecordEntity entity = new BackfillExecutionAuditRecordEntity();
            entity.setBatch(batchRepository.getReferenceById(batchId));
            entity.setBatchRef(batchRef);
            entity.setShop(shopRepository.getReferenceById(shopId));
            entity.setOrder(orderRepository.getReferenceById(entry.getOrderId()));
            entity.setPayment(paymentRepository.getReferenceById(entry.getPaymentId()));
            entity.setApprovedFingerprint(entry.getPreviewFingerprint() != null ? entry.getPreviewFingerprint() : "MISSING");
            entity.setIdempotencyKey(entry.getDeterministicIdempotencyKey() != null ? entry.getDeterministicIdempotencyKey() : "MISSING");
            entity.setApprovedAmount(entry.getApprovedAmount() != null && entry.getApprovedAmount().compareTo(BigDecimal.ZERO) > 0
                    ? entry.getApprovedAmount() : new BigDecimal("0.01"));
            entity.setExecutionAttempt(attempt);
            entity.setExecutionStatus(lifecycleStatus);
            entity.setRevalidationStatus(revalidationResult);
            entity.setRevalidationReason(truncate(reason, 500));
            entity.setExecutionTimestamp(timestamp);
            if (lifecycleStatus == BackfillRecordLifecycleStatus.EXECUTION_SUCCESSFUL && createdTx != null) {
                entity.setCreatedLedgerTransaction(createdTx);
                entity.setCreatedLedgerTransactionRef(createdTx.getTransactionRef());
            }
            if (status == BackfillExecutionStatus.REJECTED_REVALIDATION_FAILED
                    || status == BackfillExecutionStatus.REJECTED_MANIFEST_INVALID) {
                entity.setFailureReason(truncate(reason, 500));
            }
            entity.setExecutionMechanismVersion(MECHANISM_VERSION);
            auditRecordRepository.saveAndFlush(entity);
        }

        return buildAuditDto(batchRef, shopId, entry, attempt, status, timestamp,
                revalidationResult, reason, displayTxRef);
    }

    private BackfillExecutionAuditRecord buildAuditDto(
            String batchRef,
            Long shopId,
            ApprovedBackfillEntry entry,
            int attempt,
            BackfillExecutionStatus status,
            Instant timestamp,
            String revalidationResult,
            String failureReason,
            String createdTxRef) {
        return BackfillExecutionAuditRecord.builder()
                .batchId(batchRef)
                .shopId(shopId)
                .orderId(entry != null ? entry.getOrderId() : null)
                .paymentId(entry != null ? entry.getPaymentId() : null)
                .approvedFingerprint(entry != null ? entry.getPreviewFingerprint() : null)
                .idempotencyKey(entry != null ? entry.getDeterministicIdempotencyKey() : null)
                .executionAttempt(attempt)
                .executionResult(status)
                .executionTimestamp(timestamp)
                .revalidationResult(revalidationResult)
                .failureReason(failureReason)
                .createdLedgerTransactionRef(createdTxRef)
                .executionMechanismVersion(MECHANISM_VERSION)
                .build();
    }

    private String truncate(String val, int max) {
        if (val == null) return null;
        return val.length() <= max ? val : val.substring(0, max);
    }
}
