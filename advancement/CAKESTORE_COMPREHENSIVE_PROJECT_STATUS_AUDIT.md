# CakeStore — Comprehensive Read-Only Project Status Audit

**Audit Date:** 17 December 2026  
**Repository:** `d:\PROJECTS\CAKE SAAs1`  
**Git Branch:** `development` (tracking `origin/development`)  
**Scope:** Read-only codebase, database migration, security, financial logic, test, CI/CD, and documentation audit. No source code, migrations, database records, or environment variables were modified.

---

## 1. Executive Summary

CakeStore is a multi-tenant SaaS marketplace and operations platform for bakeries, built as a **Spring Boot 3.3.2 (Java 17) modular monolith** with **PostgreSQL + Flyway (`V1`–`V65`)** and a **Next.js 14.2.5 (App Router, React 18, TypeScript)** frontend (`frontend_v2/`).

### Overall Project Health
- **Core Platform & Marketplace:** Broadly implemented across Customer Marketplace, Bakery Owner Platform, and Super Admin, with **57 backend controllers** across **23 modules** and **48 Next.js App Router pages** (`49` static build routes).
- **Working Tree State:** The `development` branch has **uncommitted M2 (Manual POS)** work (`V65`, `OwnerPosController`, `app/dashboard/owner/pos/`, `OwnerPos.spec.tsx`) plus **4 undocumented/out-of-scope modifications** (`AuthService.java`, `OrderService.java`, `app/login/page.tsx`, `app/dashboard/owner/layout.tsx`).
- **Build & TypeScript Gate:** `npx tsc --noEmit` in `frontend_v2` **currently fails with 5 TypeScript errors** (1 Next.js layout export error in `app/dashboard/owner/layout.tsx` exporting `OwnerAuthGuard`, and 4 type errors in `__tests__/components/owner/OwnerPos.spec.tsx`). `npm run lint` passes (0 errors, 4 warnings) and `npm run test:unit` (Vitest) passes (**23/23 files, 103/103 tests**).
- **Financial & Ledger Architecture:** Two parallel financial tracks exist—the **Order Payment Ledger** (`orders`, `order_payment_transactions`, `order_refund_requests`) and the **Unified Sales Ledger / Manual POS** (`sales_entries`, `sales_entry_items`, `sales_entry_collections`). They are **not automatically synchronized**, and Owner Dashboard / Analytics / Admin GMV still read from `orders` / `order_payment_transactions`, **excluding all Manual POS sales**.
- **Customer Online Payments:** Intentionally **contained/disabled** at checkout (`CustomerStorefrontService.java:1145-1151`, `CustomerPaymentController.java:118-128`, `RazorpayService.java:179-182`); only `COD` and self-pickup orders can be placed.
- **Deployment Readiness:** **Not ready for production launch.** CI/CD only pushes a backend Docker image to Azure Container Registry on manual `workflow_dispatch` (no frontend deployment, no live container deployment), and `CAKESTORE_PROGRESS.md` explicitly marks public launch as deferred.

---

## 2. Current Technical Architecture & Environment

### 2.1 Repository & Working Tree
- **Branch:** `development` (`git status -sb` shows `## development...origin/development`).
- **Modified (unstaged):**
  - `advancement/CAKESTORE_PROGRESS.md`
  - `backend/src/main/java/com/cakeplatform/api/modules/auth/service/AuthService.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/order/service/OrderService.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntry.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesEntryRepository.java`
  - `backend/src/main/java/com/cakeplatform/api/modules/salesledger/SalesLedgerService.java`
  - `frontend_v2/app/dashboard/owner/layout.tsx`
  - `frontend_v2/app/login/page.tsx`
- **Untracked:** M2 Manual POS files (`V65__manual_pos_domain_foundation.sql`, `OwnerPosController.java`, `SalesEntryCollection.java`, `SalesEntryItem.java`, `ManualPosCommands.java`, `ManualPosDtos.java`, `ManualPosPersistenceTest.java`, `ManualPosServiceIntegrationTest.java`, `OwnerPosControllerTest.java`, `frontend_v2/app/dashboard/owner/pos/`, `frontend_v2/components/owner/pos/`, `frontend_v2/lib/api/pos.ts`, `frontend_v2/types/pos.ts`, `frontend_v2/__tests__/components/owner/OwnerPos.spec.tsx`) and `advancement/` reports (`CAKESTORE_M2_1..5_COMPLETION_REPORT.md`, `CAKESTORE_M2_MANUAL_POS_PLAN.md`, `CAKESTORE_CODE_DUPLICATION_AUDIT.md`, `CAKESTORE_OWNER_DASHBOARD_INSPECTION_REPORT.md`).

### 2.2 Backend Architecture (`backend/`)
- **Framework:** Spring Boot `3.3.2` (`spring-boot-starter-parent`), Java `17` (`backend/pom.xml`).
- **Key Dependencies:**
  - Web, JPA, Security, Validation, WebSocket, Actuator, Lombok.
  - PostgreSQL (`42.7.3`), Flyway (`9.22.2`), H2 & Testcontainers PostgreSQL (`1.21.4`) for tests.
  - JWT: `io.jsonwebtoken:jjwt-*` (`0.13.0`).
  - Payments: `com.razorpay:razorpay-java` (`1.4.6`).
  - Storage: Azure Blob (`12.25.1`), Cloudinary (`1.36.0`), local filesystem (`LocalMediaUploadServiceImpl`).
  - Messaging: Twilio (`9.14.1`), `spring-boot-starter-mail` + Resend HTTP API (`EmailService`). *No Fast2SMS.*
  - Rate Limiting & Cache: Bucket4j (`8.9.0`, core + Redis), `spring-boot-starter-data-redis`, `spring-boot-starter-cache`.
  - PDF & Observability: OpenPDF (`1.3.32`), Logstash Logback (`7.4`), Micrometer Prometheus.
- **Database & Flyway:**
  - PostgreSQL (`hibernate.ddl-auto: validate`), Flyway enabled (`V1` through `V65`).
  - Recent migrations: `V60` (retail payment ledger), `V61`–`V62` (backfill execution audit + composite FK), `V63` (refund lifecycle evolution), `V64` (unified sales ledger), `V65` (manual POS domain foundation).
  - Profiles: default (`application.yml`), `prod` (`application-prod.yml` with `StartupValidator`), `e2e` (`application-e2e.yml` on port `8082` targeting `cake_platform_e2e`), `test` (`application-test.properties`).

### 2.3 Frontend Architecture (`frontend_v2/`)
- **Framework:** Next.js `14.2.5` (App Router), React `^18.3.1`, TypeScript `^5`, Tailwind CSS `^3.4.17`.
- **Testing & Lint:** Vitest `^2.1.9` + Testing Library, Playwright `^1.65.2`, Node `node --test` (`.test.mjs` suites), ESLint `^8` (`next/core-web-vitals`).
- **Structure:** 48 `page.tsx` routes across Customer Marketplace, Owner Dashboard (`/dashboard/owner/*`), Super Admin (`/admin/*`), and Auth/Onboarding (`/login`, `/onboarding`, `/forgot-password`, `/reset-password`). 24 API client modules in `lib/api/`, 16 type modules in `types/`.

### 2.4 CI/CD & Deployment
- **`.github/workflows/ci.yml`:**
  - `build-and-test`: Postgres 16 + Redis 7, `mvn -B test` (in-memory rate limit, local storage), builds `cakestore-api:${{ github.sha }}`.
  - `frontend-validation`: `npm ci`, `npm test`, `npm run test:unit`, `npm run lint`, `npx tsc --noEmit`, `npm run build`.
  - `e2e-validation` (push / manual only): Postgres 16 (`5434`), backend `e2e` profile (`8082`), frontend (`3100`), Playwright `npm run test:e2e`.
  - `push-image` (manual `workflow_dispatch` only): Pushes backend image to Azure Container Registry (`crcakestoreprod.azurecr.io/cakestore-api`).
- **`docker-compose.yml`:** Defines `app` (`8081:8080`), `db` (`5434:5432`), `redis` (`6379:6379`). **No frontend service** is defined, and `app` omits `SPRING_PROFILES_ACTIVE`, `RESEND_API_KEY`, `TWILIO_*`, and `AZURE_*` env vars.

---

## 3. Feature-by-Feature Implementation Matrix

Classification key:
- **Implemented & Tested**: Source code + unit/integration/E2E tests exist and pass (or are verified in CI).
- **Implemented (Incompletely Tested)**: Source code exists, but E2E, full-suite, or live integration coverage is missing/deferred.
- **Partially Implemented**: Core exists, but key workflows, integrations, or UI/API wiring are incomplete.
- **Planned (Not Implemented)**: Documented in `CAKESTORE_ROADMAP.md` / `CAKESTORE_MASTER_SPEC.md`, no implementation.
- **Broken / Blocked**: Currently failing build/typecheck, blocked by containment, or has critical defects.

### 3.1 Customer Marketplace
| Feature | Status | Evidence / Notes |
|---|---|---|
| Registration & OTP Authentication | Implemented & Tested | `GuestTrackingController` (`/api/customer/storefront/tracking`), `GuestOtpService`, `CustomerAuthContext`; `CustomerAccountHydrationTest`, `customerAuthContext.spec.tsx`. |
| Location-Based Bakery Discovery | Implemented & Tested | `LocationReferenceController`, `CustomerStorefrontController` (`/search`), `app/explore/page.tsx`; `LocationReferenceApiTest`, `StorefrontLocationDiscoveryTest`. |
| Bakery Profiles & Storefronts | Implemented & Tested | `app/shop/[id]/page.tsx`, `CustomerStorefrontController`, `CustomerGalleryController`; `CustomerStorefrontDetailsTest`. |
| Product Catalogue, Variants & Add-ons | Implemented & Tested | `app/shop/[id]/product/[productId]/page.tsx`, `OwnerProductController`; `ProductServiceTest`, `ProductDietaryClassificationTest`. |
| Cart & Checkout (COD / Pickup) | Implemented & Tested | `CartContext.tsx`, `StorefrontCheckoutTab.tsx`, `CustomerStorefrontService.placeGuestOrder`; `CartAndDrawer.spec.tsx`, `StorefrontCheckoutTab.spec.tsx`. |
| Online Gateway Checkout (Razorpay) | **Broken / Blocked** | Intentionally blocked in `CustomerStorefrontService.java:1145-1151`, `CustomerPaymentController.java:118-128`, `RazorpayService.java:179-182`. |
| Orders, Tracking & Cancellations | Implemented & Tested | `app/orders/[orderNumber]/page.tsx`, `CustomerStorefrontController`, `CustomerPaymentController.cancelCustomerPayment`; `OrderTracking.spec.tsx`. |
| Refund Requests | Implemented & Tested | `CustomerPaymentController.requestRefund` / `getRefundStatus`, `CustomerRefundSection.spec.tsx`, `CustomerRefundControllerTest`. |
| Reviews & Custom Cake Enquiries | Implemented & Tested | `CustomerProductReviewController`, `CustomerInteractionController`; `CustomerFeedbackAndMediaPhase1Test`, `ProductReviewVerificationTest`. |

### 3.2 Bakery Owner Platform
| Feature | Status | Evidence / Notes |
|---|---|---|
| Registration & Onboarding | Implemented (Incompletely Tested) | `AuthController.register`, `app/onboarding/page.tsx` (4-step flow; includes simulated Razorpay fallback when `keyId` is missing/placeholder). |
| KYC / FSSAI Verification | Implemented & Tested | `VerificationController` (`/api/verification`), `DocumentAccessController`; `DocumentSecurityIntegrationTest`. |
| Subscription & Billing | Implemented (Incompletely Tested) | `OwnerPaymentController`, `OwnerSubscriptionController`, `app/dashboard/owner/subscription/page.tsx`; `SubscriptionDecouplingTest`, `StageCPaymentAndSubscriptionTest`. |
| Dashboard & Analytics | **Partially Implemented** | `OwnerDashboardService`, `AnalyticsService`, `app/dashboard/owner/page.tsx`; `DailyKpiGrid.tsx` has `"Ledger integration pending"` placeholders and excludes Manual POS sales. |
| Products & Catalogue Management | Implemented & Tested | `OwnerProductController`, `OwnerCategoryController`, `app/dashboard/owner/products/page.tsx`; `OwnerProducts.spec.tsx`, `OwnerProductControllerTest`. |
| Order Management | Implemented & Tested | `OwnerOrderController`, `OrderService`, `app/dashboard/owner/orders/page.tsx`; `OwnerOrders.spec.tsx`, `OwnerOrderControllerTest`. |
| Manual POS & Unified Sales Ledger | **Broken / Blocked** (Build) | Backend `OwnerPosController` + `OwnerSalesLedgerController` + `V64`/`V65` implemented; `OwnerSalesLedger.spec.tsx` (5/5) & `OwnerPos.spec.tsx` (4/4 Vitest) pass, **but `OwnerPos.spec.tsx` has 4 `tsc --noEmit` errors** and `layout.tsx` fails Next.js typecheck. |
| Delivery & Pickup Slots | Implemented & Tested | `OwnerDeliverySlotController`, `app/dashboard/owner/delivery-slots/page.tsx`; `DeliverySlotCapacityTest`, `OwnerDeliverySlotControllerRegressionTest`. |
| Website / Storefront Management | Implemented & Tested | `OwnerStorefrontController`, `OwnerGalleryController`, `app/dashboard/owner/website/page.tsx`; `OwnerCustomCakesAndWebsite.spec.tsx`, `OwnerWebsiteAtomicSaveTest`. |
| Customer Enquiries & Communication | Implemented & Tested | `OwnerInteractionController`, `OwnerChatController`, `app/dashboard/owner/inquiries/page.tsx`; `OwnerInteractionControllerTest`. |
| Custom Cake Management | Implemented & Tested | `OwnerInteractionController` (`/custom-cakes`), `app/dashboard/owner/custom-cakes/page.tsx`; `CustomCakeOrderLifecycleSyncTest`, `OwnerCustomCakesAndWebsite.spec.tsx`. |

### 3.3 Super Admin
| Feature | Status | Evidence / Notes |
|---|---|---|
| Bakery Management & KYC | Implemented & Tested | `AdminDashboardController`, `DocumentAccessController`, `app/admin/shops/page.tsx`, `app/admin/shops/[id]/page.tsx`; `AdminShopsAndKyc.spec.tsx`. |
| Activation, Suspension & Restrictions | Implemented & Tested | `AdminDashboardController.updateShopStatus` / `updateMarketplaceRestriction`; `Day3AdminGovernanceTest`, `StageBAdminOperationsTest`. |
| Subscription Plan Management | Implemented & Tested | `AdminSubscriptionPlanController`, `app/admin/plans/page.tsx`; `AdminPlans.spec.tsx`, `AdminSubscriptionPlanControllerTest`. |
| Notifications & Broadcasts | Implemented & Tested | `AdminNotificationController`, `AdminMessageController`, `app/admin/messages/page.tsx`, `app/admin/notifications/page.tsx`; `AdminNotificationsAndBroadcasts.spec.tsx`, `BroadcastServiceTest`. |
| Orders, Payments & Refunds | Implemented (Incompletely Tested) | `AdminOrderController`, `AdminPaymentController`, `app/admin/orders/page.tsx`, `app/admin/payments/page.tsx`; `AdminLedgerServiceTest`, `AdminLedgerSecurityE2ETest`. |
| Activity Logs & Security Controls | Implemented & Tested | `AdminDashboardController.getRecentActivity`, `app/admin/security/page.tsx`; `AdminDashboardAndActivity.spec.tsx`, `AdminAuthAndSecurity.spec.tsx`. |

### 3.4 Platform-Wide Capabilities
| Capability | Status | Evidence / Notes |
|---|---|---|
| Multi-tenancy & RBAC | Implemented & Tested | `ShopAccessValidator`, `SecurityConfig`, composite FKs in `V60`–`V62`; `ShopAccessValidatorTest`, `OperationalAccessModelTest`. |
| Subscription Enforcement | Implemented (Incompletely Tested) | `ShopAccessValidator`, `SubscriptionScheduler`, `CustomerStorefrontService.isShopSubscriptionValid`; POS/SalesLedger/Refund controllers use weaker guards (see §6). |
| Payment Gateway (Razorpay) | **Partially Implemented** | Subscription payments active; customer order payments blocked; `ShopPayoutController` uses mock `acc_mock_*` IDs; `SalesSettlementService` has no write endpoints. |
| OTP Delivery & Verification | Implemented & Tested | `GuestOtpService`, `SmsService` (Twilio), `EmailService` (Resend); `OtpRateLimitSecurityTest`, `GuestTrackingRateLimitTest`. |
| Email, SMS & WhatsApp | **Partially Implemented** | Email (Resend/SMTP) and SMS (Twilio) implemented; **no WhatsApp integration**; **no Fast2SMS**. |
| File & Image Storage | Implemented & Tested | `LocalMediaUploadServiceImpl`, `AzureBlobStorageServiceImpl`, `Cloudinary`; `AzureBlobStorageServiceImplTest`, `DocumentSecurityIntegrationTest`. |
| Location / Geocoding Services | Implemented & Tested | `LocationReferenceController`, `GeocodingService`; `LocationHierarchyValidationTest`, `GeocodingLoggingSecurityTest`. |
| Audit Logs & Rate Limiting | Implemented & Tested | `RateLimitingFilter` + Bucket4j (`RedisRateLimitBackend` / `InMemoryRateLimitBackend`), `BackfillExecutionAuditRecord`; `Stage1DistributedRateLimitingTest`, `RateLimitingReverseProxyTest`. |

---

## 4. Backend & Frontend Status

- **Backend (`backend/`):** 23 modules, 57 controllers, 65 Flyway migrations (`V1`–`V65`), 157 test files. Compiles and runs in CI, but local sandbox `mvn test-compile` was blocked by `Access is denied` on `C:\Users\HP\.m2\settings.xml`.
- **Frontend (`frontend_v2/`):** 48 App Router pages, 24 API clients, 23 Vitest spec files, 39 legacy `.test.mjs` files, 22 Playwright specs.
  - **Blocking Build Issue:** `frontend_v2/app/dashboard/owner/layout.tsx` exports `OwnerAuthGuard`, which violates Next.js App Router layout export rules and causes `tsc --noEmit` (`.next/types/app/dashboard/owner/layout.ts`) to fail.
  - **Test Type Error:** `frontend_v2/__tests__/components/owner/OwnerPos.spec.tsx` has 4 `TS2339` errors (`entryMode`, `collections`, `items` on `never`).

---

## 5. Financial Logic Assessment

1. **Dual Unsynchronized Ledgers:**
   - `Order` (`orders`) and `SalesEntry` (`sales_entries`) are separate. Online orders only appear in `sales_entries` after manual `POST /api/owner/sales-ledger/reconcile-orders` (`OwnerSalesLedgerController.reconcileOrders`), which loops without an outer transaction.
   - Manual POS sales (`WALK_IN`, `WHATSAPP`, `PHONE`) write only to `sales_entries` and are **excluded** from `OwnerDashboardService`, `AnalyticsService`, and `AdminDashboardService`.
2. **Calculation Inconsistencies:**
   - `SalesLedgerService.recomputeProjections` (`:235-238`) computes `netRevenue = grossAmount - discountAmount - totalRefunds`, **excluding `deliveryCharge`** (unlike `Order.totalAmount`), and `expectedSettlementAmount` (`:240-244`) **ignores `totalRefunds`**.
   - `SalesLedgerService.reconcileOrder` (`:63, 83-87`) reads `order.subtotal` (ignoring `OrderPriceAdjustment`) and sums `COLLECTION` transactions without subtracting `CORRECTION_REVERSAL`.
   - `AnalyticsService.getDashboardAnalytics` mixes `COLLECTION - CORRECTION_REVERSAL - REFUND` for `totalRevenue` with raw `Order.totalAmount` for `periodRevenue` / `dailyData`.
   - `AdminDashboardService.getPlatformStats` sums `Order.totalAmount` (overstating `PARTIALLY_REFUNDED` orders), while `getShopDetails` uses `order_payment_transactions`.
3. **Missing Safeguards in `SalesLedgerService`:**
   - `voidManualPosSale`, `recordManualRefund`, and `correctManualPosSale` do **not** check `entry.getSourceOrder() == null`, allowing POS mutations on reconciled online orders.
   - `voidManualPosSale` checks `VOIDED` status before `idempotencyKey`, breaking idempotent retries.
   - `recordManualRefund`, `correctManualPosSale`, and `recordRefundAdjustment` look up `idempotencyKey` by `shopId` only, without verifying `salesEntryId` (cross-entry collision risk).
   - `correctManualPosSale` allows reducing `grossAmount` below `collectedAmount` and mutating `VOIDED`/`CANCELLED` entries.
   - `createManualPosSale` does not validate `taxAmount >= 0`, risking 500 `DataIntegrityViolationException` from `V64` check constraint.
4. **Profit / External Channels / Settlements:**
   - No COGS, cost price, or profit margin calculations exist anywhere.
   - `SalesSettlementService` (`createSettlementBatch`, `allocateToSale`) is implemented but **not exposed** via any controller endpoint.
   - `ShopPayoutController` only stores bank/UPI details with mock `acc_mock_*` IDs.

---

## 6. Security & Reliability Findings

1. **Subscription & Tenant Guard Gaps:**
   - `OwnerPosController` and `OwnerSalesLedgerController` use `shopAccessValidator.validateDashboardAccess(...)` (which only blocks `SUSPENDED` shops) instead of `getValidShopForOwner(...)`, allowing **expired/unsubscribed shops** to create/mutate POS and sales ledger records.
   - `OwnerRefundController` calls `shopAccessValidator.getShopByOwnerId(...)` without `validateOrderFulfillmentAccess` or `validateDashboardAccess`, skipping `SUSPENDED` checks.
   - `SubscriptionService.processSuccessfulPayment` creates a new `ACTIVE` subscription without expiring prior `ACTIVE` rows; `OwnerDashboardService.getDashboardStats` reads `findByShopId(shopId).get(0)` (oldest row), showing stale status.
2. **Account Enumeration in `AuthService.java` (Uncommitted):**
   - Uncommitted changes in `AuthService.java` replace `"Invalid user credentials"` with `"Account not registered. Please check your email/mobile or sign up."` and `"Incorrect password. Please try again."`, introducing user enumeration.
3. **Webhook & Legacy Payment Risks:**
   - `WebhookController.handleRazorpayWebhook` (`:155-164`) calls `webhookEventRepository.saveAndFlush` inside `@Transactional` instead of `WebhookEventService.recordEventIfNotExists` (`REQUIRES_NEW`), risking 500 on concurrent duplicate webhooks.
   - `WebhookController` (`:364-376`) skips amount verification if `amount` is absent in JSON.
   - `savePaymentRecordIdempotent` in `WebhookController` and `CustomerPaymentController` looks up `Payment` by `providerPaymentId`/`providerOrderId` without verifying `payment.getShop().getId().equals(order.getShop().getId())`.
4. **Strong Controls Verified:**
   - `SecurityConfig` blocks `/uploads/documents/**` and `/uploads/verifications/**` (`.denyAll()`), enforces HSTS/frame/content-type headers, and gates `/__e2e__/**` to `e2e` profile.
   - `StartupValidator` (`prod`) enforces non-default JWT secret, encryption secret, Razorpay/Resend/Twilio/Azure credentials, and `sms.log-payloads=false`.
   - `RateLimitingFilter` + Bucket4j hashes keys with HMAC-SHA256 and fails closed (`503`) on Redis outage for `AUTH` / `SENSITIVE` endpoints.

---

## 7. Test Evidence & Limitations

| Check | Outcome | Evidence / Scope |
|---|---|---|
| `frontend_v2`: `npx tsc --noEmit` | **FAILED (5 errors)** | Executed this session: 1 error in `.next/types/app/dashboard/owner/layout.ts` (`OwnerAuthGuard` export), 4 errors in `__tests__/components/owner/OwnerPos.spec.tsx`. |
| `frontend_v2`: `npm run lint` | **PASSED (0 errors, 4 warnings)** | Executed this session: 2 `no-img-element` warnings, 2 `react-hooks/exhaustive-deps` warnings. |
| `frontend_v2`: `npm run test:unit` (Vitest) | **PASSED (23/23 files, 103/103 tests)** | Executed this session. |
| `frontend_v2`: `npm test` (`node --test`) | **Not run this session** | 39 `.test.mjs` files exist; not executed in this audit. |
| `frontend_v2`: `npm run build` | **Not run this session** | Likely blocked by `layout.tsx` `OwnerAuthGuard` export error. |
| `frontend_v2`: Playwright E2E | **Not run this session** | 22 spec files exist; `CAKESTORE_M2_5_COMPLETION_REPORT.md` confirms deferred. |
| `backend`: `mvn test-compile` | **Blocked in sandbox** | `Access is denied` reading `C:\Users\HP\.m2\settings.xml`. |
| `backend`: Full `mvn test` | **Not run this session** | 157 test files exist; `CAKESTORE_M2_5_COMPLETION_REPORT.md` ran only 18 targeted M1+M2 tests. |

---

## 8. Incomplete Work & Known Defects

1. **Uncommitted M2 + 4 Out-of-Scope Working-Tree Edits:** M2 Manual POS is uncommitted on `development`, alongside unrecorded edits to `AuthService.java`, `OrderService.java` (deleted `monitorPendingPaymentOrders` body), `login/page.tsx`, and `owner/layout.tsx`.
2. **TypeScript / Next.js Build Failure:** `OwnerAuthGuard` exported from `app/dashboard/owner/layout.tsx` + 4 type errors in `OwnerPos.spec.tsx`.
3. **Owner Dashboard Legacy Placeholders:** `DailyKpiGrid.tsx` (`"Ledger integration pending"`), `Weekly Sales Velocity`, and `Top Selling Cakes` exclude Manual POS.
4. **Customer Online Payments Disabled:** Razorpay customer checkout is blocked by containment.
5. **No Settlement Write API / No Real Payouts / No WhatsApp / No COGS-Profit.**

---

## 9. Documentation Inconsistencies

1. **`CAKESTORE_ROADMAP.md` & `CAKESTORE_MASTER_SPEC.md` vs. `CAKESTORE_PROGRESS.md`:** Roadmap/Spec still state M0–M7 are `Not started` / draft, whereas `CAKESTORE_PROGRESS.md` marks M0, M1, and M2 completed/accepted.
2. **Undocumented Working-Tree Changes:** `AuthService.java`, `OrderService.java`, `login/page.tsx`, and `owner/layout.tsx` modifications are not mentioned in `CAKESTORE_M2_5_COMPLETION_REPORT.md` or `CAKESTORE_PROGRESS.md`.
3. **Stale Root Audits:** `CAKESTORE_EXISTING_FEATURE_AUDIT.md` and `CAKESTORE_MASTER_ONBOARDING_REPORT.md` cite 63 migrations, 55 controllers, 47 pages, and 91 Vitest tests (actual: 65 migrations, 57 controllers, 48 pages, 103 Vitest tests).
4. **`backend/docs/subscription-enforcement-audit-report.md`:** Claims `CustomerStorefrontService.getActiveShop` bypasses subscription checks; actual code (`:211-218`) enforces them.
5. **`backend/docs/guest-tracking-security-audit-report.md`:** Claims `server.forward-headers-strategy: framework` is unverified; actual `application.yml` (`:62`) and `application-prod.yml` (`:47`) set it explicitly.
6. **Fast2SMS:** No Fast2SMS integration or notes exist in the repo; SMS uses Twilio (`SmsService.java`).
7. **`STAGE_F_FINAL_LAUNCH_CERTIFICATION.md`:** Obsolete legacy report (claims 9 migrations and `READY FOR PRODUCTION LAUNCH`).

---

## 10. Recommended Next Priorities

1. **Fix Immediate Build & Working-Tree Hygiene (Before Any New Feature):**
   - Move `OwnerAuthGuard` out of `app/dashboard/owner/layout.tsx` into a component file and fix the 4 type errors in `OwnerPos.spec.tsx` so `npx tsc --noEmit` and `npm run build` pass.
   - Review and either revert or explicitly document/test the 4 out-of-scope edits (`AuthService.java`, `OrderService.java`, `login/page.tsx`, `owner/layout.tsx`), and commit M2 cleanly.
2. **Harden Financial & Subscription Safeguards:**
   - Add `sourceOrder == null` guards to `voidManualPosSale`, `recordManualRefund`, and `correctManualPosSale`; fix `idempotencyKey` scoping by `salesEntryId` and `voidManualPosSale` idempotency order; validate `taxAmount >= 0`.
   - Switch `OwnerPosController` and `OwnerSalesLedgerController` to `getValidShopForOwner`, and add `SUSPENDED` check to `OwnerRefundController`.
   - Fix `WebhookController` `WebhookEventService` (`REQUIRES_NEW`) usage and `amount != null` check.
3. **Run Full CI-Equivalent Verification:**
   - Execute full `mvn -B test`, `npm test`, `npm run test:unit`, `npx tsc --noEmit`, `npm run build`, and Playwright E2E (`e2e` profile) before authorizing M3 (Daily Sales Dashboard).
4. **Proceed to M3 (Daily Sales Dashboard):**
   - Unify `OwnerDashboardService` / `DailyKpiGrid.tsx` to include Manual POS (`sales_entries`) alongside online orders and remove `"Ledger integration pending"` placeholders.
