package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Pure, stateless, deterministic Backfill Eligibility Engine (Slice 2C-2).
 * Evaluates Slice 2C-1 audit results and historical evidence without mutating state.
 */
@Component
public class BackfillEligibilityEvaluator {

    public BackfillPreviewItem evaluate(
            Long shopId,
            Order order,
            LegacyOrderAuditItem auditItem,
            List<Payment> matchedRetailPayments,
            List<OrderPaymentTransaction> existingLedgerTxs) {

        List<Payment> scopedPayments = matchedRetailPayments == null ? List.of() : matchedRetailPayments.stream()
                .filter(Objects::nonNull)
                .filter(p -> p.getSubscription() == null && p.getPlan() == null)
                .filter(p -> shopId == null || p.getShop() == null || Objects.equals(shopId, p.getShop().getId()))
                .sorted(Comparator.comparing(Payment::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        List<Payment> completedPayments = scopedPayments.stream()
                .filter(p -> "COMPLETED".equalsIgnoreCase(p.getStatus()) || "PAID".equalsIgnoreCase(p.getStatus()))
                .toList();
        List<Payment> refundedPayments = scopedPayments.stream()
                .filter(p -> "REFUNDED".equalsIgnoreCase(p.getStatus()))
                .toList();

        Payment primaryPayment = completedPayments.size() == 1 ? completedPayments.get(0) : null;
        List<String> evidenceRefs = buildEvidenceReferences(order, scopedPayments, existingLedgerTxs);

        // 1. Already in V60 ledger — never propose duplicate backfill
        if (existingLedgerTxs != null && !existingLedgerTxs.isEmpty()) {
            String existingRef = existingLedgerTxs.get(0).getTransactionRef();
            String conflictNote = auditItem.getClassification() == LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE
                    ? "Note: order also has legacy conflicting evidence (" + auditItem.getEvidenceSummary() + ")"
                    : null;
            return baseBuilder(shopId, order, auditItem, primaryPayment, evidenceRefs)
                    .eligibilityOutcome(BackfillEligibilityOutcome.ALREADY_IN_LEDGER)
                    .eligibilityReasonCode("ALREADY_IN_LEDGER")
                    .eligibilityReason("Order already has " + existingLedgerTxs.size() + " immutable ledger transaction(s)")
                    .evidenceStatus("ALREADY_RECORDED")
                    .existingLedgerTransactionRef(existingRef)
                    .requiresManualReview(false)
                    .requiresOwnerApproval(false)
                    .conflictOrExclusionDetails(conflictNote)
                    .proposedMapping(null)
                    .build();
        }

        // 2. Conflicting or duplicate evidence
        if (auditItem.getClassification() == LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE) {
            return baseBuilder(shopId, order, auditItem, primaryPayment, evidenceRefs)
                    .eligibilityOutcome(BackfillEligibilityOutcome.CONFLICTING_EVIDENCE)
                    .eligibilityReasonCode("CONFLICT_OR_DUPLICATE")
                    .eligibilityReason("Excluded from auto-backfill due to duplicate, colliding, or conflicting payment evidence")
                    .evidenceStatus("CONFLICTING")
                    .requiresManualReview(true)
                    .requiresOwnerApproval(true)
                    .conflictOrExclusionDetails(auditItem.getEvidenceSummary())
                    .proposedMapping(null)
                    .build();
        }

        // 3. Unpaid — ineligible (no collection to backfill)
        if (auditItem.getClassification() == LegacyPaymentClassification.UNPAID) {
            return baseBuilder(shopId, order, auditItem, null, evidenceRefs)
                    .eligibilityOutcome(BackfillEligibilityOutcome.INELIGIBLE)
                    .eligibilityReasonCode("UNPAID_NO_COLLECTION")
                    .eligibilityReason("Order has no settled collection evidence; no ledger entry needed")
                    .evidenceStatus("NO_COLLECTION_EVIDENCE")
                    .requiresManualReview(false)
                    .requiresOwnerApproval(false)
                    .conflictOrExclusionDetails("No collection recorded")
                    .proposedMapping(null)
                    .build();
        }

        // 4. Verified Gateway Payment with direct linkage & HIGH confidence -> ELIGIBLE_FOR_PREVIEW
        if (auditItem.getClassification() == LegacyPaymentClassification.VERIFIED_GATEWAY_PAYMENT) {
            if ("HIGH".equals(auditItem.getConfidenceLevel())
                    && !auditItem.isRequiresManualReview()
                    && primaryPayment != null
                    && refundedPayments.isEmpty()
                    && primaryPayment.getAmount() != null
                    && order.getTotalAmount() != null
                    && primaryPayment.getAmount().compareTo(BigDecimal.ZERO) > 0
                    && primaryPayment.getAmount().compareTo(order.getTotalAmount()) == 0
                    && trimToNull(primaryPayment.getProviderPaymentId()) != null
                    && trimToNull(primaryPayment.getProvider()) != null) {

                ProposedLedgerMapping mapping = buildProposedGatewayMapping(shopId, order, primaryPayment);
                return baseBuilder(shopId, order, auditItem, primaryPayment, evidenceRefs)
                        .eligibilityOutcome(BackfillEligibilityOutcome.ELIGIBLE_FOR_PREVIEW)
                        .eligibilityReasonCode("VERIFIED_DIRECT_GATEWAY")
                        .eligibilityReason("Direct gateway linkage and exact amount verified against retail Payment #" + primaryPayment.getId())
                        .evidenceStatus("VERIFIED_HISTORICAL")
                        .requiresManualReview(false)
                        .requiresOwnerApproval(true)
                        .conflictOrExclusionDetails(null)
                        .proposedMapping(mapping)
                        .build();
            }

            return baseBuilder(shopId, order, auditItem, primaryPayment, evidenceRefs)
                    .eligibilityOutcome(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW)
                    .eligibilityReasonCode("INDIRECT_LINKAGE_REQUIRES_REVIEW")
                    .eligibilityReason("Gateway payment lacks direct Order gateway ID linkage; owner verification required")
                    .evidenceStatus("UNVERIFIED_OR_AMBIGUOUS")
                    .requiresManualReview(true)
                    .requiresOwnerApproval(true)
                    .conflictOrExclusionDetails(auditItem.getEvidenceSummary())
                    .proposedMapping(null)
                    .build();
        }

        // 5. All other classifications require manual review (never auto-proposed)
        String reasonCode;
        String reason;
        switch (auditItem.getClassification()) {
            case LEGACY_COD -> {
                reasonCode = "COD_REQUIRES_VERIFICATION";
                reason = "Legacy COD markers (paidAt, paymentNotes, CASH_COLLECTED) are not independent proof of cash collection";
            }
            case LEGACY_MANUAL_PAYMENT -> {
                reasonCode = "MANUAL_PAYMENT_UNVERIFIED";
                reason = "Manual payment requires owner verification of actual collection before backfill";
            }
            case LEGACY_ADVANCE_AMBIGUOUS -> {
                reasonCode = "ADVANCE_AMOUNT_AMBIGUOUS";
                reason = "Legacy ADVANCE_PAID order requires owner confirmation of exact advance vs remaining balance";
            }
            case CANCELLED_WITH_FINANCIAL_ACTIVITY -> {
                reasonCode = "CANCELLED_ORDER_HOLD";
                reason = "Cancelled order with financial activity requires settlement and refund verification";
            }
            case PAID_STATUS_UNVERIFIED -> {
                reasonCode = "PAID_STATUS_UNVERIFIED";
                reason = "Order payment status lacks matching gateway Payment evidence";
            }
            default -> {
                reasonCode = "INSUFFICIENT_EVIDENCE";
                reason = "Insufficient or unrecognized payment evidence; manual investigation required";
            }
        }

        return baseBuilder(shopId, order, auditItem, primaryPayment, evidenceRefs)
                .eligibilityOutcome(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW)
                .eligibilityReasonCode(reasonCode)
                .eligibilityReason(reason)
                .evidenceStatus("UNVERIFIED_OR_AMBIGUOUS")
                .requiresManualReview(true)
                .requiresOwnerApproval(true)
                .conflictOrExclusionDetails(auditItem.getEvidenceSummary())
                .proposedMapping(null)
                .build();
    }

    private BackfillPreviewItem.BackfillPreviewItemBuilder baseBuilder(
            Long shopId,
            Order order,
            LegacyOrderAuditItem auditItem,
            Payment primaryPayment,
            List<String> evidenceRefs) {
        return BackfillPreviewItem.builder()
                .shopId(shopId)
                .orderId(order.getId())
                .orderNumber(order.getOrderNumber())
                .auditClassification(auditItem.getClassification())
                .evidenceReferences(evidenceRefs)
                .matchedPaymentId(primaryPayment != null ? primaryPayment.getId() : null)
                .paymentMethod(order.getPaymentMethod())
                .orderTotalAmount(order.getTotalAmount())
                .matchedPaymentAmount(primaryPayment != null ? primaryPayment.getAmount() : null);
    }

    private ProposedLedgerMapping buildProposedGatewayMapping(Long shopId, Order order, Payment payment) {
        String provider = payment.getProvider().trim().toUpperCase();
        String provPayId = payment.getProviderPaymentId().trim();
        String provOrderId = trimToNull(payment.getProviderOrderId());
        BigDecimal amount = payment.getAmount();

        String idempotencyKey = String.format("backfill:v1:shop:%d:order:%d:pay:%d",
                shopId, order.getId(), payment.getId());
        String fingerprintInput = String.join("|",
                String.valueOf(shopId),
                String.valueOf(order.getId()),
                order.getOrderNumber() != null ? order.getOrderNumber() : "",
                String.valueOf(payment.getId()),
                provider,
                provPayId,
                amount.toPlainString(),
                "COLLECTION",
                "LEGACY_VERIFIED_GATEWAY");
        String previewFingerprint = "PRV-" + sha256HexPrefix(fingerprintInput, 16);

        return ProposedLedgerMapping.builder()
                .previewFingerprint(previewFingerprint)
                .deterministicIdempotencyKey(idempotencyKey)
                .proposedEntryType("COLLECTION")
                .proposedTransactionAmount(amount)
                .proposedCurrency(trimToNull(payment.getCurrency()) != null ? payment.getCurrency().trim().toUpperCase() : "INR")
                .proposedPaymentMethod("ONLINE_GATEWAY")
                .proposedCollectionPurpose("FULL_OR_BALANCE")
                .proposedGatewayProvider(provider)
                .proposedGatewayOrderId(provOrderId)
                .proposedGatewayPaymentId(provPayId)
                .proposedProvenance("LEGACY_VERIFIED_GATEWAY")
                .proposedReconciliationStatus("MATCHED")
                .projectedFinancialStatus("SETTLED")
                .build();
    }

    private List<String> buildEvidenceReferences(
            Order order,
            List<Payment> scopedPayments,
            List<OrderPaymentTransaction> existingLedgerTxs) {
        List<String> refs = new ArrayList<>();
        if (order.getId() != null) refs.add("order:id=" + order.getId());
        if (trimToNull(order.getTransactionId()) != null) refs.add("order:tx=" + order.getTransactionId().trim());
        if (trimToNull(order.getRazorpayOrderId()) != null) refs.add("order:rzpOrder=" + order.getRazorpayOrderId().trim());
        for (Payment p : scopedPayments) {
            if (p.getId() != null) refs.add("payment:id=" + p.getId() + ":status=" + p.getStatus());
            if (trimToNull(p.getProviderPaymentId()) != null) refs.add("payment:providerPaymentId=" + p.getProviderPaymentId().trim());
        }
        if (existingLedgerTxs != null) {
            for (OrderPaymentTransaction tx : existingLedgerTxs) {
                if (tx.getTransactionRef() != null) refs.add("ledger:tx=" + tx.getTransactionRef());
            }
        }
        return List.copyOf(refs);
    }

    private String sha256HexPrefix(String input, int hexChars) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().withUpperCase().formatHex(digest).substring(0, hexChars);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private String trimToNull(String val) {
        if (val == null || val.isBlank()) return null;
        return val.trim();
    }
}
