package com.cakeplatform.api.modules.salesledger;

public enum SalesImportRowStatus {
    VALID,
    DUPLICATE_IN_FILE,
    DUPLICATE_EXISTING,
    INVALID,
    IMPORTED,
    SKIPPED,
    FAILED
}
