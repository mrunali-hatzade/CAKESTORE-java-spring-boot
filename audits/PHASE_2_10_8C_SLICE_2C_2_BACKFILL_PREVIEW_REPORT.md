# CakeStore — Phase 2.10.8C — Slice 2C-2
## Backfill Eligibility Engine & Dry-Run Preview Report

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Phase:** Phase 2.10.8C — Slice 2C-2  
**Mode:** STRICTLY READ-ONLY ELIGIBILITY & PREVIEW  
**Status:** **IMPLEMENTED & VERIFIED**

---

## 1. Files Changed

### Modified
- [`OrderPaymentTransactionRepository.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/ledger/OrderPaymentTransactionRepository.java#L17-L19) — Added bounded batch query `findByOrderIdInAndShopIdOrderByEffectiveAtAscIdAsc(List<Long> orderIds, Long shopId)` to eliminate per-order N+1 ledger lookups.
- [`LegacyPaymentAuditService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditService.java) — Extracted shared package-private `ShopAuditIndex`, `buildShopAuditIndex(...)`, `loadLedgerTransactionsByOrder(...)`, `matchPaymentsForOrder(...)`, and `hasCollisionOrDuplicate(...)` so Slice 2C-2 reuses Slice 2C-1 matching and collision detection without duplication.
- [`LegacyPaymentAuditController.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditController.java#L34-L40) — Added `GET /api/owner/orders/backfill-preview`.
- [`LegacyPaymentAuditReadOnlyPostgresIntegrationTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditReadOnlyPostgresIntegrationTest.java) — Expanded to test `getBackfillPreview` against PostgreSQL 16 + Flyway V60 for eligibility, determinism, tenant isolation, subscription exclusion, and zero DB writes.

### Created
- [`BackfillEligibilityOutcome.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/BackfillEligibilityOutcome.java) — 5 evaluation outcome states (`ELIGIBLE_FOR_PREVIEW`, `ALREADY_IN_LEDGER`, `REQUIRES_MANUAL_REVIEW`, `INELIGIBLE`, `CONFLICTING_EVIDENCE`).
- [`ProposedLedgerMapping.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/ProposedLedgerMapping.java) — Deterministic proposed V60 mapping DTO with `PRV-` SHA-256 fingerprint and `backfill:v1:...` idempotency key.
- [`BackfillPreviewItem.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/BackfillPreviewItem.java) — Per-order preview DTO (no customer PII).
- [`BackfillPreviewReport.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/BackfillPreviewReport.java) — Shop-scoped preview report DTO with summary counts, invalidation conditions, and pagination metadata.
- [`BackfillEligibilityEvaluator.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/BackfillEligibilityEvaluator.java) — Pure, stateless, deterministic eligibility engine.
- [`BackfillPreviewService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/BackfillPreviewService.java) — `@Transactional(readOnly = true)` bounded preview orchestration service.
- [`BackfillPreviewTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/BackfillPreviewTest.java) — Unit test suite (5 tests) covering all eligibility rules, exclusions, determinism, pagination, and zero writes.

---

## 2. Architecture & Implementation Summary

Slice 2C-2 builds directly on Slice 2C-1 and Slice 2B without duplicating matching or classification logic:
1. `LegacyPaymentAuditService.buildShopAuditIndex(shopId)` loads only retail `Payment` rows for the shop (`subscription IS NULL AND plan IS NULL`), scans shop orders in `BATCH_SIZE = 200` pages, and builds collision/duplicate maps (`txIdCounts`, `rzpOrderIdCounts`, `paymentMatchCounts`).
2. `BackfillPreviewService` scans shop orders in `BATCH_SIZE = 200` pages, batch-loads existing V60 `OrderPaymentTransaction` rows per page via `findByOrderIdInAndShopIdOrderByEffectiveAtAscIdAsc`, runs `LegacyPaymentClassifier.classify(...)`, and passes the result to `BackfillEligibilityEvaluator.evaluate(...)`.
3. `BackfillEligibilityEvaluator` produces a deterministic `BackfillPreviewItem` clearly separating `evidenceStatus` (`VERIFIED_HISTORICAL`, `UNVERIFIED_OR_AMBIGUOUS`, `CONFLICTING`, `NO_COLLECTION_EVIDENCE`, `ALREADY_RECORDED`) from `ProposedLedgerMapping` (populated **only** when `eligibilityOutcome == ELIGIBLE_FOR_PREVIEW`).

---

## 3. Eligibility Rules Implemented

| Slice 2C-1 / Ledger State | Eligibility Outcome | Reason Code | Auto-Proposal (`ProposedLedgerMapping`) |
|---|---|---|---|
| Existing V60 `order_payment_transactions` row(s) | `ALREADY_IN_LEDGER` | `ALREADY_IN_LEDGER` | `null` (never duplicate) |
| `DUPLICATE_OR_CONFLICTING_EVIDENCE` | `CONFLICTING_EVIDENCE` | `CONFLICT_OR_DUPLICATE` | `null` (`requiresManualReview = true`) |
| `UNPAID` | `INELIGIBLE` | `UNPAID_NO_COLLECTION` | `null` |
| `VERIFIED_GATEWAY_PAYMENT` (`HIGH` confidence, direct gateway linkage, `refundedPayments.isEmpty()`, exact positive amount match) | `ELIGIBLE_FOR_PREVIEW` | `VERIFIED_DIRECT_GATEWAY` | Populated (`requiresOwnerApproval = true`, `requiresManualReview = false`) |
| `VERIFIED_GATEWAY_PAYMENT` (`MEDIUM` confidence / indirect `ORDER:`-note linkage) | `REQUIRES_MANUAL_REVIEW` | `INDIRECT_LINKAGE_REQUIRES_REVIEW` | `null` |
| `LEGACY_COD` (with or without `paidAt`/`paymentNotes`/`CASH_COLLECTED`) | `REQUIRES_MANUAL_REVIEW` | `COD_REQUIRES_VERIFICATION` | `null` |
| `LEGACY_MANUAL_PAYMENT` | `REQUIRES_MANUAL_REVIEW` | `MANUAL_PAYMENT_UNVERIFIED` | `null` |
| `LEGACY_ADVANCE_AMBIGUOUS` | `REQUIRES_MANUAL_REVIEW` | `ADVANCE_AMOUNT_AMBIGUOUS` | `null` |
| `CANCELLED_WITH_FINANCIAL_ACTIVITY` | `REQUIRES_MANUAL_REVIEW` | `CANCELLED_ORDER_HOLD` | `null` |
| `PAID_STATUS_UNVERIFIED` | `REQUIRES_MANUAL_REVIEW` | `PAID_STATUS_UNVERIFIED` | `null` |
| `INSUFFICIENT_EVIDENCE` | `REQUIRES_MANUAL_REVIEW` | `INSUFFICIENT_EVIDENCE` | `null` |

---

## 4. Mapping Rules & Assumptions

For `ELIGIBLE_FOR_PREVIEW` orders, `ProposedLedgerMapping` conforms strictly to V60 PostgreSQL `CHECK` constraints:
- `proposedEntryType`: `"COLLECTION"`
- `proposedTransactionAmount`: exact `Payment.amount` (verified equal to `Order.totalAmount` and `> 0`)
- `proposedPaymentMethod`: `"ONLINE_GATEWAY"`
- `proposedCollectionPurpose`: `"FULL_OR_BALANCE"`
- `proposedGatewayProvider`: normalized `Payment.provider` (e.g., `"RAZORPAY"`)
- `proposedGatewayOrderId`: `Payment.providerOrderId`
- `proposedGatewayPaymentId`: `Payment.providerPaymentId`
- `proposedProvenance`: `"LEGACY_VERIFIED_GATEWAY"`
- `proposedReconciliationStatus`: `"MATCHED"`
- `projectedFinancialStatus`: `"SETTLED"`
- `previewFingerprint`: deterministic `"PRV-" + sha256HexPrefix(..., 16)` (never a random UUID)
- `deterministicIdempotencyKey`: `"backfill:v1:shop:<shopId>:order:<orderId>:pay:<paymentId>"`

**Preview Invalidation Conditions:** Any subsequent change to an order's `totalAmount`, `orderStatus`, `paymentStatus`, `paymentMethod`, `transactionId`, `razorpayOrderId`, retail `payments` rows, `order_payment_transactions`, or `order_price_adjustments` invalidates a previously generated preview.

---

## 5. Preview API Details

- **Endpoint:** `GET /api/owner/orders/backfill-preview`
- **Query Params:** `page` (default `0`, clamped `>= 0`), `size` (default `50`, clamped `1..100`)
- **Response:** `BackfillPreviewReport` (`dryRun = true`, `readOnly = true`, `invalidationConditions`, summary counts, `countsByOutcome`, pagination metadata, and `List<BackfillPreviewItem>`).

---

## 6. Security & Tenant Isolation

- Protected by `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")` on `LegacyPaymentAuditController`.
- Authenticated owner ID is resolved to a single `Shop` via `shopAccessValidator.validateOrderArchiveAccess(ownerId)`.
- All order, retail payment, and ledger queries are scoped to `shopId`.
- `BackfillEligibilityEvaluator` and `LegacyPaymentClassifier` both defensively filter out any `Payment` with `subscription != null`, `plan != null`, or mismatched `shop.id`.
- Customer PII (name, email, phone, delivery address) is excluded from `BackfillPreviewItem`.

---

## 7. Test Results (Actual Execution Output)

Executed in `D:\PROJECTS\CAKE SAAs1\backend`:

```powershell
$env:DOCKER_HOST="npipe:////./pipe/dockerDesktopLinuxEngine"; cd backend; mvn test "-Dtest=LegacyPaymentAuditTest,BackfillPreviewTest,LegacyPaymentAuditReadOnlyPostgresIntegrationTest" -DargLine="-Dapi.version=1.44" -s "C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml"
```

- `BackfillPreviewTest`: **Tests run: 5, Failures: 0, Errors: 0, Skipped: 0**
- `LegacyPaymentAuditReadOnlyPostgresIntegrationTest`: **Tests run: 1, Failures: 0, Errors: 0, Skipped: 0**
- `LegacyPaymentAuditTest`: **Tests run: 9, Failures: 0, Errors: 0, Skipped: 0**
- **Aggregate:** **Tests run: 15, Failures: 0, Errors: 0, Skipped: 0** — **`BUILD SUCCESS`**

---

## 8. Read-Only Integrity Verification

In `LegacyPaymentAuditReadOnlyPostgresIntegrationTest` against real PostgreSQL 16 + Flyway V60:
- Executed both `getLegacyPaymentDryRunAudit` and `getBackfillPreview` (twice) in sequence.
- Verified deterministic identical output (`preview1.getItems().equals(preview2.getItems())`).
- Verified `orders`, `payments`, `order_payment_transactions`, `order_payment_intents`, `order_refund_requests`, and `order_price_adjustments` row counts and `orders` financial/payment status snapshots were **100% identical** before and after execution.

---

## 9. Known Limitations

- `buildShopAuditIndex(shopId)` loads all retail `Payment` rows for the requested `shopId` into memory while scanning `orders` in `BATCH_SIZE = 200` pages; this is shop-scoped (never cross-shop), but very high-volume single shops could still allocate memory proportional to their retail `payments` count.
- `BackfillPreviewService` evaluates all shop orders to compute accurate shop-wide summary counts before returning the requested page.

---

## 10. Ambiguities Requiring Business Decisions (Before Slice 2C-3)

1. **`LEGACY_COD` Policy:** Confirm whether owners must explicitly attest cash receipt in UI/CSV before any `LEGACY_COD_RECORDED` entry is written in Slice 2C-3.
2. **`LEGACY_ADVANCE_AMBIGUOUS` Policy:** Define how owners supply the exact historical advance amount (e.g., manual review form) since legacy `Order` does not store it separately.
3. **`CANCELLED_WITH_FINANCIAL_ACTIVITY` & Historical Refunds:** Define whether legacy `REFUNDED` orders require separate gateway refund reconciliation before creating `COLLECTION` + `REFUND` ledger pairs.
4. **Indirect `ORDER:`-Note Linkage:** Confirm whether `MEDIUM`-confidence gateway payments linked only via `failureReason = 'ORDER:' + orderNumber` can be promoted after owner review.

---

## 11–13. Explicit Confirmations

- **No ledger backfill executed:** Confirmed — zero `order_payment_transactions`, `order_payment_intents`, `order_refund_requests`, `order_payment_reconciliations`, `order_price_adjustments`, `orders`, or `payments` rows were inserted or modified.
- **No production database accessed:** Confirmed — only Mockito unit tests and an isolated disposable Testcontainers `postgres:16-alpine` container were used.
- **No deployment, commit, or push occurred:** Confirmed — no `git commit`, `git push`, or deployment commands were executed.
