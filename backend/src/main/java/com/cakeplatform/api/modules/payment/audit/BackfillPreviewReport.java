package com.cakeplatform.api.modules.payment.audit;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Read-only Slice 2C-2 Backfill Eligibility & Preview Report.
 */
@Value
@Builder
public class BackfillPreviewReport {
    Long shopId;
    Instant generatedAt;
    boolean dryRun;
    boolean readOnly;
    String notice;
    String invalidationConditions;

    long totalOrdersExamined;
    long eligibleForPreviewCount;
    long alreadyInLedgerCount;
    long requiresManualReviewCount;
    long ineligibleCount;
    long conflictingEvidenceCount;

    Map<BackfillEligibilityOutcome, Long> countsByOutcome;

    int page;
    int size;
    long totalElements;
    int totalPages;
    List<BackfillPreviewItem> items;
}
