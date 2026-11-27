package com.cakeplatform.api.modules.payment.audit;

import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;

/**
 * Proposed V60 ledger transaction mapping for a preview-eligible legacy order.
 * Strictly a dry-run proposal; does NOT represent a persisted ledger row.
 */
@Value
@Builder
public class ProposedLedgerMapping {
    String previewFingerprint;
    String deterministicIdempotencyKey;
    String proposedEntryType;
    BigDecimal proposedTransactionAmount;
    String proposedCurrency;
    String proposedPaymentMethod;
    String proposedCollectionPurpose;
    String proposedGatewayProvider;
    String proposedGatewayOrderId;
    String proposedGatewayPaymentId;
    String proposedProvenance;
    String proposedReconciliationStatus;
    String projectedFinancialStatus;
}
