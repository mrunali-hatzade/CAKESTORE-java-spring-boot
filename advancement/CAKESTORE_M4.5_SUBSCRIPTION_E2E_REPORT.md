# CakeStore M4.5 — Subscription Lifecycle Playwright E2E Report

**Status:** Completed (with documented E2E-profile mock-payment limitations for Scenarios D, E, and populated-record checks in H)  
**Milestone:** M4.5 — Final Subscription Lifecycle Verification & Closure  
**Environment:** Isolated E2E (`e2e` Spring profile on `http://localhost:8082`, standalone Next.js frontend on `http://localhost:3100`, PostgreSQL database `cake_platform_e2e`)

---

## 1. Environment Isolation Verification

Verified via `GET http://localhost:8082/actuator/info` before execution:
- `e2e.profileActive = true`
- `e2e.database = "cake_platform_e2e"`
- `e2e.isolated = true`

---

## 2. Files Inspected

- `frontend_v2/e2e/helpers/test-accounts.ts`
- `frontend_v2/e2e/helpers/owner-auth.ts`
- `frontend_v2/e2e/helpers/admin-auth.ts`
- `frontend_v2/e2e/helpers/catalog-seed.ts`
- `frontend_v2/e2e/specs/owner-dashboard.spec.ts`
- `frontend_v2/e2e/specs/owner-tenant-isolation.spec.ts`
- `frontend_v2/e2e/specs/admin-subscriptions.spec.ts`
- `frontend_v2/e2e/specs/admin-shops.spec.ts`
- `frontend_v2/app/dashboard/owner/subscription/page.tsx`
- `frontend_v2/app/dashboard/owner/layout.tsx`
- `frontend_v2/components/auth/OwnerAuthGuard.tsx`
- `frontend_v2/lib/api/owner.ts`
- `frontend_v2/lib/api/plans.ts`
- `frontend_v2/lib/utils/subscription.ts`
- `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eAccountProvisioner.java`
- `backend/src/main/java/com/cakeplatform/api/config/e2e/E2eInternalController.java`
- `backend/src/main/java/com/cakeplatform/api/modules/subscription/controller/OwnerSubscriptionController.java`
- `backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java`
- `backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerPaymentController.java`
- `backend/src/main/java/com/cakeplatform/api/modules/payment/RazorpayService.java`
- `backend/src/main/java/com/cakeplatform/api/modules/security/ShopAccessValidator.java`
- `backend/src/main/resources/application-e2e.yml`
- `advancement/CAKESTORE_M4.5_PLAYWRIGHT_READINESS_REPORT.md`

---

## 3. Files Created or Modified

- **Created:** `frontend_v2/e2e/specs/owner-subscription-lifecycle.spec.ts`
- **Created:** `advancement/CAKESTORE_M4.5_SUBSCRIPTION_E2E_REPORT.md`
- **Modified:** None (no production frontend, backend, database, migration, or unrelated E2E files were modified).

---

## 4. New Tests & Validated Behaviors

All 5 new tests live in `frontend_v2/e2e/specs/owner-subscription-lifecycle.spec.ts`:

1. **`Scenario A: displays current active subscription details without expired lock`**
   - Verifies `GET /api/owner/subscriptions/current` returns `200` with `status: 'ACTIVE'` and the seeded plan name (`E2E Synthetic Plan`).
   - Opens `/dashboard/owner/subscription`, confirms no expired-account lock banner/modal, and asserts `Active Plan` badge, level-2 plan heading, price (`₹999`), `Started:` date, `Expires:` date, and `days remaining in billing cycle` text.

2. **`Scenarios B & C: cancels active subscription, verifies pending cancellation state, and resumes preserving expiry`**
   - Uses `e2e-lifecycle-owner` (pre-normalized to active state and restored in `finally`).
   - Opens `/dashboard/owner/subscription`, clicks `Cancel Subscription`, fills `#cancel-reason`, and confirms cancellation (`POST /api/owner/subscriptions/cancel` -> `200`).
   - Verifies UI feedback (`scheduled for cancellation`), persistent banner (`Subscription Scheduled for Cancellation`), `Pending Cancellation` card badge, `PENDING CANCELLATION` header badge, and API metadata (`status: 'ACTIVE'`, `cancelledAt` non-null, `cancellationReason` persisted, `expiryDate` unchanged).
   - Verifies operational route `/dashboard/owner/products` remains unlocked until expiry.
   - Clicks `Resume Subscription` (`POST /api/owner/subscriptions/resume` -> `200`), verifies `Active Plan` badge returns, banner disappears, `cancelledAt`/`cancellationReason` are cleared in API, and original `expiryDate` is preserved.
   - Verifies repeated `POST /api/owner/subscriptions/resume` is idempotent (`200`, `cancelledAt: null`, `expiryDate` preserved).

3. **`Scenario F: enforces expired subscription lock on operational routes while keeping billing accessible`**
   - Uses `SYNTHETIC_EXPIRED_OWNER`.
   - Verifies `GET /api/owner/products` returns `403`.
   - Verifies `/dashboard/owner/products` shows the expired lock and renewal link, while `/dashboard/owner/subscription` remains accessible with `Platform Subscription Expired` and `Renew Now`.

4. **`Scenario G: suspended shop blocks renewal but permits cancellation without lifting suspension`**
   - Uses `SYNTHETIC_ADMIN` to `PATCH /api/admin/shops/{lifecycleShopId}/status` to `SUSPENDED` and restores `ACTIVE` (plus resumes subscription) in `finally`.
   - Verifies `/dashboard/owner/subscription` renders `Bakery Account Suspended by Administration`, disables `Renewal Blocked (Suspended)`, and keeps `Cancel Subscription` enabled.
   - Verifies `POST /api/owner/payments/initiate-subscription` returns `403` when suspended.
   - Verifies `POST /api/owner/subscriptions/cancel` returns `200` and `GET /api/shops/my-shop` still reports `status: 'SUSPENDED'`.

5. **`Scenarios H (API/UI surface) & I: enforces cross-tenant subscription, payment, and invoice isolation`**
   - Uses `SYNTHETIC_OWNER` and `SYNTHETIC_SECOND_OWNER`.
   - Verifies `Billing & Payment History` section renders on `/dashboard/owner/subscription`.
   - Verifies `/api/owner/subscriptions/current`, `/api/owner/subscriptions/queued`, and `/api/owner/payments` return tenant-scoped responses (distinct subscription IDs for Owner A vs Owner B).
   - Verifies non-owned/non-existent invoice request (`GET /api/owner/payments/999999/invoice`) is rejected (`400`/`403`/`404`).
   - Verifies unauthenticated access to all 6 subscription/payment endpoints returns `401`.

---

## 5. API Endpoints & UI Routes Exercised

- **UI Routes:** `/dashboard/owner/subscription`, `/dashboard/owner/products`
- **API Endpoints:**
  - `POST /__e2e__/catalog/seed`
  - `POST /api/auth/login`
  - `GET /api/owner/subscriptions/current`
  - `GET /api/owner/subscriptions/queued`
  - `POST /api/owner/subscriptions/cancel`
  - `POST /api/owner/subscriptions/resume`
  - `GET /api/owner/payments`
  - `GET /api/owner/payments/{paymentId}/invoice`
  - `POST /api/owner/payments/initiate-subscription`
  - `GET /api/owner/products`
  - `GET /api/shops/my-shop`
  - `PATCH /api/admin/shops/{shopId}/status`

---

## 6. Synthetic Accounts Used

- `SYNTHETIC_OWNER` (`e2e-owner@e2e.cakestore.test`)
- `SYNTHETIC_SECOND_OWNER` (`e2e-owner2@e2e.cakestore.test`)
- `SYNTHETIC_EXPIRED_OWNER` (`e2e-expired-owner@e2e.cakestore.test`)
- `e2e-lifecycle-owner` (`e2e-lifecycle-owner@e2e.cakestore.test`)
- `SYNTHETIC_ADMIN` (`e2e-admin@e2e.cakestore.test`)

All passwords were read from existing E2E helper/environment configuration; no secrets or credentials were printed or hardcoded.

---

## 7. Setup & Cleanup Strategy

- Every test calls `ensureE2eCatalogSeeded(request)` to ensure deterministic synthetic accounts and shop states in `cake_platform_e2e`.
- Scenario B/C normalizes `e2e-lifecycle-owner` to an active, uncancelled state via `POST /api/owner/subscriptions/resume` both before and inside a `finally` block.
- Scenario G wraps shop suspension in `try / finally`, always resuming the subscription and restoring `lifecycleShopId` to `ACTIVE` via `PATCH /api/admin/shops/{id}/status`.

---

## 8. Test Execution Results

1. **Targeted new subscription spec (`npx playwright test e2e/specs/owner-subscription-lifecycle.spec.ts`):**
   - **5 passed**, 0 failed, 0 skipped (22.0s), exit code `0`.
2. **Relevant existing subscription specs (`npx playwright test e2e/specs/owner-dashboard.spec.ts e2e/specs/admin-subscriptions.spec.ts e2e/specs/owner-tenant-isolation.spec.ts`):**
   - **4 passed**, 0 failed, 0 skipped (19.4s), exit code `0`.
3. **Full Playwright E2E suite (`npm run test:e2e`):**
   - **42 passed**, 0 failed, 0 skipped (4.1m), exit code `0`.

---

## 9. Unsupported / Blocked Scenarios in `e2e` Profile

Under the strict no-production-code-change constraint, the following scenarios cannot be exercised end-to-end in the current `e2e` profile infrastructure:

1. **Scenario D — Queued plan display (via mock payment flow)**
2. **Scenario E — Multiple queued plans (via mock payment flow)**
3. **Scenario H — Populated `COMPLETED` / `FAILED` payment rows with `failureReason` and valid `application/pdf` invoice download**

**Exact Root Cause Observed:**
- `backend/src/main/resources/application-e2e.yml` sets `razorpay.key-id: ""` and `razorpay.key-secret: ""`, so `RazorpayService.isConfigured()` returns `false`.
- `OwnerPaymentController.isAllowedMockEnvironment()` (`backend/src/main/java/com/cakeplatform/api/modules/payment/controller/OwnerPaymentController.java:48-63`) only allows `"test"`, `"dev"`, and `"local"` profiles — **not** `"e2e"`. Consequently, calling `POST /api/owner/payments/initiate-subscription` in the `e2e` profile returns `HTTP 400 {"error":"Razorpay credentials not configured."}`.
- `E2eAccountProvisioner.java` does not inject `PaymentRepository` or seed `Payment` records (`GET /api/owner/payments` returns `totalElements: 0` for all synthetic owners) or queued `PENDING` `Subscription` records.

*(Note: From code inspection of `SubscriptionService.java:273-295` and `71-92`, multiple queued `PENDING` plans with chained `startDate`s ordered by `startDate ASC, id ASC` are implemented in the backend and rendered in `frontend_v2/app/dashboard/owner/subscription/page.tsx:696-740`; enabling `"e2e"` in `OwnerPaymentController.isAllowedMockEnvironment()` or seeding synthetic `Payment`/`PENDING` `Subscription` rows in `E2eAccountProvisioner` would unblock full E2E execution in a future authorized backend step.)*

---

## 10. Confirmations

- **Database isolation:** Confirmed `cake_platform_e2e` via `/actuator/info` (`e2e.profileActive=true`, `e2e.database="cake_platform_e2e"`, `e2e.isolated=true`).
- **External services:** No real Razorpay payments, refunds, emails, SMS, or WhatsApp messages were triggered.
- **Git / deployment state:** No commit, push, merge, or deployment occurred.
