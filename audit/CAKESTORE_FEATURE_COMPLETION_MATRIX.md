# CakeStore — Feature Completion Matrix Across All Roles

**Date:** December 1, 2026 | **Branch:** `development`

| Role | Module | Feature | Status | Evidence | Risk | Missing Work |
|:---|:---|:---|:---|:---|:---|:---|
| **Customer** | Marketplace | Bakery discovery, search, filters, map | **COMPLETE AND VERIFIED** | `CustomerStorefrontController`, `explore/page.tsx`, `BakeryMap.tsx`, `CustomerStorefrontSearchTest` | Low | Fix React `useEffect` deps & `<img>` warnings |
| **Customer** | Storefront | Shop profile, products, variants, add-ons | **COMPLETE AND VERIFIED** | `shop/[id]/page.tsx`, `product/[productId]/page.tsx`, `DeliveryFeeConsistencyRegressionTest` | Low | None |
| **Customer** | Checkout | Guest & authenticated COD / Pickup checkout | **COMPLETE AND VERIFIED** | `CustomerStorefrontService.placeGuestOrder`, `StorefrontCapacityTest`, `CustomerSelfPickupOrderValidationTest` | Low | None |
| **Customer** | Payments | Online Razorpay checkout for bakery orders | **INCOMPLETE** *(Intentionally Disabled)* | `CustomerPaymentController.createCustomerPaymentOrder` returns `400 ONLINE_PAYMENT_UNAVAILABLE` | Medium | Multi-merchant/marketplace split-payouts (Razorpay Route) if online customer pay is desired |
| **Customer** | Auth / OTP | Phone OTP request, verify, `ROLE_CUSTOMER` JWT | **COMPLETE AND VERIFIED** | `GuestOtpService`, `GuestTrackingController`, `GuestTrackingTest`, Stage 1 live `AUTH_IDENTITY` test | Low | None |
| **Customer** | Orders | Order tracking & tax invoice PDF download | **COMPLETE AND VERIFIED** | `orders/[orderNumber]/page.tsx`, `CustomerPrivacySecurityTest`, Stage 0 DTO sanitization | Low | None |
| **Customer** | Refunds | Customer refund request & status UI | **PARTIALLY IMPLEMENTED** | Backend `CustomerPaymentController` secured in Stage 0; **0** frontend calls in `frontend_v2` | High | Build customer refund status/request UI on `/orders/[orderNumber]` |
| **Owner** | Onboarding | Registration, shop creation, KYC upload | **COMPLETE AND VERIFIED** | `onboarding/page.tsx`, `MediaController`, `DocumentAccessController` | Low | None |
| **Owner** | Subscriptions | Plan selection, Razorpay checkout, invoice, cancel | **COMPLETE AND VERIFIED** | `OwnerPaymentController`, `OwnerSubscriptionController`, `SubscriptionService`, `SubscriptionDecouplingTest` | Low | None |
| **Owner** | Catalog | Products, categories, gallery, coupons, slots | **COMPLETE AND VERIFIED** | `ProductService`, `CategoryService`, `OwnerDeliverySlotController`, `ShopAccessValidator` | Low | None |
| **Owner** | Orders | Order lifecycle, status updates, offline collection | **COMPLETE AND VERIFIED** | `OwnerOrderController`, `OrderStateMachineServiceTest`, `dashboard/owner/orders/page.tsx` | Low | None |
| **Owner** | Refunds | Owner refund initiation, approval, reconcile | **PARTIALLY IMPLEMENTED** | `OwnerRefundController` + `RefundLifecycleDomainTest` pass; **0** `/api/owner/refunds` calls in `frontend_v2` | High | Wire owner refund UI to `/api/owner/refunds` |
| **Owner** | Analytics | Dashboard KPIs & revenue analytics | **COMPLETE AND VERIFIED** | `OwnerDashboardService`, `AnalyticsService`, `OwnerDashboardServiceTest`, `AnalyticsServiceTest` | Low | None |
| **Admin** | Governance | Bakery listing, KYC approve/reject, suspend | **COMPLETE AND VERIFIED** | `admin/shops/page.tsx`, `AdminDashboardService`, `Day3AdminGovernanceTest` | Low | None |
| **Admin** | Plans | Subscription plan CRUD & ordering | **COMPLETE AND VERIFIED** | `AdminSubscriptionPlanController`, `AdminSubscriptionPlanControllerTest` | Low | None |
| **Admin** | Payments | Platform payment & ledger oversight | **COMPLETE AND VERIFIED** | `AdminPaymentService`, `AdminLedgerServiceTest`, `AdminLedgerSecurityE2ETest` | Low | None |
| **Admin** | Broadcasts | Idempotent lease-locked admin broadcasts | **COMPLETE AND VERIFIED** | `AdminMessageController`, `BroadcastService`, `admin/messages/page.tsx` | Low | None |
| **Platform** | Security | Stage 0 PII/Swagger + Stage 1 Redis rate limit | **COMPLETE AND VERIFIED** | `Stage0SecurityRemediationTest` (9/9), `Stage1DistributedRateLimitingTest` (8/8), live Redis 2-node test | Low | None |
| **Platform** | Storage | Azure Blob storage (`azure_blob` provider) | **IMPLEMENTED BUT NOT FULLY VERIFIED** | `AzureBlobStorageServiceImpl` exists & configured in `application-prod.yml`; not live-tested against Azure | Medium | Live Azure Blob staging smoke test; remove dead `CloudinaryUploadServiceImpl` |
| **Platform** | Reliability | Webhook DLQ & auto-reconciliation cron | **NOT IMPLEMENTED** | `WebhookController` lacks DLQ retry table; `OwnerRefundController` reconcile is manual/on-demand | Medium | Implement `webhook_dead_letter_events` + retry scheduler |
| **Platform** | CI/CD & QA | Full automated backend + frontend CI gates | **PARTIALLY IMPLEMENTED** | `.github/workflows/ci.yml` runs only `AdminProvisioningPostgresIntegrationTest`; 0 frontend tests | High | Run full backend & frontend lint/build/tests in CI |
