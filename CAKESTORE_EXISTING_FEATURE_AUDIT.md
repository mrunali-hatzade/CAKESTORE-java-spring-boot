# CakeStore — Existing Feature Audit (Read-Only)

**Audit Scope:** Read-only inspection of `D:\PROJECTS\CAKE SAAs1` (branch `development`). No production code, migrations, or database records were modified.

---

## 1. Project Architecture Overview

- **Backend:** Java 17, Spring Boot 3.3.2, Spring Security (JWT + OTP guest sessions), Spring Data JPA / Hibernate, PostgreSQL 16, Flyway (63 migrations), Redis / Bucket4j (with in-memory fallback), Maven.
- **Frontend:** Next.js 14.2.5 (App Router, 47 routes), R# CakeStore — Focused Existing Website & Custom Cake Feature Audit

## Objective

Perform a detailed, READ-ONLY inspection of the existing Bakery Website Management and Custom Cake Management functionality in the CakeStore repository.

Repository: `D:\PROJECTS\CAKE SAAs1`
Branch: `development`

Do not implement, modify, refactor, delete or migrate anything.

## MODULE A — Bakery Website Management

Inspect the existing owner route:

`/dashboard/owner/website`

Investigate:

1. All frontend components, pages, forms and settings.
2. Backend controllers, services, repositories and APIs.
3. `ShopStorefrontSettings`, `ShopBanner`, `ShopSocialLink` and all related entities.
4. How the owner updates website/storefront information.
5. How these settings appear on the customer-facing `/shop/[id]` storefront.
6. Logo, banner, theme, colours, typography, social links and homepage customisation.
7. Whether bakery owners can customise sections or only update basic information.
8. Whether individual bakery websites and subdomains are supported.
9. Whether custom domain mapping exists.
10. SEO metadata, mobile responsiveness and website preview.
11. Tenant isolation and owner permissions.
12. Existing tests and actual verified workflows.

Produce a capability matrix:

| Capability | Implemented | Partial | Missing | Evidence |
| Website settings | | | | |
| Logo management | | | | |
| Banner management | | | | |
| Branding/theme customisation | | | | |
| Homepage section management | | | | |
| Social links | | | | |
| Website preview | | | | |
| Bakery subdomains | | | | |
| Custom domains | | | | |
| SEO settings | | | | |
| Mobile storefront | | | | |

Do not assume an entity or route proves a complete feature.

## MODULE B — Custom Cake Management

Inspect the existing:

- Customer custom cake request functionality.
- `/dashboard/owner/custom-cakes`
- `CustomerInteractionController`
- `OwnerInteractionController`
- `custom_cake_requests` entity/table and related migrations.
- Related DTOs, services, repositories and frontend components.

Investigate:

1. How customers submit custom cake requests.
2. Available customer fields and cake specifications.
3. Whether image/reference uploads are supported.
4. Whether flavour, size, weight, servings and design preferences exist.
5. Whether owners can view, filter and manage requests.
6. Existing request statuses and permitted transitions.
7. Whether owners can quote custom cake prices.
8. Whether customers can accept or reject quotations.
9. Whether advance and remaining payments can be recorded.
10. Whether production scheduling and delivery dates exist.
11. Whether preparation stages are tracked.
12. Whether customer and owner notifications exist, and whether they are real or simulated.
13. Whether request history and audit trails exist.
14. Tenant isolation and role permissions.
15. Existing automated tests and verified workflows.

Produce a capability matrix:

| Capability | Implemented | Partial | Missing | Evidence |
| Customer request form | | | | |
| Cake specifications | | | | |
| Reference image uploads | | | | |
| Owner request management | | | | |
| Quotation creation | | | | |
| Customer quotation approval | | | | |
| Advance/balance tracking | | | | |
| Production scheduling | | | | |
| Preparation status | | | | |
| Delivery tracking | | | | |
| Notifications | | | | |
| Request history | | | | |

## MODULE C — Integration and Architecture

For both modules, explain:

- Existing reusable frontend components.
- Existing backend services and APIs.
- Existing database tables and relationships.
- Any overlapping functionality.
- Any frontend/backend mismatches.
- Any security or tenant-isolation concerns.
- Any tests that are missing.

## Required Final Report

Create:

`CAKESTORE_WEBSITE_AND_CUSTOM_CAKE_AUDIT.md`

Include:

1. Existing website capabilities.
2. Existing custom cake capabilities.
3. Fully implemented features.
4. Partially implemented features.
5. Backend-only features.
6. Frontend-only features.
7. Missing capabilities.
8. Evidence with exact file paths, class names, API endpoints and test names.
9. Recommended enhancements, clearly separated from existing functionality.
10. Suggested implementation dependencies.

## Strict Safety Rules

- READ-ONLY inspection only.
- No code changes.
- No database modifications.
- No Flyway migrations.
- No changes to subscription plans.
- No external integrations or dispatch.
- No starting new implementation phases.
- No commit, push or deployment.

Finish by providing a concise summary and the report path.

Wait for approval before implementing anything.eact 18, TypeScript, Tailwind CSS.
- **Testing & CI:**
  - Backend: JUnit 5 / Mockito / MockMvc / SpringBootTest + PostgreSQL Testcontainers (`1,334` tests).
  - Frontend: Legacy Node `node --test` (`318` tests), Vitest + React Testing Library (`91` tests across `20` files), ESLint, `tsc --noEmit`, `next build`.
  - Browser E2E: Playwright (`37` tests across `22` specs) against isolated `cake_platform_e2e` (`5434`), backend `8082` (`e2e` profile), frontend `3100`.
  - CI: GitHub Actions (`.github/workflows/ci.yml`) with `build-and-test`, `frontend-validation`, `e2e-validation`, and `push-image`.

---

## 2. Complete Customer Feature Inventory

| Feature | Role | Status | Frontend Evidence | Backend Evidence | DB Evidence | Test Evidence | Missing / Notes |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Marketplace & Bakery Discovery | Customer | **FULLY IMPLEMENTED** | `/`, `/explore`, `BakeryGrid`, `BakeryMap` | `CustomerStorefrontController`, `CustomerStorefrontService`, `LocationReferenceController` | `shops`, `location_*` | `customer-marketplace.spec.ts`, `CustomerStorefront*Test.java` | — |
| Storefront & Product Browsing | Customer | **FULLY IMPLEMENTED** | `/shop/[id]`, `/shop/[id]/product/[productId]` | `CustomerStorefrontController` | `products`, `product_images`, `product_variants`, `product_highlights` | `customer-product-details.spec.ts`, `StorefrontCacheSubscriptionTest` | — |
| Variants & Add-on Selection | Customer | **FULLY IMPLEMENTED** (Customer side) | `/shop/[id]/product/[productId]`, `ProductDetailModal` | `CustomerStorefrontService`, `StorefrontQuoteResponse` | `product_variants`, `product_addons` | `customer-product-details.spec.ts` | Owner UI (`ProductModal.tsx`) lacks add-on authoring |
| Cart & Single-Shop Restriction | Customer | **FULLY IMPLEMENTED** | `CartContext.tsx`, `CartDrawer` | Client-side `localStorage` (`cakestore_v2_cart`) | N/A | `CartAndDrawer.spec.tsx`, `customer-cart.spec.ts` | — |
| COD & Self-Pickup Checkout | Customer | **FULLY IMPLEMENTED** | `StorefrontCheckoutTab.tsx` (`/shop/[id]?tab=checkout`) | `CustomerStorefrontController`, `OrderService` | `orders`, `order_items` | `StorefrontCheckoutTab.spec.tsx`, `customer-checkout.spec.ts` | `/shop/[id]/checkout` is 404 (checkout is `?tab=checkout`) |
| Online Razorpay Checkout | Customer | **DEPRECATED OR DISABLED** | `StorefrontCheckoutTab.tsx` (`aria-disabled="true"`) | `CustomerPaymentController`, `RazorpayService` | `order_payment_intents`, `payments` | `Slice1CustomerPaymentContainmentTest`, `StorefrontCheckoutTab.spec.tsx` | Intentionally disabled during containment |
| Customer OTP Auth & Order Tracking | Customer | **FULLY IMPLEMENTED** | `/orders/[orderNumber]`, `StorefrontTrackOrderTab`, `CustomerAuthContext` | `GuestTrackingController`, `GuestOtpService` | `otp_verifications` | `OrderTracking.spec.tsx`, `customer-order-tracking.spec.ts`, `auth-smoke.spec.ts` | — |
| Customer Refund Request & Tracking | Customer | **FULLY IMPLEMENTED** | `CustomerRefundSection.tsx`, `InitiateRefundModal` | `CustomerPaymentController`, `OrderPaymentLedgerService` | `order_refund_requests`, `order_payment_transactions` | `CustomerRefundSection.spec.tsx`, `customer-refunds.spec.ts`, `CustomerRefundControllerTest` | — |
| Saved Addresses & Profile | Customer | **BACKEND ONLY / PARTIAL** | `CustomerAddressController` / `CustomerProfileController` | `CustomerAddressController`, `CustomerProfileController` | `customer_addresses`, `users` | `CustomerAddressControllerTest`, `CustomerAddressServiceTest` | No dedicated `/profile` or `/addresses` App Router page |
| Product Reviews & Custom Cake Requests | Customer | **FULLY IMPLEMENTED** | `/shop/[id]` tabs, `CustomerInteractionController` | `CustomerProductReviewController`, `CustomerInteractionController` | `product_reviews`, `custom_cake_requests` | `CustomerFeedbackAndMediaPhase1Test`, `ProductReviewVerificationTest` | — |

---

## 3. Complete Bakery Owner Feature Inventory

| Feature | Role | Status | Frontend Evidence | Backend Evidence | DB Evidence | Test Evidence | Missing / Notes |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Owner Login & Auth Guard | Owner | **FULLY IMPLEMENTED** | `/login`, `/dashboard/owner/layout.tsx`, `AuthContext` | `AuthController` (`/api/auth/login`) | `users`, `revoked_tokens` | `routeGuards.spec.tsx`, `auth-smoke.spec.ts`, `owner-dashboard.spec.ts` | — |
| Onboarding & KYC Submission | Owner | **FULLY IMPLEMENTED** | `/onboarding` | `ShopController`, `VerificationController` | `shops`, `business_documents` | `DocumentSecurityIntegrationTest` | — |
| Owner Dashboard & Analytics | Owner | **FULLY IMPLEMENTED** | `/dashboard/owner`, `/dashboard/owner/analytics` | `OwnerAnalyticsController`, `OwnerOperationsController` | `shops`, `orders` | `owner-dashboard.spec.ts` | — |
| Product CRUD, Variants & Stock | Owner | **FULLY IMPLEMENTED** | `/dashboard/owner/products`, `ProductModal.tsx` | `OwnerProductController`, `ProductService` | `products`, `product_variants` | `OwnerProducts.spec.tsx`, `owner-products.spec.ts` | Add-on authoring not in `ProductModal.tsx` |
| Product Media Upload | Owner | **FULLY IMPLEMENTED** | `/dashboard/owner/products`, `MediaController` | `MediaController`, `AzureBlobStorageServiceImpl` / local | `product_images` | `owner-product-media.spec.ts`, `OwnerProducts.spec.tsx` | — |
| Order Lifecycle & Cancellation | Owner | **FULLY IMPLEMENTED** | `/dashboard/owner/orders`, `OrderDetailsModal` | `OwnerOrderController`, `OrderService` | `orders` | `OwnerOrders.spec.tsx`, `owner-orders.spec.ts` | — |
| Refund Review & Offline Dispatch | Owner | **FULLY IMPLEMENTED** | `/dashboard/owner/refunds`, `RefundDetailsModal` | `OwnerRefundController`, `OrderPaymentLedgerService` | `order_refund_requests`, `order_payment_transactions` | `RefundDetailsModal.spec.tsx`, `owner-refunds.spec.ts`, `OwnerRefundControllerTest` | — |
| Delivery Slots, Coupons, Gallery, Reviews, Inquiries, Custom Cakes | Owner | **FULLY IMPLEMENTED** | `/dashboard/owner/{delivery-slots,coupons,gallery,reviews,inquiries,custom-cakes}` | `OwnerDeliverySlotController`, `OwnerCouponController`, `OwnerGalleryController`, `OwnerProductReviewController`, `OwnerInteractionController` | `shop_delivery_slots`, `coupons`, `shop_gallery_items`, `product_reviews`, `custom_cake_requests` | `DeliverySlotCapacityTest`, `GalleryServiceTest`, `OwnerInteractionControllerTest` | — |
| Subscription & Billing | Owner | **PARTIALLY IMPLEMENTED** | `/dashboard/owner/subscription` | `OwnerSubscriptionController` | `subscriptions`, `subscription_plans` | `owner-dashboard.spec.ts`, `SubscriptionDecouplingTest` | Live Razorpay subscription renewal disabled in E2E |
| Owner Chat | Owner | **BACKEND ONLY / PARTIAL** | `OwnerChatController` | `OwnerChatController` | `conversations`, `messages` | — | No dedicated `/dashboard/owner/chat` page |

---

## 4. Complete Super Admin Feature Inventory

| Feature | Role | Status | Frontend Evidence | Backend Evidence | DB Evidence | Test Evidence | Missing / Notes |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Admin Dashboard & Activity Logs | Admin | **FULLY IMPLEMENTED** | `/admin` | `AdminDashboardController`, `ActivityLog` | `activity_logs` | `AdminDashboardAndActivity.spec.tsx`, `admin-dashboard.spec.ts`, `admin-activity.spec.ts` | — |
| Shop Management & Lifecycle | Admin | **FULLY IMPLEMENTED** | `/admin/shops`, `/admin/shops/[id]` | `AdminDashboardController`, `Shop` (`isDeleted`) | `shops` | `AdminShopsAndKyc.spec.tsx`, `admin-shops.spec.ts`, `ShopSerializationTest` | — |
| KYC Document Review | Admin | **FULLY IMPLEMENTED** | `/admin/shops/[id]` | `VerificationController`, `DocumentAccessController` | `business_documents`, `shops` | `AdminShopsAndKyc.spec.tsx`, `admin-kyc.spec.ts`, `DocumentSecurityIntegrationTest` | — |
| Subscription Plan Management | Admin | **FULLY IMPLEMENTED** | `/admin/plans`, `AdminPlanModal` | `AdminSubscriptionPlanController` | `subscription_plans` | `AdminPlans.spec.tsx`, `admin-subscriptions.spec.ts`, `AdminSubscriptionPlanControllerTest` | — |
| Notifications & Broadcasts | Admin | **FULLY IMPLEMENTED** | `/admin/notifications` | `AdminNotificationController`, `BroadcastService` | `admin_notifications`, `broadcast_history` | `AdminNotificationsAndBroadcasts.spec.tsx`, `admin-notifications.spec.ts` | Real email/SMS dispatch disabled in E2E |
| Orders, Payments, Reviews, Feedback, Enquiries, Messages, Settings, Security | Admin | **FULLY IMPLEMENTED** | `/admin/{orders,payments,reviews,feedback,enquiries,messages,settings,security}` | `AdminOrderController`, `AdminPaymentController`, `AdminProductReviewController`, `AdminCommunicationController`, `AdminMessageController`, `AdminSettingsController` | `orders`, `payments`, `product_reviews`, `platform_feedback`, `contact_enquiries`, `global_settings` | `AdminAuthAndSecurity.spec.tsx`, `admin-security.spec.ts`, `AdminSettingsSecurityE2ETest` | — |

---

## 5. Platform-Wide Feature Inventory

- **Authentication & RBAC:** JWT (`JwtService`, `RevokedToken`), Customer OTP (`GuestOtpService`), `SecurityConfig` (`CUSTOMER`, `SHOP_OWNER`, `ADMIN`), verified by `JwtSessionInvalidationAndStabilityTest`, `Stage0SecurityRemediationTest`, `auth-smoke.spec.ts`.
- **Multi-Tenancy & Isolation:** `ShopAccessValidator` + repository `shopId` scoping across owner/admin/refund endpoints; verified by `owner-tenant-isolation.spec.ts`, `refund-security.spec.ts`, `Day3Phase3SecurityE2ETest`.
- **Rate Limiting:** Redis + Bucket4j (`RedisRateLimitBackend`) with in-memory fallback (`InMemoryRateLimitBackend`) for E2E/test; verified by `Stage1DistributedRateLimitingTest`, `OtpRateLimitSecurityTest`, `GuestTrackingRateLimitTest`.
- **Financial Ledger & Idempotency:** `OrderPaymentLedgerService` (`COLLECTION`, `REFUND`, `OrderRefundRequest`, `@Lock(PESSIMISTIC_WRITE)` + `@Transactional`); verified by `OrderPaymentLedgerServiceTest`, `RefundLifecycleDomainTest`, `RetailPaymentLedgerPostgresIntegrationTest`.
- **File Storage & Caching:** Local storage (`./target/e2e-uploads` in E2E) and Azure Blob (`AzureBlobStorageServiceImpl`); Spring Cache (`shopDetails`, `shopProducts`) with subscription-validity condition.
- **Database Migrations:** 63 Flyway SQL migrations (`V1__init_schema.sql` .. `V9__product_categories.sql`) + `E2eDatabaseGuard` (`cake_platform_e2e` fail-closed guard).

---

## 6. Backend API Inventory (55 Controllers)
`AdminChatController`, `AdminCommunicationController`, `AdminDashboardController`, `AdminMessageController`, `AdminNotificationController`, `AdminOrderController`, `AdminPaymentController`, `AdminProductReviewController`, `AdminSettingsController`, `AdminSubscriptionPlanController`, `AuthController`, `CustomerAddressController`, `CustomerGalleryController`, `CustomerInteractionController`, `CustomerMediaController`, `CustomerPaymentController`, `CustomerProductReviewController`, `CustomerProfileController`, `CustomerStorefrontController`, `CustomerStorefrontEnquiryController`, `DevEmailController`, `DocumentAccessController`, `E2eInternalController` (`@Profile("e2e")`), `GuestTrackingController`, `HealthController`, `LegacyPaymentAuditController`, `LocationReferenceController`, `MediaController`, `NotificationController`, `OwnerAccountController`, `OwnerAnalyticsController`, `OwnerCategoryController`, `OwnerChatController`, `OwnerCouponController`, `OwnerCustomerController`, `OwnerDeliverySlotController`, `OwnerFeedbackController`, `OwnerGalleryController`, `OwnerInteractionController`, `OwnerOperationsController`, `OwnerOrderController`, `OwnerPaymentController`, `OwnerProductController`, `OwnerProductReviewController`, `OwnerRefundController`, `OwnerStorefrontController`, `OwnerSubscriptionController`, `PublicContactController`, `PublicPlanController`, `PublicSubscriptionPlanController`, `RazorpayWebhookController`, `ShopController`, `ShopPayoutController`, `VerificationController`, `WebhookController`.

---

## 7. Database Entity & Migration Inventory
- **58 JPA Entities** (`@Entity`) covering users, auth (`OtpVerification`, `PasswordResetToken`, `RevokedToken`), shops (`Shop`, `BusinessDocument`, `ShopDeliverySlot`, `ShopDeliveryConfig`, `ShopBusinessHours`, `ShopBanner`, `ShopGalleryItem`, `ShopPayoutDetails`, `ShopSocialLink`, `ShopStorefrontSettings`, `ShopCustomFormField`, `Coupon`), catalog (`Product`, `ProductVariant`, `ProductAddon`, `ProductImage`, `ProductHighlight`, `ProductCategory`, `ProductReview`), orders/payments (`Order`, `OrderItem`, `Payment`, `WebhookEvent`, `OrderPaymentIntent`, `OrderPaymentTransaction`, `OrderRefundRequest`, `OrderPaymentReconciliation`, `OrderPriceAdjustment`), subscriptions (`Subscription`, `SubscriptionPlan`), communications (`Notification`, `AdminNotification`, `BroadcastHistory`, `ContactEnquiry`, `PlatformFeedback`, `Conversation`, `Message`), locations (`LocationCountry`, `LocationState`, `LocationDistrict`, `LocationCity`, `LocationLocality`, `LocationPincode`, `LocationDatasetMetadata`), and audit/settings (`ActivityLog`, `GlobalSettings`).
- **63 Flyway Migrations** under `backend/src/main/resources/db/migration/`.

---

## 8. Frontend Route & Component Inventory
- **47 App Router Pages** under `frontend_v2/app/`:
  - Public/Customer: `/`, `/explore`, `/shop/[id]`, `/shop/[id]/product/[productId]`, `/checkout`, `/orders/[orderNumber]`, `/pricing`, `/for-owners`, `/how-it-works`, `/contact`, `/privacy`, `/refund-policy`, `/terms`, `/login`, `/forgot-password`, `/reset-password`, `/onboarding`.
  - Owner (`/dashboard/owner/*`): overview, `analytics`, `coupons`, `custom-cakes`, `customers`, `delivery-slots`, `gallery`, `inquiries`, `orders`, `products`, `refunds`, `reviews`, `settings`, `subscription`, `website`.
  - Admin (`/admin/*`): overview, `enquiries`, `feedback`, `messages`, `notifications`, `orders`, `payments`, `plans`, `reviews`, `security`, `settings`, `shops`, `shops/[id]`.

---

## 9. Existing Test Coverage
- **Backend (`mvn -B test`):** `1,334` tests (`0` failures, `0` errors, `0` skipped in R-04.1).
- **Frontend Node (`npm test`):** `318` tests across `28` suites (`0` failures).
- **Frontend Vitest (`npm run test:unit`):** `91` tests across `20` files (`0` failures).
- **Playwright E2E (`npm run test:e2e`):** `37` tests across `22` specs (`37/37` verified in R-04 against `cake_platform_e2e`).

---

## 10–16. Feature Classification Summary
- **10. Fully Implemented:** Marketplace discovery, bakery storefront, product details/variants, cart & single-shop restriction, COD checkout, OTP order tracking, customer/owner refund lifecycle & offline dispatch, owner product/order/slot/coupon/gallery/review management, admin dashboard/shops/KYC/plans/notifications/activity/RBAC.
- **11. Partially Implemented:** Owner subscription renewal (Razorpay disabled in E2E), owner add-on authoring (customer selection exists; `ProductModal.tsx` lacks add-on editor).
- **12. Backend-Only:** `CustomerAddressController`, `CustomerProfileController`, `OwnerChatController`, `AdminChatController` (no dedicated App Router pages).
- **13. Frontend-Only:** None identified without backing APIs.
- **14. Implemented but Unverified:** Automated Razorpay gateway refund webhook reconciliation (`GATEWAY_REFUND` / `RazorpayWebhookController`) in live environments.
- **15. Missing Features:** Owner add-on creation UI in `ProductModal.tsx`; dedicated customer `/profile` and `/addresses` pages; dedicated owner/admin chat UI pages.
- **16. Disabled / Deprecated:** Online Razorpay customer checkout (`StorefrontCheckoutTab.tsx` intentionally disabled).

---

## 17. Known Bugs & Technical Debt
- **Resolved in R-03.4–R-04.1:** `CartContext` stale closure (`itemsRef`), `CustomerStorefrontService` lazy `images`/`highlights`, `products/page.tsx` `inStock ?? availability` fallback + thumbnail consistency, `Shop.isDeleted` `@JsonProperty`, `OwnerRefundController` `@Transactional` locking, `Day3Phase3SecurityE2ETest` & `JwtSessionInvalidationAndStabilityTest` stabilization.
- **Remaining minor debt:** `/shop/[id]/checkout` returns `404` (checkout is `/shop/[id]?tab=checkout`); `39` legacy `.test.mjs` files have partial overlap with Vitest (`R-03.5` rationalization plan documented).

---

## 18. Reusable Components for Future Development
- **Backend:** `ShopAccessValidator`, `OrderPaymentLedgerService`, `E2eDatabaseGuard`, `E2eOtpCaptureService`, `DistributedRateLimitService`, `StorefrontCacheService`, `ActivityLog`.
- **Frontend:** `CartContext`, `AuthContext`, `CustomerAuthContext`, `ConfirmDialog`, `ToastProvider`, `lib/api/client.ts`, `e2e/fixtures/auth.fixture.ts`, `e2e/helpers/catalog-seed.ts`.

---

## 19. Overall Feature Completion Assessment
CakeStore's core multi-tenant SaaS platform (Customer Marketplace + COD Checkout + OTP Tracking + Refunds, Owner Catalog/Orders/Refunds/Operations, Admin Governance/KYC/Plans/Notifications/Audit) is **feature-complete and verified** across `1,334` backend tests, `409` frontend unit/component/Node tests, and `37` Playwright E2E tests. Only secondary backlog items (owner add-on UI, customer profile/address pages, chat UI, and re-enabling online Razorpay checkout) remain outside the current active scope.
