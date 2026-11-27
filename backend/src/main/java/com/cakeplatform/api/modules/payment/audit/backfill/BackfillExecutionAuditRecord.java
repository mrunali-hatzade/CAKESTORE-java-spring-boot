package com.cakeplatform.api.modules.payment.audit.backfill;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

/**
 * Immutable execution audit record (zero customer PII).
 */
@Value
@Builder
public class BackfillExecutionAuditRecord {
    String batchId;
    Long shopId;
    Long orderId;
    Long paymentId;
    String approvedFingerprint;
    String idempotencyKey;
    int executionAttempt;
    BackfillExecutionStatus executionResult;
    Instant executionTimestamp;
    String revalidationResult;
    String failureReason;
    String createdLedgerTransactionRef;
    String executionMechanismVersion;
}
