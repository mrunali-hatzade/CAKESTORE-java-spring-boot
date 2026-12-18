# CakeStore — M2 Stabilization & Remediation Plan (READ-ONLY)

**Date:** 17 December 2026  
**Branch:** `development`  
**Status:** Planning Only — No source code, migrations, database records, environment variables, or Git state were modified.

---

## 1. Executive Summary

This plan defines a safe, phased remediation strategy for the defects, build failures, uncommitted working-tree anomalies, financial ledger inconsistencies, and security/subscription gaps identified in [CAKESTORE_COMPREHENSIVE_PROJECT_STATUS_AUDIT.md](file:///d:/PROJECTS/CAKE%20SAAs1/CAKESTORE_COMPREHENSIVE_PROJECT_STATUS_AUDIT.md).

**Key Conclusions:**
1. **M2 cannot be considered stable or ready for M3** until `frontend_v2` passes `npx tsc --noEmit` and `npm run build`, the 4 undocumented working-tree changes are resolved, and critical financial/security guards in `SalesLedgerService` and `OwnerPosController`/`OwnerSalesLedgerController`/`OwnerRefundController` are fixed.
2. **All major audit findings were independently confirmed** against the source code, with exact line-level evidence.
3. **The Maven blocker (`Access is denied: C:\Users\HP\.m2\settings.xml`)** is a sandbox filesystem boundary issue, not a source-code defect.
4. **Remediation is organized into 6 independent stages (Stages A–F)**, with clear separation between **M2-blocking fixes (Stages A–D + F)** and **M3-scoped dashboard unification (Stage E)**.

---

## 2. Audit Findings Independently Confirmed

- **Frontend TypeScript / Next.js Build Failure:** Confirmed via `npx tsc --noEmit` in `frontend_v2`:
  - `app/dashboard/owner/layout.tsx` exports `OwnerAuthGuard` (named export disallowed in Next.js App Router layouts, failing `.next/types/app/dashboard/owner/layout.ts:8`).
  - `__tests__/components/owner/OwnerPos.spec.tsx` lines `120–121` and `156–157` fail with `TS2339` (`entryMode`, `collections`, `items` on `never`) because `let capturedBody: Record<string, unknown> | null = null;` is narrowed to `null` across async `vi.fn()` callbacks.
- **Financial & SalesLedger Defects:** Confirmed in `SalesLedgerService.java`:
  - `reconcileOrder` (`:44–107`) uses `order.getSubtotal()` (`:63`), ignores `OrderPriceAdjustment`, and ignores `CORRECTION_REVERSAL` (`:84–102`).
  - `recomputeProjections` (`:220–249`) excludes `deliveryCharge` from `netRevenue` (`:235–238`) and excludes `totalRefunds` from `expectedSettlementAmount` (`:240–244`).
  - `createManualPosSale` (`:301`) lacks `taxAmount >= 0` validation.
  - `voidManualPosSale` (`:478–508`), `recordManualRefund` (`:510–551`), and `correctManualPosSale` (`:553–593`) all lack `sourceOrder == null` guards.
  - `voidManualPosSale` checks `VOIDED`/`CANCELLED` (`:485–487`) *before* `idempotencyKey` (`:489–490`), breaking idempotent retries.
  - `recordManualRefund` (`:522–525`) and `correctManualPosSale` (`:566–569`) query `findByShopIdAndIdempotencyKey` without checking `salesEntryId`.
  - `correctManualPosSale` allows reducing `grossAmount` below `collectedAmount` and mutating `VOIDED`/`CANCELLED` entries (`:571–592`).
- **Security & Subscription Gaps:** Confirmed in:
  - `OwnerPosController.java` (all 8 endpoints) & `OwnerSalesLedgerController.java` (all 7 endpoints) call `validateDashboardAccess` instead of `getValidShopForOwner`.
  - `OwnerRefundController.java` (all 8 endpoints) calls `getShopByOwnerId`, skipping `SUSPENDED` checks.
  - `SubscriptionService.processSuccessfulPayment` (`:130–138`) creates new `ACTIVE` rows without expiring prior `ACTIVE` rows; `OwnerDashboardService.getDashboardStats` (`:109–114`) reads `findByShopId(shopId).get(0)`.
  - `WebhookController.java` calls `webhookEventRepository.saveAndFlush` inside `@Transactional` (`:155–163`), skips amount check when `amountObj == null` (`:364–365`), and `savePaymentRecordIdempotent` (`:582–603`) overwrites `payment.setShop(order.getShop())` without verifying prior shop ownership.

---

## 3. Findings Not Reproducible or Requiring Further Evidence

- **Backend Full Test Suite & `mvn test-compile`:** Could not be executed inside the sandbox due to `Access is denied` on `C:\Users\HP\.m2\settings.xml`. Requires execution in CI or an unsandboxed/custom-settings Maven run.
- **Playwright E2E Suite (22 specs) & Legacy Node Tests (`npm test`, 39 `.test.mjs` files):** Not executed in this read-only audit; required in Stage F.
- **Manual POS UI Runtime States:** Code inspection of `app/dashboard/owner/pos/page.tsx` and `components/owner/pos/` shows Vitest (`OwnerPos.spec.tsx`) passes 4/4 tests, but live browser viewport walkthroughs (`1440×900`, `768×1024`, `390×844`) remain unverified.

---

## 4. Working-Tree Modification Analysis

| File | What Changed | Belongs to M2? | Risks of Keeping / Reverting | Recommended Action |
|---|---|---|---|---|
| `advancement/CAKESTORE_PROGRESS.md` | Updated with M1/M2 progress | Yes | Keeping: none. Reverting: loses progress log. | **Keep** (update after Stage F). |
| `SalesEntry.java`, `SalesEntryRepository.java`, `SalesLedgerService.java` | M2 Manual POS domain, queries, and service logic (`+377` lines) | Yes | Keeping: needs Stage C fixes. Reverting: destroys M2 backend. | **Keep & harden in Stage C.** |
| `frontend_v2/app/dashboard/owner/layout.tsx` | Added `Manual POS` nav item (`+1` line) **AND** redesigned `isDashboardLocked` overlay (`fixed inset-0 ...`) | **Partial** (nav = M2; overlay = out-of-scope) | Keeping: overlay needs visual QA; `OwnerAuthGuard` export breaks `tsc`. Reverting: loses POS nav. | **Keep POS nav; move `OwnerAuthGuard` out; confirm overlay with owner.** |
| `backend/src/main/java/com/cakeplatform/api/modules/auth/service/AuthService.java` | Replaced `"Invalid user credentials"` with `"Account not registered..."` and `"Incorrect password..."` | **No** | Keeping: **introduces user/account enumeration** and may break `RegistrationIdentityIntegrityTest` (`@DisplayName("16. Unknown identifier throws invalid user credentials")`). Reverting: restores secure generic error. | **Revert** (or get explicit security sign-off). |
| `backend/src/main/java/com/cakeplatform/api/modules/order/service/OrderService.java` | Deleted body of `monitorPendingPaymentOrders` (`// Pending payment monitoring log removed per user request`) | **No** | Keeping: removes operational observability for stale `PAYMENT_PENDING` orders. Reverting: restores logging. | **Confirm with owner** (keep if intentional, else restore). |
| `frontend_v2/app/login/page.tsx` | Added `title="Unable to Sign In"` to `<ErrorState>` | **No** | Keeping: harmless UI polish. Reverting: trivial. | **Keep.** |

All untracked M2 files (`V65__manual_pos_domain_foundation.sql`, `OwnerPosController.java`, `SalesEntryCollection.java`, `SalesEntryItem.java`, `ManualPosCommands.java`, `ManualPosDtos.java`, `ManualPosPersistenceTest.java`, `ManualPosServiceIntegrationTest.java`, `OwnerPosControllerTest.java`, `frontend_v2/app/dashboard/owner/pos/`, `frontend_v2/components/owner/pos/`, `frontend_v2/lib/api/pos.ts`, `frontend_v2/types/pos.ts`, `frontend_v2/__tests__/components/owner/OwnerPos.spec.tsx`) belong to M2 and should be **kept and committed** after Stages A–D & F.

---

## 5. Frontend Remediation Plan

1. **Fix `OwnerAuthGuard` Export (`frontend_v2/app/dashboard/owner/layout.tsx`):**
   - Move `OwnerAuthGuard` to `frontend_v2/components/auth/OwnerAuthGuard.tsx` (or `components/owner/OwnerAuthGuard.tsx`), import it in `app/dashboard/owner/layout.tsx`, and update `__tests__/unit/guards/routeGuards.spec.tsx` to import from the new component path.
   - Preserves Next.js App Router layout export rules and keeps Owner Dashboard auth/subscription lock intact.
2. **Fix `OwnerPos.spec.tsx` TypeScript Errors (`frontend_v2/__tests__/components/owner/OwnerPos.spec.tsx`):**
   - Replace `let capturedBody: Record<string, unknown> | null = null;` (lines 90, 126) with `const captured: { body: Record<string, unknown> | null } = { body: null };` and assert `captured.body?.entryMode`, `captured.body?.collections`, `captured.body?.items`.
3. **Regression Checks:** `npx tsc --noEmit`, `npm run lint`, `npm run test:unit`, `npm test`, and `npm run build`.

---

## 6. Financial Remediation Plan

1. **Protect Reconciled Online Orders from POS Mutations (`SalesLedgerService.java`):**
   - Add `if (entry.getSourceOrder() != null) { throw new IllegalStateException("..."); }` at the start of `voidManualPosSale`, `recordManualRefund`, and `correctManualPosSale` (matching `recordManualCollectionInternal:434–436`).
2. **Fix Idempotency & State Guards (`SalesLedgerService.java`):**
   - In `voidManualPosSale`: check `idempotencyKey` *before* throwing on `VOIDED`/`CANCELLED`, and scope `findByShopIdAndIdempotencyKey` by `salesEntryId` (or verify `adj.getSalesEntry().getId().equals(salesEntryId)`).
   - Apply the same `salesEntryId` ownership check to `idempotencyKey` lookups in `recordManualRefund` and `correctManualPosSale`.
   - In `recordManualRefund` & `correctManualPosSale`: reject mutations when `entry.getStatus()` is `VOIDED` or `CANCELLED`.
   - In `correctManualPosSale`: reject `newNet.compareTo(nonNull(entry.getCollectedAmount())) < 0` (preventing net revenue below collected amount).
   - In `createManualPosSale`: validate `cmd.taxAmount() == null || cmd.taxAmount().compareTo(BigDecimal.ZERO) >= 0` (throw `IllegalArgumentException`, returning 400 instead of 500 `DataIntegrityViolationException`).
3. **Flagged for Owner Clarification (Do Not Silently Decide):**
   - Should `SalesLedgerService.recomputeProjections` include `deliveryCharge` in `netRevenue` for `CAKESTORE_ONLINE`/`CAKESTORE_COD`?
   - Should `reconcileOrder` use `order.getTotalAmount()` (to capture `OrderPriceAdjustment`) and subtract `CORRECTION_REVERSAL` transactions?
   - Should `expectedSettlementAmount` subtract `totalRefunds`?
   - *No database migrations are required for these service-layer fixes.*

---

## 7. Security & Subscription Remediation Plan

1. **POS & Sales Ledger Subscription Enforcement:**
   - Update `OwnerPosController` (all 8 endpoints) and `OwnerSalesLedgerController` (all 7 endpoints) to call `shopAccessValidator.getValidShopForOwner(userDetails.getId())` instead of `validateDashboardAccess(...)`, blocking expired/unsubscribed shops from operating POS/ledger writes.
2. **Refund Controller Suspended-Shop Check:**
   - Update `OwnerRefundController` (all 8 endpoints) to call `shopAccessValidator.validateOrderFulfillmentAccess(userDetails.getId())` instead of `getShopByOwnerId(...)`.
3. **Single Active Subscription & Dashboard Status:**
   - In `SubscriptionService.processSuccessfulPayment`, expire/cancel any prior `ACTIVE` subscriptions for `shopId` before saving the new `ACTIVE` subscription.
   - In `OwnerDashboardService.getDashboardStats`, query the latest/active subscription instead of `findByShopId(shopId).get(0)`.
4. **Webhook Hardening (`WebhookController.java`):**
   - Use `WebhookEventService.recordEventIfNotExists` (`REQUIRES_NEW`) instead of `webhookEventRepository.saveAndFlush` inside `@Transactional` so concurrent duplicate webhooks return `200 OK` idempotently.
   - Require `amountObj != null` in Case A (Customer Order Payment) rather than silently skipping amount verification.
   - In `savePaymentRecordIdempotent`, verify `payment.getShop().getId().equals(order.getShop().getId())` before mutating/returning an existing `Payment`.

---

## 8. Maven Verification Blocker Analysis

- **Cause:** `Access is denied: C:\Users\HP\.m2\settings.xml` occurs because the terminal sandbox restricts reads outside the workspace (`d:\PROJECTS\CAKE SAAs1`). It is **not** a code or `pom.xml` defect.
- **Safe Workarounds (without modifying user Maven settings):**
  1. Run Maven in **CI** (`.github/workflows/ci.yml` `build-and-test` job).
  2. Run `mvn` with `-s` pointing to a minimal empty `<settings/>` file in the scratch directory (`<appDataDir>/brain/<id>/scratch/settings.xml`) if local repository access is permitted, or run `mvn -B test` outside the sandbox with user approval.

---

## 9. Prioritized Implementation Stages

| Stage | Objective | Key Files | Risk | Blocking M2? |
|---|---|---|---|---|
| **Stage A** | Resolve 4 undocumented working-tree edits (`AuthService`, `OrderService`, `login/page.tsx`, `owner/layout.tsx`) | `AuthService.java`, `OrderService.java`, `login/page.tsx`, `owner/layout.tsx` | Low | **Yes** |
| **Stage B** | Fix `tsc --noEmit` & `next build` (`OwnerAuthGuard` export + `OwnerPos.spec.tsx`) | `owner/layout.tsx`, `OwnerAuthGuard.tsx`, `routeGuards.spec.tsx`, `OwnerPos.spec.tsx` | Low | **Yes** |
| **Stage C** | Harden `SalesLedgerService` guards, idempotency, and tax validation | `SalesLedgerService.java`, `ManualPosServiceIntegrationTest.java` | Medium | **Yes** |
| **Stage D** | Fix `OwnerPosController`, `OwnerSalesLedgerController`, `OwnerRefundController`, `SubscriptionService`, `OwnerDashboardService`, `WebhookController` | Controllers/Services listed in §7 | Medium | **Yes** |
| **Stage E** | Unify Owner Dashboard & Analytics with `sales_entries` (M3 scope) | `OwnerDashboardService.java`, `AnalyticsService.java`, `DailyKpiGrid.tsx` | Medium | **No (M3)** |
| **Stage F** | Full CI-equivalent verification (`mvn test`, `npm test`, `test:unit`, `tsc`, `lint`, `build`, Playwright E2E) & commit M2 | All | Low | **Yes** |

---

## 10. Decisions Requiring Owner Approval

1. **Stage A (`AuthService.java`):** Approve reverting the uncommitted user-enumeration error messages back to `"Invalid user credentials"`.
2. **Stage A (`OrderService.java`):** Confirm whether `monitorPendingPaymentOrders` logging should remain removed or be restored.
3. **Stage A (`owner/layout.tsx`):** Confirm whether to keep the redesigned `isDashboardLocked` overlay.
4. **Stage C (`SalesLedgerService.java`):** Clarify financial rules for `deliveryCharge` in `netRevenue`, `OrderPriceAdjustment` + `CORRECTION_REVERSAL` in `reconcileOrder`, and `totalRefunds` in `expectedSettlementAmount`.
5. **Authorization:** Approve starting Stage A (and Stages B–D, F) before any code edits are made.
