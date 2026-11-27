package com.cakeplatform.api.modules.payment.audit;

import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Value
@Builder
public class LegacyPaymentAuditReport {
    Long shopId;
    Instant generatedAt;
    boolean dryRun;
    String notice;

    long totalRecordsExamined;
    long manualReviewCount;
    long duplicateOrConflictingCount;
    long cancelledWithFinancialActivityCount;
    long insufficientEvidenceCount;
    long alreadyInLedgerCount;

    Map<LegacyPaymentClassification, Long> countsByClassification;
    Map<LegacyPaymentClassification, BigDecimal> percentagesByClassification;

    int page;
    int size;
    long totalElements;
    int totalPages;
    List<LegacyOrderAuditItem> items;
}
