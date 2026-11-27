package com.cakeplatform.api.modules.payment.audit.backfill;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Validated lifecycle states for persistent backfill execution batches.
 */
public enum BackfillBatchStatus {
    CREATED,
    APPROVAL_VALIDATED,
    EXECUTION_ATTEMPTED,
    COMPLETED,
    COMPLETED_WITH_FAILURES,
    FAILED,
    REJECTED;

    private static final Map<BackfillBatchStatus, Set<BackfillBatchStatus>> ALLOWED_TRANSITIONS =
            new EnumMap<>(BackfillBatchStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(CREATED, EnumSet.of(APPROVAL_VALIDATED, REJECTED));
        ALLOWED_TRANSITIONS.put(APPROVAL_VALIDATED, EnumSet.of(EXECUTION_ATTEMPTED, REJECTED));
        ALLOWED_TRANSITIONS.put(EXECUTION_ATTEMPTED, EnumSet.of(COMPLETED, COMPLETED_WITH_FAILURES, FAILED, REJECTED));
        ALLOWED_TRANSITIONS.put(COMPLETED, EnumSet.noneOf(BackfillBatchStatus.class));
        ALLOWED_TRANSITIONS.put(COMPLETED_WITH_FAILURES, EnumSet.noneOf(BackfillBatchStatus.class));
        ALLOWED_TRANSITIONS.put(FAILED, EnumSet.noneOf(BackfillBatchStatus.class));
        ALLOWED_TRANSITIONS.put(REJECTED, EnumSet.noneOf(BackfillBatchStatus.class));
    }

    public boolean canTransitionTo(BackfillBatchStatus target) {
        return target != null && ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }
}
