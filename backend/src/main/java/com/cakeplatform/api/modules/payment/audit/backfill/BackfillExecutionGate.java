package com.cakeplatform.api.modules.payment.audit.backfill;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * Hardened Execution-Disabled Safeguard for Slice 2C-4 / 2C-4.2.
 * Fails closed unless ALL isolated test conditions are positively satisfied:
 *  1. cakestore.backfill.execution-enabled=true
 *  2. cakestore.backfill.isolated-test-mode=true
 *  3. Active Spring profiles include "test" and exclude prod/supabase/azure/staging/dev
 *  4. Configured datasource URL is on the strict allowlist of local/isolated JDBC URLs
 *
 * [2C-4.2 H-1] Replaced blacklist with strict allowlist for datasource URL validation.
 * Permitted prefixes: jdbc:postgresql://localhost:, jdbc:postgresql://127.0.0.1:,
 *                     jdbc:tc: (Testcontainers), jdbc:h2:mem:
 * Any URL not matching the allowlist — including blank/null — is rejected.
 */
@Component
public class BackfillExecutionGate {

    private static final java.util.List<String> SAFE_DATASOURCE_PREFIXES = java.util.List.of(
            "jdbc:postgresql://localhost:",
            "jdbc:postgresql://127.0.0.1:",
            "jdbc:tc:",
            "jdbc:h2:mem:"
    );

    private final boolean executionEnabled;
    private final boolean isolatedTestMode;
    private final Environment environment;

    public BackfillExecutionGate(
            @Value("${cakestore.backfill.execution-enabled:false}") boolean executionEnabled,
            @Value("${cakestore.backfill.isolated-test-mode:false}") boolean isolatedTestMode,
            Environment environment) {
        this.executionEnabled = executionEnabled;
        this.isolatedTestMode = isolatedTestMode;
        this.environment = environment;
    }

    public boolean isExecutionEnabled() {
        return executionEnabled
                && isolatedTestMode
                && isIsolatedTestProfileActive()
                && !isDisallowedProfileActive()
                && isDatasourceSafeForExecution();
    }

    public void assertExecutionPermitted() {
        if (isDisallowedProfileActive()) {
            throw new IllegalStateException(
                    "BACKFILL EXECUTION BLOCKED: Active profile is disallowed for backfill execution.");
        }
        if (!isDatasourceSafeForExecution()) {
            throw new IllegalStateException(
                    "BACKFILL EXECUTION BLOCKED: Datasource URL does not match the strict allowlist of safe local/isolated JDBC URLs. " +
                    "Permitted prefixes: jdbc:postgresql://localhost:, jdbc:postgresql://127.0.0.1:, jdbc:tc:, jdbc:h2:mem:");
        }
        if (!executionEnabled) {
            throw new IllegalStateException(
                    "BACKFILL EXECUTION DISABLED: cakestore.backfill.execution-enabled is false.");
        }
        if (!isolatedTestMode) {
            throw new IllegalStateException(
                    "BACKFILL EXECUTION BLOCKED: cakestore.backfill.isolated-test-mode must be true.");
        }
        if (!isIsolatedTestProfileActive()) {
            throw new IllegalStateException(
                    "BACKFILL EXECUTION BLOCKED: Active Spring profile must positively identify 'test'.");
        }
    }

    /**
     * [2C-4.2 H-1 / 2C-4.3 Verification] Strict allowlist check replacing previous blacklist.
     * Validates that the datasource targets an isolated, non-production database.
     * Specifically rejects multi-host PostgreSQL JDBC URLs (e.g. localhost,remote-host)
     * and ensures the authority segment strictly targets localhost or 127.0.0.1.
     */
    public boolean isDatasourceSafeForExecution() {
        if (environment == null) return false;
        String url = environment.getProperty("spring.datasource.url");
        if (url == null || url.isBlank()) return false;
        String lower = url.toLowerCase().trim();

        // 1. PostgreSQL single-host localhost or 127.0.0.1
        if (lower.startsWith("jdbc:postgresql://")) {
            int schemeLen = "jdbc:postgresql://".length();
            int pathStart = lower.indexOf('/', schemeLen);
            int queryStart = lower.indexOf('?', schemeLen);
            int authorityEnd = pathStart != -1 ? pathStart : (queryStart != -1 ? queryStart : lower.length());
            String authority = lower.substring(schemeLen, authorityEnd);

            // Reject userinfo in authority to prevent credential-spoofing (e.g. localhost:pass@remote:5432)
            if (authority.contains("@")) {
                return false;
            }

            // Reject multi-host configurations (PostgreSQL JDBC uses comma-separated hosts)
            if (authority.contains(",")) {
                return false;
            }

            // Must match localhost or 127.0.0.1 strictly (optional numeric port)
            if (authority.equals("localhost") || authority.equals("127.0.0.1")) {
                return true;
            }

            if (authority.startsWith("localhost:") || authority.startsWith("127.0.0.1:")) {
                int colonIdx = authority.indexOf(':');
                String port = authority.substring(colonIdx + 1);
                return !port.isEmpty() && port.chars().allMatch(Character::isDigit);
            }

            return false;
        }

        // 2. Testcontainers isolated disposable databases
        if (lower.startsWith("jdbc:tc:postgresql:") || lower.startsWith("jdbc:tc:")) {
            return true;
        }

        // 3. H2 in-memory databases
        if (lower.startsWith("jdbc:h2:mem:")) {
            return true;
        }

        return false;
    }

    private boolean isIsolatedTestProfileActive() {
        if (environment == null) return false;
        return Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "test".equalsIgnoreCase(p));
    }

    private boolean isDisallowedProfileActive() {
        if (environment == null) return true;
        return Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> {
                    String lower = p.toLowerCase();
                    return lower.contains("prod")
                            || lower.contains("supabase")
                            || lower.contains("azure")
                            || lower.contains("staging")
                            || lower.contains("dev");
                });
    }
}
