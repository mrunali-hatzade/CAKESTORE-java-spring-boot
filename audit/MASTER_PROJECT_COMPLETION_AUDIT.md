# CakeStore — Master Project Completion Audit

**Audit Date:** December 1, 2026  
**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Branch:** `development`  
**Audit Mode:** Evidence-Based Read-Only Code & Infrastructure Inspection  
**Overall Verdict:** **CORE PLATFORM SUBSTANTIALLY COMPLETE (~82% Backend/Domain Implemented, ~68% End-to-End Verified); NOT YET READY FOR PUBLIC SAAS LAUNCH WITHOUT CLOSING SPECIFIC GAPS**

---

## 1. Executive Summary & Honest Assessment

CakeStore is a feature-rich multi-tenant bakery SaaS platform built on Java 17 / Spring Boot 3.3.2 / PostgreSQL (63 Flyway migrations) / Redis (Bucket4j) and Next.js 14 App Router. Unlike typical early-stage MVPs, CakeStore has unusually strong **financial ledger invariants** (append-only `order_payment_transactions`, PostgreSQL immutability/capacity triggers, pessimistic order locking), **Stage 0 PII hardening**, and **Stage 1 live-verified Redis distributed rate limiting**.

However, an honest end-to-end audit reveals critical nuances that prevent an unqualified "ready to launch" verdict:
1. **Customer Online Order Payments Are Intentionally Disabled:** `CustomerPaymentController.createCustomerPaymentOrder` (`POST /api/storefront/orders/{orderNumber}/create-payment-order`) returns `400 ONLINE_PAYMENT_UNAVAILABLE`. Customer orders currently operate on **Cash on Delivery (COD) / Store Pickup / Owner-Confirmed Offline Collection** only. (Owner SaaS subscriptions *do* have live Razorpay checkout in `OwnerPaymentController`.)
2. **Refund Lifecycle Backend vs. Frontend Disconnect:** While the backend refund ledger (`OrderRefundRequest`, `OwnerRefundController`, `CustomerPaymentController`, `WebhookController`, V63 migration) is deeply engineered and tested, `frontend_v2` has **zero API calls** to `/api/owner/refunds` or `/api/storefront/orders/{orderNumber}/refund-status|refund-request`. Customers and owners cannot execute the full self-service refund workflow from the UI.
3. **CI/CD Pipeline Gap (`.github/workflows/ci.yml`):** The CI `build-and-test` job runs **only** `AdminProvisioningPostgresIntegrationTest`, skipping 95%+ of backend tests (including `RetailPaymentLedgerPostgresIntegrationTest`, `Stage0SecurityRemediationTest`, `Stage1DistributedRateLimitingTest`) and running **zero** frontend `next lint` / `next build` checks before pushing Docker images to ACR (`crcakestoreprod.azurecr.io`).
4. **Zero Automated Frontend Tests:** `frontend_v2/package.json` defines `"test": "node --test"`, but there are `0` `.test.*` files in `frontend_v2`.
5. **Local Testcontainers Gap:** Real PostgreSQL Testcontainers suites (`AdminProvisioningPostgresIntegrationTest`, `RetailPaymentLedgerPostgresIntegrationTest`) fail on the local Windows host when Docker engine/socket configuration isn't active for Testcontainers, even though `cake-platform-redis` ran cleanly.

---

## 2. Role-by-Role Audit Summary

### A. Customer / Guest Role
- **Completed:** Marketplace discovery (`explore`, search, dietary/open-now filters, geolocation/map), shop storefronts (`/shop/[id]`), product details/variants/add-ons, cart & guest checkout (COD/Pickup with server-side quote/price/slot locking in `CustomerStorefrontService`), guest OTP tracking (`GuestOtpService` + `GuestTrackingController` returning sanitized `StorefrontOrderTrackingResponse` after Stage 0), invoice PDF download, product reviews.
- **Partially Completed / Contained:** Online customer order payment (`create-payment-order` intentionally disabled; `verify-payment` & `cancel-payment` retained for legacy/reconciliation); refund status/request backend endpoints exist and are Stage 0 authenticated, but **no customer refund UI** exists in `frontend_v2/app/orders/[orderNumber]/page.tsx`.
- **Security & Business Logic:** Stage 0 closed unauthenticated `/refund-status` and `/refund-request` phone/email bypass; Stage 1 added `AUTH_IDENTITY` (5/60s per hashed phone) + `AUTH` (10/60s) + `SENSITIVE` (20/60s) distributed Redis rate limiting.

### B. Shop Owner Role
- **Completed:** Registration, onboarding (`/onboarding`), KYC document upload (`MediaController` with magic-byte validation + `DocumentAccessController` HMAC signed URLs), subscription plan purchase/renewal via Razorpay (`OwnerPaymentController`), subscription cancellation at period end (`OwnerSubscriptionController`), daily operations, dashboard & analytics (`OwnerDashboardService`, `AnalyticsService`), products/categories/gallery/coupons/delivery slots CRUD, order management (`/dashboard/owner/orders`), custom cake inquiry conversion (`OwnerInteractionService`), notifications.
- **Tenant & Lifecycle Enforcement:** `ShopAccessValidator.getValidShopForOwner` enforces `SUSPENDED` block, active unexpired subscription, and `ACTIVE` shop status across all operational services. `SubscriptionScheduler` runs daily (`0 0 0 * * ?`) to notify expiring shops (7/5/3/1 days) and expire overdue subscriptions.
- **Incomplete / Missing UI:** Owner refund management UI (`/api/owner/refunds`) is not wired in `frontend_v2/lib/api/owner.ts`; `OwnerRefundController` uses `getShopByOwnerId` rather than blocking `SUSPENDED` shops.

### C. Super Admin Role
- **Completed:** `ROLE_ADMIN` enforcement across `/api/admin/**`, bakery listing/approval/KYC review/suspension/reactivation (`/admin/shops`), subscription plan CRUD (`/admin/plans`), order & payment ledger oversight (`/admin/orders`, `/admin/payments`), review moderation (`/admin/reviews`), admin notifications (`/admin/notifications`), idempotent lease-locked broadcasts (`AdminMessageController` + `BroadcastService`), activity logs, security/settings (`/admin/security`, `/admin/settings`).
- **Risks:** `AdminProvisioningPostgresIntegrationTest` is the only test run in CI; `RateLimitingFilter` does not rate-limit `/api/admin/**` (acceptable for authenticated admins, though login `/api/auth/login` is strictly rate-limited at 10/60s).

---

## 3. Cross-Cutting Technical Audits

1. **Multi-Tenant Isolation:** Strong. Every owner service resolves `Shop` from `CustomUserDetails.getId()` via `ShopAccessValidator`, never trusting frontend `shopId`. V60 PostgreSQL composite keys `(id, shop_id)` and triggers enforce order-tenant matching in the financial ledger.
2. **Authentication & Security:** Strong. JWT with 256-bit secret enforcement in prod, `tokenVersion` invalidation on password change, Stage 0 secured refund endpoints & Swagger fail-closed defaults, Stage 1 live-verified Redis distributed rate limiting (`AUTH`, `AUTH_IDENTITY`, `SENSITIVE`, `STOREFRONT`) with fail-closed `503` on outages.
3. **Database & Financial Integrity:** Strong backend foundation (63 Flyway migrations, `trg_opt_immutable`, `trg_opt_capacity`, `trg_orr_capacity`, pessimistic row locks, webhook HMAC-SHA256 + `webhook_events` deduplication). **Missing:** Webhook Dead-Letter Queue (DLQ) for failed webhook retries.
4. **Storage & Media:** Better than initially assumed — `AzureBlobStorageServiceImpl` (`@ConditionalOnProperty(name = "app.storage.provider", havingValue = "azure_blob")`) IS implemented with `DefaultAzureCredential`, separate public/private containers, and 15-minute User Delegation SAS URLs, and `application-prod.yml` defaults to `azure_blob`. However, `CloudinaryUploadServiceImpl` + `cloudinary-http44` remain in the repo as legacy/unused code, and `AzureBlobStorageServiceImpl` has not been live-tested against a real Azure Storage account in this audit.
5. **Infrastructure, DevOps & Observability:** `docker-compose.yml` (backend + Postgres + Redis) and `backend/Dockerfile` (multi-stage Temurin 17, non-root user) are solid. **Major Gap:** `.github/workflows/ci.yml` only runs 1 test class and skips frontend CI; Prometheus `/actuator/prometheus` is exposed in `application.yml` (`prod` exposes only `health`), and distributed tracing (OpenTelemetry) and verified DB restore drills are absent.
