package com.cakeplatform.api.modules.payment.audit;

import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;
import java.util.List;

/**
 * Per-order read-only backfill eligibility and preview DTO (zero customer PII).
 */
@Value
@Builder
public class BackfillPreviewItem {
    Long shopId;
    Long orderId;
    String orderNumber;
    LegacyPaymentClassification auditClassification;
    BackfillEligibilityOutcome eligibilityOutcome;
    String eligibilityReasonCode;
    String eligibilityReason;
    String evidenceStatus;
    List<String> evidenceReferences;
    Long matchedPaymentId;
    String paymentMethod;
    BigDecimal orderTotalAmount;
    BigDecimal matchedPaymentAmount;
    String existingLedgerTransactionRef;
    boolean requiresManualReview;
    boolean requiresOwnerApproval;
    String conflictOrExclusionDetails;
    ProposedLedgerMapping proposedMapping;
}
