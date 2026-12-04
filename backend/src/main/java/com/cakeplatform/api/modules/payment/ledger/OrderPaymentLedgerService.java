package com.cakeplatform.api.modules.payment.ledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.audit.backfill.BackfillExecutionGate;
import com.cakeplatform.api.modules.user.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Core transactional service for the immutable retail payment ledger (Phase 2.10.8B - Slice 2B).
 * Enforces canonical lock order:
 *   1. orders row (PESSIMISTIC_WRITE)
 *   2. original collection transaction row (PESSIMISTIC_WRITE)
 *   3. refund request row (PESSIMISTIC_WRITE)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderPaymentLedgerService {

    private static final Set<String> ALLOWED_MANUAL_METHODS = Set.of("CASH", "MANUAL_UPI", "CARD_POS");
    private static final List<String> ACTIVE_REFUND_STATUSES = List.of("APPROVED", "PROCESSING", "PARTIALLY_SETTLED");
    private static final List<String> OBLIGATION_REFUND_STATUSES = List.of("APPROVED", "PROCESSING", "PARTIALLY_SETTLED", "SETTLED");
    private static final List<String> OPEN_INTENT_STATUSES = List.of("INITIATED", "PROCESSING");

    private final OrderRepository orderRepository;
    private final OrderPaymentTransactionRepository transactionRepository;
    private final OrderRefundRequestRepository refundRequestRepository;
    private final OrderPaymentReconciliationRepository reconciliationRepository;
    private final OrderPriceAdjustmentRepository priceAdjustmentRepository;
    private final OrderPaymentIntentRepository intentRepository;
    /** [2C-4.2 H-2] Gate injected to enforce execution safety at the ledger write level. */
    private final BackfillExecutionGate backfillExecutionGate;

    /**
     * Record an offline/manual collection (CASH, MANUAL_UPI, CARD_POS).
     * Strictly enforces amount > 0 and amount <= outstanding balance (B_due).
     */
    @Transactional
    public OrderPaymentTransaction recordManualCollection(
            Long shopId,
            Long orderId,
            BigDecimal rawAmount,
            String paymentMethod,
            String collectionPurpose,
            String externalReference,
            String idempotencyKey,
            User recordedByUser,
            Instant effectiveAt,
            String notes) {

        validateIdempotencyKey(idempotencyKey);
        Optional<OrderPaymentTransaction> existing = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }

        BigDecimal amount = normalizePositiveMoney(rawAmount, "Collection amount");
        String method = normalizeAndValidateManualMethod(paymentMethod);
        String purpose = (collectionPurpose != null && !collectionPurpose.isBlank())
                ? collectionPurpose.trim().toUpperCase()
                : "FULL_OR_BALANCE";

        Order order = lockOrder(orderId, shopId);
        if ("CANCELLED".equalsIgnoreCase(order.getOrderStatus())) {
            throw new IllegalStateException("Cannot record manual collection on a cancelled order");
        }

        OrderFinancialSummary summary = computeSummaryInternal(order);
        if (amount.compareTo(summary.getOutstandingBalance()) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Collection amount ₹%s exceeds remaining outstanding balance ₹%s",
                    amount, summary.getOutstandingBalance()));
        }

        OrderPaymentTransaction tx = new OrderPaymentTransaction();
        tx.setTransactionRef("TXN-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase());
        tx.setOrder(order);
        tx.setShop(order.getShop());
        tx.setAmount(amount);
        tx.setCurrency("INR");
        tx.setEntryType("COLLECTION");
        tx.setPaymentMethod(method);
        tx.setCollectionPurpose(purpose);
        tx.setGatewayProvider("OFFLINE");
        tx.setExternalReference(externalReference);
        tx.setIdempotencyKey(idempotencyKey);
        tx.setProvenance("MANUAL_RECORDED");
        tx.setRecordedByUser(recordedByUser);
        tx.setEffectiveAt(effectiveAt != null ? effectiveAt : Instant.now());
        tx.setNotes(notes);

        OrderPaymentTransaction saved = transactionRepository.saveAndFlush(tx);

        OrderPaymentReconciliation rec = new OrderPaymentReconciliation();
        rec.setTransactionId(saved.getId());
        rec.setOrder(order);
        rec.setShop(order.getShop());
        rec.setStatus("MATCHED");
        reconciliationRepository.save(rec);

        recomputeAndPersistFinancialStatus(order);
        return saved;
    }


    /**
     * Record a correction reversal (cashier mistake contra-entry) against an original manual collection.
     * Does NOT count as a customer refund (R_settled), but reduces C_settled and consumes collection capacity.
     */
    @Transactional
    public OrderPaymentTransaction recordCorrectionReversal(
            Long shopId,
            Long orderId,
            Long originalCollectionId,
            BigDecimal rawAmount,
            String idempotencyKey,
            User recordedByUser,
            String reason) {

        validateIdempotencyKey(idempotencyKey);
        Optional<OrderPaymentTransaction> existing = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Correction reversal reason is required");
        }

        BigDecimal amount = normalizePositiveMoney(rawAmount, "Correction reversal amount");

        // Canonical lock order: 1. Order -> 2. Original Collection
        Order order = lockOrder(orderId, shopId);
        OrderPaymentTransaction origCollection = lockOriginalCollection(originalCollectionId, orderId, shopId);

        if (!"COLLECTION".equals(origCollection.getEntryType())) {
            throw new IllegalArgumentException("Correction reversal must reference a COLLECTION transaction");
        }
        if ("ONLINE_GATEWAY".equals(origCollection.getPaymentMethod())) {
            throw new IllegalStateException("Online gateway captures cannot be reversed via manual correction reversal; use refund workflow");
        }

        BigDecimal available = computeAvailableCollectionCapacity(origCollection);
        if (amount.compareTo(available) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Correction reversal amount ₹%s exceeds available collection capacity ₹%s", amount, available));
        }

        OrderPaymentTransaction reversal = new OrderPaymentTransaction();
        reversal.setTransactionRef("REV-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase());
        reversal.setOrder(order);
        reversal.setShop(order.getShop());
        reversal.setAmount(amount);
        reversal.setCurrency(origCollection.getCurrency());
        reversal.setEntryType("CORRECTION_REVERSAL");
        reversal.setPaymentMethod(origCollection.getPaymentMethod());
        reversal.setCollectionPurpose("CORRECTION");
        reversal.setOriginalCollectionId(origCollection.getId());
        reversal.setGatewayProvider("OFFLINE");
        reversal.setIdempotencyKey(idempotencyKey);
        reversal.setProvenance("MANUAL_RECORDED");
        reversal.setRecordedByUser(recordedByUser);
        reversal.setEffectiveAt(Instant.now());
        reversal.setNotes(reason.trim());

        OrderPaymentTransaction saved = transactionRepository.saveAndFlush(reversal);
        recomputeAndPersistFinancialStatus(order);
        return saved;
    }


    /**
     * Create an approved refund obligation against a specific original collection.
     * Reserves capacity without double-counting when executed.
     */
    @Transactional
    public OrderRefundRequest createRefundRequest(
            Long shopId,
            Long orderId,
            Long originalCollectionId,
            BigDecimal rawAmount,
            String refundMethod,
            String reason,
            String idempotencyKey,
            User approvedByUser,
            boolean autoApprove) {

        validateIdempotencyKey(idempotencyKey);
        Optional<OrderRefundRequest> existing = refundRequestRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            OrderRefundRequest existingReq = existing.get();
            if ((existingReq.getShop() != null && !existingReq.getShop().getId().equals(shopId))
                    || (existingReq.getOrder() != null && !existingReq.getOrder().getId().equals(orderId))) {
                throw new IllegalStateException("Idempotency key conflict: refund request belongs to a different order or shop");
            }
            return existingReq;
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Refund reason is required");
        }

        BigDecimal amount = normalizePositiveMoney(rawAmount, "Refund amount");

        // Canonical lock order: 1. Order -> 2. Original Collection
        Order order = lockOrder(orderId, shopId);
        OrderPaymentTransaction origCollection = lockOriginalCollection(originalCollectionId, orderId, shopId);

        if (!"COLLECTION".equals(origCollection.getEntryType())) {
            throw new IllegalArgumentException("Refund request must reference a COLLECTION transaction");
        }

        if (!autoApprove) {
            List<OrderRefundRequest> activeOrderRefunds = refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(
                    orderId, shopId, List.of("REQUESTED", "APPROVED", "PROCESSING", "PARTIALLY_SETTLED"));
            if (activeOrderRefunds != null && !activeOrderRefunds.isEmpty()) {
                throw new IllegalStateException("An active refund request already exists for this order");
            }
        }

        BigDecimal available = computeAvailableCollectionCapacity(origCollection);
        if (amount.compareTo(available) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Requested refund ₹%s exceeds available collection capacity ₹%s", amount, available));
        }

        OrderRefundRequest req = new OrderRefundRequest();
        req.setRefundRef("RFD-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase());
        req.setOrder(order);
        req.setShop(order.getShop());
        req.setOriginalCollectionId(origCollection.getId());
        req.setCurrency(origCollection.getCurrency());
        req.setRequestedAmount(amount);
        req.setRefundMethod(refundMethod != null ? refundMethod.trim().toUpperCase() : "CASH");
        req.setStatus(autoApprove ? "APPROVED" : "REQUESTED");
        req.setReason(reason.trim());
        req.setApprovedByUser(autoApprove ? approvedByUser : null);
        req.setIdempotencyKey(idempotencyKey);

        OrderRefundRequest saved = refundRequestRepository.saveAndFlush(req);
        recomputeAndPersistFinancialStatus(order);
        return saved;
    }


    /**
     * Execute a full or partial refund against an approved refund request.
     * Supports multiple executions up to requestedAmount without double-counting reservations.
     */
    @Transactional
    public OrderPaymentTransaction executeRefund(
            Long shopId,
            Long orderId,
            Long refundRequestId,
            BigDecimal rawExecutionAmount,
            String gatewayRefundId,
            String externalReference,
            String idempotencyKey,
            User executedByUser) {

        validateIdempotencyKey(idempotencyKey);
        Optional<OrderPaymentTransaction> existing = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }

        BigDecimal execAmount = normalizePositiveMoney(rawExecutionAmount, "Refund execution amount");

        // Canonical lock order: 1. Order -> 2. Original Collection -> 3. Refund Request
        Order order = lockOrder(orderId, shopId);
        OrderRefundRequest reqInitial = refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(refundRequestId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found"));
        OrderPaymentTransaction origCollection = lockOriginalCollection(reqInitial.getOriginalCollectionId(), orderId, shopId);
        OrderRefundRequest req = refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(refundRequestId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found"));

        if (!List.of("APPROVED", "PROCESSING", "PARTIALLY_SETTLED", "FAILED").contains(req.getStatus())) {
            throw new IllegalStateException("Refund request in status " + req.getStatus() + " cannot be executed");
        }

        BigDecimal alreadySettledOnReq = transactionRepository.sumSettledByRefundRequestId(req.getId());
        BigDecimal remainingOnReq = req.getRequestedAmount().subtract(alreadySettledOnReq);
        if (execAmount.compareTo(remainingOnReq) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Refund execution ₹%s exceeds remaining approved refund amount ₹%s", execAmount, remainingOnReq));
        }

        String paymentMethod = "GATEWAY_REFUND".equals(req.getRefundMethod()) ? "ONLINE_GATEWAY" : req.getRefundMethod();
        String provider = "GATEWAY_REFUND".equals(req.getRefundMethod()) ? origCollection.getGatewayProvider() : "OFFLINE";

        OrderPaymentTransaction refundTx = new OrderPaymentTransaction();
        refundTx.setTransactionRef("RFX-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase());
        refundTx.setOrder(order);
        refundTx.setShop(order.getShop());
        refundTx.setRefundRequestId(req.getId());
        refundTx.setOriginalCollectionId(origCollection.getId());
        refundTx.setAmount(execAmount);
        refundTx.setCurrency(req.getCurrency());
        refundTx.setEntryType("REFUND");
        refundTx.setPaymentMethod(paymentMethod);
        refundTx.setCollectionPurpose("REFUND_DISBURSAL");
        refundTx.setGatewayProvider(provider);
        refundTx.setGatewayRefundId(gatewayRefundId);
        refundTx.setExternalReference(externalReference);
        refundTx.setIdempotencyKey(idempotencyKey);
        refundTx.setProvenance("GATEWAY_REFUND".equals(req.getRefundMethod()) ? "VERIFIED_GATEWAY" : "MANUAL_RECORDED");
        refundTx.setRecordedByUser(executedByUser);
        refundTx.setEffectiveAt(Instant.now());
        refundTx.setNotes(req.getReason());

        OrderPaymentTransaction savedTx = transactionRepository.saveAndFlush(refundTx);

        BigDecimal newSettledOnReq = alreadySettledOnReq.add(execAmount);
        if (newSettledOnReq.compareTo(req.getRequestedAmount()) == 0) {
            req.setStatus("SETTLED");
        } else {
            req.setStatus("PARTIALLY_SETTLED");
        }
        req.setFailureMessage(null);
        refundRequestRepository.save(req);

        recomputeAndPersistFinancialStatus(order);
        return savedTx;
    }

    /**
     * Mark a refund execution attempt as FAILED without inserting any financial ledger transaction.
     */
    @Transactional
    public OrderRefundRequest markRefundFailed(Long shopId, Long orderId, Long refundRequestId, String failureMessage) {
        Order order = lockOrder(orderId, shopId);
        OrderRefundRequest req = refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(refundRequestId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found"));
        if ("SETTLED".equals(req.getStatus()) || "CANCELLED".equals(req.getStatus())) {
            throw new IllegalStateException("Cannot mark terminal refund request as FAILED");
        }
        req.setStatus("FAILED");
        req.setFailureMessage(failureMessage);
        OrderRefundRequest saved = refundRequestRepository.save(req);
        recomputeAndPersistFinancialStatus(order);
        return saved;
    }


    /**
     * Approve a customer or draft refund request, reserving capacity against the original collection.
     */
    @Transactional
    public OrderRefundRequest approveRefundRequest(Long shopId, Long orderId, Long refundRequestId, User approvedByUser) {
        Order order = lockOrder(orderId, shopId);
        OrderRefundRequest req = refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(refundRequestId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found"));

        if (!"REQUESTED".equals(req.getStatus())) {
            throw new IllegalStateException("Only refund requests in REQUESTED status can be approved. Current status: " + req.getStatus());
        }

        OrderPaymentTransaction origCollection = lockOriginalCollection(req.getOriginalCollectionId(), orderId, shopId);
        BigDecimal available = computeAvailableCollectionCapacity(origCollection);
        if (req.getRequestedAmount().compareTo(available) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Approved refund ₹%s exceeds available collection capacity ₹%s", req.getRequestedAmount(), available));
        }

        req.setStatus("APPROVED");
        req.setApprovedByUser(approvedByUser);
        req.setFailureMessage(null);
        OrderRefundRequest saved = refundRequestRepository.saveAndFlush(req);
        recomputeAndPersistFinancialStatus(order);
        return saved;
    }

    /**
     * Reject a customer refund request, recording rejection justification and releasing capacity.
     */
    @Transactional
    public OrderRefundRequest rejectRefundRequest(Long shopId, Long orderId, Long refundRequestId, String rejectionReason, User rejectedByUser) {
        if (rejectionReason == null || rejectionReason.isBlank()) {
            throw new IllegalArgumentException("Rejection reason is required");
        }
        Order order = lockOrder(orderId, shopId);
        OrderRefundRequest req = refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(refundRequestId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found"));

        if (!"REQUESTED".equals(req.getStatus()) && !"APPROVED".equals(req.getStatus())) {
            throw new IllegalStateException("Only requests in REQUESTED or APPROVED status can be rejected. Current status: " + req.getStatus());
        }

        BigDecimal settledOnReq = transactionRepository.sumSettledByRefundRequestId(req.getId());
        if (settledOnReq.compareTo(BigDecimal.ZERO) > 0) {
            throw new IllegalStateException("Cannot reject a refund request that already has settled partial executions");
        }

        req.setStatus("REJECTED");
        req.setRejectionReason(rejectionReason.trim());
        req.setRejectedByUser(rejectedByUser);
        OrderRefundRequest saved = refundRequestRepository.saveAndFlush(req);
        recomputeAndPersistFinancialStatus(order);
        return saved;
    }

    /**
     * Transition an approved refund request to PROCESSING with gateway refund ID attachment.
     */
    @Transactional
    public OrderRefundRequest markRefundProcessing(Long shopId, Long orderId, Long refundRequestId, String gatewayRefundId) {
        Order order = lockOrder(orderId, shopId);
        OrderRefundRequest req = refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(refundRequestId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found"));

        if (!"APPROVED".equals(req.getStatus()) && !"PROCESSING".equals(req.getStatus()) && !"FAILED".equals(req.getStatus())) {
            throw new IllegalStateException("Refund request in status " + req.getStatus() + " cannot transition to PROCESSING");
        }

        req.setStatus("PROCESSING");
        if (gatewayRefundId != null && !gatewayRefundId.isBlank()) {
            req.setGatewayRefundId(gatewayRefundId.trim());
        }
        req.setFailureMessage(null);
        OrderRefundRequest saved = refundRequestRepository.saveAndFlush(req);
        recomputeAndPersistFinancialStatus(order);
        return saved;
    }

    /**
     * Cancel an unexecuted or failed refund request, releasing its reserved collection capacity.
     */
    @Transactional
    public OrderRefundRequest cancelRefundRequest(Long shopId, Long orderId, Long refundRequestId) {
        Order order = lockOrder(orderId, shopId);
        OrderRefundRequest req = refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(refundRequestId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Refund request not found"));
        BigDecimal settledOnReq = transactionRepository.sumSettledByRefundRequestId(req.getId());
        if (settledOnReq.compareTo(BigDecimal.ZERO) > 0) {
            throw new IllegalStateException("Cannot cancel a refund request that already has settled partial executions");
        }
        req.setStatus("CANCELLED");
        OrderRefundRequest saved = refundRequestRepository.save(req);
        recomputeAndPersistFinancialStatus(order);
        return saved;
    }


    /**
     * Create a sequential immutable commercial price adjustment and update orders.total_amount.
     */
    @Transactional
    public OrderPriceAdjustment recordPriceAdjustment(
            Long shopId,
            Long orderId,
            String adjustmentType,
            BigDecimal rawAdjustedPayable,
            String reason,
            User approvedByUser) {

        if (rawAdjustedPayable == null || rawAdjustedPayable.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Adjusted payable must be non-negative");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Price adjustment reason is required");
        }
        if (approvedByUser == null) {
            throw new IllegalArgumentException("Approver is required for price adjustments");
        }

        BigDecimal adjustedPayable = rawAdjustedPayable.setScale(2, RoundingMode.HALF_UP);
        Order order = lockOrder(orderId, shopId);

        if ("COMPLETED".equalsIgnoreCase(order.getOrderStatus()) || "FINANCIALLY_CLOSED".equalsIgnoreCase(order.getFinancialStatus())) {
            throw new IllegalStateException("Cannot adjust price on a completed or financially closed order");
        }
        if ("CANCELLED".equalsIgnoreCase(order.getOrderStatus()) && !"CANCELLATION_SETTLEMENT".equalsIgnoreCase(adjustmentType)) {
            throw new IllegalStateException("Cancelled orders only permit CANCELLATION_SETTLEMENT price adjustments");
        }

        BigDecimal previousPayable = order.getTotalAmount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal netChange = adjustedPayable.subtract(previousPayable);
        int nextSeq = priceAdjustmentRepository.findMaxSequenceNoByOrderId(order.getId()) + 1;

        OrderPriceAdjustment adj = new OrderPriceAdjustment();
        adj.setOrder(order);
        adj.setShop(order.getShop());
        adj.setSequenceNo(nextSeq);
        adj.setAdjustmentType(adjustmentType.trim().toUpperCase());
        adj.setPreviousPayable(previousPayable);
        adj.setAdjustedPayable(adjustedPayable);
        adj.setNetChange(netChange);
        adj.setReason(reason.trim());
        adj.setApprovedByUser(approvedByUser);

        // Save adjustment BEFORE updating order.totalAmount so PostgreSQL trigger validates previous_payable
        OrderPriceAdjustment savedAdj = priceAdjustmentRepository.saveAndFlush(adj);

        if (netChange.compareTo(BigDecimal.ZERO) != 0) {
            List<OrderPaymentIntent> openIntents = intentRepository.findByOrderIdAndShopIdAndStatusIn(
                    order.getId(), shopId, OPEN_INTENT_STATUSES);
            for (OrderPaymentIntent intent : openIntents) {
                intent.setStatus("CANCELLED");
                intent.setFailureMessage("Order payable adjusted");
                intentRepository.save(intent);
            }
            order.setTotalAmount(adjustedPayable);
        }

        recomputeAndPersistFinancialStatus(order);
        return savedAdj;
    }

    @Transactional(readOnly = true)
    public OrderFinancialSummary getOrderFinancialSummary(Long shopId, Long orderId) {
        Order order = orderRepository.findByIdAndShopId(orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found or unauthorized"));
        return computeSummaryInternal(order);
    }

    public BigDecimal computeAvailableCollectionCapacity(OrderPaymentTransaction collection) {
        BigDecimal settledUsed = transactionRepository.sumConsumedSettledByOriginalCollectionId(collection.getId());
        BigDecimal activeReserved = computeActiveReservedForCollection(collection.getId());
        BigDecimal avail = collection.getAmount().subtract(settledUsed).subtract(activeReserved);
        return avail.max(BigDecimal.ZERO);
    }

    private BigDecimal computeActiveReservedForCollection(Long collectionId) {
        List<OrderRefundRequest> activeReqs = refundRequestRepository.findByOriginalCollectionIdAndStatusIn(
                collectionId, ACTIVE_REFUND_STATUSES);
        BigDecimal reserved = BigDecimal.ZERO;
        for (OrderRefundRequest r : activeReqs) {
            BigDecimal settledOnReq = transactionRepository.sumSettledByRefundRequestId(r.getId());
            BigDecimal remaining = r.getRequestedAmount().subtract(settledOnReq).max(BigDecimal.ZERO);
            reserved = reserved.add(remaining);
        }
        return reserved;
    }

    public OrderFinancialSummary computeSummaryInternal(Order order) {
        Long orderId = order.getId();
        Long shopId = order.getShop().getId();

        BigDecimal payable = order.getTotalAmount() != null ? order.getTotalAmount().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal grossCollections = transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(orderId, shopId, "COLLECTION");
        if (grossCollections == null) grossCollections = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal correctionReversals = transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(orderId, shopId, "CORRECTION_REVERSAL");
        if (correctionReversals == null) correctionReversals = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal settledCollections = grossCollections.subtract(correctionReversals);
        BigDecimal settledRefunds = transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(orderId, shopId, "REFUND");
        if (settledRefunds == null) settledRefunds = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal netCollections = settledCollections.subtract(settledRefunds);
        BigDecimal outstandingBalance = payable.subtract(settledCollections).max(BigDecimal.ZERO);

        List<OrderPaymentIntent> openIntents = intentRepository.findByOrderIdAndShopIdAndStatusIn(orderId, shopId, OPEN_INTENT_STATUSES);
        BigDecimal pendingCollections = openIntents != null ? openIntents.stream()
                .map(OrderPaymentIntent::getAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add) : BigDecimal.ZERO;

        List<OrderRefundRequest> obligationReqs = refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(
                orderId, shopId, OBLIGATION_REFUND_STATUSES);
        BigDecimal approvedObligation = obligationReqs != null ? obligationReqs.stream()
                .map(OrderRefundRequest::getRequestedAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add) : BigDecimal.ZERO;

        BigDecimal pendingRefundExec = BigDecimal.ZERO;
        if (obligationReqs != null) {
            for (OrderRefundRequest r : obligationReqs) {
                if (ACTIVE_REFUND_STATUSES.contains(r.getStatus())) {
                    BigDecimal settledOnReq = transactionRepository.sumSettledByRefundRequestId(r.getId());
                    if (settledOnReq == null) settledOnReq = BigDecimal.ZERO;
                    pendingRefundExec = pendingRefundExec.add(r.getRequestedAmount().subtract(settledOnReq).max(BigDecimal.ZERO));
                }
            }
        }

        BigDecimal excessAmount = settledCollections.subtract(payable).max(BigDecimal.ZERO);
        boolean unresolvedDiscrepancy = reconciliationRepository.existsByOrderIdAndShopIdAndStatus(orderId, shopId, "DISCREPANCY")
                || excessAmount.compareTo(BigDecimal.ZERO) > 0;

        String projectedStatus = deriveFinancialStatus(
                order.getOrderStatus(),
                payable,
                settledCollections,
                settledRefunds,
                outstandingBalance,
                pendingRefundExec,
                unresolvedDiscrepancy
        );

        return OrderFinancialSummary.builder()
                .orderId(orderId)
                .shopId(shopId)
                .authorizedPayable(payable)
                .grossCollections(grossCollections)
                .correctionReversals(correctionReversals)
                .settledCollections(settledCollections)
                .pendingCollections(pendingCollections)
                .settledRefunds(settledRefunds)
                .netCollections(netCollections)
                .outstandingBalance(outstandingBalance)
                .approvedRefundObligation(approvedObligation)
                .pendingRefundExecution(pendingRefundExec)
                .excessAmount(excessAmount)
                .hasDiscrepancy(unresolvedDiscrepancy)
                .financialStatus(projectedStatus)
                .build();
    }

    /**
     * Record a verified live online gateway collection (e.g., Razorpay customer checkout verification).
     * Enforces canonical order lock, positive normalized amount, idempotency by idempotencyKey,
     * unique gateway transaction constraint protection, immutable transaction recording with
     * provenance VERIFIED_GATEWAY, reconciliation record generation, and real-time financial_status
     * projection update.
     *
     * If the order was CANCELLED prior to collection verification, the payment is still recorded
     * in the immutable ledger (protecting customer funds auditability), but marked with DISCREPANCY
     * in the reconciliation ledger, which automatically projects the order's financial_status to
     * RECONCILIATION_REQUIRED.
     */
    @Transactional
    public OrderPaymentTransaction recordVerifiedGatewayCollection(
            Long shopId,
            Long orderId,
            BigDecimal rawAmount,
            String gatewayProvider,
            String gatewayOrderId,
            String gatewayPaymentId,
            String idempotencyKey,
            Instant effectiveAt,
            String notes) {

        validateIdempotencyKey(idempotencyKey);
        BigDecimal amount = normalizePositiveMoney(rawAmount, "Gateway collection amount");

        String provider = (gatewayProvider != null && !gatewayProvider.isBlank())
                ? gatewayProvider.trim().toUpperCase()
                : "RAZORPAY";

        Optional<OrderPaymentTransaction> existingByKey = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existingByKey.isPresent()) {
            OrderPaymentTransaction existing = existingByKey.get();
            validateConsistentGatewayReplay(existing, shopId, orderId, amount, provider, gatewayOrderId, gatewayPaymentId);
            return existing;
        }

        if (gatewayPaymentId != null && !gatewayPaymentId.isBlank()) {
            Optional<OrderPaymentTransaction> existingByPaymentId =
                    transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType(provider, gatewayPaymentId.trim(), "COLLECTION");
            if (existingByPaymentId.isPresent()) {
                OrderPaymentTransaction existing = existingByPaymentId.get();
                validateConsistentGatewayReplay(existing, shopId, orderId, amount, provider, gatewayOrderId, gatewayPaymentId);
                return existing;
            }
        }

        Order order = lockOrder(orderId, shopId);
        boolean wasCancelled = "CANCELLED".equalsIgnoreCase(order.getOrderStatus());

        OrderFinancialSummary summary = computeSummaryInternal(order);
        if (amount.compareTo(summary.getOutstandingBalance()) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Gateway collection amount ₹%s exceeds remaining outstanding balance ₹%s",
                    amount, summary.getOutstandingBalance()));
        }

        OrderPaymentTransaction tx = new OrderPaymentTransaction();
        tx.setTransactionRef("TXN-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase());
        tx.setOrder(order);
        tx.setShop(order.getShop());
        tx.setAmount(amount);
        tx.setCurrency("INR");
        tx.setEntryType("COLLECTION");
        tx.setPaymentMethod("ONLINE_GATEWAY");
        tx.setCollectionPurpose("FULL_OR_BALANCE");
        tx.setGatewayProvider(provider);
        tx.setGatewayOrderId(gatewayOrderId != null ? gatewayOrderId.trim() : null);
        tx.setGatewayPaymentId(gatewayPaymentId != null ? gatewayPaymentId.trim() : null);
        tx.setIdempotencyKey(idempotencyKey);
        tx.setProvenance("VERIFIED_GATEWAY");
        tx.setEffectiveAt(effectiveAt != null ? effectiveAt : Instant.now());
        tx.setNotes(notes);

        OrderPaymentTransaction saved = transactionRepository.saveAndFlush(tx);

        OrderPaymentReconciliation rec = new OrderPaymentReconciliation();
        rec.setTransactionId(saved.getId());
        rec.setOrder(order);
        rec.setShop(order.getShop());
        if (wasCancelled) {
            rec.setStatus("DISCREPANCY");
            rec.setDiscrepancyReason("Payment captured on previously cancelled order; requires review/refund");
        } else {
            rec.setStatus("MATCHED");
        }
        reconciliationRepository.save(rec);

        recomputeAndPersistFinancialStatus(order);
        return saved;
    }

    /**
     * Controlled Slice 2C-3 backfill write path for verified legacy gateway collections.
     * Enforces canonical order lock, existing-ledger check, idempotency key, immutable transaction,
     * MATCHED reconciliation record, and financial_status projection update atomically.
     */
    @Transactional
    public OrderPaymentTransaction recordBackfillVerifiedGatewayCollection(
            Long shopId,
            Long orderId,
            BigDecimal rawAmount,
            String gatewayProvider,
            String gatewayOrderId,
            String gatewayPaymentId,
            String idempotencyKey,
            Instant effectiveAt,
            String notes) {

        validateIdempotencyKey(idempotencyKey);
        // [2C-4.2 H-2] Enforce execution gate at ledger level.
        // Prevents any caller — including direct Spring bean injection — from writing
        // backfill ledger entries without passing the BackfillExecutionGate safety checks.
        backfillExecutionGate.assertExecutionPermitted();
        Optional<OrderPaymentTransaction> existingByKey = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existingByKey.isPresent()) {
            return existingByKey.get();
        }

        BigDecimal amount = normalizePositiveMoney(rawAmount, "Backfill collection amount");
        Order order = lockOrder(orderId, shopId);
        if ("CANCELLED".equalsIgnoreCase(order.getOrderStatus())) {
            throw new IllegalStateException("Cannot backfill collection on a cancelled order");
        }

        List<OrderPaymentTransaction> existingForOrder =
                transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(orderId, shopId);
        if (!existingForOrder.isEmpty()) {
            throw new IllegalStateException("Order already has existing ledger transaction(s); backfill aborted");
        }

        OrderFinancialSummary summary = computeSummaryInternal(order);
        if (amount.compareTo(summary.getOutstandingBalance()) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Backfill amount ₹%s exceeds remaining outstanding balance ₹%s",
                    amount, summary.getOutstandingBalance()));
        }

        OrderPaymentTransaction tx = new OrderPaymentTransaction();
        tx.setTransactionRef("TXN-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase());
        tx.setOrder(order);
        tx.setShop(order.getShop());
        tx.setAmount(amount);
        tx.setCurrency("INR");
        tx.setEntryType("COLLECTION");
        tx.setPaymentMethod("ONLINE_GATEWAY");
        tx.setCollectionPurpose("FULL_OR_BALANCE");
        tx.setGatewayProvider(gatewayProvider != null ? gatewayProvider.trim().toUpperCase() : "RAZORPAY");
        tx.setGatewayOrderId(gatewayOrderId);
        tx.setGatewayPaymentId(gatewayPaymentId);
        tx.setIdempotencyKey(idempotencyKey);
        tx.setProvenance("LEGACY_VERIFIED_GATEWAY");
        tx.setEffectiveAt(effectiveAt != null ? effectiveAt : Instant.now());
        tx.setNotes(notes);

        OrderPaymentTransaction saved = transactionRepository.saveAndFlush(tx);

        OrderPaymentReconciliation rec = new OrderPaymentReconciliation();
        rec.setTransactionId(saved.getId());
        rec.setOrder(order);
        rec.setShop(order.getShop());
        rec.setStatus("MATCHED");
        reconciliationRepository.save(rec);

        recomputeAndPersistFinancialStatus(order);
        return saved;
    }

    @Transactional
    public String recomputeAndPersistFinancialStatus(Order order) {
        OrderFinancialSummary summary = computeSummaryInternal(order);
        order.setFinancialStatus(summary.getFinancialStatus());
        boolean fullyRefunded = "REFUNDED".equals(summary.getFinancialStatus())
                || ("FINANCIALLY_CLOSED".equals(summary.getFinancialStatus())
                        && summary.getSettledRefunds().compareTo(BigDecimal.ZERO) > 0
                        && summary.getSettledRefunds().compareTo(summary.getSettledCollections()) >= 0);
        if (fullyRefunded) {
            order.setPaymentStatus("REFUNDED");
        }
        orderRepository.save(order);
        return summary.getFinancialStatus();
    }

    private String deriveFinancialStatus(
            String orderStatus,
            BigDecimal payable,
            BigDecimal settledCollections,
            BigDecimal settledRefunds,
            BigDecimal outstandingBalance,
            BigDecimal pendingRefundExec,
            boolean unresolvedDiscrepancy) {

        if (unresolvedDiscrepancy) {
            return "RECONCILIATION_REQUIRED";
        }
        if (pendingRefundExec.compareTo(BigDecimal.ZERO) > 0) {
            return "REFUND_PENDING";
        }
        boolean isCancelled = "CANCELLED".equalsIgnoreCase(orderStatus);
        if (settledCollections.compareTo(BigDecimal.ZERO) == 0) {
            if (isCancelled && payable.compareTo(BigDecimal.ZERO) == 0) {
                return "FINANCIALLY_VOID";
            }
            return "UNCOLLECTED";
        }
        if (settledRefunds.compareTo(BigDecimal.ZERO) > 0) {
            if (settledRefunds.compareTo(settledCollections) >= 0) {
                return isCancelled && payable.compareTo(BigDecimal.ZERO) == 0 ? "FINANCIALLY_CLOSED" : "REFUNDED";
            }
            return "PARTIALLY_REFUNDED";
        }
        if (outstandingBalance.compareTo(BigDecimal.ZERO) > 0) {
            return "PARTIALLY_COLLECTED";
        }
        return isCancelled ? "FINANCIALLY_CLOSED" : "SETTLED";
    }

    private Order lockOrder(Long orderId, Long shopId) {
        return orderRepository.findByIdAndShopIdWithLock(orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found or unauthorized"));
    }

    private OrderPaymentTransaction lockOriginalCollection(Long collectionId, Long orderId, Long shopId) {
        return transactionRepository.findByIdAndOrderIdAndShopIdWithLock(collectionId, orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Original collection transaction not found for order"));
    }

    private BigDecimal normalizePositiveMoney(BigDecimal raw, String label) {
        if (raw == null) {
            throw new IllegalArgumentException(label + " is required");
        }
        BigDecimal scaled = raw.setScale(2, RoundingMode.HALF_UP);
        if (scaled.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(label + " must be greater than zero");
        }
        return scaled;
    }

    private void validateIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Idempotency key is required");
        }
    }

    private String normalizeAndValidateManualMethod(String paymentMethod) {
        if (paymentMethod == null || paymentMethod.isBlank()) {
            throw new IllegalArgumentException("Payment method is required");
        }
        String normalized = paymentMethod.trim().toUpperCase();
        if ("COD".equals(normalized) || "CASH_ON_DELIVERY".equals(normalized)) {
            normalized = "CASH";
        }
        if (!ALLOWED_MANUAL_METHODS.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported manual payment method: " + paymentMethod);
        }
        return normalized;
    }

    private void validateConsistentGatewayReplay(
            OrderPaymentTransaction existing,
            Long shopId,
            Long orderId,
            BigDecimal amount,
            String provider,
            String gatewayOrderId,
            String gatewayPaymentId) {

        if (existing.getShop() != null && !existing.getShop().getId().equals(shopId)) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing transaction belongs to shop %d, attempted replay with shop %d",
                    existing.getShop().getId(), shopId));
        }
        if (existing.getOrder() != null && !existing.getOrder().getId().equals(orderId)) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing transaction belongs to order %d, attempted replay with order %d",
                    existing.getOrder().getId(), orderId));
        }
        if (existing.getAmount() != null && existing.getAmount().compareTo(amount) != 0) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing transaction amount ₹%s does not match replay amount ₹%s",
                    existing.getAmount(), amount));
        }
        if (existing.getCurrency() != null && !"INR".equalsIgnoreCase(existing.getCurrency())) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing transaction currency %s is unsupported",
                    existing.getCurrency()));
        }
        if (existing.getEntryType() != null && !"COLLECTION".equalsIgnoreCase(existing.getEntryType())) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing transaction entry type %s is not COLLECTION",
                    existing.getEntryType()));
        }
        if (existing.getGatewayProvider() != null && !existing.getGatewayProvider().equalsIgnoreCase(provider)) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing provider %s does not match replay provider %s",
                    existing.getGatewayProvider(), provider));
        }
        if (gatewayOrderId != null && !gatewayOrderId.isBlank()
                && existing.getGatewayOrderId() != null && !existing.getGatewayOrderId().isBlank()
                && !existing.getGatewayOrderId().trim().equals(gatewayOrderId.trim())) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing gatewayOrderId %s does not match replay %s",
                    existing.getGatewayOrderId(), gatewayOrderId.trim()));
        }
        if (gatewayPaymentId != null && !gatewayPaymentId.isBlank()
                && existing.getGatewayPaymentId() != null && !existing.getGatewayPaymentId().isBlank()
                && !existing.getGatewayPaymentId().trim().equals(gatewayPaymentId.trim())) {
            throw new IllegalStateException(String.format(
                    "Gateway collection conflict: existing gatewayPaymentId %s does not match replay %s",
                    existing.getGatewayPaymentId(), gatewayPaymentId.trim()));
        }
    }
}
