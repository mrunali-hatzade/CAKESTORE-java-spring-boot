# CakeStore M4.4 — Update Existing Subscription & Billing UI Report

**Milestone:** M4.4 — Frontend Subscription & Billing UX  
**Date:** 20 December 2026  
**Branch:** `development` (uncommitted local changes; M4.2 & M4.3 preserved; no commit, push, merge, or deployment)  
**Final Verdict:** **PASS**

---

## 1. Existing Files Updated

- **Backend:**
  - [SubscriptionService.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/SubscriptionService.java) — Added `getQueuedSubscriptions(Long userId)` returning `PENDING` queued plans ordered by `startDate ASC, id ASC`.
  - [OwnerSubscriptionController.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/controller/OwnerSubscriptionController.java) — Added `GET /api/owner/subscriptions/queued` (`ROLE_SHOP_OWNER`, tenant-isolated, never mixed into `/current`).
  - [SubscriptionLifecycleHardeningIntegrationTest.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/subscription/SubscriptionLifecycleHardeningIntegrationTest.java) — Added integration test for `GET /api/owner/subscriptions/queued` (empty state, chronological order, `/current` separation, tenant isolation).
- **Frontend:**
  - [types/owner.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/types/owner.ts) — Added `QueuedSubscriptionRecord`.
  - [lib/api/owner.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/owner.ts) — Normalized `204 No Content` (`{}`) to `null` in `getSubscription`/`getCurrentSubscription`; added `getQueuedSubscriptions()` and `resumeSubscription()`.
  - [lib/utils/subscription.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/utils/subscription.ts) — Added `parseSubscriptionUtcDate`, `formatSubscriptionDate`, `isSubscriptionExpiredAt`; unified `calculateSubscriptionDaysRemaining` on UTC; updated `getSubscriptionHeaderInfo` for `cancelledAt` (`PENDING CANCELLATION`), `INACTIVE`, and exact UTC expiry.
  - [context/OwnerContext.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/context/OwnerContext.tsx) — Maintained `queuedSubscriptions` separately from `subscription` and refreshed both on auth, focus, and `refreshDashboard`.
  - [components/ui/Modal.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/components/ui/Modal.tsx) — Added `role="dialog"`, `aria-modal="true"`, `aria-label`, and `aria-label="Close dialog"` on the close button.
  - [app/dashboard/owner/layout.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/layout.tsx) — Updated `isDashboardLocked` to treat `subscription?.status === 'EXPIRED'` and `isSubscriptionExpiredAt(...)` as expired, and handle `INACTIVE` across `ACTIVE`/`EXPIRING_SOON`/`GRACE_PERIOD`.
  - [app/dashboard/owner/subscription/page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/subscription/page.tsx) — Updated existing subscription page with exact start/expiry dates, `"Resume Subscription"` action, Upcoming Scheduled Plan(s) card, distinct `SUSPENDED` banner & disabled checkout, payment error + retry + `failureReason`, `/admin/plans` link, and `aria-pressed` toggles.
  - [__tests__/unit/subscriptionUtils.spec.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/unit/subscriptionUtils.spec.ts) — Expanded UTC parsing, expiry boundary, days remaining, and header status unit tests.

---

## 2. New Files Created and Why

- [QueuedSubscriptionResponse.java](file:///d:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/subscription/dto/QueuedSubscriptionResponse.java) — Dedicated read-only DTO for `GET /api/owner/subscriptions/queued` so raw JPA entities and payment secrets are never serialized.
- [OwnerSubscriptionPage.spec.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/__tests__/unit/owner/OwnerSubscriptionPage.spec.tsx) — Component & API unit tests for M4.4 subscription page, `204` normalization, resume flow, queued plans, `SUSPENDED` restrictions, payment errors/`failureReason`, and accessibility.

---

## 3. Backend DTO & Endpoint Changes

- Added `GET /api/owner/subscriptions/queued` returning `List<QueuedSubscriptionResponse>` (`id`, `planId`, `planName`, `price`, `billingCycle`, `startDate`, `expiryDate`, `status`) ordered by `startDate ASC, id ASC`, or `[]` when empty.
- `GET /api/owner/subscriptions/current` remains strictly for `ACTIVE` subscriptions (`204 No Content` when none).

---

## 4. Frontend API Integration

- `ownerApi.getSubscription()` and `ownerApi.getCurrentSubscription()` check `res && 'id' in res && typeof res.id === 'number'` so `204` (`{}`) normalizes to `null`.
- `ownerApi.getQueuedSubscriptions()` calls `GET /api/owner/subscriptions/queued`.
- `ownerApi.resumeSubscription()` calls `POST /api/owner/subscriptions/resume`.

---

## 5. UTC Handling

- `parseSubscriptionUtcDate()` appends `Z` to offset-less backend `LocalDateTime` strings (`"2026-12-30T14:00:00"` → UTC instant), preventing browser-local misinterpretation.
- `formatSubscriptionDate()` converts UTC instants to the browser's local timezone for display.
- `calculateSubscriptionDaysRemaining()` and `isSubscriptionExpiredAt()` compute differences using UTC calendar dates and exact UTC timestamps (`expiryDate <= now`).

---

## 6. Subscription Page Changes

- **Current plan card:** Displays plan name, price, status badge, formatted `Started:` and `Expires:`/`Active Until:` dates, and unified `daysRemaining`.
- **Resume cancellation:** When `subscription?.cancelledAt` is set on an active plan, `"Resume Subscription"` calls `POST /api/owner/subscriptions/resume` with in-flight duplicate-click protection (`resuming` state), success/error banners, and `OwnerContext` refresh.
- **Queued plan card:** Renders chronological `Upcoming Scheduled Plan(s)` with `Queued`/`Scheduled` badges, effective `startDate`, expected `expiryDate`, price, and clear rollover explanation.
- **Suspended shop state:** Dedicated `Bakery Account Suspended by Administration` banner; disables renewal/checkout buttons (`isSuspended`) while keeping `"Cancel Subscription"` and `"Resume Subscription"` available.
- **Payment history:** Added `paymentsError` banner with `"Retry"` button, UTC-safe date formatting, and `failureReason` display on `FAILED` rows.
- **Admin link:** Fixed `/dashboard/admin/subscriptions` → `/admin/plans`.

---

## 7. Dashboard Shell Changes

- `getSubscriptionHeaderInfo` shows `PENDING CANCELLATION` (`warning`) when `cancelledAt` is set on an active plan, handles `INACTIVE` separately, and marks `ACTIVE`/`EXPIRING_SOON`/`GRACE_PERIOD` past `expiryDate <= now` as `EXPIRED`.
- `OwnerLayout.isDashboardLocked` locks operational routes (exempting `/subscription`, `/settings`, and `/orders`) when `shop.status === 'EXPIRED'`, `subscription?.status === 'EXPIRED'`, or `isSubscriptionExpiredAt(subscription?.expiryDate)`.

---

## 8. Accessibility & Responsive Checks

- `Modal.tsx` now includes `role="dialog"`, `aria-modal="true"`, `aria-label`, and `aria-label="Close dialog"` on the close button.
- Billing cycle toggle buttons include `aria-pressed`.
- Preserved CakeStore V2 light design tokens, responsive flex/grid breakpoints, and `overflow-x-auto` payment table.

---

## 9. Tests Added & Actual Results

- **Backend (`SubscriptionLifecycleHardeningIntegrationTest`):**
  - Command: `mvn -f backend/pom.xml -B test "-Dtest=SubscriptionLifecycleHardeningIntegrationTest"`
  - **Result:** **9 run, 0 failures, 0 errors, 0 skipped** (`BUILD SUCCESS`).
- **Frontend (`tsc`, `lint`, `Vitest`):**
  - `npx tsc --noEmit`: **0 errors** (exit code `0`).
  - `npm run lint`: **0 errors** (exit code `0`; 3 pre-existing warnings in unrelated files).
  - `npm run test:unit`: **25 test files passed, 118 tests passed, 0 failed** (including 6 tests in `subscriptionUtils.spec.ts` and 6 tests in `OwnerSubscriptionPage.spec.tsx`).

---

## 10. Regression Results

- All 25 Vitest unit/component test suites (`118/118` tests) and `SubscriptionLifecycleHardeningIntegrationTest` (`9/9`) passed after the final edits.

---

## 11. Remaining Issues

- **Playwright E2E (`M4.5`):** Live browser E2E against the running full stack (`owner-subscription` flows) is deferred to M4.5 closure testing.

---

## 12. Verdict: **PASS**
