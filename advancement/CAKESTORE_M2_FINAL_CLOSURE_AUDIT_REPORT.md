# CakeStore — M2 Final Stabilization & Closure Audit Report

**Date:** 18 December 2026  
**Milestone:** M2 — Unified Sales Ledger + Manual POS  
**Branch:** `development`  
**Status:** Stabilization Audit Complete — Awaiting Explicit M2 Closure Approval

---

## A. Overall Verdict

**VERDICT:** **PASS (with 1 environment-dependent health-check failure)**

- **1,356 / 1,357** backend tests pass with Docker (`29.4.3`) running (including all 4 PostgreSQL Testcontainers integration tests, `DelayedPaymentConfirmationRegressionTest`, `SalesLedgerServiceIntegrationTest`, `ManualPosServiceIntegrationTest`, `OwnerSalesLedgerControllerTest`, `OwnerPosControllerTest`, and `OwnerRefundControllerTest`).
- **100% of frontend gates pass:** `npx tsc --noEmit` (0 errors), `npm run lint` (0 errors, 4 pre-existing warnings), `npm test` (318/318), `npm run test:unit` (23/23 files, 103/103 tests), and `npm run build` (49/49 static pages).
- **Only 1 failure in `mvn -B test`:** `ActuatorSecurityHardeningTest.testAnonymousAccessToHealthPermitted:70` (`503` instead of `200`) because local Redis is not running for `/actuator/health`.

---

## B. Backend Verification (`mvn -B test`)
- **Docker Version:** `29.4.3`
- **Total Tests Executed:** `1357`
- **Passed:** `1356`
- **Failures:** `1` (`ActuatorSecurityHardeningTest.testAnonymousAccessToHealthPermitted:70` — environment-dependent `/actuator/health` `503` without local Redis)
- **Errors:** `0`
- **Skipped:** `0`
- **Compilation Errors:** `0`

---

## C. Frontend Verification (`frontend_v2/`)
| Check | Result | Details |
|---|---|---|
| `npx tsc --noEmit` | **PASSED** | `0` errors |
| `npm run lint` | **PASSED** | `0` errors, `4` pre-existing unrelated warnings |
| `npm test` (`node --test`) | **PASSED** | `318/318` tests, `28` suites |
| `npm run test:unit` (Vitest) | **PASSED** | `23/23` files, `103/103` tests |
| `npm run build` (`next build`) | **PASSED** | `49/49` static pages |

---

## D. End-to-End (Playwright) Status
- **22 Playwright E2E spec files** exist under `frontend_v2/e2e/specs/`.
- **Not executed** in this audit because live E2E requires starting the isolated `e2e` backend (`port 8082`, `cake_platform_e2e`) and frontend (`port 3100`) servers.

---

## E. Financial Correctness (FR-01 through FR-10)
- **FR-01 (Latest Order Payable):** Preserved (`Order.totalAmount` authoritative).
- **FR-02 (Delivery Charges):** Kept separate from `SalesEntry.netRevenue`.
- **FR-03 (Tax Treatment):** `taxAmount < 0` rejected; `NULL` preserved when unknown; not added to `netRevenue`. *(Limitation: no `tax_treatment` inclusive/exclusive column in `sales_entries`.)*
- **FR-04 (Refunds):** Gateway refunds reduce `expectedSettlementAmount`; direct `CASH`/`UPI` refunds do not; no double-counting. *(Limitation: no `delivery_refund_amount` or POS `CARD` refund attribution.)*
- **FR-05 & FR-06 (COD vs Gateway Settlement):** Classified by collection method (`ONLINE_GATEWAY`, `CARD_POS`, `CARD` vs `CASH`, `MANUAL_UPI`, `UPI`, `UNKNOWN_LEGACY`, `OTHER`).
- **FR-07 (Fees):** Actual recorded fees only (`0.00` default); no estimated fees.
- **FR-08 (Correction Reversals):** Linked via `originalCollectionId`, subtracted from `collectedAmount` and provider `expectedSettlementAmount`, recorded as `CORRECTION` (never `REFUND`), and protected by `trg_opt_capacity`.
- **FR-09 (Multiple & Partial Collections):** Supported via `SalesEntryCollection` with `recomputeProjections(entry)` called on creation and subsequent collections.
- **FR-10 (Net Revenue):** `max(0, grossAmount - discountAmount - totalRefunds)`.

---

## F. Security
- `OwnerPosController` (8 endpoints) & `OwnerSalesLedgerController` (7 endpoints) enforce `getValidShopForOwner`.
- `OwnerRefundController` (8 endpoints) enforces `validateOrderFulfillmentAccess` (blocks `SUSPENDED`, allows `EXPIRED` fulfillment).
- `WebhookController` enforces signature verification, `amountObj != null`, shop-ownership check in `savePaymentRecordIdempotent`, and `DataIntegrityViolationException` duplicate handling.
- `AuthService` generic login error restored (no account enumeration).

---

## G. Git & Migration Integrity
- **Branch:** `development` (`17` modified files, `0` staged/committed).
- **Flyway Migrations (`V1`–`V65`):** Unchanged.
- **No commit, push, merge, deployment, or M3 work occurred.**

---

## H. Remaining Issues & Classification
- **M2 Blocker:** None.
- **Known Limitations:** `ActuatorSecurityHardeningTest` requires local Redis for `200`; Playwright E2E not executed; `UNKNOWN_LEGACY` excluded from gateway settlement.
- **Deferred Migration-Dependent Work:** `tax_treatment` (`INCLUSIVE`/`EXCLUSIVE`), `delivery_refund_amount`, Manual POS `CARD` refund attribution, `OrderPriceAdjustment` component deltas.
- **Future M3 Work:** Daily Sales Dashboard unification (`OwnerDashboardService` / `DailyKpiGrid.tsx`).

---

## I. Final Recommendation
**M2 is ready to close** (pending your explicit approval to commit/merge and authorize M3).
