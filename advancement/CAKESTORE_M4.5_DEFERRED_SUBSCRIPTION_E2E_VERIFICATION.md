# CakeStore M4.5 — E2E Environment and Fixture Verification Report

**Mode:** VERIFICATION ONLY — NO CODE CHANGES (Full Regression)  
**Status:** **PASSED — 45/45 PLAYWRIGHT E2E TESTS**

---

## 1. Backend Identity Verification (`GET /actuator/info`)

- **Result:** **PASS**
- **Actual Response:**
```json
{
  "e2e": {
    "database": "cake_platform_e2e",
    "profileActive": true,
    "isolated": true
  }
}
```

---

## 2. OTP Protection Verification

- **Result:** **PASS**
- `POST /__e2e__/subscription-fixtures/seed` (missing `X-E2E-Otp-Token`) -> `HTTP 401`
- `POST /__e2e__/subscription-fixtures/seed` (invalid `X-E2E-Otp-Token`) -> `HTTP 401`
- `POST /__e2e__/subscription-fixtures/reset` (missing `X-E2E-Otp-Token`) -> `HTTP 401`
- `POST /__e2e__/subscription-fixtures/reset` (invalid `X-E2E-Otp-Token`) -> `HTTP 401`

*(Valid OTP token omitted from logs and report.)*

---

## 3. Fixture Reset, Seed & Idempotency Verification

- **Initial Reset (`POST /__e2e__/subscription-fixtures/reset`):**
  - `lifecycleShopId = 5`, `deletedPayments = 0`, `deletedQueuedSubscriptions = 0`
- **First Seed (`POST /__e2e__/subscription-fixtures/seed`):**
  - `queued1Id = 6` (`E2E Synthetic Queued Tier 1`, `2027-01-09T00:35:02.478281` -> `2027-02-08T00:35:02.478281`)
  - `queued2Id = 7` (`E2E Synthetic Queued Tier 2`, `2027-02-08T00:35:02.478281` -> `2027-04-09T00:35:02.478281`)
  - `completedPaymentId = 2`, `failedPaymentId = 3`
  - `GET /api/owner/subscriptions/queued` -> `2` queued subscriptions
  - `GET /api/owner/payments` -> `totalElements = 3` (including the 2 seeded subscription payments)
  - Primary `ACTIVE` subscription `id` and `expiryDate` remained unchanged (`activeUnchanged = True`)
- **Second Seed (Idempotency):**
  - Returned identical IDs (`queued1Id = 6`, `queued2Id = 7`, `completedPaymentId = 2`, `failedPaymentId = 3`)
  - No duplicate queued subscriptions (`queuedCount = 2`) or payment records (`paymentsTotal = 3`)
  - Primary `ACTIVE` subscription remained unchanged (`activeUnchanged = True`)
- **Repeated Reset:**
  - First reset: `deletedQueuedSubscriptions = 2`, `deletedPayments = 2`
  - Second reset (no-op): `deletedQueuedSubscriptions = 0`, `deletedPayments = 0`

---

## 4. Targeted Playwright Execution (`npx playwright test e2e/specs/owner-subscription-lifecycle.spec.ts`)

### Initial Run (Before Locator Scoping)
- **Total tests:** `8` | **Passed:** `5` | **Failed:** `1` (Scenario D) | **Skipped:** `2` | **Duration:** `24.5s` (`exit code 1`)
- **Root Cause:** Unscoped `page.getByText('E2E Synthetic Queued Tier 1', { exact: true })` matched 4 elements across the `Upcoming Scheduled Plan(s)` card, `Available Studio Plans` card, and `Billing & Payment History` table.

### Locator Fix Applied (`frontend_v2/e2e/specs/owner-subscription-lifecycle.spec.ts` only)
- Scoped Scenario D and Scenario E queued plan assertions to the `Upcoming Scheduled Plan(s)` card container:
  `page.locator('div.rounded-3xl', { has: page.getByRole('heading', { name: /Upcoming Scheduled Plan/i }) })`
- No `.first()`/`last()` used to suppress strict-mode errors; all plan, date, chronological ordering, and deduplication assertions preserved.

### Re-Run Result (After Locator Scoping)
- **Command:** `npx playwright test e2e/specs/owner-subscription-lifecycle.spec.ts` (`E2E_SKIP_WEBSERVER=1`, `NEXT_PUBLIC_API_URL=http://localhost:8082`)
- **Total tests:** `8`
- **Passed:** `8` (Scenarios A, B & C, F, G, H/I surface, D, E, H + tenant isolation)
- **Failed:** `0`
- **Skipped:** `0`
- **Duration:** `35.0s` (`exit code 0`)

---

## 5. Full Playwright Regression (`npx playwright test`)

- **Pre-Execution Checks:**
  - `GET http://localhost:8082/actuator/info`: `e2e.profileActive = true`, `e2e.database = "cake_platform_e2e"`, `e2e.isolated = true`
  - `http://localhost:3100`: `HTTP 200`
- **Command:** `npx playwright test` (from `frontend_v2`, with `E2E_SKIP_WEBSERVER=1`, `NEXT_PUBLIC_API_URL=http://localhost:8082`)
- **Total tests discovered:** `45` (42 original + 3 newly added subscription scenarios D, E, H)
- **Passed:** `45`
- **Failed:** `0`
- **Skipped:** `0`
- **Flaky / retried:** `0`
- **Total execution duration:** `2.5m` (command duration `2m46s`)
- **Exit code:** `0`

---

## 6. Safety Confirmations

- Zero production backend/frontend code, database schema, or payment/webhook security changes were made.
- Database remained strictly `cake_platform_e2e`.
- No real transactions or external communications (email, SMS, WhatsApp) occurred.
- No commits, pushes, merges, or deployments occurred.
