package com.cakeplatform.api.modules.salesledger;

public enum ExternalPrepStatus {
    NEW,
    ACCEPTED,
    PREPARING,
    READY,
    COMPLETED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED;
    }
}
