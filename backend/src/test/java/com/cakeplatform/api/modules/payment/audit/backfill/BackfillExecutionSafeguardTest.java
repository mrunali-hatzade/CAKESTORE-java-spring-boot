package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.payment.audit.LegacyPaymentAuditService;
import com.cakeplatform.api.modules.payment.audit.ProposedLedgerMapping;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class BackfillExecutionSafeguardTest {

    private static final Instant FUTURE = Instant.now().plusSeconds(300);
    private static final Instant PAST = Instant.now().minusSeconds(1);

    // ───────────────────────────────────────────────────────────────────────────
    // H-1: Allowlist gate tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("H-1: BackfillExecutionGate allows only strict allowlisted JDBC URLs")
    void h1_allowlistGate_permitsOnlyKnownSafeUrls() {
        // Disallowed URLs — not on the allowlist
        for (String badUrl : List.of(
                "jdbc:postgresql://db.xyz.supabase.co:5432/postgres",
                "jdbc:postgresql://cake.postgres.database.azure.com:5432/postgres",
                "jdbc:postgresql://my-rds-host.rds.amazonaws.com:5432/postgres",
                "jdbc:postgresql://10.0.0.1:5432/prod",
                "jdbc:postgresql://192.168.1.100:5432/prod",
                "jdbc:postgresql://customhost.example.com:5432/db",
                "jdbc:postgresql://external-db:5432/db",
                "jdbc:postgresql://localhost:5432,remote-host:5432/db",
                "jdbc:postgresql://127.0.0.1:5432,10.0.0.1:5432/db",
                "jdbc:postgresql://localhost.attacker.com:5432/db")) {
            MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.url", badUrl);
            env.setActiveProfiles("test");
            BackfillExecutionGate gate = new BackfillExecutionGate(true, true, env);
            assertFalse(gate.isDatasourceSafeForExecution(),
                    "URL should be rejected: " + badUrl);
            assertFalse(gate.isExecutionEnabled());
            assertThrows(IllegalStateException.class, gate::assertExecutionPermitted,
                    "assertExecutionPermitted should throw for: " + badUrl);
        }

        // Blank / null URL — fail-closed
        MockEnvironment blankEnv = new MockEnvironment().withProperty("spring.datasource.url", "");
        blankEnv.setActiveProfiles("test");
        BackfillExecutionGate blankGate = new BackfillExecutionGate(true, true, blankEnv);
        assertFalse(blankGate.isDatasourceSafeForExecution());
        assertThrows(IllegalStateException.class, blankGate::assertExecutionPermitted);

        // Missing datasource URL property entirely — fail-closed
        MockEnvironment noUrlEnv = new MockEnvironment();
        noUrlEnv.setActiveProfiles("test");
        BackfillExecutionGate noUrlGate = new BackfillExecutionGate(true, true, noUrlEnv);
        assertFalse(noUrlGate.isDatasourceSafeForExecution());

        // Allowed URLs
        for (String goodUrl : List.of(
                "jdbc:postgresql://localhost:5432/test_db",
                "jdbc:postgresql://127.0.0.1:5432/another",
                "jdbc:tc:postgresql:16-alpine:///test_db",
                "jdbc:h2:mem:testdb")) {
            MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.url", goodUrl);
            env.setActiveProfiles("test");
            BackfillExecutionGate gate = new BackfillExecutionGate(true, true, env);
            assertTrue(gate.isDatasourceSafeForExecution(),
                    "URL should be permitted: " + goodUrl);
            assertTrue(gate.isExecutionEnabled());
            assertDoesNotThrow(gate::assertExecutionPermitted);
        }
    }

    @Test
    @DisplayName("H-1 (original): Hardened BackfillExecutionGate fails closed for disallowed profiles and all other conditions")
    void executionGate_hardenedFailClosedRules() {
        MockEnvironment testEnv = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/test_db");
        testEnv.setActiveProfiles("test");

        // Default disabled
        BackfillExecutionGate defaultDisabled = new BackfillExecutionGate(false, false, testEnv);
        assertFalse(defaultDisabled.isExecutionEnabled());
        assertThrows(IllegalStateException.class, defaultDisabled::assertExecutionPermitted);

        // executionEnabled=true without isolatedTestMode=true -> blocked
        BackfillExecutionGate missingIsolatedFlag = new BackfillExecutionGate(true, false, testEnv);
        assertFalse(missingIsolatedFlag.isExecutionEnabled());
        assertThrows(IllegalStateException.class, missingIsolatedFlag::assertExecutionPermitted);

        // Missing 'test' profile -> blocked
        MockEnvironment noProfileEnv = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/test_db");
        BackfillExecutionGate noProfileGate = new BackfillExecutionGate(true, true, noProfileEnv);
        assertFalse(noProfileGate.isExecutionEnabled());
        assertThrows(IllegalStateException.class, noProfileGate::assertExecutionPermitted);

        // Disallowed profiles -> permanently blocked
        for (String badProfile : List.of("prod", "production", "supabase", "azure-prod", "staging", "dev")) {
            MockEnvironment badEnv = new MockEnvironment()
                    .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/test");
            badEnv.setActiveProfiles("test", badProfile);
            BackfillExecutionGate badGate = new BackfillExecutionGate(true, true, badEnv);
            assertFalse(badGate.isExecutionEnabled(), "Must be disabled for profile " + badProfile);
            assertThrows(IllegalStateException.class, badGate::assertExecutionPermitted);
        }

        // Only explicit isolated test configuration is permitted
        BackfillExecutionGate permittedGate = new BackfillExecutionGate(true, true, testEnv);
        assertTrue(permittedGate.isExecutionEnabled());
        assertDoesNotThrow(permittedGate::assertExecutionPermitted);
    }

    // ───────────────────────────────────────────────────────────────────────────
    // H-2: Direct invocation bypass tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("H-2: BackfillExecutionService rejects disabled gate, tampered manifests, and invalid batch lifecycle")
    void executionService_blocksDisabledGateTamperedManifestAndInvalidTransitions() {
        MockEnvironment testEnv = new MockEnvironment();
        testEnv.setActiveProfiles("test");
        BackfillExecutionGate disabledGate = new BackfillExecutionGate(false, false, testEnv);
        BackfillExecutionService service = new BackfillExecutionService(
                disabledGate,
                mock(LegacyPaymentAuditService.class),
                mock(BackfillRecordProcessor.class),
                mock(BackfillAuditPersistenceService.class));

        ApprovedBackfillEntry validEntry = ApprovedBackfillEntry.builder()
                .shopId(10L).orderId(1L).paymentId(2L)
                .approvalStatus("APPROVED")
                .approvedAmount(new BigDecimal("100.00"))
                .approvedMapping(ProposedLedgerMapping.builder()
                        .previewFingerprint("fp").deterministicIdempotencyKey("key")
                        .proposedEntryType("COLLECTION").proposedTransactionAmount(new BigDecimal("100.00"))
                        .build())
                .build();

        BackfillApprovalManifest manifest = BackfillApprovalManifest.createSealed(
                "MAN-1", "1.0", 10L, Instant.now(), FUTURE, 1L, "Test", List.of(validEntry));

        // Gate is disabled → CONTROLLED_EXECUTION blocked
        assertThrows(IllegalStateException.class,
                () -> service.executeBatch(manifest, BackfillExecutionMode.CONTROLLED_EXECUTION, 1));

        // Tampered entries → checksum fails → rejected regardless of gate/mode
        ApprovedBackfillEntry extra = ApprovedBackfillEntry.builder()
                .shopId(10L).orderId(99L).paymentId(88L).approvalStatus("APPROVED")
                .approvedAmount(new BigDecimal("50.00")).build();
        BackfillApprovalManifest tampered = BackfillApprovalManifest.withTamperedEntriesForTest(manifest, List.of(validEntry, extra));
        assertThrows(IllegalStateException.class,
                () -> service.executeBatch(tampered, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));

        // Batch lifecycle guard
        assertFalse(BackfillBatchStatus.CREATED.canTransitionTo(BackfillBatchStatus.COMPLETED));
        assertFalse(BackfillBatchStatus.COMPLETED.canTransitionTo(BackfillBatchStatus.EXECUTION_ATTEMPTED));
        assertTrue(BackfillBatchStatus.CREATED.canTransitionTo(BackfillBatchStatus.APPROVAL_VALIDATED));
        assertTrue(BackfillBatchStatus.EXECUTION_ATTEMPTED.canTransitionTo(BackfillBatchStatus.COMPLETED));
    }

    // ───────────────────────────────────────────────────────────────────────────
    // M-3: Manifest expiration tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("M-3: BackfillExecutionService rejects expired manifests before creating any batch row")
    void m3_expiredManifest_rejectedBeforeBatchCreation() {
        MockEnvironment testEnv = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/test_db");
        testEnv.setActiveProfiles("test");
        BackfillExecutionGate disabledGate = new BackfillExecutionGate(false, false, testEnv);
        BackfillExecutionService service = new BackfillExecutionService(
                disabledGate,
                mock(LegacyPaymentAuditService.class),
                mock(BackfillRecordProcessor.class),
                mock(BackfillAuditPersistenceService.class));

        ApprovedBackfillEntry validEntry = ApprovedBackfillEntry.builder()
                .shopId(10L).orderId(1L).paymentId(2L)
                .approvalStatus("APPROVED")
                .approvedAmount(new BigDecimal("100.00"))
                .approvedMapping(ProposedLedgerMapping.builder()
                        .previewFingerprint("fp").deterministicIdempotencyKey("key")
                        .proposedEntryType("COLLECTION").proposedTransactionAmount(new BigDecimal("100.00"))
                        .build())
                .build();

        // Already expired manifest
        BackfillApprovalManifest expired = BackfillApprovalManifest.createSealed(
                "MAN-EXP", "1.0", 10L, Instant.now().minusSeconds(600), PAST, 1L, "Expired", List.of(validEntry));

        assertTrue(expired.isExpired(), "Manifest should be expired");
        // isExpired() is checked after checksum and before gate for DRY_RUN
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.executeBatch(expired, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));
        assertTrue(ex.getMessage().contains("expired"), "Should mention expiry: " + ex.getMessage());

        // Non-expired manifest passes expiry check (may still fail gate for CONTROLLED_EXECUTION)
        BackfillApprovalManifest fresh = BackfillApprovalManifest.createSealed(
                "MAN-FRESH", "1.0", 10L, Instant.now(), FUTURE, 1L, "Fresh", List.of(validEntry));
        assertFalse(fresh.isExpired());
    }

    // ───────────────────────────────────────────────────────────────────────────
    // M-4: Empty manifest tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("M-4: BackfillExecutionService rejects empty manifests before creating any batch row")
    void m4_emptyManifest_rejectedBeforeBatchCreation() {
        MockEnvironment testEnv = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/test_db");
        testEnv.setActiveProfiles("test");
        BackfillExecutionGate disabledGate = new BackfillExecutionGate(false, false, testEnv);
        BackfillExecutionService service = new BackfillExecutionService(
                disabledGate,
                mock(LegacyPaymentAuditService.class),
                mock(BackfillRecordProcessor.class),
                mock(BackfillAuditPersistenceService.class));

        BackfillApprovalManifest empty = BackfillApprovalManifest.createSealed(
                "MAN-EMPTY", "1.0", 10L, Instant.now(), FUTURE, 1L, "Empty manifest", List.of());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.executeBatch(empty, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));
        assertTrue(ex.getMessage().toLowerCase().contains("at least one"),
                "Should mention at least one entry: " + ex.getMessage());
    }

    // ───────────────────────────────────────────────────────────────────────────
    // M-2: Upfront entry validation tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("M-2: BackfillExecutionService rejects cross-shop / invalid entries before creating any batch row")
    void m2_upfrontEntryValidation_rejectsCrossShopAndInvalidEntries() {
        MockEnvironment testEnv = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/test_db");
        testEnv.setActiveProfiles("test");
        BackfillExecutionGate disabledGate = new BackfillExecutionGate(false, false, testEnv);
        BackfillExecutionService service = new BackfillExecutionService(
                disabledGate,
                mock(LegacyPaymentAuditService.class),
                mock(BackfillRecordProcessor.class),
                mock(BackfillAuditPersistenceService.class));

        // Cross-shop entry in manifest
        ApprovedBackfillEntry crossShop = ApprovedBackfillEntry.builder()
                .shopId(99L).orderId(1L).paymentId(2L) // shopId 99 != manifest shopId 10
                .approvalStatus("APPROVED")
                .approvedAmount(new BigDecimal("100.00"))
                .approvedMapping(ProposedLedgerMapping.builder().build())
                .build();
        BackfillApprovalManifest crossShopManifest = BackfillApprovalManifest.createSealed(
                "MAN-CROSS", "1.0", 10L, Instant.now(), FUTURE, 1L, "Cross-shop", List.of(crossShop));
        assertThrows(IllegalArgumentException.class,
                () -> service.executeBatch(crossShopManifest, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));

        // Entry missing orderId
        ApprovedBackfillEntry noOrder = ApprovedBackfillEntry.builder()
                .shopId(10L).orderId(null).paymentId(2L)
                .approvalStatus("APPROVED")
                .approvedAmount(new BigDecimal("100.00"))
                .approvedMapping(ProposedLedgerMapping.builder().build())
                .build();
        BackfillApprovalManifest noOrderManifest = BackfillApprovalManifest.createSealed(
                "MAN-NORD", "1.0", 10L, Instant.now(), FUTURE, 1L, "No order", List.of(noOrder));
        assertThrows(IllegalArgumentException.class,
                () -> service.executeBatch(noOrderManifest, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));

        // Entry with non-APPROVED status
        ApprovedBackfillEntry notApproved = ApprovedBackfillEntry.builder()
                .shopId(10L).orderId(1L).paymentId(2L)
                .approvalStatus("PENDING")
                .approvedAmount(new BigDecimal("100.00"))
                .approvedMapping(ProposedLedgerMapping.builder().build())
                .build();
        BackfillApprovalManifest notApprovedManifest = BackfillApprovalManifest.createSealed(
                "MAN-NAPR", "1.0", 10L, Instant.now(), FUTURE, 1L, "Not approved", List.of(notApproved));
        assertThrows(IllegalArgumentException.class,
                () -> service.executeBatch(notApprovedManifest, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));

        // Entry with zero amount
        ApprovedBackfillEntry zeroAmount = ApprovedBackfillEntry.builder()
                .shopId(10L).orderId(1L).paymentId(2L)
                .approvalStatus("APPROVED")
                .approvedAmount(BigDecimal.ZERO)
                .approvedMapping(ProposedLedgerMapping.builder().build())
                .build();
        BackfillApprovalManifest zeroManifest = BackfillApprovalManifest.createSealed(
                "MAN-ZERO", "1.0", 10L, Instant.now(), FUTURE, 1L, "Zero amount", List.of(zeroAmount));
        assertThrows(IllegalArgumentException.class,
                () -> service.executeBatch(zeroManifest, BackfillExecutionMode.DRY_RUN_SIMULATION, 1));
    }
}
