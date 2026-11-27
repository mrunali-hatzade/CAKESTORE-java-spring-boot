package com.cakeplatform.api.modules.payment.audit.backfill;

public enum BackfillExecutionStatus {
    SIMULATED_READY,
    EXECUTED,
    SKIPPED_ALREADY_IN_LEDGER,
    SKIPPED_DUPLICATE_IDEMPOTENCY,
    REJECTED_REVALIDATION_FAILED,
    REJECTED_MANIFEST_INVALID,
    FAILED_EXECUTION_ROLLED_BACK
}
