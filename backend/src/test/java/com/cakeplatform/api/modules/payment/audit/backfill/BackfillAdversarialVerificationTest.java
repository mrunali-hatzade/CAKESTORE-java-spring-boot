package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.payment.audit.ProposedLedgerMapping;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Adversarial Verification Suite for Slice 2C-4.4 (Phase 2.10.8I).
 * Verifies that the canonical serialization format (CANONICAL_V1) completely eliminates:
 *  1. Header and field boundary ambiguities (V-2)
 *  2. Evidence reference collection separator collisions (V-3)
 *  3. Null vs. literal "null" / empty string / empty collection ambiguities (V-4)
 *  4. Residual datasource allowlist edge cases (multi-host, userinfo spoofing, malformed ports)
 */
class BackfillAdversarialVerificationTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant EXPIRES = T0.plusSeconds(3600);

    // ───────────────────────────────────────────────────────────────────────────
    // 1. V-2 Header and Field Boundary Ambiguity Remediation Tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("V-2 REMEDIATED: Header delimiter boundary shifting produces distinct canonical forms and checksums")
    void v2_headerBoundaryShifting_producesDistinctChecksums() {
        // Manifest A: id="MAN", version="1|0"
        // Manifest B: id="MAN|1", version="0"
        ApprovedBackfillEntry entry = baseEntry();

        BackfillApprovalManifest manifestA = BackfillApprovalManifest.createSealed(
                "MAN", "1|0", 10L, T0, EXPIRES, 42L, "Notes A", List.of(entry));

        BackfillApprovalManifest manifestB = BackfillApprovalManifest.createSealed(
                "MAN|1", "0", 10L, T0, EXPIRES, 42L, "Notes B", List.of(entry));

        // The length-prefixed encoding ensures distinct tokens:
        // Manifest A has S3:MAN;S3:1|0;
        // Manifest B has S5:MAN|1;S1:0;
        assertNotEquals(manifestA.toCanonicalRepresentation(), manifestB.toCanonicalRepresentation(),
                "Canonical representations must be distinct");
        assertNotEquals(manifestA.getManifestChecksum(), manifestB.getManifestChecksum(),
                "V-2 FIXED: Boundary-shifting fields produce different SHA-256 checksums");
    }

    @Test
    @DisplayName("V-2: Entry string delimiter boundary shifting produces distinct checksums")
    void v2_entryFieldBoundaryShifting_producesDistinctChecksums() {
        // Entry with previewFingerprint="PRV" and deterministicIdempotencyKey="KEY:EXTRA"
        // vs previewFingerprint="PRV:KEY" and deterministicIdempotencyKey="EXTRA"
        ApprovedBackfillEntry e1 = copyBuilder(baseEntry())
                .previewFingerprint("PRV")
                .deterministicIdempotencyKey("KEY:EXTRA")
                .build();

        ApprovedBackfillEntry e2 = copyBuilder(baseEntry())
                .previewFingerprint("PRV:KEY")
                .deterministicIdempotencyKey("EXTRA")
                .build();

        BackfillApprovalManifest m1 = BackfillApprovalManifest.createSealed(
                "MAN-1", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e1));
        BackfillApprovalManifest m2 = BackfillApprovalManifest.createSealed(
                "MAN-1", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e2));

        assertNotEquals(m1.toCanonicalRepresentation(), m2.toCanonicalRepresentation());
        assertNotEquals(m1.getManifestChecksum(), m2.getManifestChecksum(),
                "V-2 FIXED: Entry field boundary shifting produces distinct checksums");
    }

    // ───────────────────────────────────────────────────────────────────────────
    // 2. V-3 Evidence Reference Collection Ambiguity Remediation Tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("V-3 REMEDIATED: Evidence references with separators produce distinct checksums")
    void v3_evidenceReferenceSeparatorCollision_producesDistinctChecksums() {
        // List 1: ["REF-A,REF-B", "REF-C"] -> 2 elements, lengths 9 and 5
        // List 2: ["REF-A", "REF-B,REF-C"] -> 2 elements, lengths 5 and 9
        // List 3: ["REF-A", "REF-B", "REF-C"] -> 3 elements
        ApprovedBackfillEntry entry1 = copyBuilder(baseEntry())
                .evidenceReferences(List.of("REF-A,REF-B", "REF-C"))
                .build();

        ApprovedBackfillEntry entry2 = copyBuilder(baseEntry())
                .evidenceReferences(List.of("REF-A", "REF-B,REF-C"))
                .build();

        ApprovedBackfillEntry entry3 = copyBuilder(baseEntry())
                .evidenceReferences(List.of("REF-A", "REF-B", "REF-C"))
                .build();

        BackfillApprovalManifest m1 = BackfillApprovalManifest.createSealed(
                "MAN-REF-1", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(entry1));
        BackfillApprovalManifest m2 = BackfillApprovalManifest.createSealed(
                "MAN-REF-1", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(entry2));
        BackfillApprovalManifest m3 = BackfillApprovalManifest.createSealed(
                "MAN-REF-1", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(entry3));

        assertNotEquals(m1.getManifestChecksum(), m2.getManifestChecksum(),
                "V-3 FIXED: References with commas produce distinct checksums");
        assertNotEquals(m1.getManifestChecksum(), m3.getManifestChecksum());
        assertNotEquals(m2.getManifestChecksum(), m3.getManifestChecksum());
    }

    @Test
    @DisplayName("V-3: Evidence reference collection ordering is normalized deterministically")
    void v3_evidenceReferences_normalizedDeterministically() {
        // Approval order does not alter integrity: ["REF-Z", "REF-A"] vs ["REF-A", "REF-Z"]
        ApprovedBackfillEntry e1 = copyBuilder(baseEntry())
                .evidenceReferences(List.of("REF-Z", "REF-A"))
                .build();
        ApprovedBackfillEntry e2 = copyBuilder(baseEntry())
                .evidenceReferences(List.of("REF-A", "REF-Z"))
                .build();

        BackfillApprovalManifest m1 = BackfillApprovalManifest.createSealed(
                "MAN-NORM", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e1));
        BackfillApprovalManifest m2 = BackfillApprovalManifest.createSealed(
                "MAN-NORM", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e2));

        assertEquals(m1.toCanonicalRepresentation(), m2.toCanonicalRepresentation());
        assertEquals(m1.getManifestChecksum(), m2.getManifestChecksum(),
                "Deterministically normalized evidence references produce identical checksums");
    }

    // ───────────────────────────────────────────────────────────────────────────
    // 3. V-4 Null and Literal Value Ambiguity Remediation Tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("V-4 REMEDIATED: Null vs literal string 'null' produces distinct checksums")
    void v4_nullVsLiteralNull_producesDistinctChecksums() {
        ProposedLedgerMapping mappingWithNullField = copyMappingBuilder(baseMapping())
                .proposedGatewayOrderId(null)
                .build();
        ProposedLedgerMapping mappingWithLiteralNull = copyMappingBuilder(baseMapping())
                .proposedGatewayOrderId("null")
                .build();

        ApprovedBackfillEntry eNull = copyBuilder(baseEntry())
                .approvedMapping(mappingWithNullField)
                .build();
        ApprovedBackfillEntry eLitNull = copyBuilder(baseEntry())
                .approvedMapping(mappingWithLiteralNull)
                .build();

        BackfillApprovalManifest mNull = BackfillApprovalManifest.createSealed(
                "MAN-V4", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(eNull));
        BackfillApprovalManifest mLitNull = BackfillApprovalManifest.createSealed(
                "MAN-V4", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(eLitNull));

        // In canonical format: null is N; whereas literal "null" is S4:null;
        assertTrue(mNull.toCanonicalRepresentation().contains("N;"));
        assertTrue(mLitNull.toCanonicalRepresentation().contains("S4:null;"));
        assertNotEquals(mNull.getManifestChecksum(), mLitNull.getManifestChecksum(),
                "V-4 FIXED: null value and literal string 'null' produce different checksums");
    }

    @Test
    @DisplayName("V-4: Empty string vs null produces distinct checksums")
    void v4_emptyStringVsNull_producesDistinctChecksums() {
        ProposedLedgerMapping mappingNull = copyMappingBuilder(baseMapping())
                .proposedGatewayPaymentId(null)
                .build();
        ProposedLedgerMapping mappingEmpty = copyMappingBuilder(baseMapping())
                .proposedGatewayPaymentId("")
                .build();

        ApprovedBackfillEntry eNull = copyBuilder(baseEntry()).approvedMapping(mappingNull).build();
        ApprovedBackfillEntry eEmpty = copyBuilder(baseEntry()).approvedMapping(mappingEmpty).build();

        BackfillApprovalManifest mNull = BackfillApprovalManifest.createSealed(
                "MAN-V4", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(eNull));
        BackfillApprovalManifest mEmpty = BackfillApprovalManifest.createSealed(
                "MAN-V4", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(eEmpty));

        // null is N; empty string is S0:;
        assertNotEquals(mNull.toCanonicalRepresentation(), mEmpty.toCanonicalRepresentation());
        assertNotEquals(mNull.getManifestChecksum(), mEmpty.getManifestChecksum());
    }

    @Test
    @DisplayName("V-4: Empty collection vs null collection produces distinct checksums")
    void v4_emptyCollectionVsNullCollection_producesDistinctChecksums() {
        ApprovedBackfillEntry eNullList = copyBuilder(baseEntry())
                .evidenceReferences(null)
                .build();
        ApprovedBackfillEntry eEmptyList = copyBuilder(baseEntry())
                .evidenceReferences(List.of())
                .build();

        BackfillApprovalManifest mNull = BackfillApprovalManifest.createSealed(
                "MAN-V4", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(eNullList));
        BackfillApprovalManifest mEmpty = BackfillApprovalManifest.createSealed(
                "MAN-V4", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(eEmptyList));

        // null list is N; empty list is L0:;
        assertNotEquals(mNull.toCanonicalRepresentation(), mEmpty.toCanonicalRepresentation());
        assertNotEquals(mNull.getManifestChecksum(), mEmpty.getManifestChecksum());
    }

    @Test
    @DisplayName("Determinism: Canonical representation starts with version tag")
    void canonical_hasVersionHeader() {
        BackfillApprovalManifest m = BackfillApprovalManifest.createSealed(
                "MAN-VER", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(baseEntry()));
        assertTrue(m.toCanonicalRepresentation().startsWith("CANONICAL_V1\n"),
                "Canonical representation must begin with version tag");
    }

    @Test
    @DisplayName("Determinism: Decimal normalization handles scale consistently")
    void decimal_normalization_consistent() {
        ApprovedBackfillEntry e1 = copyBuilder(baseEntry())
                .approvedAmount(new BigDecimal("1200.00"))
                .build();
        ApprovedBackfillEntry e2 = copyBuilder(baseEntry())
                .approvedAmount(new BigDecimal("1200"))
                .build();

        BackfillApprovalManifest m1 = BackfillApprovalManifest.createSealed(
                "MAN-DEC", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e1));
        BackfillApprovalManifest m2 = BackfillApprovalManifest.createSealed(
                "MAN-DEC", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e2));

        // 1200.00 and 1200 normalize to D4:1200;
        assertEquals(m1.toCanonicalRepresentation(), m2.toCanonicalRepresentation());
        assertEquals(m1.getManifestChecksum(), m2.getManifestChecksum(),
                "Numerically equivalent amounts with different scale normalize identically");
    }

    // ───────────────────────────────────────────────────────────────────────────
    // 4. Datasource Gate Residual Verification Tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Residual Gate: Multi-host PostgreSQL JDBC URLs rejected")
    void residualGate_multiHostRejected() {
        for (String url : List.of(
                "jdbc:postgresql://localhost:5432,remote-prod.internal:5432/cake_db",
                "jdbc:postgresql://127.0.0.1:5432,10.0.0.1:5432/cake_db",
                "jdbc:postgresql://localhost:5432,127.0.0.1:5433/cake_db")) {
            MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.url", url);
            env.setActiveProfiles("test");
            BackfillExecutionGate gate = new BackfillExecutionGate(true, true, env);
            assertFalse(gate.isDatasourceSafeForExecution(), "Multi-host URL must be rejected: " + url);
        }
    }

    @Test
    @DisplayName("Residual Gate: Userinfo authority spoofing rejected")
    void residualGate_userinfoSpoofingRejected() {
        // e.g. jdbc:postgresql://localhost:password@evil.com:5432/db
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:password@evil.com:5432/db");
        env.setActiveProfiles("test");
        BackfillExecutionGate gate = new BackfillExecutionGate(true, true, env);
        assertFalse(gate.isDatasourceSafeForExecution(),
                "Userinfo authority spoofing must be rejected");
    }

    @Test
    @DisplayName("Residual Gate: Malformed or non-numeric port rejected")
    void residualGate_malformedPortRejected() {
        for (String url : List.of(
                "jdbc:postgresql://localhost:abc/db",
                "jdbc:postgresql://localhost:/db",
                "jdbc:postgresql://127.0.0.1:invalid/db")) {
            MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.url", url);
            env.setActiveProfiles("test");
            BackfillExecutionGate gate = new BackfillExecutionGate(true, true, env);
            assertFalse(gate.isDatasourceSafeForExecution(), "Malformed port URL must be rejected: " + url);
        }
    }

    @Test
    @DisplayName("Residual Gate: Allowed URLs with query parameters pass safely")
    void residualGate_allowedWithQueryParams() {
        for (String url : List.of(
                "jdbc:postgresql://localhost:5432/test_db?sslmode=disable",
                "jdbc:postgresql://127.0.0.1:5432/test_db?loggerLevel=OFF",
                "jdbc:tc:postgresql:16-alpine:///test_db?TC_IN_MEM=true",
                "jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1")) {
            MockEnvironment env = new MockEnvironment().withProperty("spring.datasource.url", url);
            env.setActiveProfiles("test");
            BackfillExecutionGate gate = new BackfillExecutionGate(true, true, env);
            assertTrue(gate.isDatasourceSafeForExecution(), "Valid URL with query params should pass: " + url);
        }
    }

    // ───────────────────────────────────────────────────────────────────────────
    // 5. Slice 2C-4.5 Final UTF-8, Unicode, Null-Element, and Isolation Tests
    // ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Slice 2C-4.5: String length uses UTF-8 byte count, not UTF-16 char count")
    void utf8_byteLength_multibyte_currency_accented_and_emoji() {
        // ₹ Indian Rupee: 1 UTF-16 char, 3 UTF-8 bytes (\u20B9 -> E2 82 B9)
        // café: 4 UTF-16 chars, 5 UTF-8 bytes
        // 🎂 Birthday Cake emoji: 2 UTF-16 chars (surrogate pair), 4 UTF-8 bytes
        // Embedded control chars and delimiters: "A\nB;C:D|E"
        ApprovedBackfillEntry eUnicode = copyBuilder(baseEntry())
                .previewFingerprint("PRV-₹-100")
                .deterministicIdempotencyKey("KEY-café")
                .approvalStatus("APPROVED-🎂")
                .evidenceReferences(List.of("REF-₹", "REF-🎂"))
                .approvedMapping(copyMappingBuilder(baseMapping())
                        .proposedCurrency("₹")
                        .proposedProvenance("LEGACY_DELIM_;:\n|")
                        .build())
                .build();

        BackfillApprovalManifest m = BackfillApprovalManifest.createSealed(
                "MAN-₹-🎂", "1.0", 10L, T0, EXPIRES, 42L, "Notes café", List.of(eUnicode));

        String canon = m.toCanonicalRepresentation();

        // Verify exact byte lengths in serialized output:
        // "MAN-₹-🎂": MAN- (4) + ₹ (3) + - (1) + 🎂 (4) = 12 bytes
        assertTrue(canon.contains("S12:MAN-₹-🎂;"), "UTF-8 byte count for MAN-₹-🎂 must be 12");
        // "PRV-₹-100": PRV- (4) + ₹ (3) + -100 (4) = 11 bytes (vs 9 chars)
        assertTrue(canon.contains("S11:PRV-₹-100;"), "UTF-8 byte count for PRV-₹-100 must be 11");
        // "KEY-café": KEY- (4) + café (5) = 9 bytes (vs 8 chars)
        assertTrue(canon.contains("S9:KEY-café;"), "UTF-8 byte count for KEY-café must be 9");
        // "APPROVED-🎂": APPROVED- (9) + 🎂 (4) = 13 bytes (vs 11 chars)
        assertTrue(canon.contains("S13:APPROVED-🎂;"), "UTF-8 byte count for APPROVED-🎂 must be 13");
        // "₹": 3 bytes
        assertTrue(canon.contains("S3:₹;"), "Currency ₹ must be S3:₹;");
        // Delimiters embedded inside string: "LEGACY_DELIM_;:\n|" = 17 bytes (13 prefix + 4 delimiters)
        assertTrue(canon.contains("S17:LEGACY_DELIM_;:\n|;"), "Delimiters inside string must be cleanly framed");

        assertTrue(m.hasValidChecksum(), "Manifest with multibyte Unicode must validate cleanly");
    }

    @Test
    @DisplayName("Slice 2C-4.5: Evidence references list handles null elements safely without throwing NPE")
    void evidenceReferences_nullElements_handledSafely() {
        // List with a null element: Arrays.asList allows nulls
        List<String> listWithNull = java.util.Arrays.asList("REF-Z", null, "REF-A");
        ApprovedBackfillEntry e = copyBuilder(baseEntry())
                .evidenceReferences(listWithNull)
                .build();

        BackfillApprovalManifest m = BackfillApprovalManifest.createSealed(
                "MAN-NULL-ELEM", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e));

        assertDoesNotThrow(m::hasValidChecksum, "Manifest with null list element must not throw NPE");
        String canon = m.toCanonicalRepresentation();
        // Null element is sorted first, then REF-A, then REF-Z
        assertTrue(canon.contains("L3:N;S5:REF-A;S5:REF-Z;;"),
                "Null element in list must be serialized as N; and sorted first");
    }

    @Test
    @DisplayName("Slice 2C-4.5: Evidence references list preserves duplicate elements deterministically")
    void evidenceReferences_duplicateElements_preservedDeterministically() {
        List<String> listWithDups = List.of("REF-A", "REF-B", "REF-A");
        ApprovedBackfillEntry e = copyBuilder(baseEntry())
                .evidenceReferences(listWithDups)
                .build();

        BackfillApprovalManifest m = BackfillApprovalManifest.createSealed(
                "MAN-DUPS", "1.0", 10L, T0, EXPIRES, 42L, "Notes", List.of(e));

        String canon = m.toCanonicalRepresentation();
        assertTrue(canon.contains("L3:S5:REF-A;S5:REF-A;S5:REF-B;;"),
                "Duplicate elements must be preserved in sorted order");
    }

    @Test
    @DisplayName("Slice 2C-4.5: Residual Isolation - Localhost URL alone does not guarantee database is disposable")
    void residualIsolation_localhostDoesNotGuaranteeDisposable() {
        // Localhost URL is permitted by gate
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/cake_db");
        env.setActiveProfiles("test");
        BackfillExecutionGate gate = new BackfillExecutionGate(true, true, env);

        // Gate passes because it is localhost
        assertTrue(gate.isDatasourceSafeForExecution());
        assertTrue(gate.isExecutionEnabled());

        // Documented residual risk: localhost:5432 could theoretically be an SSH tunnel or local prod replica
        // The gate relies on execution-enabled=false and isolated-test-mode=true defense-in-depth flags
    }

    // ───────────────────────────────────────────────────────────────────────────
    // Helpers
    // ───────────────────────────────────────────────────────────────────────────

    private static ProposedLedgerMapping baseMapping() {
        return ProposedLedgerMapping.builder()
                .previewFingerprint("PRV-ABCD1234")
                .deterministicIdempotencyKey("IDEM-XYZ")
                .proposedEntryType("COLLECTION")
                .proposedTransactionAmount(new BigDecimal("1200.00"))
                .proposedCurrency("INR")
                .proposedPaymentMethod("ONLINE_GATEWAY")
                .proposedCollectionPurpose("FULL_SETTLEMENT")
                .proposedGatewayProvider("RAZORPAY")
                .proposedGatewayOrderId("order_abc123")
                .proposedGatewayPaymentId("pay_xyz789")
                .proposedProvenance("LEGACY_VERIFIED_GATEWAY")
                .build();
    }

    private static ApprovedBackfillEntry baseEntry() {
        return ApprovedBackfillEntry.builder()
                .shopId(10L)
                .orderId(100L)
                .paymentId(200L)
                .previewFingerprint("PRV-ABCD1234")
                .deterministicIdempotencyKey("IDEM-XYZ")
                .approvedAmount(new BigDecimal("1200.00"))
                .approvedMapping(baseMapping())
                .evidenceReferences(List.of("REF-A", "REF-B"))
                .approvalStatus("APPROVED")
                .approvedAt(T0)
                .approvedByUserId(42L)
                .build();
    }

    private static ApprovedBackfillEntry.ApprovedBackfillEntryBuilder copyBuilder(ApprovedBackfillEntry e) {
        return ApprovedBackfillEntry.builder()
                .shopId(e.getShopId())
                .orderId(e.getOrderId())
                .paymentId(e.getPaymentId())
                .previewFingerprint(e.getPreviewFingerprint())
                .deterministicIdempotencyKey(e.getDeterministicIdempotencyKey())
                .approvedAmount(e.getApprovedAmount())
                .approvedMapping(e.getApprovedMapping())
                .evidenceReferences(e.getEvidenceReferences())
                .approvalStatus(e.getApprovalStatus())
                .approvedAt(e.getApprovedAt())
                .approvedByUserId(e.getApprovedByUserId());
    }

    private static ProposedLedgerMapping.ProposedLedgerMappingBuilder copyMappingBuilder(ProposedLedgerMapping m) {
        return ProposedLedgerMapping.builder()
                .previewFingerprint(m.getPreviewFingerprint())
                .deterministicIdempotencyKey(m.getDeterministicIdempotencyKey())
                .proposedEntryType(m.getProposedEntryType())
                .proposedTransactionAmount(m.getProposedTransactionAmount())
                .proposedCurrency(m.getProposedCurrency())
                .proposedPaymentMethod(m.getProposedPaymentMethod())
                .proposedCollectionPurpose(m.getProposedCollectionPurpose())
                .proposedGatewayProvider(m.getProposedGatewayProvider())
                .proposedGatewayOrderId(m.getProposedGatewayOrderId())
                .proposedGatewayPaymentId(m.getProposedGatewayPaymentId())
                .proposedProvenance(m.getProposedProvenance())
                .proposedReconciliationStatus(m.getProposedReconciliationStatus())
                .projectedFinancialStatus(m.getProjectedFinancialStatus());
    }
}
