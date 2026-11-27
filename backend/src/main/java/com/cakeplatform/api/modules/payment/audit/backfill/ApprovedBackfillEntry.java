package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.payment.audit.ProposedLedgerMapping;
import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Explicit, record-specific approval entry within a BackfillApprovalManifest.
 */
@Value
@Builder
public class ApprovedBackfillEntry {
    Long shopId;
    Long orderId;
    Long paymentId;
    String previewFingerprint;
    String deterministicIdempotencyKey;
    BigDecimal approvedAmount;
    ProposedLedgerMapping approvedMapping;
    List<String> evidenceReferences;
    String approvalStatus;
    Instant approvedAt;
    Long approvedByUserId;
}
