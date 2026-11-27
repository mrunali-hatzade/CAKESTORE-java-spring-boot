package com.cakeplatform.api.modules.payment.audit;

/**
 * Deterministic Slice 2C-2 backfill eligibility evaluation outcomes.
 * These are evaluation states only — NOT order financial statuses.
 */
public enum BackfillEligibilityOutcome {
    ELIGIBLE_FOR_PREVIEW,
    ALREADY_IN_LEDGER,
    REQUIRES_MANUAL_REVIEW,
    INELIGIBLE,
    CONFLICTING_EVIDENCE
}
