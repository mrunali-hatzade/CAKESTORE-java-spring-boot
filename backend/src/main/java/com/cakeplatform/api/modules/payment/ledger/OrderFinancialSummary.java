package com.cakeplatform.api.modules.payment.ledger;

import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;

@Value
@Builder
public class OrderFinancialSummary {
    Long orderId;
    Long shopId;
    BigDecimal authorizedPayable;
    BigDecimal grossCollections;
    BigDecimal correctionReversals;
    BigDecimal settledCollections;
    BigDecimal pendingCollections;
    BigDecimal settledRefunds;
    BigDecimal netCollections;
    BigDecimal outstandingBalance;
    BigDecimal approvedRefundObligation;
    BigDecimal pendingRefundExecution;
    BigDecimal excessAmount;
    boolean hasDiscrepancy;
    String financialStatus;
}
