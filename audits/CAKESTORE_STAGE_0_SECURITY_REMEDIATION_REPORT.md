# CakeStore Stage 0 — Critical Security & Privacy Hardening Report

**Date:** December 1, 2026  
**Branch:** `development`  
**Repository:** `D:\PROJECTS\CAKE SAAs1`  
**Scope:** Stage 0 Remediation (`S0.1` Customer PII & Financial Data Protection, `S0.2` Swagger/OpenAPI Production Exposure)

---

## 1. Findings Addressed & Final Classification

| ID | Finding | Final Status | Summary |
|:---|:---|:---|:---|
| **S0.1** | Public storefront order lookup & customer refund/tracking PII exposure | **FIXED AND VERIFIED** | Closed unauthenticated phone/email bypass on refund endpoints, replaced raw `Page<Order>` entity exposure in guest tracking with sanitized `StorefrontOrderTrackingResponse`, added Tier 2 rate limiting on refund endpoints, and removed unused unauthenticated frontend helper. |
| **S0.2** | Swagger / OpenAPI production exposure | **FIXED AND VERIFIED** | Verified no `springdoc-openapi`/`swagger-ui` dependency in `pom.xml`, added fail-closed `springdoc` disabled defaults in `application.yml` and `application-prod.yml`, and enforced explicit `SecurityConfig` access gating for `/v3/api-docs/**` and `/swagger-ui/**`. |

---

## 2. Root Causes Identified

### S0.1 Root Causes
1. **Unauthenticated Refund Endpoint Bypass (`CustomerPaymentController.java`):**
   - `GET /api/storefront/orders/{orderNumber}/refund-status` and `POST /api/storefront/orders/{orderNumber}/refund-request` permitted unauthenticated callers (via `/api/storefront/**` `permitAll`) to access order financial summaries and submit refund requests using only caller-supplied `customerPhone` or `customerEmail` parameters without OTP/JWT verification.
   - `orderRepository.findByOrderNumber(orderNumber)` was invoked prior to identity checks and threw `IllegalArgumentException("Order not found...")` vs `AccessDeniedException`, enabling unauthenticated order number enumeration.
2. **Raw JPA Entity Exposure in Guest Tracking (`GuestTrackingController.java`):**
   - `GET /api/customer/storefront/tracking/orders` returned `Page<Order>` instead of the sanitized `StorefrontOrderTrackingResponse` DTO, exposing internal fields such as `razorpayOrderId` and `paymentNotes` to authenticated customers.
3. **Unused Legacy Frontend Helper (`frontend_v2/lib/api/storefront.ts`):**
   - Contained an unused `getGuestOrder(orderNumber, emailOrPhone)` helper targeting a non-existent `/api/storefront/orders/guest/{orderNumber}` endpoint.
4. **Verified Existing Controls:**
   - `GET /api/storefront/shops/orders/{orderNumber}`, `GET /api/customer/storefront/orders/{orderNumber}`, and `/invoice` in `CustomerStorefrontController.java` already enforced `ROLE_CUSTOMER` JWT authentication and normalized phone matching, returning `StorefrontOrderTrackingResponse`.

### S0.2 Root Causes
1. `springdoc-openapi` is not included in `backend/pom.xml`, so Swagger/OpenAPI endpoints are not currently active.
2. However, `application.yml`, `application-prod.yml`, and `SecurityConfig.java` lacked explicit fail-closed configuration and endpoint-level denial rules if `springdoc` were ever introduced or enabled via environment/profile misconfiguration.

---

## 3. Files Modified & Created

### Backend Modified
- [CustomerPaymentController.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/payment/controller/CustomerPaymentController.java)
- [GuestTrackingController.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/modules/storefront/GuestTrackingController.java)
- [RateLimitingFilter.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/RateLimitingFilter.java)
- [SecurityConfig.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/security/SecurityConfig.java)
- [application.yml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application.yml)
- [application-prod.yml](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/resources/application-prod.yml)

### Frontend Modified
- [storefront.ts](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/storefront.ts)

### Tests Created
- [Stage0SecurityRemediationTest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/modules/security/Stage0SecurityRemediationTest.java)

---

## 4. Backend Changes
1. **`CustomerPaymentController.java`:**
   - Added `requireAuthenticatedCustomerOrder(String orderNumber)`:
     - Rejects unauthenticated/anonymous callers with `AccessDeniedException` (mapped to `401 Unauthorized` by `SecurityConfig`) **before** querying the database.
     - Returns a uniform `AccessDeniedException("Order not found or access denied")` for both missing orders and non-owned orders to prevent order enumeration.
     - Verifies the authenticated caller's normalized mobile or email from `CustomUserDetails` (or `UserRepository` fallback) matches the order's `customerPhone` or `customerEmail`.
   - Applied `requireAuthenticatedCustomerOrder` to both `requestRefund` and `getRefundStatus`.
2. **`GuestTrackingController.java`:**
   - Updated `GET /api/customer/storefront/tracking/orders` to return `Page<StorefrontOrderTrackingResponse>` via `orders.map(StorefrontOrderTrackingResponse::from)` and return `403 Forbidden` if resolved phone is blank.
3. **`RateLimitingFilter.java`:**
   - Added `/refund-status` and `/refund-request` to `isSensitiveEndpoint(uri)` (Tier 2: 20 req/min/IP).
4. **`SecurityConfig.java`, `application.yml`, `application-prod.yml`:**
   - Added `springdoc.api-docs.enabled: ${SPRINGDOC_API_DOCS_ENABLED:false}` and `springdoc.swagger-ui.enabled: ${SPRINGDOC_SWAGGER_UI_ENABLED:false}` in `application.yml`.
   - Hardcoded `springdoc.api-docs.enabled: false` and `springdoc.swagger-ui.enabled: false` in `application-prod.yml`.
   - Added explicit `SecurityConfig` `AuthorizationDecision` rules gating `/v3/api-docs`, `/v3/api-docs/**`, `/swagger-ui/**`, and `/swagger-ui.html` behind `apiDocsEnabled` / `swaggerUiEnabled` (defaulting to `false` -> denied).

---

## 5. Frontend Changes
- Removed the unused `storefrontApi.getGuestOrder(orderNumber, emailOrPhone)` helper from [storefront.ts](file:///D:/PROJECTS/CAKE%20SAAs1/frontend_v2/lib/api/storefront.ts).
- Verified existing customer tracking (`frontend_v2/app/orders/[orderNumber]/page.tsx`, `CustomerOrderLookupModal.tsx`, `StorefrontTrackOrderTab.tsx`, `CustomerAuthContext.tsx`) uses OTP verification (`requestTrackingOtp` / `verifyTrackingOtp`) -> `ROLE_CUSTOMER` JWT -> `ordersApi.getOrderByNumber` / `ordersApi.getMyOrders`.

---

## 6. Security Behaviour Before & After

| Endpoint / Surface | Before Stage 0 | After Stage 0 |
|:---|:---|:---|
| `GET /api/storefront/orders/{orderNumber}/refund-status` | Unauthenticated caller could query refund financials using `customerPhone`/`customerEmail` query params; missing order threw `IllegalArgumentException` (enumeration). | Requires authenticated customer session matching order phone/email; unauthenticated callers receive `401 Unauthorized` before DB lookup; missing/non-owned orders uniformly return `403 Forbidden`. |
| `POST /api/storefront/orders/{orderNumber}/refund-request` | Unauthenticated caller could submit refund requests using `customerPhone`/`customerEmail` in body. | Requires authenticated customer session matching order phone/email (`401`/`403` otherwise). |
| `GET /api/customer/storefront/tracking/orders` | Authenticated `ROLE_CUSTOMER` received raw `Order` JPA entity (`razorpayOrderId`, `paymentNotes`). | Authenticated `ROLE_CUSTOMER` receives sanitized `StorefrontOrderTrackingResponse` DTO. |
| `/v3/api-docs/**`, `/swagger-ui/**` | No `springdoc` dependency, but no explicit YAML disablement or `SecurityConfig` denial rules. | Explicitly disabled by default (`application.yml`), force-disabled in `application-prod.yml`, and denied in `SecurityConfig` unless explicitly enabled. |

---

## 7. Tests Created & Executed

### Exact Commands Executed
1. `cd backend; mvn -s 'C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml' test '-Dtest=Stage0SecurityRemediationTest'`
2. `cd backend; mvn -s 'C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml' test '-Dtest=CustomerOrderIdentitySecurityTest,CustomerPrivacySecurityTest,CustomerStorefrontGuestTrackingTest,GuestTrackingTest,CustomerPaymentControllerTest'`
3. `cd frontend_v2; npm run lint`

### Actual Test Results
- **`Stage0SecurityRemediationTest`**: **9 run, 0 failures, 0 errors, 0 skipped** (`BUILD SUCCESS`, 46.784 s)
  - Unauthenticated `refund-status` with matching phone/email -> `401`
  - Unauthenticated `refund-request` with matching phone/email -> `401`
  - Unauthenticated `refund-status` on non-existent order -> `401`
  - Authenticated customer accessing another customer's `refund-status` -> `403`
  - Authenticated customer accessing own `refund-status` -> `200`
  - `GuestTrackingController /orders` returns sanitized DTO without `razorpayOrderId` or `paymentNotes`
  - `/v3/api-docs`, `/v3/api-docs/swagger-config`, `/swagger-ui/index.html`, `/swagger-ui.html` denied (`401`)
  - `application.yml` and `application-prod.yml` disable `springdoc.api-docs.enabled` and `springdoc.swagger-ui.enabled`
  - `/api/health` remains accessible (`200`)
- **`CustomerPaymentControllerTest`**: **31 run, 0 failures, 0 errors, 0 skipped**
- **`CustomerOrderIdentitySecurityTest`**: **5 run, 0 failures, 0 errors, 0 skipped**
- **`CustomerPrivacySecurityTest`**: **9 run, 0 failures, 0 errors, 0 skipped**
- **`CustomerStorefrontGuestTrackingTest`**: **6 run, 0 failures, 0 errors, 0 skipped**
- **`GuestTrackingTest`**: **11 run, 0 failures, 0 errors, 0 skipped**
- **Total Backend Tests Executed Post-Edit:** **71 run, 0 failures, 0 errors, 0 skipped**

### Tests Blocked / Not Executed
- Testcontainers PostgreSQL integration tests (`*PostgresIntegrationTest`) remain blocked on the local Windows host because the Docker daemon is offline (unchanged from baseline).

---

## 8. Remaining Security Risks & Production Verification Checklist
- **Remaining Risks (Deferred to Stage 1+ per Roadmap):**
  - `RateLimitingFilter` uses in-memory `ConcurrentHashMap` buckets (single-instance effective; requires Redis in Stage 1 for multi-replica scaling).
  - Local filesystem media storage requires cloud blob storage in Stage 2.
- **Production Verification Checklist:**
  - Confirm `SPRING_PROFILES_ACTIVE=prod` is set in Azure Container Apps.
  - Smoke-test `GET /v3/api-docs` and `GET /swagger-ui/index.html` in staging/prod to verify non-200 denial.
  - Smoke-test `GET /api/storefront/orders/{orderNumber}/refund-status` unauthenticated to confirm `401`.

---

**Stage 0 complete. Waiting for user approval before beginning Stage 1 (Redis Integration).**
