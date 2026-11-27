# CakeStore — Phase 2.10.8I — Slice 2C-4.4
## Manifest Canonicalization & Checksum Integrity Remediation Report

**Date:** 2026-11-27  
**Branch:** `development`  
**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Phase:** 2.10.8I — Slice 2C-4.4 Remediation  
**Status:** REMEDIATION & VERIFICATION COMPLETE  

---

## Executive Summary

Phase 2.10.8I (Slice 2C-4.4) remediated the three confirmed manifest checksum serialization vulnerabilities identified during the Slice 2C-4.3 adversarial safety verification:
- **V-2 (Header and Field Boundary Ambiguity):** Replaced delimiter-based concatenation (`|`, `:`) with a typed, length-prefixed canonical format (`CANONICAL_V1`). Delimiter collisions and boundary-shifting attacks are mathematically impossible.
- **V-3 (Evidence Reference Collection Ambiguity):** Replaced unescaped comma joining (`sortedJoined`) with explicit length-prefixed collection encoding (`L<count>:[elements...];`). Commas within individual reference strings can no longer collide or shift collection boundaries.
- **V-4 (Null and Literal Value Ambiguity):** Replaced `String.valueOf(null)` with distinct type markers: `N;` for null, `S0:;` for empty string, `S4:null;` for the literal string `"null"`, and `L0:;` for empty collections.
- **Datasource Allowlist Residual Hardening:** Hardened `BackfillExecutionGate.isDatasourceSafeForExecution()` to reject userinfo credential spoofing (e.g. `localhost:password@evil.com`), multi-host connections, and malformed non-numeric ports.

**Strict Safety Adherence:**
- **Zero actual historical backfill executed:** Execution remains operationally disabled.
- **Zero production or remote database access:** Testing executed exclusively against isolated disposable Testcontainers PostgreSQL (`postgres:16-alpine`).
- **Zero operational endpoints introduced:** No REST controllers, schedulers, or automated workers exist.
- **Zero deployment, commit, or push:** All modifications remain local on branch `development`.

---

## 1. Actual Source Files Inspected

Prior to implementation, the following codebase components were inspected:
1. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillApprovalManifest.java`
2. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionService.java`
3. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillExecutionGate.java`
4. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillRecordProcessor.java`
5. `backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentLedgerService.java`
6. `backend/src/main/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillAuditPersistenceService.java`
7. `backend/src/main/resources/db/migration/V60__retail_payment_ledger_foundation.sql`
8. `backend/src/main/resources/db/migration/V61__backfill_execution_audit_foundation.sql`
9. `backend/src/main/resources/db/migration/V62__backfill_audit_composite_payment_fk.sql`
10. `backend/src/test/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillManifestIntegrityTest.java`
11. `backend/src/test/java/com/cakeplatform/api/modules/payment/audit/backfill/BackfillAdversarialVerificationTest.java`

---

## 2. Vulnerabilities Remediated

| Vulnerability | Root Cause | Remediated Architecture | Test Proof |
|---|---|---|---|
| **V-2: Field Boundary Ambiguity** | Delimiter concatenation (`\|` in headers, `:` in entries) allowed token boundary shifting (e.g., `id="MAN", ver="1\|0"` vs `id="MAN\|1", ver="0"` produced identical `MAN\|1\|0`). | Typed length-prefixed tokens (`S<len>:<utf8_bytes>;`). Token length dictates exact byte read length; delimiters inside strings cannot alter token boundaries. | `BackfillAdversarialVerificationTest.v2_headerBoundaryShifting_producesDistinctChecksums`, `v2_entryFieldBoundaryShifting_producesDistinctChecksums` |
| **V-3: Evidence Reference Separator Collision** | `evidenceReferences` joined with unescaped commas (e.g., `["REF-A,REF-B", "REF-C"]` and `["REF-A", "REF-B,REF-C"]` both yielded `"REF-A,REF-B,REF-C"`). | Explicit collection framing (`L<count>:[S<len>:ref;...];`). Preserves exact element count and individual element byte lengths. Elements normalized by sorting. | `BackfillAdversarialVerificationTest.v3_evidenceReferenceSeparatorCollision_producesDistinctChecksums`, `v3_evidenceReferences_normalizedDeterministically` |
| **V-4: Null vs. Literal Ambiguity** | `String.valueOf(null)` produced `"null"`, collapsing `null` and literal `"null"`. Empty string `""` collapsed with missing values. | Distinct type-tagged sentinels: `N;` for null, `S0:;` for empty string, `S4:null;` for literal `"null"`, `L0:;` for empty list, `N;` for absent list. | `BackfillAdversarialVerificationTest.v4_nullVsLiteralNull_producesDistinctChecksums`, `v4_emptyStringVsNull_producesDistinctChecksums`, `v4_emptyCollectionVsNullCollection_producesDistinctChecksums` |

---

## 3. Canonical Serialization Architecture & Rationale

### Evaluation of Approaches:
- **Approach A (RFC 8785 Canonical JSON):**
  - *Pros:* Standardized JSON canonicalization specification.
  - *Cons:* Standard JDK and Spring Boot Jackson do not implement RFC 8785 out of the box. Full RFC 8785 compliance requires third-party libraries (e.g. `org.erfa:json-canonicalizer`), introducing external dependency, network dependency, and build classpath complexity.
- **Approach B (Deterministic Typed Length-Prefixed Serialization — SELECTED):**
  - *Pros:* Fully self-contained in standard Java (JDK 17) with zero external library dependencies. Implements proven Type-Length-Value (TLV) / Netstring principles. Provably eliminates all delimiter collisions by prefixing every variable-length token with its UTF-8 byte length. Preserves explicit data types and distinct null sentinels. Extremely high performance and 100% deterministic.
  - *Cons:* Bespoke format specific to CakeStore's backfill manifest domain.

**Selection:** Approach B was selected for its cryptographic precision, zero-dependency guarantee, and complete structural unambiguity.

---

## 4. Serialization & Version Architecture (`CANONICAL_V1`)

The canonical representation begins with the format version tag:
```
CANONICAL_V1\n
```

### Type Encodings:
1. **Null Sentinel:** `N;`
2. **String:** `S<byte_length>:<utf8_bytes>;`
   - Example `""`: `S0:;`
   - Example `"null"`: `S4:null;`
   - Example `"MAN-1"`: `S5:MAN-1;`
   - Example `"A|B:C"`: `S5:A|B:C;`
3. **Long / Integer:** `I<numeric_value>;` (e.g., `I10;`)
4. **BigDecimal (Money):** `D<byte_length>:<plain_string>;`
   - Normalized using trailing-zero reduction (`stripTrailingZeros().toPlainString()` or `"0"` for zero).
   - `new BigDecimal("1200.00")` and `new BigDecimal("1200")` both normalize to `D4:1200;`.
5. **Instant (Timestamps):** `T<iso8601_utc_string>;` (e.g., `T2026-01-01T00:00:00Z;`)
6. **List of Strings:** `L<count>:[S<len>:item;...];`
   - Sorted alphabetically for determinism.
   - Example `["REF-A", "REF-B"]`: `L2:S5:REF-A;S5:REF-B;;`
7. **Nested Object (ProposedLedgerMapping):** `M13:[field_1]...[field_13];`
   - Exactly 13 length-prefixed / typed subfields.

### Manifest Framing:
```
CANONICAL_V1\n
[manifestId]
[manifestVersion]
[shopId]
[createdAt]
[expiresAt]
[approvedByUserId]
[approvalNotes]
L<entries_count>:[entry_1][entry_2]...;
```

Each entry encodes all 10 entry-level fields followed by `M13:[mapping_subfields]` or `N;`.

---

## 5. Checksum Lifecycle & Compatibility

1. **Sealing:** `BackfillApprovalManifest.createSealed(...)` computes the SHA-256 digest over `toCanonicalRepresentation().getBytes(StandardCharsets.UTF_8)` and sets the immutable `manifestChecksum`.
2. **Validation:** `hasValidChecksum()` recalculates the canonical representation from current manifest fields and compares with `manifestChecksum`.
3. **Immutability:** Modifying any manifest field, approver ID, timestamp, expiry, entry field, amount, mapping field, or evidence reference alters the canonical representation and invalidates `hasValidChecksum()`.
4. **Persisted Audit Compatibility:** In `backfill_execution_batches`, `manifest_checksum` is stored as a `VARCHAR(128)` column holding the 64-character SHA-256 hex string. Because no production backfills were ever executed, zero historical migration is required. Disposable test databases apply V60–V62 migrations cleanly.

---

## 6. Datasource Gate Residual Verification

`BackfillExecutionGate.isDatasourceSafeForExecution()` was strengthened to prevent URL authority bypasses:

```java
// 1. PostgreSQL single-host localhost or 127.0.0.1
if (lower.startsWith("jdbc:postgresql://")) {
    int schemeLen = "jdbc:postgresql://".length();
    int pathStart = lower.indexOf('/', schemeLen);
    int queryStart = lower.indexOf('?', schemeLen);
    int authorityEnd = pathStart != -1 ? pathStart : (queryStart != -1 ? queryStart : lower.length());
    String authority = lower.substring(schemeLen, authorityEnd);

    // Reject userinfo to prevent credential-spoofing (e.g. localhost:pass@remote:5432)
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
```

### Residual Checks Verified:
- Multi-host URLs rejected: `jdbc:postgresql://localhost:5432,remote:5432/db` $\rightarrow$ `false`
- Userinfo authority spoofing rejected: `jdbc:postgresql://localhost:pass@evil.com:5432/db` $\rightarrow$ `false`
- Malformed non-numeric ports rejected: `jdbc:postgresql://localhost:abc/db` $\rightarrow$ `false`
- Query parameters permitted safely on valid local URLs: `jdbc:postgresql://localhost:5432/db?sslmode=disable` $\rightarrow$ `true`
- Testcontainers & H2 memory permitted: `jdbc:tc:postgresql:16-alpine:///db`, `jdbc:h2:mem:testdb` $\rightarrow$ `true`

---

## 7. Adversarial Test Matrix

The following test suites verify the complete safety boundary:

### 1. `BackfillAdversarialVerificationTest` (13 tests)
- `v2_headerBoundaryShifting_producesDistinctChecksums`: Proves boundary-shifting header strings produce distinct checksums.
- `v2_entryFieldBoundaryShifting_producesDistinctChecksums`: Proves entry field boundary shifting produces distinct checksums.
- `v3_evidenceReferenceSeparatorCollision_producesDistinctChecksums`: Proves references containing commas produce distinct checksums.
- `v3_evidenceReferences_normalizedDeterministically`: Proves sorting normalizes approval entry order.
- `v4_nullVsLiteralNull_producesDistinctChecksums`: Proves `null` and literal `"null"` produce distinct checksums.
- `v4_emptyStringVsNull_producesDistinctChecksums`: Proves empty string `""` and `null` produce distinct checksums.
- `v4_emptyCollectionVsNullCollection_producesDistinctChecksums`: Proves empty list `[]` and `null` produce distinct checksums.
- `canonical_hasVersionHeader`: Proves canonical string starts with `CANONICAL_V1\n`.
- `decimal_normalization_consistent`: Proves `1200` and `1200.00` normalize consistently to `D4:1200;`.
- `residualGate_multiHostRejected`: Verifies multi-host PostgreSQL JDBC URLs are rejected.
- `residualGate_userinfoSpoofingRejected`: Verifies userinfo authority spoofing is rejected.
- `residualGate_malformedPortRejected`: Verifies non-numeric ports are rejected.
- `residualGate_allowedWithQueryParams`: Verifies safe single-host URLs with query options are accepted.

### 2. `BackfillManifestIntegrityTest` (17 tests)
- Baseline checksum validity.
- Tampering detection for: amount, approval status, shop ID, order ID, payment ID, approver user ID, approval timestamp, evidence references, mapping subfields (fingerprint, amount, gateway payment ID, provenance), expiry timestamp, entry reordering, and entry addition.

### 3. PostgreSQL Integration Suites (10 tests)
- `BackfillExecutionPostgresIntegrationTest` (6 tests): V60/V61/V62 triggers, composite payment FK, rollback audit, dry-run vs controlled execution, concurrency serialization, idempotency.
- `RetailPaymentLedgerPostgresIntegrationTest` (3 tests): Ledger collection creation and balance projections.
- `LegacyPaymentAuditReadOnlyPostgresIntegrationTest` (1 test): Read-only legacy payment classification audit.

---

## 8. Test Execution Results

All 60 tests across the 8 test suites passed with **0 failures, 0 errors, and 0 skipped**:

```
===============================================================================
TEST EXECUTION SUMMARY — SLICE 2C-4.4
===============================================================================
1. BackfillAdversarialVerificationTest:                 13 run,  0 failed,  0 skipped
2. BackfillManifestIntegrityTest:                      17 run,  0 failed,  0 skipped
3. BackfillExecutionSafeguardTest:                      6 run,  0 failed,  0 skipped
4. BackfillPreviewTest:                                 5 run,  0 failed,  0 skipped
5. LegacyPaymentAuditTest:                              9 run,  0 failed,  0 skipped
6. LegacyPaymentAuditReadOnlyPostgresIntegrationTest:   1 run,  0 failed,  0 skipped
7. BackfillExecutionPostgresIntegrationTest:            6 run,  0 failed,  0 skipped
8. RetailPaymentLedgerPostgresIntegrationTest:          3 run,  0 failed,  0 skipped
-------------------------------------------------------------------------------
TOTAL TESTS RUN:                                       60
FAILURES:                                               0
ERRORS:                                                 0
SKIPPED:                                                0
BUILD RESULT:                                          BUILD SUCCESS
FLYWAY MIGRATIONS APPLIED:                             V1 through V62
===============================================================================
```

---

## 9. Remaining Risks & Architectural Boundaries

1. **Localhost Isolation Assumption:** The datasource allowlist permits `localhost` and `127.0.0.1`. While external domains and multi-host failover are blocked, `localhost` itself is assumed to be an isolated test database (enforced by `isolated-test-mode=true` and `"test"` profile requirement). If a developer points `spring.datasource.url` to a local production replica running on port 5432, the gate relies on the profile exclusion (`!prod`, `!staging`, etc.).
2. **Internal Cryptographic Scope:** Checksums are computed using SHA-256 over canonical text. They provide tamper-detection within the Spring backend application boundary. Digital signature asymmetric keys (e.g. RSA or Ed25519) should be introduced if manifests are ever authored outside the backend.

---

## 10. Strict Safety Statement

- [x] **Zero actual historical backfill executed.**
- [x] **Zero operational execution enabled.**
- [x] **Zero operational HTTP endpoints created.**
- [x] **Zero production, Supabase, or Azure databases accessed.**
- [x] **Zero deployment, commit, or push executed.**

### Stop Condition Satisfied

Phase 2.10.8I (Slice 2C-4.4) is complete. Work has stopped. Standing by for independent architectural review before any future phase.
