# CakeStore M4.5 — Pre-Closure Readiness Audit (READ-ONLY)

**Milestone:** M4.5 — Final Subscription Lifecycle Verification & Closure  
**Date:** 20 December 2026  
**Mode:** Strictly READ-ONLY  
**Readiness Verdict:** **PASS (with two environment prerequisites: start Docker Desktop + PostgreSQL/Redis, and run Playwright with `E2E_SKIP_WEBSERVER=1` against the standalone Next.js server)**

---

## 1. Existing Verification Infrastructure

### Backend
- **Build & Test:** Spring Boot `3.3.2`, Java `17`, Maven Surefire `3.2.5` configured in [pom.xml](file:///d:/PROJECTS/CAKE%20SAAs1/backend/pom.xml#L188-L195) with `<argLine>-Duser.timezone=UTC</argLine>`.
- **Database:** PostgreSQL (`test` profile uses Testcontainers / local Docker PostgreSQL + Flyway `V1`–`V65`; `e2e` profile uses `cake_platform_e2e` on `localhost:5434` protected by `E2eDatabaseGuard`).
- **Docker status at audit time:** Docker Desktop daemon is currently stopped (`dockerDesktopLinuxEngine` pipe unavailable); must be started before running Testcontainers integration suites or E2E `cake_platform_e2e`.

### Frontend
- **Scripts ([package.json](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/package.json#L6-L15)):** `lint` (`next lint`), `test` (`node --test`), `test:unit` (`vitest run`), `test:e2e` (`playwright test`).
- **Config:** TypeScript `^5` (`npx tsc --noEmit`), ESLint `^8` (`eslint-config-next 14.2.5`), Vitest `^2.1.9` + `@testing-library/react`, Playwright `^1.65.2` (`chromium`, `workers: 1`).

---

## 2. Exact Test Commands

- **Backend full suite:**
  `mvn -f backend/pom.xml -B test`
- **Backend M4 subscription, scheduler, rollover, discovery, payment, webhook & access suite:**
  `mvn -f backend/pom.xml -B test "-Dtest=SubscriptionLifecycleHardeningIntegrationTest,SubscriptionRolloverAndDiscoveryIntegrationTest,SubscriptionSchedulerTest,BakeryLifecyclePhase1Test,SubscriptionDecouplingTest,StageCPaymentAndSubscriptionTest,OwnerPaymentControllerTest,ShopAccessValidatorTest,OperationalAccessModelTest,WebhookControllerIntegrationTest,StorefrontCacheSubscriptionTest,CustomerFeedbackAndMediaPhase1Test"`
- **Frontend TypeScript, Lint, Node & Vitest:**
  `npx tsc --noEmit`  
  `npm run lint`  
  `npm test`  
  `npm run test:unit`
- **Frontend Production Build & E2E Readiness:**
  `npm run build` (with `NEXT_PUBLIC_API_URL=http://localhost:8082` when targeting E2E)  
  `node e2e/helpers/readiness.mjs`  
  `npm run test:e2e` (with `E2E_SKIP_WEBSERVER=1` and standalone server running on port `3100`)

---

## 3. Existing Coverage

- **Backend M4.2 & M4.3:**
  - `SubscriptionLifecycleHardeningIntegrationTest` (9 tests): same-plan early renewal, different-plan queueing, post-expiry renewal, `/cancel` & `/resume` lifecycle + idempotency + cross-tenant isolation + post-expiry rejection, suspended owner cancellation, admin expired-sub rejection, `PENDING`-only rejection, `/queued` endpoint ordering & isolation, webhook signature/amount/currency/tenant/`FAILED`/`COMPLETED`/duplicate checks, and 3 multi-threaded concurrency tests.
  - `SubscriptionRolloverAndDiscoveryIntegrationTest` (4 tests): exact UTC expiry boundaries, multi-queued chronological rollover, `SUSPENDED`/`INACTIVE` rollover restrictions, concurrent expiry+payment, and `discoverShopsPaged` / `findPopularCities` / `getShopFeedback` filtering.
  - `SubscriptionSchedulerTest` (3 tests): 5-min & daily 00:00 UTC `@Scheduled` config, >100-record bounded batching, failure isolation, cancelled suppression, duplicate reminder prevention.
  - Existing regression suites: `BakeryLifecyclePhase1Test`, `SubscriptionDecouplingTest`, `StageCPaymentAndSubscriptionTest`, `OwnerPaymentControllerTest`, `ShopAccessValidatorTest`, `OperationalAccessModelTest`, `WebhookControllerIntegrationTest`, `StorefrontCacheSubscriptionTest`.
- **Frontend:**
  - `subscriptionUtils.spec.ts` (6 tests): UTC parsing, local formatting, exact expiry, UTC days remaining, header status badges (`ACTIVE`, `PENDING CANCELLATION`, `EXPIRED`, `INACTIVE`, `SUSPENDED`, `ADMIN_VIEW`).
  - `OwnerSubscriptionPage.spec.tsx` (6 tests): `204` `{}` → `null` normalization, active dates, queued plans card, resume + duplicate-click + error handling, `SUSPENDED` restrictions, payment history error/retry + `failureReason`, `Modal` ARIA + `aria-pressed`.
  - `routeGuards.spec.tsx` (5 tests) & Playwright `e2e/specs/owner-dashboard.spec.ts` (expired owner lock on `/products`, `/subscription` accessible).

---

## 4. Missing Coverage

1. **Playwright E2E (`frontend_v2/e2e/specs/`):** No live browser E2E spec exercises `/dashboard/owner/subscription` for:
   - Viewing active plan, start/expiry dates, and billing history/invoice download.
   - Cancelling a subscription (`Cancel Subscription` modal + `Pending Cancellation` banner + header badge) and resuming (`Resume Subscription`).
   - Same-plan renewal / different-plan queued card display in live UI.
   - `SUSPENDED` shop owner visiting `/dashboard/owner/subscription` (renewal disabled, cancel enabled).
2. **Frontend `OwnerLayout` Vitest:** No unit test verifying `OwnerLayout` locks operational routes when `subscription.status === 'EXPIRED'` while `shop.status === 'ACTIVE'`.
3. **Full `mvn -B test` run after M4.3 & M4.4:** Full 1,365+ test backend regression has not yet been re-executed since M4.3 and M4.4 changes.

---

## 5. Playwright Readiness

- **Can Playwright run without changing `playwright.config.ts`?** **Yes, via `E2E_SKIP_WEBSERVER=1`**, **not** via default `webServer`.
  - [next.config.mjs](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/next.config.mjs#L4) configures `output: 'standalone'`.
  - [playwright.config.ts](file:///d:/PROJECTS/CAKE%20SAAs1/frontend_v2/playwright.config.ts#L31) defaults to `npm run start -- -p 3100` (`next start`), which fails under `output: 'standalone'`.
  - Setting `E2E_SKIP_WEBSERVER=1` and starting `node .next/standalone/server.js` (with `PORT=3100`, `public/` and `.next/static/` copied into `.next/standalone/`) + backend `e2e` profile on `8082` (`cake_platform_e2e` on `5434`) passes `e2e/helpers/readiness.mjs` cleanly.

---

## 6. Critical E2E User Journey Matrix

| # | Journey | Frontend Route | Backend Endpoint | Expected DB State | Expected UI State | Test Data | Existing Coverage |
|---|---|---|---|---|---|---|---|
| 1 | New owner subscription purchase | `/dashboard/owner/subscription` | `POST /api/owner/payments/initiate-subscription`, `.../verify-subscription` | `Payment=COMPLETED`, `Subscription=ACTIVE`, `Shop=ACTIVE` | Active plan badge, start/expiry dates | `PENDING` synthetic owner + active plan | Backend integration + Playwright (`owner-dashboard` partial) |
| 2 | Same-plan early renewal | `/dashboard/owner/subscription` | `.../initiate-subscription`, `.../verify-subscription` | Same `ACTIVE` row `expiryDate += days`, `cancelledAt=null` | Extended expiry date, 1 active row | `ACTIVE` owner + same plan | Backend integration |
| 3 | Different-plan purchase & queued | `/dashboard/owner/subscription` | `.../initiate-subscription`, `.../verify-subscription`, `GET /api/owner/subscriptions/queued` | `ACTIVE` unchanged; new `PENDING` row (`startDate=active.expiryDate`) | `Upcoming Scheduled Plan` card with `Scheduled` badge | `ACTIVE` owner + 2nd plan | Backend integration + Vitest |
| 4 | Cancellation before expiry | `/dashboard/owner/subscription` | `POST /api/owner/subscriptions/cancel` | `ACTIVE` row gets `cancelledAt` + `cancellationReason` | Amber banner + `Pending Cancellation` badge + `Resume Subscription` | `ACTIVE` owner | Backend integration |
| 5 | Resume before expiry | `/dashboard/owner/subscription` | `POST /api/owner/subscriptions/resume` | `cancelledAt=null`, `cancellationReason=null`, `expiryDate` preserved | `Active Plan` badge, success banner | Cancelled `ACTIVE` owner | Backend integration + Vitest |
| 6 | Expiry without renewal | `/dashboard/owner/*` | Scheduler `processSubscriptionExpiries` | `Subscription=EXPIRED`, `Shop=EXPIRED` | Lock overlay on `/products`, `/subscription` open | Overdue `ACTIVE` owner | Backend integration + Playwright (`owner-dashboard`) |
| 7 | Automatic queued-plan rollover | `/dashboard/owner/subscription` | Scheduler `processSubscriptionExpiries` | Old `EXPIRED`, queued `PENDING` → `ACTIVE`, `Shop=ACTIVE` | New plan shown as `Active Plan`, queued card cleared | Overdue `ACTIVE` + due `PENDING` | Backend integration |
| 8 | Multiple queued plans | `/dashboard/owner/subscription` | `GET /api/owner/subscriptions/queued`, Scheduler | Only earliest due `PENDING` → `ACTIVE`; later stays `PENDING` | Queued list in chronological `startDate` order | `ACTIVE` + 2 `PENDING` rows | Backend integration + Vitest |
| 9 | Suspended shop with due queued plan | `/dashboard/owner/subscription` | Scheduler, `POST .../cancel` | Queued → `ACTIVE`, `Shop=SUSPENDED` unchanged | `Account Suspended` banner, renewal disabled, cancel enabled | `SUSPENDED` owner | Backend integration + Vitest |
| 10 | Expired owner access restrictions | `/dashboard/owner/products`, `/api/storefront/*` | `ShopAccessValidator`, `ShopRepository` | `Shop=EXPIRED` / `expiryDate <= nowUtc` | Operational routes locked (403); hidden in public search/feedback | `SYNTHETIC_EXPIRED_OWNER` | Backend integration + Playwright (`owner-dashboard`) |
| 11 | Payment history & invoice download | `/dashboard/owner/subscription` | `GET /api/owner/payments`, `GET .../invoice` | `Payment` rows (`COMPLETED`/`FAILED`) | Paginated table, `failureReason`, PDF download | Owner with `COMPLETED` + `FAILED` payments | Backend (`StageCPaymentAndSubscriptionTest`) + Vitest |
| 12 | Cross-tenant subscription protection | `/api/owner/subscriptions/*` | `OwnerSubscriptionController`, `OwnerPaymentController` | No cross-shop mutation or data leak | Owner B sees only own sub/queued/payments | `SYNTHETIC_OWNER` + `SYNTHETIC_SECOND_OWNER` | Backend integration |

---

## 7. Security & Configuration Risks

- **Authentication & Role Enforcement:** `OwnerSubscriptionController` and `OwnerPaymentController` enforce `@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")`; `ShopAccessValidator` enforces 1-shop-per-owner tenant isolation.
- **Payment & Webhook Safeguards:** HMAC-SHA256 verification (`getActiveWebhookSecret()`), `X-Razorpay-Event-Id` deduplication, `PESSIMISTIC_WRITE` (`Shop → Payment → Subscription`), and `FAILED` payment overwrite protection are in place. Non-prod mock signature `"simulated_test_sig"` is gated to `!razorpayService.isConfigured() && isAllowedMockEnvironment()`.
- **External Notification Safeguards:** `application-e2e.yml` disables/mocks external SMS (`log-payloads: true`) and uses synthetic `@e2e.cakestore.test` emails; `E2eDatabaseGuard` blocks non-`cake_platform_e2e` databases.
- **UTC Consistency:** JVM pinned to `UTC` (`CakePlatformApplication`, `pom.xml`, `Dockerfile`), `hibernate.jdbc.time_zone: UTC`, native SQL uses `(NOW() AT TIME ZONE 'UTC')`, and frontend uses `parseSubscriptionUtcDate`.

---

## 8. Recommended M4.5 Execution Order

1. Start Docker Desktop (`cake-platform-db` on `5434` and `cake-platform-redis` on `6379`).
2. Run **full backend Maven suite** (`mvn -f backend/pom.xml -B test`) to verify zero regressions across all 1,365+ tests after M4.2–M4.4.
3. Add Vitest test for `OwnerLayout` `subscription.status === 'EXPIRED'` lock + add isolated Playwright E2E spec `e2e/specs/owner-subscription.spec.ts` covering journeys 4, 5, 9, 10, 11, 12 using synthetic E2E accounts.
4. Run frontend `npx tsc --noEmit`, `npm run lint`, `npm test`, `npm run test:unit`, and `npm run build` (`NEXT_PUBLIC_API_URL=http://localhost:8082`).
5. Start isolated `e2e` backend (`8082`, `cake_platform_e2e`) and standalone frontend (`3100`), verify `node e2e/helpers/readiness.mjs`, and run `npm run test:e2e`.
6. Stop temporary E2E servers and generate final M4.5 closure report.

---

## 9. Readiness Verdict: **PASS**
Ready to execute M4.5 final verification and closure once Docker Desktop is started.
