package com.cakeplatform.api.modules.payment.audit;

import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;

@Value
@Builder
public class LegacyOrderAuditItem {
    Long orderId;
    String orderNumber;
    BigDecimal orderTotalAmount;
    String legacyOrderStatus;
    String legacyPaymentStatus;
    String legacyPaymentMethod;
    LegacyPaymentClassification classification;
    String confidenceLevel; // HIGH, MEDIUM, LOW, NONE
    String evidenceSummary;
    String recommendedNextAction;
    boolean requiresManualReview;
    boolean alreadyInLedger;
}
