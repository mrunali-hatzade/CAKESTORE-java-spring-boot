package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.payment.Payment;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure, stateless, deterministic classifier for legacy CakeStore order payment records.
 * Never mutates any entity or performs database writes.
 */
@Component
public class LegacyPaymentClassifier {

    private static final Set<String> COD_METHODS = Set.of("COD", "CASH_ON_DELIVERY");
    private static final Set<String> MANUAL_METHODS = Set.of("CASH", "MANUAL_UPI", "UPI", "CARD_POS", "BANK_TRANSFER");
    private static final Set<String> GATEWAY_METHODS = Set.of("RAZORPAY", "ONLINE_PAYMENT", "ONLINE_GATEWAY");
    private static final Set<String> UNPAID_STATUSES = Set.of("PENDING", "PAYMENT_PENDING", "UNPAID", "FAILED");

    public LegacyOrderAuditItem classify(
            Order order,
            List<Payment> matchedRetailPayments,
            boolean duplicateOrCollidingEvidence,
            boolean alreadyInLedger) {

        if (order == null || order.getTotalAmount() == null) {
            return buildItem(order, LegacyPaymentClassification.INSUFFICIENT_EVIDENCE, "NONE",
                    "Missing order or total_amount",
                    "Manual investigation required before migration",
                    true, alreadyInLedger);
        }

        String orderStatus = normalize(order.getOrderStatus());
        String paymentStatus = normalize(order.getPaymentStatus());
        String paymentMethod = normalize(order.getPaymentMethod());
        String txId = trimToNull(order.getTransactionId());
        String rzpOrderId = trimToNull(order.getRazorpayOrderId());

        // Defense-in-depth: exclude subscription payments and cross-shop payments even if passed directly
        Long orderShopId = order.getShop() != null ? order.getShop().getId() : null;
        List<Payment> scopedRetailPayments = matchedRetailPayments == null ? List.of() : matchedRetailPayments.stream()
                .filter(Objects::nonNull)
                .filter(p -> p.getSubscription() == null && p.getPlan() == null)
                .filter(p -> orderShopId == null || p.getShop() == null || Objects.equals(orderShopId, p.getShop().getId()))
                .sorted(Comparator.comparing(Payment::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        List<Payment> completedPayments = scopedRetailPayments.stream()
                .filter(p -> "COMPLETED".equalsIgnoreCase(p.getStatus()) || "PAID".equalsIgnoreCase(p.getStatus()))
                .toList();
        List<Payment> refundedPayments = scopedRetailPayments.stream()
                .filter(p -> "REFUNDED".equalsIgnoreCase(p.getStatus()))
                .toList();

        // 1. DUPLICATE_OR_CONFLICTING_EVIDENCE
        if (duplicateOrCollidingEvidence || completedPayments.size() > 1) {
            return buildItem(order, LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE, "NONE",
                    String.format("Duplicate or colliding evidence: completedPayments=%d, duplicateOrColliding=%s",
                            completedPayments.size(), duplicateOrCollidingEvidence),
                    "Flag for manual reconciliation; do not auto-backfill",
                    true, alreadyInLedger);
        }

        if (completedPayments.size() == 1 && !refundedPayments.isEmpty()) {
            return buildItem(order, LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE, "NONE",
                    String.format("Conflicting payment states: completedPayments=%d and refundedPayments=%d",
                            completedPayments.size(), refundedPayments.size()),
                    "Manual reconciliation required for mixed completed/refunded payment records",
                    true, alreadyInLedger);
        }

        if (completedPayments.size() == 1) {
            Payment p = completedPayments.get(0);
            if (p.getAmount() == null) {
                return buildItem(order, LegacyPaymentClassification.INSUFFICIENT_EVIDENCE, "NONE",
                        String.format("Matched Payment #%d has null amount (order=%s)", p.getId(), order.getTotalAmount()),
                        "Manual investigation required for missing payment amount",
                        true, alreadyInLedger);
            }
            boolean isPartialAdvance = "ADVANCE_PAID".equals(paymentMethod)
                    && p.getAmount().compareTo(BigDecimal.ZERO) > 0
                    && p.getAmount().compareTo(order.getTotalAmount()) < 0;
            if (!isPartialAdvance && p.getAmount().compareTo(order.getTotalAmount()) != 0) {
                return buildItem(order, LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE, "NONE",
                        String.format("Amount discrepancy (possible post-payment order edit, partial collection, or mismatch): order=%s vs payment=%s (paymentId=%d)",
                                order.getTotalAmount(), p.getAmount(), p.getId()),
                        "Manual reconciliation required for amount discrepancy",
                        true, alreadyInLedger);
            }
            if (txId != null && p.getProviderPaymentId() != null && !txId.equals(p.getProviderPaymentId())
                    && !txId.equals(p.getProviderOrderId())) {
                return buildItem(order, LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE, "NONE",
                        String.format("Conflicting transaction reference: order.tx=%s vs payment.providerPaymentId=%s",
                                txId, p.getProviderPaymentId()),
                        "Manual reconciliation required for reference mismatch",
                        true, alreadyInLedger);
            }
            if ("PENDING".equals(paymentStatus) || "FAILED".equals(paymentStatus) || "UNPAID".equals(paymentStatus)) {
                return buildItem(order, LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE, "NONE",
                        String.format("Status conflict: order.paymentStatus=%s but matching Payment #%d is COMPLETED",
                                paymentStatus, p.getId()),
                        "Manual reconciliation required to verify settlement",
                        true, alreadyInLedger);
            }
        }

        // 2. CANCELLED_WITH_FINANCIAL_ACTIVITY
        if ("CANCELLED".equals(orderStatus)) {
            boolean hasFinancialEvidence = "PAID".equals(paymentStatus)
                    || "REFUNDED".equals(paymentStatus)
                    || order.getPaidAt() != null
                    || !completedPayments.isEmpty()
                    || !refundedPayments.isEmpty();
            if (hasFinancialEvidence) {
                return buildItem(order, LegacyPaymentClassification.CANCELLED_WITH_FINANCIAL_ACTIVITY, "LOW",
                        String.format("Cancelled order with paymentStatus=%s, paidAt=%s, completedPayments=%d, refundedPayments=%d",
                                paymentStatus, order.getPaidAt() != null, completedPayments.size(), refundedPayments.size()),
                        "Investigate cancellation settlement and refund status before backfill",
                        true, alreadyInLedger);
            }
            return buildItem(order, LegacyPaymentClassification.UNPAID, "HIGH",
                    "Cancelled order with no financial activity",
                    "Skip backfill (no ledger transactions)",
                    false, alreadyInLedger);
        }

        // 3. LEGACY_ADVANCE_AMBIGUOUS (must precede PAID / COD checks)
        if ("ADVANCE_PAID".equals(paymentMethod)) {
            String advanceEvidence = completedPayments.size() == 1
                    ? String.format("Custom order converted with paymentMethod=ADVANCE_PAID, paymentStatus=%s; matched Payment #%d amount=%s vs order.totalAmount=%s",
                            paymentStatus, completedPayments.get(0).getId(), completedPayments.get(0).getAmount(), order.getTotalAmount())
                    : String.format("Custom order converted with paymentMethod=ADVANCE_PAID, paymentStatus=%s; actual advance amount unknown",
                            paymentStatus);
            return buildItem(order, LegacyPaymentClassification.LEGACY_ADVANCE_AMBIGUOUS, "LOW",
                    advanceEvidence,
                    "Requires owner verification of actual advance vs remaining balance",
                    true, alreadyInLedger);
        }

        // 4. VERIFIED_GATEWAY_PAYMENT
        if (("PAID".equals(paymentStatus) || "COMPLETED".equals(paymentStatus))
                && completedPayments.size() == 1 && refundedPayments.isEmpty()) {
            Payment p = completedPayments.get(0);
            String provPayId = trimToNull(p.getProviderPaymentId());
            String provOrderId = trimToNull(p.getProviderOrderId());
            boolean directGatewayLink = (txId != null && provPayId != null && txId.equals(provPayId))
                    || (rzpOrderId != null && provOrderId != null && rzpOrderId.equals(provOrderId));
            if (provPayId != null && directGatewayLink && (provPayId.startsWith("pay_") || (txId != null && txId.equals(provPayId)))) {
                return buildItem(order, LegacyPaymentClassification.VERIFIED_GATEWAY_PAYMENT, "HIGH",
                        String.format("Verified via Payment #%d (provider=%s, providerPaymentId=%s, amount=%s)",
                                p.getId(), p.getProvider(), provPayId, p.getAmount()),
                        "Eligible for controlled backfill as LEGACY_VERIFIED_GATEWAY",
                        false, alreadyInLedger);
            }
            if (provPayId != null && provPayId.startsWith("pay_")) {
                return buildItem(order, LegacyPaymentClassification.VERIFIED_GATEWAY_PAYMENT, "MEDIUM",
                        String.format("Gateway Payment #%d (providerPaymentId=%s, amount=%s) linked only via ORDER note without Order gateway ID",
                                p.getId(), provPayId, p.getAmount()),
                        "Requires owner verification before backfill (indirect ORDER-note linkage only)",
                        true, alreadyInLedger);
            }
        }

        // 5. UNPAID (including unpaid COD and unpaid pending online orders)
        if (UNPAID_STATUSES.contains(paymentStatus) && completedPayments.isEmpty()) {
            String note = COD_METHODS.contains(paymentMethod)
                    ? "COD order with " + paymentStatus + " payment status; no collection evidence"
                    : "Order in " + paymentStatus + " payment status with no completed payment";
            return buildItem(order, LegacyPaymentClassification.UNPAID, "HIGH",
                    note,
                    "Skip backfill (no collection recorded)",
                    false, alreadyInLedger);
        }

        // 6. LEGACY_COD (COD marked PAID — legacy markers are not independent proof of cash collection)
        if (COD_METHODS.contains(paymentMethod) && ("PAID".equals(paymentStatus) || "COMPLETED".equals(paymentStatus))) {
            boolean hasLegacyCashMarker = order.getPaidAt() != null
                    || "CASH_COLLECTED".equalsIgnoreCase(txId)
                    || (order.getPaymentNotes() != null && !order.getPaymentNotes().isBlank());
            return buildItem(order, LegacyPaymentClassification.LEGACY_COD,
                    hasLegacyCashMarker ? "MEDIUM" : "LOW",
                    String.format("COD marked PAID (paidAt=%s, txRef=%s, hasNote=%s)",
                            order.getPaidAt() != null, txId, order.getPaymentNotes() != null && !order.getPaymentNotes().isBlank()),
                    hasLegacyCashMarker
                            ? "Requires owner verification before backfill (legacy COD markers are not independent proof of cash collection)"
                            : "Requires owner verification (COD marked PAID without timestamp or note)",
                    true, alreadyInLedger);
        }

        // 7. LEGACY_MANUAL_PAYMENT
        if (MANUAL_METHODS.contains(paymentMethod) && ("PAID".equals(paymentStatus) || "COMPLETED".equals(paymentStatus))) {
            boolean hasEvidence = order.getPaidAt() != null || txId != null;
            return buildItem(order, LegacyPaymentClassification.LEGACY_MANUAL_PAYMENT,
                    hasEvidence ? "MEDIUM" : "LOW",
                    String.format("Manual method %s marked PAID (paidAt=%s, ref=%s)", paymentMethod, order.getPaidAt() != null, txId),
                    hasEvidence
                            ? "Backfill as unverified manual collection pending owner confirmation"
                            : "Requires manual review (no timestamp or reference)",
                    true, alreadyInLedger);
        }

        // 8. PAID_STATUS_UNVERIFIED
        if ("PAID".equals(paymentStatus) || "COMPLETED".equals(paymentStatus) || "REFUNDED".equals(paymentStatus)) {
            String reason = GATEWAY_METHODS.contains(paymentMethod)
                    ? "Gateway method " + paymentMethod + " marked " + paymentStatus + " without matching Payment record"
                    : "Status " + paymentStatus + " with paymentMethod=" + (paymentMethod.isEmpty() ? "UNKNOWN" : paymentMethod) + " lacks verifiable evidence";
            return buildItem(order, LegacyPaymentClassification.PAID_STATUS_UNVERIFIED, "LOW",
                    reason,
                    "Do not mark verified; flag as unverified legacy for owner reconciliation",
                    true, alreadyInLedger);
        }

        // 9. INSUFFICIENT_EVIDENCE
        return buildItem(order, LegacyPaymentClassification.INSUFFICIENT_EVIDENCE, "NONE",
                String.format("Unrecognized state: orderStatus=%s, paymentStatus=%s, paymentMethod=%s, rzpOrderId=%s",
                        orderStatus, paymentStatus, paymentMethod, rzpOrderId != null),
                "Manual investigation required",
                true, alreadyInLedger);
    }

    private LegacyOrderAuditItem buildItem(
            Order order,
            LegacyPaymentClassification classification,
            String confidence,
            String evidenceSummary,
            String recommendedAction,
            boolean requiresManualReview,
            boolean alreadyInLedger) {
        return LegacyOrderAuditItem.builder()
                .orderId(order != null ? order.getId() : null)
                .orderNumber(order != null ? order.getOrderNumber() : null)
                .orderTotalAmount(order != null ? order.getTotalAmount() : BigDecimal.ZERO)
                .legacyOrderStatus(order != null ? order.getOrderStatus() : null)
                .legacyPaymentStatus(order != null ? order.getPaymentStatus() : null)
                .legacyPaymentMethod(order != null ? order.getPaymentMethod() : null)
                .classification(classification)
                .confidenceLevel(confidence)
                .evidenceSummary(evidenceSummary)
                .recommendedNextAction(recommendedAction)
                .requiresManualReview(requiresManualReview)
                .alreadyInLedger(alreadyInLedger)
                .build();
    }

    private String normalize(String val) {
        return val == null ? "" : val.trim().toUpperCase();
    }

    private String trimToNull(String val) {
        if (val == null || val.isBlank()) return null;
        return val.trim();
    }
}
