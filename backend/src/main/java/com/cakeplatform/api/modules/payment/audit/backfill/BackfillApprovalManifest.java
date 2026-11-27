package com.cakeplatform.api.modules.payment.audit.backfill;

import com.cakeplatform.api.modules.payment.audit.ProposedLedgerMapping;
import lombok.Getter;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/**
 * Immutable, checksum-sealed approval manifest for Slice 2C-3 / 2C-4 controlled backfill.
 * Any post-approval modification or silent expansion invalidates the manifest checksum.
 *
 * [2C-4.4] Canonical Serialization (Approach B — Versioned Length-Prefixed TLV Format):
 * Eliminates all delimiter collision vulnerabilities (V-2), collection separator collisions (V-3),
 * and null vs. literal string ambiguities (V-4).
 *
 * Encoding format:
 *   - Version header: CANONICAL_V1\n
 *   - Null: N;
 *   - String: S<byte_len>:<utf8_bytes>;
 *   - Integer/Long: I<value>;
 *   - Decimal: D<byte_len>:<plain_string>;
 *   - Timestamp: T<iso8601_utc>;
 *   - List of Strings: L<count>:[S<len>:item;...];
 *   - Complete manifest metadata, entries, approver identity, timestamps, expiry, and all mapping fields.
 */
@Getter
public final class BackfillApprovalManifest {

    public static final String SERIALIZATION_VERSION = "CANONICAL_V1";

    private final String manifestId;
    private final String manifestVersion;
    private final Long shopId;
    private final Instant createdAt;
    private final Instant expiresAt;
    private final Long approvedByUserId;
    private final String approvalNotes;
    private final List<ApprovedBackfillEntry> entries;
    private final String manifestChecksum;

    private BackfillApprovalManifest(
            String manifestId,
            String manifestVersion,
            Long shopId,
            Instant createdAt,
            Instant expiresAt,
            Long approvedByUserId,
            String approvalNotes,
            List<ApprovedBackfillEntry> entries,
            String manifestChecksum) {
        this.manifestId = manifestId;
        this.manifestVersion = manifestVersion;
        this.shopId = shopId;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.approvedByUserId = approvedByUserId;
        this.approvalNotes = approvalNotes;
        this.entries = entries != null ? List.copyOf(entries) : List.of();
        this.manifestChecksum = manifestChecksum;
    }

    /**
     * Creates a sealed manifest with deterministic, unambiguous canonical checksum.
     *
     * @param expiresAt mandatory expiry instant; must be in the future for the manifest to be usable
     */
    public static BackfillApprovalManifest createSealed(
            String manifestId,
            String manifestVersion,
            Long shopId,
            Instant createdAt,
            Instant expiresAt,
            Long approvedByUserId,
            String approvalNotes,
            List<ApprovedBackfillEntry> entries) {
        List<ApprovedBackfillEntry> immutableEntries = entries != null ? List.copyOf(entries) : List.of();
        String checksum = computeChecksum(
                manifestId, manifestVersion, shopId, createdAt, expiresAt, approvedByUserId, approvalNotes, immutableEntries);
        return new BackfillApprovalManifest(
                manifestId, manifestVersion, shopId, createdAt, expiresAt, approvedByUserId, approvalNotes, immutableEntries, checksum);
    }

    /**
     * Test-only helper to create a manifest with tampered entries while preserving the original checksum.
     * Resulting manifest will fail hasValidChecksum().
     */
    public static BackfillApprovalManifest withTamperedEntriesForTest(
            BackfillApprovalManifest original,
            List<ApprovedBackfillEntry> tamperedEntries) {
        return new BackfillApprovalManifest(
                original.manifestId,
                original.manifestVersion,
                original.shopId,
                original.createdAt,
                original.expiresAt,
                original.approvedByUserId,
                original.approvalNotes,
                tamperedEntries,
                original.manifestChecksum);
    }

    /**
     * Returns true if the manifest has not yet passed its expiry instant.
     */
    public boolean isExpired() {
        return expiresAt != null && Instant.now().isAfter(expiresAt);
    }

    /**
     * Verifies that the manifest's current contents produce a checksum matching its sealed manifestChecksum.
     */
    public boolean hasValidChecksum() {
        String expected = computeChecksum(
                manifestId, manifestVersion, shopId, createdAt, expiresAt, approvedByUserId, approvalNotes, entries);
        return expected.equals(manifestChecksum);
    }

    /**
     * Exposes the canonical serialized representation of this manifest for verification and debugging.
     */
    public String toCanonicalRepresentation() {
        return buildCanonicalString(
                manifestId, manifestVersion, shopId, createdAt, expiresAt, approvedByUserId, approvalNotes, entries);
    }

    /**
     * Computes the SHA-256 digest of the canonical unambiguous serialized manifest.
     */
    private static String computeChecksum(
            String manifestId,
            String manifestVersion,
            Long shopId,
            Instant createdAt,
            Instant expiresAt,
            Long approvedByUserId,
            String approvalNotes,
            List<ApprovedBackfillEntry> entries) {

        String canonical = buildCanonicalString(
                manifestId, manifestVersion, shopId, createdAt, expiresAt, approvedByUserId, approvalNotes, entries);

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().withUpperCase().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    /**
     * Builds the deterministic, unambiguous, length-prefixed canonical representation.
     */
    private static String buildCanonicalString(
            String manifestId,
            String manifestVersion,
            Long shopId,
            Instant createdAt,
            Instant expiresAt,
            Long approvedByUserId,
            String approvalNotes,
            List<ApprovedBackfillEntry> entries) {

        StringBuilder sb = new StringBuilder();

        // 1. Serialization Version Header
        sb.append(SERIALIZATION_VERSION).append('\n');

        // 2. Manifest Header Fields (Length-Prefixed / Typed)
        encodeString(sb, manifestId);
        encodeString(sb, manifestVersion);
        encodeLong(sb, shopId);
        encodeInstant(sb, createdAt);
        encodeInstant(sb, expiresAt);
        encodeLong(sb, approvedByUserId);
        encodeString(sb, approvalNotes);

        // 3. Entries Collection
        if (entries == null) {
            sb.append("N;");
        } else {
            sb.append('L').append(entries.size()).append(':');
            for (ApprovedBackfillEntry e : entries) {
                encodeLong(sb, e.getShopId());
                encodeLong(sb, e.getOrderId());
                encodeLong(sb, e.getPaymentId());
                encodeString(sb, e.getApprovalStatus());
                encodeString(sb, e.getPreviewFingerprint());
                encodeString(sb, e.getDeterministicIdempotencyKey());
                encodeDecimal(sb, e.getApprovedAmount());
                encodeLong(sb, e.getApprovedByUserId());
                encodeInstant(sb, e.getApprovedAt());
                encodeSortedStringList(sb, e.getEvidenceReferences());

                // Approved Mapping subfields
                ProposedLedgerMapping m = e.getApprovedMapping();
                if (m == null) {
                    sb.append("N;");
                } else {
                    sb.append("M13:");
                    encodeString(sb, m.getPreviewFingerprint());
                    encodeString(sb, m.getDeterministicIdempotencyKey());
                    encodeString(sb, m.getProposedEntryType());
                    encodeDecimal(sb, m.getProposedTransactionAmount());
                    encodeString(sb, m.getProposedCurrency());
                    encodeString(sb, m.getProposedPaymentMethod());
                    encodeString(sb, m.getProposedCollectionPurpose());
                    encodeString(sb, m.getProposedGatewayProvider());
                    encodeString(sb, m.getProposedGatewayOrderId());
                    encodeString(sb, m.getProposedGatewayPaymentId());
                    encodeString(sb, m.getProposedProvenance());
                    encodeString(sb, m.getProposedReconciliationStatus());
                    encodeString(sb, m.getProjectedFinancialStatus());
                }
            }
            sb.append(';');
        }

        return sb.toString();
    }

    // ───────────────────────────────────────────────────────────────────────────
    // Unambiguous Typed / Length-Prefixed Encoders
    // ───────────────────────────────────────────────────────────────────────────

    private static void encodeString(StringBuilder sb, String value) {
        if (value == null) {
            sb.append("N;");
        } else {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            sb.append('S').append(bytes.length).append(':').append(value).append(';');
        }
    }

    private static void encodeLong(StringBuilder sb, Long value) {
        if (value == null) {
            sb.append("N;");
        } else {
            sb.append('I').append(value).append(';');
        }
    }

    private static void encodeDecimal(StringBuilder sb, BigDecimal value) {
        if (value == null) {
            sb.append("N;");
        } else {
            // Strip trailing zeros for numerical equivalence normalization, but handle ZERO cleanly
            String plain = (value.compareTo(BigDecimal.ZERO) == 0)
                    ? "0"
                    : value.stripTrailingZeros().toPlainString();
            byte[] bytes = plain.getBytes(StandardCharsets.UTF_8);
            sb.append('D').append(bytes.length).append(':').append(plain).append(';');
        }
    }

    private static void encodeInstant(StringBuilder sb, Instant value) {
        if (value == null) {
            sb.append("N;");
        } else {
            String iso = value.toString();
            sb.append('T').append(iso).append(';');
        }
    }

    private static void encodeSortedStringList(StringBuilder sb, List<String> list) {
        if (list == null) {
            sb.append("N;");
        } else if (list.isEmpty()) {
            sb.append("L0:;");
        } else {
            // Null-safe deterministic sorting: null elements sort first, followed by lexicographical order
            List<String> sorted = list.stream()
                    .sorted(java.util.Comparator.nullsFirst(String::compareTo))
                    .toList();
            sb.append('L').append(sorted.size()).append(':');
            for (String item : sorted) {
                encodeString(sb, item);
            }
            sb.append(';');
        }
    }
}
