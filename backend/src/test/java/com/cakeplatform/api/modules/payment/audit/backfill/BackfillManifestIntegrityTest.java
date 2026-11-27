package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.payment.audit.ProposedLedgerMapping;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests verifying that BackfillApprovalManifest.hasValidChecksum() detects tampering
 * of every field covered by the [2C-4.2 H-3] extended checksum.
 */
class BackfillManifestIntegrityTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant EXPIRES = T0.plusSeconds(3600);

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

    private static BackfillApprovalManifest sealedManifest(List<ApprovedBackfillEntry> entries) {
        return BackfillApprovalManifest.createSealed(
                "MAN-TEST-001", "1.0", 10L, T0, EXPIRES, 42L, "Test manifest", entries);
    }

    @Test
    @DisplayName("H-3: Baseline manifest has a valid checksum")
    void baseline_checksumValid() {
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        assertTrue(m.hasValidChecksum(), "Baseline manifest checksum must be valid");
    }

    @Test
    @DisplayName("H-3: Tampered entries list invalidates checksum")
    void tamperedEntries_invalidatesChecksum() {
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        ApprovedBackfillEntry extra = copyBuilder(baseEntry()).orderId(999L).build();
        BackfillApprovalManifest tampered = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(baseEntry(), extra));
        assertFalse(tampered.hasValidChecksum(), "Adding entries must invalidate checksum");
    }

    @Test
    @DisplayName("H-3: Tampered entry approvedAmount invalidates checksum")
    void tamperedApprovedAmount_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry())
                .approvedAmount(new BigDecimal("9999.00")).build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered entry approvalStatus invalidates checksum")
    void tamperedApprovalStatus_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry()).approvalStatus("PENDING").build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered entry shopId invalidates checksum")
    void tamperedEntryShopId_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry()).shopId(99L).build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered entry orderId invalidates checksum")
    void tamperedOrderId_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry()).orderId(9999L).build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered entry paymentId invalidates checksum")
    void tamperedPaymentId_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry()).paymentId(9999L).build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered entry approvedByUserId invalidates checksum")
    void tamperedApprovedByUserId_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry()).approvedByUserId(999L).build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered entry approvedAt invalidates checksum")
    void tamperedApprovedAt_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry())
                .approvedAt(T0.plusSeconds(1)).build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered entry evidenceReferences invalidates checksum")
    void tamperedEvidenceReferences_invalidatesChecksum() {
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry())
                .evidenceReferences(List.of("REF-A", "REF-B", "REF-C")).build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered approvedMapping.previewFingerprint invalidates checksum")
    void tamperedMapping_previewFingerprint_invalidatesChecksum() {
        ProposedLedgerMapping mBase = copyMappingBuilder(baseMapping()).previewFingerprint("PRV-TAMPERED").build();
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry())
                .approvedMapping(mBase)
                .build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered approvedMapping.proposedTransactionAmount invalidates checksum")
    void tamperedMapping_amount_invalidatesChecksum() {
        ProposedLedgerMapping mBase = copyMappingBuilder(baseMapping()).proposedTransactionAmount(new BigDecimal("9000.00")).build();
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry())
                .approvedMapping(mBase)
                .build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered approvedMapping.proposedGatewayPaymentId invalidates checksum")
    void tamperedMapping_gatewayPaymentId_invalidatesChecksum() {
        ProposedLedgerMapping mBase = copyMappingBuilder(baseMapping()).proposedGatewayPaymentId("pay_DIFFERENT").build();
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry())
                .approvedMapping(mBase)
                .build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("H-3: Tampered approvedMapping.proposedProvenance invalidates checksum")
    void tamperedMapping_provenance_invalidatesChecksum() {
        ProposedLedgerMapping mBase = copyMappingBuilder(baseMapping()).proposedProvenance("MANUAL_OVERRIDE").build();
        ApprovedBackfillEntry tampered = copyBuilder(baseEntry())
                .approvedMapping(mBase)
                .build();
        BackfillApprovalManifest m = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest t = BackfillApprovalManifest.withTamperedEntriesForTest(m, List.of(tampered));
        assertFalse(t.hasValidChecksum());
    }

    @Test
    @DisplayName("M-3: Tampered expiresAt on sealed manifest invalidates checksum")
    void tamperedExpiresAt_invalidatesChecksum() {
        BackfillApprovalManifest original = sealedManifest(List.of(baseEntry()));
        BackfillApprovalManifest differentExpiry = BackfillApprovalManifest.createSealed(
                "MAN-TEST-001", "1.0", 10L, T0, EXPIRES.plusSeconds(1), 42L, "Test manifest", List.of(baseEntry()));
        assertNotEquals(original.getManifestChecksum(), differentExpiry.getManifestChecksum(),
                "Manifests with different expiresAt must produce different checksums");
    }

    @Test
    @DisplayName("M-3: isExpired() correctly identifies past vs future expiry")
    void isExpired_detectsCorrectly() {
        BackfillApprovalManifest fresh = BackfillApprovalManifest.createSealed(
                "MAN-FRESH", "1.0", 10L, Instant.now(), Instant.now().plusSeconds(300), 42L, "Fresh",
                List.of(baseEntry()));
        assertFalse(fresh.isExpired(), "Future expiresAt must not be expired");

        BackfillApprovalManifest expired = BackfillApprovalManifest.createSealed(
                "MAN-EXP", "1.0", 10L, Instant.now().minusSeconds(600), Instant.now().minusSeconds(1), 42L, "Expired",
                List.of(baseEntry()));
        assertTrue(expired.isExpired(), "Past expiresAt must be expired");
    }

    @Test
    @DisplayName("H-3: Entry reorder in manifest invalidates checksum")
    void reorderedEntries_invalidatesChecksum() {
        ApprovedBackfillEntry e1 = baseEntry();
        ApprovedBackfillEntry e2 = copyBuilder(baseEntry()).orderId(101L).paymentId(201L)
                .previewFingerprint("PRV-E2").deterministicIdempotencyKey("IDEM-E2").build();
        BackfillApprovalManifest original = sealedManifest(List.of(e1, e2));
        BackfillApprovalManifest reordered = BackfillApprovalManifest.withTamperedEntriesForTest(original, List.of(e2, e1));
        assertFalse(reordered.hasValidChecksum(), "Reordering entries must invalidate checksum");
    }
}
