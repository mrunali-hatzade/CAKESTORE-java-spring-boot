package com.cakeplatform.api.security.ratelimit;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.rate-limit")
public class RateLimitProperties {

    private boolean enabled = true;
    private String mode = "auto"; // auto | redis | in-memory
    private boolean requireRedis = false;
    private String keyPrefix = "cakestore:rl:";
    private String keyHashSalt = "cakestore-dev-rl-salt";
    private FailureStrategy failureStrategy = new FailureStrategy();
    private Policies policies = new Policies();

    @Data
    public static class FailureStrategy {
        private String sensitive = "fail-closed";
        private String storefront = "fail-open";
    }

    @Data
    public static class PolicyConfig {
        private int capacity;
        private int windowSeconds;

        public PolicyConfig() {}

        public PolicyConfig(int capacity, int windowSeconds) {
            this.capacity = capacity;
            this.windowSeconds = windowSeconds;
        }
    }

    @Data
    public static class Policies {
        private PolicyConfig auth = new PolicyConfig(10, 60);
        private PolicyConfig authIdentity = new PolicyConfig(5, 60);
        private PolicyConfig sensitive = new PolicyConfig(20, 60);
        private PolicyConfig storefront = new PolicyConfig(120, 60);
    }

    public PolicyConfig getPolicy(RateLimitPolicyType type) {
        return switch (type) {
            case AUTH -> policies.getAuth();
            case AUTH_IDENTITY -> policies.getAuthIdentity();
            case SENSITIVE -> policies.getSensitive();
            case STOREFRONT -> policies.getStorefront();
        };
    }

    public boolean isFailClosed(RateLimitPolicyType type) {
        if (type.isSensitiveByDefault()) {
            return !"fail-open".equalsIgnoreCase(failureStrategy.getSensitive());
        }
        return "fail-closed".equalsIgnoreCase(failureStrategy.getStorefront());
    }
}
