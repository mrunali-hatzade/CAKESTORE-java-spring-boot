# CakeStore — M4 Phase 1: Subscription Cancellation Read-Only Audit

**Date:** 2026-12-22  
**Mode:** Strictly Read-Only Audit (no source, test, database, migration, or Git modifications)  
**Target Environment:** Isolated local E2E (`cake_platform_e2e`, PostgreSQL 16, Flyway V68)  
**Branch:** `development` (uncommitted M4/M5/Stage 1–3 working tree preserved)

---

## 1. Executive Summary

CakeStore already has a substantially implemented subscription lifecycle spanning M4.2–M4.4 (cancellation scheduling at period end, cancellation reversal/resume, same-plan early renewal extension, different-plan queued rollover, 5-minute UTC expiry/rollover scheduler, payment initiation/verification, webhook handling, invoice PDF downloads, Super Admin plan management, and tenant-isolated E2E coverage).

However, this read-only audit identifies:
- **Two major policy tensions** between the M4 Phase 1 baseline requirements and the existing implemented code:
  1. **Public storefront visibility after expiry (Baseline #4):** Current backend discovery queries and `CustomerStorefrontService.getActiveShop()` strictly **hide and block** expired shops, whereas Baseline #4 states customers should still view eligible public listings after expiry.
  2. **Owner dashboard access after expiry/cancellation (Baseline #3):** `ShopAccessValidator` intentionally grants `EXPIRED` owners access to Overview, Billing/Renewal, Compliance/Profile, Order Archive, and In-Progress Order Fulfillment (blocking only Catalog/Product/Slot edits and `getValidShopForOwner()`), and `OwnerLayout.tsx` leaves `/orders`, `/subscription`, and `/settings` unlocked.
- **Several concrete technical/financial defects & risks**, including live-plan price display instead of snapshotted `Subscription.amount`, missing partial unique index/CHECK constraints/scheduler index on `subscriptions`, mid-checkout rejection if an admin deactivates a plan, raw JPA entity serialization in `OwnerSubscriptionController`, timezone-naive `new Date()` in the cancel modal, `@Async` non-transactional audit logs, and missing queued-plan cancellation support.

No Critical unauthenticated privilege-escalation or cross-tenant cancel vulnerabilities were found.

---

## 2. Existing Subscription Architecture

| Layer | Key Components | Responsibility |
|---|---|---|
| **Domain / Entity** | `Subscription.java`, `SubscriptionPlan.java`, `SubscriptionStatus.java`, `Payment.java` | Core subscription state, plan pricing/duration, cancellation metadata (`cancelledAt`, `cancellationReason`), payment linkage |
| **Repositories** | `SubscriptionRepository.java`, `SubscriptionPlanRepository.java`, `PaymentRepository.java`, `ShopRepository.java` | Tenant-scoped lookups, scheduler cursor pagination, marketplace discovery SQL filtering |
| **Services** | `SubscriptionService.java`, `SubscriptionScheduler.java`, `ShopStatusManager.java`, `ShopAccessValidator.java`, `RazorpayService.java`, `CustomerStorefrontService.java` | Cancellation, resume, payment completion, rollover, 5-min UTC expiry, daily reminders, shop activation/expiry, access gating, storefront gating |
| **Controllers** | `OwnerSubscriptionController.java`, `OwnerPaymentController.java`, `WebhookController.java`, `RazorpayWebhookController.java` (410 GONE), `AdminSubscriptionPlanController.java` | Owner REST APIs, Razorpay checkout/verify/webhook, Super Admin plan CRUD & reorder |
| **Frontend** | `app/dashboard/owner/subscription/page.tsx`, `app/dashboard/owner/layout.tsx`, `lib/utils/subscription.ts`, `lib/api/owner.ts`, `app/admin/plans/page.tsx` | Owner subscription UI, cancel modal, resume button, queued plans card, payment history + invoice PDF, layout lock overlay, header badge, Admin plan manager |
| **Migrations** | `V3`, `V21`, `V22`, `V29`, `V35`, `V44`, `V47`, `V51`, `V60`, `V62` | Schema evolution through `V68` |

---

## 3. Backend Implementation Findings

- **Subscription Status Enum (`SubscriptionStatus.java`):** `PENDING`, `ACTIVE`, `EXPIRING_SOON`, `EXPIRED`, `GRACE_PERIOD`, `SUSPENDED`, `CANCELLED`.
  - In practice, scheduled cancellation keeps `status = ACTIVE` and sets `cancelledAt` + `cancellationReason`. When `expiryDate <= now`, `SubscriptionScheduler` marks it `EXPIRED`. Thus `CANCELLED` is unused in the normal owner-cancel flow.
- **Cancellation & Resume (`SubscriptionService.java`):**
  - `cancelSubscription(userId, reason)`: acquires `PESSIMISTIC_WRITE` lock on `Shop`, fetches latest `ACTIVE` row, verifies `expiryDate > nowUtc()`, is idempotent when `cancelledAt != null`, truncates reason to 500 chars (default `"Cancellation requested by bakery owner"`), persists `cancelledAt`/`cancellationReason`, logs `SUBSCRIPTION_CANCELLATION_SCHEDULED` (`@Async`), sends owner notification confirming access until `expiryDate`.
  - `resumeSubscription(userId)`: acquires `Shop` lock, verifies unexpired `ACTIVE`, idempotent if `cancelledAt == null`, clears `cancelledAt`/`cancellationReason`, logs `SUBSCRIPTION_CANCELLATION_REVERSED`, sends owner notification.
- **Renewal & Rollover (`SubscriptionService.processSuccessfulPayment`):**
  - Consistent lock order: `Shop -> Payment -> Subscription`.
  - Idempotent on `payment.status == "COMPLETED"`.
  - Closes overdue `ACTIVE` rows (`EXPIRED`).
  - **Same plan + unexpired active:** extends `expiryDate` by `plan.durationDays` and clears `cancelledAt`/`cancellationReason`.
  - **Different plan + unexpired active:** creates queued `PENDING` subscription stacked after the latest queued/active `expiryDate`.
  - **No active sub:** creates new `ACTIVE` subscription starting `nowUtc()`.
  - Preserves `SUSPENDED`, `INACTIVE`, and soft-deleted shop statuses; only `EXPIRED`/`PENDING` shops are promoted to `ACTIVE` via `ShopStatusManager.activateShop()`.
  - Evicts storefront caches (`evictShopDetails`, `evictShopProducts`).
- **Scheduler (`SubscriptionScheduler.java`):**
  - `processSubscriptionExpiries()` runs every 5 minutes (`0 */5 * * * ?`, UTC) with keyset pagination (`BATCH_SIZE = 100`) to expire overdue `ACTIVE` rows and promote due queued `PENDING` rows.
  - `sendDailyExpiryReminders()` runs daily at `00:00 UTC` sending reminders at 7, 5, 3, and 1 days remaining. Correctly skips rows with `cancelledAt != null`. Deduplicates via `NotificationRepository.existsByRecipientIdAndTypeAndReferenceIdAndMessageContaining(...)`.
- **Payment Initiation, Verification & Webhooks:**
  - `OwnerPaymentController.initiateSubscriptionPayment()` creates a `PENDING` `Payment` with server-authoritative `plan.getPrice()`, rejects `SUSPENDED` shops via `validateBillingAccess()`, and blocks mock mode outside `test`/`dev`/`local` (e.g., `e2e`, `staging`, `prod` cannot use mock mode).
  - `OwnerPaymentController.verifySubscriptionPayment()` checks HMAC-SHA256 signature, verifies order details with Razorpay (`orders.fetch()`), verifies shop ownership, `plan.getId()`, and `plan.getPrice()`.
  - `WebhookController.handleRazorpayWebhook()` verifies HMAC-SHA256 against raw body, checks `X-Razorpay-Event-Id` idempotency in `webhook_events`, validates `shop_id`, `plan_id`, `amount` (paise), and `currency`. Handles both `payment.captured` and `payment.failed`. Legacy `/api/webhooks/razorpay-v2` explicitly returns `410 Gone`.
- **Super Admin Plan Pricing (`AdminSubscriptionPlanController.java`):**
  - `@PreAuthorize("hasAuthority('ROLE_ADMIN')")` at `/api/admin/plans`.
  - Supports list, create, update, status toggle, and atomic reorder. Validates non-empty name, non-negative price, positive `durationDays`, and billing cycle in `monthly`/`yearly`.
- **Access Gating (`ShopAccessValidator.java`):**
  - Strictly enforces 1 shop per owner (`getShopByOwnerId`).
  - `getValidShopForOwner()` and `validateCatalogAccess()` block `SUSPENDED`, `EXPIRED`, `CANCELLED`, or null/past `expiryDate`.
  - `validateDashboardAccess()`, `validateBillingAccess()`, `validateComplianceAccess()`, `validateOrderFulfillmentAccess()`, and `validateOrderArchiveAccess()` **allow** `EXPIRED` owners and block only `SUSPENDED`.
- **Public Marketplace Visibility (`CustomerStorefrontService.java`, `ShopRepository.java`):**
  - `getActiveShop()` calls `isShopSubscriptionValid(shopId)` and throws `"Storefront is currently unavailable due to an expired subscription"`.
  - `searchShops()` filters out shops without a valid subscription.
  - Native SQL queries in `ShopRepository` (`findPopularCities`, `findNearbyActiveShopsOrderByDistance/Rating/Newest`, `countNearbyActiveShops`, etc.) all require `s.status = 'ACTIVE'` AND `EXISTS (SELECT 1 FROM subscriptions sub WHERE sub.shop_id = s.id AND sub.status = 'ACTIVE' AND sub.expiry_date > (NOW() AT TIME ZONE 'UTC'))`.
- **Audit Logging:**
  - `ActivityLoggerService.logActivity(...)` is `@Async`, so subscription audit entries are not atomic with the DB transaction.
  - `adminNotificationService.dispatchAdminNotification(...)` errors are silently swallowed (`catch (Exception ignored) {}`).

---

## 4. Frontend Implementation Findings

- **Owner Subscription Page (`frontend_v2/app/dashboard/owner/subscription/page.tsx`):**
  - Displays current active plan, status badge (`Active Plan`, `Pending Cancellation`, `Expiring Soon`, `License Expired`, `Payment Required`, `Shop Suspended`, `No Active Plan`), start/expiry dates, remaining days, queued upcoming plans card, monthly/yearly toggle, plan cards, paginated payment history table, failure reasons, and PDF invoice download button.
  - Cancellation modal clearly communicates access continues until period end, no immediate refund, optional 500-char reason, and confirmation button.
  - Resume button appears both in the persistent cancellation notice banner and in the active plan card.
  - `SUSPENDED` banner disables renewals while keeping cancellation available.
  - **Issue:** Line 1095 in the cancel modal uses `new Date(subscription.expiryDate).toLocaleDateString(...)` instead of `formatSubscriptionDate()`, risking off-by-one timezone date rendering compared to the rest of the page.
  - **Issue:** Line 662 displays `subscription?.plan?.price` (live plan price) instead of snapshotted `subscription?.amount`.
- **Dashboard Lock & Header (`frontend_v2/app/dashboard/owner/layout.tsx`, `lib/utils/subscription.ts`):**
  - `isDashboardLocked` exempts `/subscription`, `/settings`, and (for `EXPIRED`/`INACTIVE`) `/orders`. Locks all other operational routes with a modal CTA to `/dashboard/owner/subscription`.
  - Header badge uses `getSubscriptionHeaderInfo()` which checks UTC expiry client-side via `isSubscriptionExpiredAt()` and displays `PENDING CANCELLATION` / `Cancels in N days` when `cancelledAt` is set.
- **Admin Plan Manager (`frontend_v2/app/admin/plans/page.tsx`):**
  - Allows creating, editing, toggling active status, and reordering monthly/yearly plans.

---

## 5. Database and Migration Findings

Verified read-only against `cake_platform_e2e` (`SELECT current_database() = 'cake_platform_e2e'`).

| Table | Verified Columns & Constraints | Gaps / Observations |
|---|---|---|
| `subscriptions` | `id` PK, `shop_id` FK (`ON DELETE CASCADE`), `plan_id` FK, `status` `varchar(50)`, `amount` `numeric(10,2)`, `start_date`, `expiry_date`, `auto_renew` (`false`), `cancelled_at`, `cancellation_reason` `varchar(500)`, `created_at`, `updated_at`. Index: `idx_subscriptions_shop_id`. | **Missing** partial unique index `(shop_id) WHERE status = 'ACTIVE'`. **Missing** CHECK constraint on `status` and `amount`. **Missing** composite index `(status, expiry_date)` for scheduler polling. All timestamps are `timestamp without time zone` (UTC by convention). |
| `subscription_plans` | `id` PK, `name`, `description`, `price`, `currency`, `duration_days`, `features`, `is_active`, `billing_cycle`, `display_order`, timestamps. | Clean. Referenced by `subscriptions.plan_id` and `payments.plan_id`. |
| `payments` | `id` PK, `shop_id` FK, `subscription_id` FK (`ON DELETE SET NULL`), `plan_id` FK, `amount`, `currency`, `provider`, `provider_order_id`, `provider_payment_id`, `status`, `failure_reason`, `paid_at`, timestamps. Unique partial index `uq_payments_provider_payment_id` (`WHERE provider_payment_id IS NOT NULL`), unique constraint `uq_payments_id_shop_id`. | Strong duplicate-payment protection on `provider_payment_id`. Missing CHECK constraint on `status`/`amount`. |

---

## 6. Security and Financial Checks

| Check | Result | Notes |
|---|---|---|
| Cross-shop cancel/resume | **PASS** | `SubscriptionService` resolves shop strictly from authenticated `userId` (`getShopByOwnerId`). |
| Customer access to owner endpoints | **PASS** | `OwnerSubscriptionController` and `OwnerPaymentController` require `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")`. |
| Cancelled subscription dashboard access | **POLICY** | Scheduled cancellation retains access until `expiryDate` by design; post-expiry retains limited routes (`/orders`, `/settings`, `/subscription`). |
| Authoritative payment verification | **PASS** | Server-side price lookup, HMAC-SHA256 verification, Razorpay `orders.fetch()` amount/currency verification, webhook raw-body signature verification. |
| Duplicate callbacks / idempotency | **PASS** | `webhook_events.event_id` unique check, `payments.provider_payment_id` partial unique index, `PESSIMISTIC_WRITE` lock on `Shop` and `Payment`. |
| Renewal handling | **PASS** | Same-plan extends & clears cancellation; different-plan queues `PENDING` without overwriting active term. |
| Payment/refund side effects on cancel | **PASS** | Cancellation never mutates `payments` or issues automatic refunds. |
| Pricing-change impact on existing subs | **PARTIAL** | DB `subscriptions.amount` snapshots the paid price, **but UI displays live `plan.price` instead of `amount`**. |

---

## 7. Requirement-by-Requirement Status Matrix

| # | Baseline Requirement | Status | Notes |
|---|---|---|---|
| 1 | ₹350/month baseline SaaS pricing | **Implemented and verified** | Seeded in `V21__seed_subscription_plans.sql` (₹350 monthly / ₹3,500 yearly). |
| 2 | Subscription status independent from shop status | **Implemented and verified** | Separate `subscriptions.status` and `shops.status`; `SUSPENDED`/`INACTIVE`/deleted preserved on renewal & expiry. |
| 3 | Owners lose dashboard access on expiry/cancel | **Business policy requiring confirmation** | Cancellation keeps access until period end; expiry locks most routes but **allows** Overview API, `/orders`, `/settings`, `/subscription`. |
| 4 | Customers view eligible public listings after expiry | **Business policy requiring confirmation (Conflict)** | Code **actively hides and blocks** expired shops in both `CustomerStorefrontService` and `ShopRepository` discovery queries. |
| 5 | Renewal restores eligible owner dashboard access | **Implemented and verified** | `processSuccessfulPayment` calls `shopStatusManager.activateShop()` for `EXPIRED`/`PENDING` shops and evicts cache. |
| 6 | Pricing configurable by Super Admin | **Implemented and verified** | `AdminSubscriptionPlanController` + `app/admin/plans/page.tsx`. |
| 7 | Payment and subscription status consistency | **Partially implemented** | Locked transactional updates & webhook idempotency work; mid-checkout deactivation check in `verifySubscriptionPayment` risks rejecting paid orders. |
| 8 | Cancellation, expiry, renewal, payment auditable | **Partially implemented** | Logged via `ActivityLoggerService`, **but `@Async` is non-transactional** and admin notification errors are swallowed. |
| 9 | Do not assume refund/proration/grace/auto-renew policies | **Confirmed (Not implemented)** | `auto_renew` is unused (`false`); no proration, grace-period automation, or automatic refunds exist. |
| 10 | Tenant isolation & E2E coverage | **Implemented and verified** | Covered by `SubscriptionLifecycleHardeningIntegrationTest`, `SubscriptionRolloverAndDiscoveryIntegrationTest`, `SubscriptionSchedulerTest`, and `owner-subscription-lifecycle.spec.ts`. |

---

## 8. Confirmed Defects and Risks

| ID | Severity | Status | Location | Existing vs Expected Behavior |
|---|---|---|---|---|
| **D-1** | **High** | Confirmed (Policy Conflict) | `CustomerStorefrontService.java` (`getActiveShop`, `isShopSubscriptionValid`), `ShopRepository.java` (discovery SQL) | Expired shops are completely hidden/blocked from customers. Conflicts with Baseline #4 unless Baseline #4 is revised. |
| **D-2** | **High** | Confirmed | `OwnerPaymentController.java` (`verifySubscriptionPayment`, ~line 230) | Rejects verification if `!plan.getIsActive()`. If an admin deactivates a plan while an owner is paying, a legitimately captured Razorpay payment fails verification. |
| **D-3** | **Medium** | Confirmed | `SubscriptionService.java` (`getActiveSubscription`, line 60–63) | Returns `ACTIVE` row even if `expiryDate <= nowUtc()` until the 5-minute scheduler runs. Should filter `expiryDate > nowUtc()`. |
| **D-4** | **Medium** | Confirmed | `ShopAccessValidator.java` (`getValidShopForOwner`, `validateCatalogAccess`) | Uses `findFirstByShopIdOrderByCreatedAtDesc` with only `PENDING` fallback; can falsely lock a shop if a newer non-`ACTIVE` row coexists with an unexpired `ACTIVE` row. |
| **D-5** | **Medium** | Confirmed | `subscriptions` table (`V3`/`V47`) | No partial unique index `(shop_id) WHERE status = 'ACTIVE'`, no CHECK constraints on `status`/`amount`, no composite index `(status, expiry_date)` for scheduler polling. |
| **D-6** | **Medium** | Confirmed | `owner/subscription/page.tsx` (line 662), `SubscriptionService.java` (`getQueuedSubscriptions`, line 80–82) | Displays live `plan.price` instead of snapshotted `subscription.amount`; admin price changes retroactively alter displayed historical/queued prices. |
| **D-7** | **Medium** | Confirmed | `SubscriptionService.java` (`activityLogger.logActivity`) | Uses `@Async` audit logging; audit records are not transactionally bound to cancel/resume/expire/renew commits. |
| **D-8** | **Low** | Confirmed | `owner/subscription/page.tsx` (cancel modal line ~1095) | Uses `new Date(subscription.expiryDate)` without `formatSubscriptionDate()` UTC normalization. |
| **D-9** | **Low** | Confirmed | `OwnerSubscriptionController.java` | Serializes raw JPA `Subscription` entity directly rather than a dedicated response DTO. |
| **D-10** | **Low** | Confirmed | `OwnerPaymentController.java` (`initiateSubscriptionPayment`) | Repeated calls create multiple `PENDING` `Payment` rows with no idempotency/reuse guard. |
| **D-11** | **Low** | Confirmed | `SubscriptionService.java` (`adminNotificationService`) | Empty `catch (Exception ignored) {}` blocks suppress notification failures without logging. |

---

## 9. Business Decisions Requiring Clarification

Before implementing M4 Phase 2+, confirm the following policies explicitly:

1. **Public Storefront Visibility After Expiry (Baseline #4):** Should expired bakeries **remain hidden** (current implemented M4.3 behavior) or **remain publicly browsable in read-only mode** with ordering disabled?
2. **Post-Expiry Owner Dashboard Access (Baseline #3):** Confirm whether `EXPIRED` owners should **retain** read/fulfillment access to `/orders`, `/settings`, and `/subscription` (current behavior) or be strictly locked out of everything except `/subscription`.
3. **Cancellation of Queued `PENDING` Plans:** Should owners be allowed to cancel a queued plan before its `startDate`, and if so, what is the refund/credit policy?
4. **Refund / Proration Policy:** Confirm that cancellation remains strictly end-of-term with **no proration and no automatic refund**.
5. **Grace Period Policy:** Confirm whether `SubscriptionStatus.GRACE_PERIOD` should stay unused (hard cutoff at `expiryDate`) or be enabled with a specific number of days.
6. **Auto-Renewal / Mandates:** Confirm whether `subscriptions.auto_renew` stays manual-only (`false`) or whether Razorpay Subscriptions/UPI Autopay is planned.
7. **Suspending Shops & Cancellation:** Confirm whether `SUSPENDED` owners should remain permitted to cancel an existing `ACTIVE` subscription.

---

## 10. Recommended Implementation Sequence

1. **Lock business decisions** (Section 9, especially #1 Public Visibility and #2 Post-Expiry Access).
2. **Fix payment verification safety (D-2):** Validate `plan` existence/match from the `PENDING` payment record rather than rejecting deactivated plans mid-checkout.
3. **Add DB integrity & scheduler index migration (D-5):** Partial unique index on `subscriptions(shop_id) WHERE status = 'ACTIVE'`, composite index on `subscriptions(status, expiry_date)`, and CHECK constraints.
4. **Harden active-subscription lookups (D-3, D-4):** Filter `expiryDate > nowUtc()` in `getActiveSubscription()` and prefer unexpired `ACTIVE` rows in `ShopAccessValidator`.
5. **Fix price snapshot display (D-6) & cancel modal UTC formatting (D-8).**
6. **Switch subscription lifecycle audit logs to `logActivitySync(...)` (D-7) & log swallowed notification exceptions (D-11).**
7. **Optional cleanup:** Introduce `SubscriptionResponse` DTO (D-9), pending-payment reuse/idempotency (D-10), and queued-plan cancellation if approved in Section 9 #3.

---

## Final Verdict

**`READY WITH BUSINESS DECISIONS REQUIRED`**
