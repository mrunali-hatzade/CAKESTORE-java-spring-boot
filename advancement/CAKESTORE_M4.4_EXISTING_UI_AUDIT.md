# CakeStore M4.4 — Existing Frontend Subscription UI Audit (READ-ONLY)

**Milestone:** M4.4 — Frontend Subscription & Billing UX  
**Date:** 20 December 2026  
**Mode:** Strictly READ-ONLY  
**Readiness Verdict:** **PASS (Ready to plan/implement M4.4 by updating existing components, with one small backend read endpoint needed for queued `PENDING` plans)**

---

## 1. Existing Subscription-Related Routes

- **Owner Dashboard:**
  - `/dashboard/owner/subscription` — [subscription/page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/subscription/page.tsx): Primary subscription management, plan selection, Razorpay checkout/renewal, cancellation modal, and paginated payment history + PDF invoice download.
  - `/dashboard/owner` — [page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/page.tsx): `PENDING` activation hero card and `EXPIRED` renewal hero card.
  - `/dashboard/owner/*` shell — [layout.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/layout.tsx): Header subscription pill, `PENDING`/`EXPIRED`/`SUSPENDED` banners, and operational dashboard lock overlay (`isDashboardLocked`).
- **Owner Onboarding:** `/onboarding` — [onboarding/page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/onboarding/page.tsx) (Step 4 plan selection & Razorpay checkout).
- **Public / Admin (out of M4.4 owner-UI scope, inspected for consistency):** `/pricing`, `/admin/plans`, `/admin/payments`, `/admin/shops/[id]`.

---

## 2. Existing Components & Responsibilities

- **Update-first target:** [subscription/page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/subscription/page.tsx) (955 lines) — handles current plan card, cancellation-scheduled amber banner, cancel modal, monthly/yearly plan grid, Razorpay checkout, and paginated payment table.
- **Owner shell & overview:**
  - [layout.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/layout.tsx) — `isDashboardLocked`, header pill (`getSubscriptionHeaderInfo`), top status banners, lock overlay modal.
  - [page.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/app/dashboard/owner/page.tsx) — `isPending` / `isExpired` hero cards and `SetupChecklist`.
- **Supporting owner components (reuse as-is):** `SetupChecklist.tsx`, `NotificationBell.tsx`, `OwnerCommandPalette.tsx`, `Modal.tsx`, `Badge.tsx`, `Button.tsx`, `Textarea.tsx`, `LoadingState.tsx`.
- **Shared state, API, types & utils:**
  - [OwnerContext.tsx](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/context/OwnerContext.tsx) — loads `shop`, `subscription`, `dashboardStats`, `sidebarCounts`.
  - [owner.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/owner.ts) & [plans.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/plans.ts) — subscription, payment, invoice, and plan APIs.
  - [subscription.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/utils/subscription.ts) — `calculateSubscriptionDaysRemaining` and `getSubscriptionHeaderInfo`.
  - [types/owner.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/types/owner.ts) — `SubscriptionPlanSummary`, `SubscriptionRecord`, `OwnerPaymentRecord`.

---

## 3. Existing API Integrations

| Operation | Frontend (`owner.ts` / `plans.ts`) | Backend Controller | Calling Component / Context | Contract Status |
|---|---|---|---|---|
| Get current subscription | `GET /api/owner/subscriptions/current` (`getSubscription` / `getCurrentSubscription`) | `OwnerSubscriptionController.getCurrentSubscription` | `OwnerContext.tsx` | **Bug:** 204 returns `{}` (truthy) in `client.ts` instead of `null`. |
| Cancel subscription | `POST /api/owner/subscriptions/cancel` (`cancelSubscription`) | `OwnerSubscriptionController.cancelSubscription` | `subscription/page.tsx` | Match (`reason` <= 500 chars). |
| **Resume subscription** | **Missing** in `owner.ts` | `OwnerSubscriptionController.resumeSubscription` (`POST /api/owner/subscriptions/resume`) | None | **Missing in frontend.** |
| **Queued `PENDING` plan** | **Missing** in `owner.ts` / `OwnerContext` | **Not exposed** by `OwnerSubscriptionController` | None | **Backend read endpoint needed.** |
| Active plans | `GET /api/subscription-plans` (`plansApi.getActivePlans`) | `PublicSubscriptionPlanController` | `subscription/page.tsx` | Match (`planId` on `SubscriptionPlanResponse` vs `id` on `Subscription.plan`). |
| Payment history | `GET /api/owner/payments?page&size` (`getPayments`) | `OwnerPaymentController.getMyPayments` | `subscription/page.tsx` | Match (`fetchPayments` swallows errors to `console.error`). |
| Invoice PDF | `GET /api/owner/payments/{id}/invoice` | `OwnerPaymentController.downloadSubscriptionInvoice` | `subscription/page.tsx` | Match. |
| Initiate / Verify payment | `POST /api/owner/payments/initiate-subscription` & `/verify-subscription` | `OwnerPaymentController` | `subscription/page.tsx` | Match (`SUSPENDED` blocked with 403). |

---

## 4. Existing Functionality Mapped Against M4.4 Requirements

| Requirement | Existing Implementation | Status |
|---|---|---|
| Current subscription details | `subscription/page.tsx` main card (L408–519) | **Present** |
| Current plan and price | `subscription/page.tsx` (L442–450, L467–474, L496–504) | **Present** |
| Exact expiry date | Shown only in cancel banner/modal; active card shows `daysRemaining` only; `new Date(expiryDate)` lacks UTC `Z` handling | **Partial** |
| Subscription status | `subscription/page.tsx` `<Badge>` + `layout.tsx` header pill | **Partial** (header pill ignores `cancelledAt` & `INACTIVE`) |
| Cancellation status | Amber banner when `subscription?.cancelledAt` is set (L366–406) | **Present** |
| Cancel subscription action | `"Cancel Subscription"` button + `<Modal>` with 500-char reason (`ownerApi.cancelSubscription`) | **Present** |
| Resume subscription action | Not implemented; cancelled banner only offers `"Renew / Extend Now"` | **Missing** |
| Queued plan information | Not implemented (`SubscriptionRecord` & backend lack queued-plan fields/endpoint) | **Missing** |
| Queued plan effective date | Not implemented | **Missing** |
| Available subscription plans | Monthly/Yearly toggle + 1/2/3-col plan grid with `"Current Plan"` badge | **Present** |
| Renewal / plan switching | `handleRenewPayment(planId)` via Razorpay or non-prod sandbox simulation | **Present** |
| Payment history | Paginated table (`10/page`) + PDF invoice download | **Partial** (no error banner on fetch failure; omits `failureReason`) |
| Payment success/failure states | `successNotice` & `errorNotice` banners + `toast` | **Present** |
| Expired subscription experience | `layout.tsx` lock overlay (exempts `/subscription`, `/settings`, `/orders`) + `page.tsx` hero + `subscription/page.tsx` rose banner | **Partial** (`isDashboardLocked` ignores `subscription.status === 'EXPIRED'` if `shop.status === 'ACTIVE'`) |
| Suspended shop experience | `layout.tsx` locks all routes except `/subscription` & `/settings` + banner; `subscription/page.tsx` groups `SUSPENDED` into `isExpired` and still shows checkout buttons that fail 403 | **Partial** |
| Responsive design | Responsive `sm:`/`lg:` flex & grid layouts, `overflow-x-auto` table | **Present** |

---

## 5. Missing or Incomplete Functionality

1. **Resume scheduled cancellation (`POST /api/owner/subscriptions/resume`):** Missing in `owner.ts` and `subscription/page.tsx` (cancelled banner should offer `"Resume Subscription"` alongside `"Renew / Extend Now"`).
2. **Queued `PENDING` plan display:** No backend endpoint returns queued `PENDING` subscriptions, and no frontend state/UI displays the queued plan name, price, `startDate` (effective date), and `expiryDate`.
3. **Exact formatted expiry date on active plan card:** Active non-cancelled card only shows `"X days remaining"`, omitting the formatted `expiryDate` (and `startDate`).
4. **`SUSPENDED` shop handling on `subscription/page.tsx`:** Currently conflated with `isExpired`, showing `"Renew Subscription"` buttons even though `OwnerPaymentController` blocks `SUSPENDED` shops from paying (while M4.2 allows `SUSPENDED` owners to cancel!).
5. **Header pill & lock consistency (`layout.tsx`, `subscription.ts`):** Header pill ignores `cancelledAt` (`Pending Cancellation`) and `ShopStatus.INACTIVE`; `isDashboardLocked` does not check `subscription?.status === 'EXPIRED'` when `shop.status === 'ACTIVE'`.
6. **Payment history error state & failure reason:** `fetchPayments` only logs `console.error`, and `FAILED` rows do not show `failureReason`.

---

## 6. UI/UX & Accessibility Issues

- **Broken Admin Context link (`subscription/page.tsx:306`):** Links to `/dashboard/admin/subscriptions` instead of `/admin/plans`.
- **Inconsistent `daysRemaining` math:** `subscription/page.tsx:280` uses `Math.ceil((expiry - Date.now()) / dayMs)` whereas `subscription.ts:11` uses UTC calendar-day diff with browser-local `today`.
- **Accessibility:** `Modal.tsx` lacks `role="dialog"`, `aria-modal="true"`, and `aria-label` on the close button; billing cycle toggle buttons lack `aria-pressed`.

---

## 7. Backend / Frontend Contract Mismatches

1. **`204 No Content` → `{}` in `apiClient` (`client.ts:139-141`):** `getCurrentSubscription()` returns `{}` instead of `null` when no active subscription exists.
2. **Offset-less UTC `LocalDateTime` strings:** Backend serializes `expiryDate`, `startDate`, and `cancelledAt` as UTC `LocalDateTime` without `Z` (e.g., `"2026-12-30T14:00:00"`). `new Date(str)` in JS parses offset-less ISO strings in **browser-local time**, shifting display/comparisons by the user's UTC offset!
3. **Queued `PENDING` plan not exposed:** Backend `OwnerSubscriptionController` only exposes `/current` (`ACTIVE`). It must never be mixed into `/current` as the operational subscription—expose it separately (e.g., `GET /api/owner/subscriptions/queued`).

---

## 8. Recommended Files to Update vs. New Files

- **Update existing files (no duplicate pages or components):**
  1. *(Minimal backend read endpoint)* `backend/.../SubscriptionService.java` & `OwnerSubscriptionController.java` — add `GET /api/owner/subscriptions/queued` returning `List<Subscription>` of `PENDING` queued plans ordered by `startDate ASC`.
  2. `frontend_v2/types/owner.ts` — add `QueuedSubscriptionRecord` / align `SubscriptionPlanSummary` optional fields.
  3. `frontend_v2/lib/api/owner.ts` — normalize `204` (`!res?.id` → `null`) in `getSubscription`/`getCurrentSubscription`; add `resumeSubscription()` and `getQueuedSubscriptions()`.
  4. `frontend_v2/lib/utils/subscription.ts` — parse offset-less UTC timestamps safely as UTC, handle `cancelledAt` (`PENDING CANCELLATION`), `INACTIVE`, and unify `calculateSubscriptionDaysRemaining`.
  5. `frontend_v2/context/OwnerContext.tsx` — store `queuedSubscriptions` alongside `subscription` without treating queued `PENDING` as active.
  6. `frontend_v2/app/dashboard/owner/subscription/page.tsx` — display exact formatted UTC→local `expiryDate` on active card, add `"Resume Subscription"` button + confirmation/loading/error handling, add Queued Plan card (`startDate` effective date + `expiryDate`), separate `SUSPENDED` banner (allow cancel, disable/explain renewal blocked), surface `fetchPayments` error + `failureReason`, fix admin link to `/admin/plans`, and add `aria-pressed`.
  7. `frontend_v2/app/dashboard/owner/layout.tsx` & `frontend_v2/components/ui/Modal.tsx` — pass `cancelledAt` awareness, check `subscription?.status === 'EXPIRED'` in `isDashboardLocked`, and add `role="dialog"`/`aria-modal="true"`/`aria-label` on `Modal`.
- **New files:** Only unit/component/E2E tests (no new duplicate UI pages/components needed).

---

## 9. Minimal Priority-Ordered Implementation Plan

1. **P0 (Contract & UTC safety):** Add `GET /api/owner/subscriptions/queued` on backend; normalize `204` → `null` in `owner.ts`; add UTC-safe timestamp parser in `subscription.ts`; add `resumeSubscription()` and `getQueuedSubscriptions()` to `owner.ts` & `OwnerContext.tsx`.
2. **P1 (Core M4.4 UX on `subscription/page.tsx`):** Show exact `expiryDate` on active card; add `"Resume Subscription"` action on cancelled banner; add Queued Plan card with effective `startDate` and `expiryDate`; separate `SUSPENDED` messaging (cancel allowed, renewal blocked).
3. **P2 (Shell & Polish):** Update `getSubscriptionHeaderInfo` (`cancelledAt`, `INACTIVE`), `isDashboardLocked`, `fetchPayments` error banner + `failureReason`, `/admin/plans` link fix, and `Modal` accessibility attributes.
4. **P3 (Tests):** Add Vitest unit/component tests (`subscriptionUtils.spec.ts`, `OwnerSubscriptionPage.spec.tsx`) and Playwright E2E coverage.

---

## Readiness Verdict: **PASS**
Existing UI structure and design tokens are solid and reusable; M4.4 can be implemented cleanly by updating the existing files above without creating duplicate pages.
