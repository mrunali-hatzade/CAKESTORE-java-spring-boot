package com.cakeplatform.api.security.ratelimit;

/**
 * Named rate-limit policies with documented scopes and failure behaviour.
 */
public enum RateLimitPolicyType {
    AUTH("auth", true),
    AUTH_IDENTITY("auth-identity", true),
    SENSITIVE("sensitive", true),
    STOREFRONT("storefront", false);

    private final String keyName;
    private final boolean sensitiveByDefault;

    RateLimitPolicyType(String keyName, boolean sensitiveByDefault) {
        this.keyName = keyName;
        this.sensitiveByDefault = sensitiveByDefault;
    }

    public String getKeyName() {
        return keyName;
    }

    public boolean isSensitiveByDefault() {
        return sensitiveByDefault;
    }
}
