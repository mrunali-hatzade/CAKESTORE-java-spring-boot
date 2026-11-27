package com.cakeplatform.api.modules.payment.audit.backfill;

/**
 * Persistent record-level execution audit lifecycle states (append-only).
 */
public enum BackfillRecordLifecycleStatus {
    PENDING,
    REVALIDATION_PASSED,
    REVALIDATION_REJECTED,
    EXECUTION_SIMULATED,
    EXECUTION_SUCCESSFUL,
    EXECUTION_FAILED_ROLLED_BACK,
    SKIPPED_ALREADY_RECORDED,
    SKIPPED_IDEMPOTENCY,
    REJECTED_INVALID_APPROVAL
}
