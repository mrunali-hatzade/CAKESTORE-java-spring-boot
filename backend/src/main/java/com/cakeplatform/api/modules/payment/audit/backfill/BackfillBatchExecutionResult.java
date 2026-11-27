package com.cakeplatform.api.modules.payment.audit.backfill;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.List;

@Value
@Builder
public class BackfillBatchExecutionResult {
    String batchId;
    String manifestId;
    Long shopId;
    BackfillExecutionMode mode;
    Instant startedAt;
    Instant completedAt;
    int totalRequested;
    int executedCount;
    int simulatedCount;
    int skippedCount;
    int rejectedCount;
    int failedCount;
    List<BackfillExecutionAuditRecord> records;
}
