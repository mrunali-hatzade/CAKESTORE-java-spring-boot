# CakeStore — Phase 2.10.8C — Slice 2C-1
## Legacy Payment Audit & Dry-Run Reconciliation Report (READ-ONLY)

**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Phase:** Phase 2.10.8C — Slice 2C-1  
**Mode:** STRICTLY READ-ONLY AUDIT & DRY-RUN CLASSIFICATION  
**Status:** **IMPLEMENTED & VERIFIED**

---

## 1. Executive Summary & Strict Read-Only Scope

Slice 2C-1 delivers a **strictly read-only** legacy payment classification and dry-run reconciliation capability for CakeStore retail orders. Its purpose is to inspect historical `orders` and retail `payments` records per shop, deterministically classify each order's financial evidence into 9 explicit categories, and surface actionable reconciliation metrics **without** mutating any database state.

In strict accordance with Slice 2C-1 boundaries:
- **Zero** ledger rows were created or modified (`order_payment_transactions`, `order_payment_intents`, `order_refund_requests`).
- **Zero** legacy `orders` or `payments` records were backfilled or mutated.
- **Zero** Flyway migrations or schema changes were introduced.
- **Zero** refund, price-adjustment, checkout, subscription, or frontend changes were made.

---

## 2. Pre-Implementation Inspection Findings

Inspection of the existing codebase and Flyway V60 ledger baseline established the following verified facts:

1. **`Order` Entity (`Order.java`)**:
   - Stores legacy order-level payment fields: `subtotal`, `deliveryCharge`, `totalAmount`, `paymentStatus`, `orderStatus`, `fulfillmentMethod`, `razorpayOrderId`, `paymentMethod`, `transactionId`, `paidAt`, `orderSource`, `paymentNotes`, `version`, and the V60 `financialStatus` column.
   - `Order` has **no** direct foreign key to `Payment`.

2. **`Payment` Entity & `PaymentRepository` (`PaymentRepository.java`)**:
   - `Payment` is shared between SaaS subscription billing (`subscription`, `plan` non-null) and legacy retail order payments (`subscription IS NULL AND plan IS NULL`).
   - Retail `Payment` linkage to an `Order` relies on indirect references: `providerPaymentId`, `providerOrderId`, or `failureReason = 'ORDER:' + orderNumber`.

3. **Custom Order Advance Conversion (`OwnerInteractionService.convertToOrder`)**:
   - When converting a custom cake request with `paymentMethod = "ADVANCE_PAID"`, legacy code sets `paymentStatus = "PAID"` even though only an advance (not necessarily the full `totalAmount`) was collected, and the exact advance amount is not stored in a structured numeric column on `Order`.

4. **Tenant Isolation (`ShopAccessValidator.java`)**:
   - `shopAccessValidator.validateOrderArchiveAccess(ownerId)` resolves the authenticated owner's `Shop` and enforces tenant ownership and access rules.

---

## 3. Legacy Evidence & Semantic Conflicts Discovered

| Legacy Pattern | Code / Data Evidence | Semantic Conflict with V60 Ledger |
|---|---|---|
| Status-only `PAID` | `order.paymentStatus = 'PAID'` with no matching `Payment` row | Legacy status alone is not proof of settled gateway collection. |
| Custom `ADVANCE_PAID` | `order.paymentMethod = 'ADVANCE_PAID'`, `paymentStatus = 'PAID'` | Masks partial advance as fully `PAID`; actual collected amount is unknown. |
| Cash / Manual markers | `transactionId = 'CASH_COLLECTED'` or `REFUND_ISSUED` | Sentinel strings in `transactionId` are not gateway transaction IDs and must not trigger duplicate-reference flags across orders. |
| Cancelled orders with activity | `orderStatus = 'CANCELLED'` alongside `PAID`/`REFUNDED`, `paidAt`, or `Payment` rows | Requires verifying whether funds were settled, refunded, or never captured. |
| Shared `payments` table | Retail vs subscription payments in one table | Audit queries must strictly filter `p.subscription IS NULL AND p.plan IS NULL` to avoid co-mingling SaaS billing with retail orders. |

---

## 4. Deterministic 9-Class Classification Model & Precedence Rules

`LegacyPaymentClassifier` (`com.cakeplatform.api.modules.payment.audit.LegacyPaymentClassifier`) evaluates each order purely and deterministically using the following strict precedence order:

1. **`DUPLICATE_OR_CONFLICTING_EVIDENCE`** (`confidenceLevel = "NONE"`, `requiresManualReview = true`):
   - Triggered if `duplicateTransactionIdAcrossOrders` is true (excluding sentinel strings `CASH_COLLECTED` and `REFUND_ISSUED`), more than 1 matched `COMPLETED`/`PAID` `Payment` exists, a matched `Payment.amount` differs from `Order.totalAmount`, `Order.transactionId` conflicts with `Payment.providerPaymentId` / `providerOrderId`, or `Order.paymentStatus` (`PENDING`/`FAILED`/`UNPAID`) contradicts a `COMPLETED` `Payment`.
2. **`CANCELLED_WITH_FINANCIAL_ACTIVITY`** (`confidenceLevel = "LOW"`, `requiresManualReview = true`):
   - Triggered when `orderStatus = 'CANCELLED'` and any financial evidence exists (`PAID`, `REFUNDED`, `paidAt != null`, or matched completed/refunded `Payment` records). Cancelled orders with zero financial evidence fall through to `UNPAID` (`HIGH`, `requiresManualReview = false`).
3. **`LEGACY_ADVANCE_AMBIGUOUS`** (`confidenceLevel = "LOW"`, `requiresManualReview = true`):
   - Triggered when `paymentMethod = 'ADVANCE_PAID'`. Must precede `VERIFIED_GATEWAY_PAYMENT`, `LEGACY_COD`, and `PAID_STATUS_UNVERIFIED` so partial advances are never misclassified as full settlements.
4. **`VERIFIED_GATEWAY_PAYMENT`** (`confidenceLevel = "HIGH"`, `requiresManualReview = false`):
   - Triggered when `paymentStatus` is `PAID`/`COMPLETED` and exactly 1 matched `COMPLETED`/`PAID` `Payment` exists whose `providerPaymentId` starts with `pay_` or matches `Order.transactionId` (with matching amount).
5. **`UNPAID`** (`confidenceLevel = "HIGH"`, `requiresManualReview = false`):
   - Triggered when `paymentStatus` is in `{PENDING, PAYMENT_PENDING, UNPAID, FAILED}` and no completed `Payment` is matched (including unpaid COD orders).
6. **`LEGACY_COD`** (`confidenceLevel = "MEDIUM"` if `paidAt != null`, `txId = 'CASH_COLLECTED'`, or `paymentNotes` non-blank; otherwise `"LOW"`):
   - Triggered when `paymentMethod` is in `{COD, CASH_ON_DELIVERY}` and `paymentStatus` is `PAID`/`COMPLETED`. Requires manual review when explicit cash evidence is absent.
7. **`LEGACY_MANUAL_PAYMENT`** (`confidenceLevel = "MEDIUM"` if `paidAt != null || txId != null`; otherwise `"LOW"`, `requiresManualReview = true`):
   - Triggered when `paymentMethod` is in `{CASH, MANUAL_UPI, UPI, CARD_POS, BANK_TRANSFER}` and `paymentStatus` is `PAID`/`COMPLETED`.
8. **`PAID_STATUS_UNVERIFIED`** (`confidenceLevel = "LOW"`, `requiresManualReview = true`):
   - Triggered when `paymentStatus` is `PAID`, `COMPLETED`, or `REFUNDED` without verifiable gateway `Payment` or recognized manual/COD evidence.
9. **`INSUFFICIENT_EVIDENCE`** (`confidenceLevel = "NONE"`, `requiresManualReview = true`):
   - Fallback for missing `order`/`totalAmount` or unrecognized combinations of `orderStatus`, `paymentStatus`, and `paymentMethod`.

---

## 5. Read-Only Audit Architecture & Files Created/Modified

### Modified
- [`PaymentRepository.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/PaymentRepository.java#L58-L59) — Added read-only JPQL query `findRetailPaymentsByShopId(@Param("shopId") Long shopId)` filtering `p.shop.id = :shopId AND p.subscription IS NULL AND p.plan IS NULL`.

### Created
- [`LegacyPaymentClassification.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentClassification.java) — Enum defining all 9 classification categories.
- [`LegacyOrderAuditItem.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyOrderAuditItem.java) — Immutable per-order audit DTO.
- [`LegacyPaymentAuditReport.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditReport.java) — Immutable dry-run report DTO with summary counts, per-classification counts/percentages, and pagination metadata.
- [`LegacyPaymentClassifier.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentClassifier.java) — Pure, stateless, deterministic classifier.
- [`LegacyPaymentAuditService.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditService.java) — `@Transactional(readOnly = true)` orchestration service.
- [`LegacyPaymentAuditController.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditController.java) — Owner-scoped read-only REST controller.
- [`LegacyPaymentAuditTest.java`](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/payment/audit/LegacyPaymentAuditTest.java) — Targeted JUnit 5 + Mockito unit test suite.

---

## 6. Tenant Isolation, PII Protection & Memory-Bounded Execution

- **Tenant Isolation:** `LegacyPaymentAuditController` is annotated with `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")` and passes `userDetails.getId()` to `LegacyPaymentAuditService.runDryRunAuditForOwner(...)`, which resolves and validates the shop via `shopAccessValidator.validateOrderArchiveAccess(ownerId)`. All queries are scoped strictly to `shopId`.
- **PII Protection:** `LegacyOrderAuditItem` intentionally omits customer name, email, phone number, and delivery address, exposing only order/payment identifiers, amounts, statuses, classification, confidence, and evidence summary.
- **Memory-Bounded Execution:** `LegacyPaymentAuditService` scans shop orders in bounded pages (`BATCH_SIZE = 200`) rather than loading all orders into memory at once, and caps requested response page size to `[1, 100]`.

---

## 7. API Contract

- **Endpoint:** `GET /api/owner/orders/legacy-payment-audit`
- **Authorization:** `ROLE_SHOP_OWNER` (shop resolved from authenticated principal)
- **Query Parameters:** `page` (default `0`), `size` (default `50`, clamped to `1..100`)
- **Response (`LegacyPaymentAuditReport`):**
  - `shopId`, `generatedAt`, `dryRun` (`true`), `notice` (`"DRY-RUN ONLY: Read-only audit report. No financial records or order statuses were modified."`)
  - `totalRecordsExamined`, `manualReviewCount`, `duplicateOrConflictingCount`, `cancelledWithFinancialActivityCount`, `insufficientEvidenceCount`, `alreadyInLedgerCount`
  - `countsByClassification`, `percentagesByClassification`
  - `page`, `size`, `totalElements`, `totalPages`, `items` (`List<LegacyOrderAuditItem>`)

---

## 8. Dry-Run Report Output & Classification Mapping to Future Ledger Semantics

| Classification | Confidence | Manual Review | Proposed Slice 2C-2 Ledger Mapping |
|---|---|---|---|
| `VERIFIED_GATEWAY_PAYMENT` | `HIGH` | `false` | Candidate for controlled backfill as `LEGACY_VERIFIED_GATEWAY` |
| `UNPAID` | `HIGH` | `false` | Skip backfill (no collection recorded) |
| `LEGACY_COD` (with cash evidence) | `MEDIUM` | `false` | Candidate for `LEGACY_COD_RECORDED` (subject to reconciliation policy) |
| `LEGACY_COD` (no cash evidence) | `LOW` | `true` | Hold for owner verification |
| `LEGACY_MANUAL_PAYMENT` | `MEDIUM` / `LOW` | `true` | Hold for owner confirmation before ledger entry |
| `LEGACY_ADVANCE_AMBIGUOUS` | `LOW` | `true` | Hold; owner must specify actual advance vs remaining balance |
| `PAID_STATUS_UNVERIFIED` | `LOW` | `true` | Do not mark verified; flag for owner reconciliation |
| `CANCELLED_WITH_FINANCIAL_ACTIVITY` | `LOW` | `true` | Investigate settlement/refund status before backfill |
| `DUPLICATE_OR_CONFLICTING_EVIDENCE` | `NONE` | `true` | Block auto-backfill; manual reconciliation required |
| `INSUFFICIENT_EVIDENCE` | `NONE` | `true` | Block auto-backfill; manual investigation required |

---

## 9. Safe-to-Auto-Backfill vs Manual-Review-Required Rules (Slice 2C-2 Recommendations)

- **Eligible for Automated Backfill (only after Slice 2C-2 approval):**
  - `VERIFIED_GATEWAY_PAYMENT` where `alreadyInLedger == false` (verified 1:1 against retail `Payment` with matching amount and `providerPaymentId`).
  - `UNPAID` requires **no** ledger transaction rows (skip safely).
- **Must Block Automated Backfill (`requiresManualReview == true`):**
  - `DUPLICATE_OR_CONFLICTING_EVIDENCE`, `CANCELLED_WITH_FINANCIAL_ACTIVITY`, `LEGACY_ADVANCE_AMBIGUOUS`, `PAID_STATUS_UNVERIFIED`, `LEGACY_MANUAL_PAYMENT`, `INSUFFICIENT_EVIDENCE`, and `LEGACY_COD` lacking explicit cash evidence.

---

## 10. Verification & Exact Test Execution Results

Executed `LegacyPaymentAuditTest` via Maven in `D:\PROJECTS\CAKE SAAs1\backend`:

```powershell
cd backend; mvn test "-Dtest=LegacyPaymentAuditTest" -s "C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml"
```

Observed output:
- **Compiled:** 391 main source files, 132 test source files
- **Test Class:** `com.cakeplatform.api.modules.payment.audit.LegacyPaymentAuditTest`
- **Tests run:** `6`
- **Failures:** `0`
- **Errors:** `0`
- **Skipped:** `0`
- **Result:** `BUILD SUCCESS`

---

## 11. Explicit Non-Actions & Scope Compliance Confirmation

Confirmed **NOT** performed in Slice 2C-1:
- No ledger backfill executed
- No `Order`, `Payment`, or V60 ledger rows inserted, updated, or deleted
- No Flyway migrations created or modified
- No refund, price-adjustment, checkout, or subscription endpoints added/modified
- No frontend files created or modified
- No production/Supabase database accessed
- No `git commit` or `git push` executed

---

## 12. Next Phase Readiness Gate (Slice 2C-2)

Slice 2C-1 is complete and verified. Before initiating **Slice 2C-2 (Controlled Legacy Backfill)**:
1. Run `GET /api/owner/orders/legacy-payment-audit` in staging/target environments to inspect actual shop distributions across the 9 classifications.
2. Confirm owner-review workflow for `LEGACY_ADVANCE_AMBIGUOUS`, `PAID_STATUS_UNVERIFIED`, and `DUPLICATE_OR_CONFLICTING_EVIDENCE`.
3. Define idempotent backfill rules gated on `alreadyInLedger == false` and `VERIFIED_GATEWAY_PAYMENT` / approved `LEGACY_COD` policies.
