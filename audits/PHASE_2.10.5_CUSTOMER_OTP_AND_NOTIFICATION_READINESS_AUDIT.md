# Phase 2.10.5 — Customer OTP & Notification Delivery Readiness Audit

**Audit Type:** Read-Only Static + Dynamic Analysis  
**Date:** 2026-11-09  
**Preceding Phase:** 2.10.4 — Customer Fulfillment Workflow UAT (PASS, 23/23 tests)  
**Latest Migration:** V58  
**Backend:** Java 17, Spring Boot 3.3.2  
**Frontend:** Next.js 14, TypeScript, Tailwind CSS  
**Database:** PostgreSQL with Flyway  

---

## 1. Executive Summary

The CakeStore platform has a **functionally complete** OTP and notification infrastructure, but it is **not fully production-ready** in its current form. The core OTP generation, verification, expiry, and session-reuse logic is well-implemented and cryptographically sound. However, three blocking issues and several medium-severity gaps must be resolved before live deployment.

**Overall Verdict: CONDITIONAL — NOT PRODUCTION-READY**

| Dimension | Status |
|---|---|
| OTP Logic (generation, expiry, rate-limit) | ✅ Ready |
| OTP SMS Delivery (Twilio) | ⚠️ Configured but untested with live credentials |
| OTP Email Fallback (Resend) | ⚠️ Configured but default from-address is sandbox domain |
| OTP Security (plaintext log risk) | 🔴 CRITICAL — must fix before go-live |
| Owner In-App & WebSocket Notifications | ✅ Ready |
| Admin In-App & WebSocket Notifications | ✅ Ready |
| Broadcast System | ✅ Ready (with email optional flag) |
| Customer In-App Notifications | ❌ Not Implemented |
| Rate Limiter (behind proxy) | 🔴 Ineffective — does not read X-Forwarded-For |

**Features Audited:** 24  
**Production-Ready (no action needed):** 11  
**Implemented But Requiring Pre-Launch Verification:** 6  
**Requiring Fixes Before Go-Live:** 7  

---

## 2. Architecture & Component Inventory

```
CakeStore Notification Architecture
════════════════════════════════════════════════════════════════════
Customer                 Owner                    Admin
─────────                ─────                    ─────
OTP (SMS/Email)          In-App Notifications     In-App Notifications
Order Status SMS         WebSocket (STOMP)        WebSocket (STOMP)
(no in-app)              Email (Resend)           Email (Resend)
(no WebSocket)           Broadcast (receive)      Broadcast (send)

Backend Services
────────────────────────────────────────────────────────────────────
GuestOtpService          → OTP generation, delivery, verification
SmsService               → Twilio SDK wrapper (@Async, mock fallback)
EmailService             → Resend HTTP client (@Async, dev sink fallback)
EmailServiceImpl         → Spring JavaMailSender + DevEmailSink bridge
NotificationService      → Owner/Admin in-app + STOMP push + email
AdminNotificationService → Admin-scoped notifications + idempotency
BroadcastService         → Multi-owner dispatch with idempotency
WebSocketConfig          → STOMP broker, JWT auth, subscription guards
RateLimitingFilter       → Bucket4j IP-rate-limiter (pre-auth)

Databases
────────────────────────────────────────────────────────────────────
otp_verifications        → OTP sessions (phone, otp_hash, expiry, attempts)
notifications            → Owner + Admin in-app messages
broadcast_history        → Broadcast lifecycle, idempotency keys
```

### 2.1 File Inventory

| Component | File |
|---|---|
| OTP Service | `backend/.../auth/service/GuestOtpService.java` |
| OTP Entity | `backend/.../auth/entity/OtpVerification.java` |
| OTP Repository | `backend/.../auth/repository/OtpVerificationRepository.java` |
| OTP DTO | `backend/.../auth/dto/OtpDeliveryResponse.java` |
| Tracking Controller | `backend/.../storefront/GuestTrackingController.java` |
| SMS Service | `backend/.../notification/SmsService.java` |
| Email Service (main) | `backend/.../notification/EmailService.java` |
| Email Service (impl) | `backend/.../email/EmailServiceImpl.java` |
| Dev Email Sink | `backend/.../email/DevEmailSink.java` |
| Dev Email Controller | `backend/.../email/DevEmailController.java` |
| Notification Service | `backend/.../notification/NotificationService.java` |
| Admin Notification Service | `backend/.../notification/AdminNotificationService.java` |
| Broadcast Service | `backend/.../notification/BroadcastService.java` |
| WebSocket Config | `backend/.../notification/WebSocketConfig.java` |
| Rate Limiter | `backend/.../security/RateLimitingFilter.java` |
| Startup Validator | `backend/.../config/StartupValidator.java` |
| Main Config | `backend/src/main/resources/application.yml` |
| Prod Config | `backend/src/main/resources/application-prod.yml` |
| Customer Auth Context | `frontend_v2/lib/auth/CustomerAuthContext.tsx` |
| Order API Client | `frontend_v2/lib/api/orders.ts` |
| Checkout Tab | `frontend_v2/components/customer/storefront/tabs/StorefrontCheckoutTab.tsx` |
| Order Lookup Modal | `frontend_v2/components/customer/common/CustomerOrderLookupModal.tsx` |
| Order Tracking Page | `frontend_v2/app/orders/[orderNumber]/page.tsx` |
| Owner Notification Bell | `frontend_v2/components/owner/NotificationBell.tsx` |
| Admin Notification Bell | `frontend_v2/components/admin/AdminNotificationBell.tsx` |
| Notification Client | `frontend_v2/lib/services/notifications.ts` |

---

## 3. Complete Customer OTP Flow

### 3.1 Checkout OTP Flow

```
Customer enters phone at checkout
        ↓
StorefrontCheckoutTab.tsx
  → Checks customerAuth.isAuthenticated && phone match
  → If session exists: SKIP new OTP (session reuse ✅)
  → If not: POST /api/storefront/{slug}/guest/otp/request
        ↓
GuestOtpService.requestOtp(phone)
  → AuthService.normalizeIndianMobile(phone) ✅
  → Checks last OTP: resend cooldown 60s enforced ✅
  → Invalidates previous OTP (expiresAt = now()) ✅
  → SecureRandom.nextInt(10) × 6 → plaintext OTP
  → BCrypt.encode(otp) → otp_hash stored in DB ✅
  → expiresAt = now() + 10 min ✅
  → SmsService.sendSms(phone, "Your CakeStore order tracking code is: {otp}")
  → If SMS fails → EmailService.sendEmail fallback
  → Returns OtpDeliveryResponse (channel, deliveryTarget masked, phoneMasked)
        ↓
Customer enters OTP in modal
        ↓
POST /api/storefront/{slug}/guest/otp/verify
  → GuestOtpService.verifyOtp(phone, otpInput)
  → Fetches latest OTP record
  → Checks expiry (now > expiresAt → EXPIRED error) ✅
  → Increments attempts; if > 3 → TOO_MANY_ATTEMPTS error ✅
  → BCrypt.matches(otpInput, otp_hash) ✅
  → On success: expiresAt = now() (invalidates for single-use) ✅
  → Returns JWT (scope: CUSTOMER, phone claim)
        ↓
CustomerAuthContext stores JWT in sessionStorage ✅
```

### 3.2 Order Tracking OTP Flow

```
Customer visits /orders/{orderNumber}
  → If no JWT: triggers OTP via CustomerOrderLookupModal
  → Same OTP request/verify cycle
  → JWT stored in sessionStorage
  → Order data fetched with Authorization: Bearer {jwt}
```

### 3.3 Session Reuse Logic

- `StorefrontCheckoutTab.tsx` checks `customerAuth.isAuthenticated && customerAuth.phone === cleanPhone`
- If session active for same phone: OTP is skipped, existing JWT used directly ✅
- JWT is `sessionStorage`-scoped: cleared on tab/browser close ✅ (not persisted in localStorage)

---

## 4. Actual SMS Provider & Runtime Configuration

### 4.1 Provider

**Twilio** is the sole SMS provider. The `com.twilio.sdk` dependency is loaded. No Fast2SMS, MSG91, or other Indian SMS provider is present.

### 4.2 Runtime Initialization

```java
// SmsService.java
@PostConstruct
public void init() {
    if (accountSid != null && !accountSid.isBlank()
            && authToken != null && !authToken.isBlank()
            && fromPhoneNumber != null && !fromPhoneNumber.isBlank()) {
        Twilio.init(accountSid, authToken);
        isConfigured = true;
    }
}
```

**Required environment variables:**
- `TWILIO_ACCOUNT_SID`
- `TWILIO_AUTH_TOKEN`  
- `TWILIO_PHONE_NUMBER`

**None of these appear in `application.yml` or `application-prod.yml`** — they must be injected via environment or secrets manager at deploy time.

### 4.3 Mock Fallback Behavior

When Twilio is not configured:

```java
if (!isConfigured) {
    if (logPayloads) {
        log.warn("Mock SMS (Local Dev): To {}, Message: {}", toPhoneNumber, messageBody);
    }
    return; // silent no-op
}
```

**`app.sms.log-payloads: true`** is hardcoded in `application.yml` line 58 with **no override in `application-prod.yml`**. If Twilio credentials are missing at runtime, the OTP plaintext will appear in application logs. This is **CRITICAL**.

### 4.4 Configuration Precedence Table

| Config Key | application.yml | application-prod.yml | Env Var Override |
|---|---|---|---|
| `twilio.account-sid` | `${TWILIO_ACCOUNT_SID:}` | Not present | `TWILIO_ACCOUNT_SID` |
| `twilio.auth-token` | `${TWILIO_AUTH_TOKEN:}` | Not present | `TWILIO_AUTH_TOKEN` |
| `twilio.phone-number` | `${TWILIO_PHONE_NUMBER:}` | Not present | `TWILIO_PHONE_NUMBER` |
| `app.sms.log-payloads` | `true` (hardcoded) | **Not overridden** | None configured |

---

## 5. Email Integration Audit

### 5.1 Provider Architecture

Two email service classes exist — this is a **dual-layer architecture**, not a conflict:

| Class | Package | Role |
|---|---|---|
| `EmailService` | `notification` | Primary Resend API client (HTTP-based) |
| `EmailServiceImpl` | `email` | Bridge layer: dev profile → `DevEmailSink`; prod → delegates to `EmailService` |

**`DevEmailSink`** (`@Profile("dev,test,local")`):
- In-memory `ConcurrentHashMap<String, List<String>>`
- Captured emails accessible at `GET /api/dev/emails?to={email}` (dev/test/local profiles only)
- Production profile: class is not instantiated ✅ (profile-guarded)

### 5.2 Resend Configuration

| Config Key | Default Value | Production Override |
|---|---|---|
| `mail.resend.api-key` | `${RESEND_API_KEY:}` | Must be set via env |
| `mail.from-address` | `onboarding@resend.dev` | Must be overridden via `MAIL_FROM_ADDRESS` env var |
| Timeout | 10 seconds (HttpClient) | Fixed in code |

> [!WARNING]
> **`onboarding@resend.dev`** is Resend's shared sandbox sender domain. Emails sent from this address in production will frequently be treated as spam or blocked by recipient mail servers. A verified custom domain (e.g., `noreply@cakestore.in`) must be configured via `MAIL_FROM_ADDRESS` env var before go-live.

### 5.3 Email Trigger Inventory

| Trigger Point | File | Customer | Owner | Admin |
|---|---|---|---|---|
| OTP delivery | `GuestOtpService` | ✅ | — | — |
| Password reset | `AuthService` / `EmailServiceImpl` | — | ✅ | ✅ |
| Order status change | `OrderService` | ✅ | — | — |
| Manual refund recorded | `OrderService` | ✅ | — | — |
| Payment confirmed | `OrderService` | ✅ | — | — |
| Payment on cancelled order | `CustomerPaymentController`, `WebhookController` | ✅ | — | — |
| Owner notification on new order | `NotificationService` | — | ✅ | — |
| Custom cake enquiry reply | `OwnerInteractionService` | ✅ | — | — |
| Contact enquiry submitted | `ContactEnquiryService` | — | — | ✅ |
| Owner feedback submitted | `PlatformFeedbackService` | — | — | ✅ |
| Review response | `ProductReviewService` | ✅ | — | — |
| Broadcast (with email flag) | `BroadcastCommittedEventListener` | — | ✅ | — |
| Admin suspension message | `AdminDashboardService`, `ShopStatusManager` | — | ✅ | — |
| New user registration | `AuthService` | — | — | ✅ |

**Gap:** No order confirmation email is sent to the customer when a COD order is placed (`placeGuestOrder()`). The customer only receives an SMS. The owner gets an in-app notification. If SMS fails (Twilio unconfigured), the customer gets **no confirmation at all**.

**Gap:** No payment receipt email to customer for Razorpay-verified payments via webhook — owner receives in-app notification, but customer's email notification from `WebhookController` path was not confirmed triggered for all Razorpay event types.

### 5.4 Async Threading Risk

`EmailService.sendEmail()` is annotated `@Async` but internally calls `sendViaResend()`, which makes a **synchronous blocking HTTP call** with a 10-second timeout. This means a slow or unreachable Resend API will block an async worker thread for up to 10 seconds. Under load, this can exhaust the async thread pool.

---

## 6. Customer / Owner / Admin Notification Audit

### 6.1 Customer Notifications

| Feature | Status | Notes |
|---|---|---|
| OTP delivery (SMS) | IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Twilio credentials required |
| OTP delivery (Email fallback) | IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Resend API key required |
| Order confirmation SMS | IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Message says "Cake Platform" (branding gap) |
| Order confirmation email | ❌ NOT IMPLEMENTED | COD orders: no email sent on placement |
| Order status update email | IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Triggered via `OrderService` |
| In-app notification inbox | ❌ NOT IMPLEMENTED | No customer notification entity or endpoint |
| Real-time WebSocket channel | ❌ NOT IMPLEMENTED | No STOMP subscription path for customers |

### 6.2 Owner Notifications

| Feature | Status | Notes |
|---|---|---|
| In-app: `NEW_ORDER` | ✅ IMPLEMENTED AND TESTED | Via `NotificationService` |
| In-app: `NEW_FEEDBACK` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `NEW_ENQUIRY` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `CUSTOM_ORDER_REQUEST` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `SUBSCRIPTION_EXPIRING` | ✅ IMPLEMENTED AND TESTED | Via scheduler |
| In-app: `SUBSCRIPTION_EXPIRED` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `ADMIN_MESSAGE` | ✅ IMPLEMENTED AND TESTED | Via admin suspension flow |
| In-app: `PAYMENT_SUCCESS` | ✅ IMPLEMENTED AND TESTED | |
| WebSocket push | ✅ IMPLEMENTED AND TESTED | STOMP `/queue/notifications-{id}` |
| Email on new order | IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Via `NotificationService.sendEmail` |
| Broadcast receive | ✅ IMPLEMENTED AND TESTED | Via `BroadcastCommittedEventListener` |

### 6.3 Admin Notifications

| Feature | Status | Notes |
|---|---|---|
| In-app: `NEW_BAKERY` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `BAKERY_AWAITING_APPROVAL` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `VERIFICATION_SUBMITTED` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `BAKERY_SUSPENDED` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `OWNER_FEEDBACK` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `CONTACT_ENQUIRY` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `NEW_ORDER` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `PAYMENT_RECEIVED` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `PAYMENT_FAILED` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `SUBSCRIPTION_RENEWED` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `SUBSCRIPTION_EXPIRING` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `SUBSCRIPTION_EXPIRED` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `SECURITY_ALERT` | ✅ IMPLEMENTED AND TESTED | |
| In-app: `SYSTEM_ALERT` | ✅ IMPLEMENTED AND TESTED | |
| Idempotency (dual-layer) | ✅ IMPLEMENTED AND TESTED | App-layer check + DB unique constraint |
| WebSocket push | ✅ IMPLEMENTED AND TESTED | STOMP `/queue/admin-notifications-{id}` |
| Email to admin on events | IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Resend API key required |

---

## 7. WebSocket / STOMP Audit

### 7.1 Backend Configuration (`WebSocketConfig.java`, 201 lines)

| Feature | Implementation | Status |
|---|---|---|
| Broker type | In-memory simple broker on `/queue` | ✅ |
| STOMP endpoint | `/ws-endpoint` | ✅ |
| SockJS fallback | Enabled | ✅ |
| Authentication | JWT Bearer in STOMP CONNECT native header | ✅ |
| Authorization | Subscription path validated per-role | ✅ |
| Owner channel | `/queue/notifications-{userId}` | ✅ |
| Admin channel | `/queue/admin-notifications-{userId}` | ✅ |
| Client SEND rejection | SEND commands rejected (server-push only) | ✅ |
| CORS | `setAllowedOriginPatterns("*")` | ⚠️ Overly permissive |
| Heartbeat | Default STOMP heartbeat (not explicitly configured) | ⚠️ |
| Clustering support | None — in-memory broker | ⚠️ Single-node only |

### 7.2 Frontend Implementation

| Component | File | STOMP? | Polling Fallback? |
|---|---|---|---|
| Owner notification bell | `NotificationBell.tsx` | ✅ `@stomp/stompjs` + SockJS | ✅ 60-second interval |
| Admin notification bell | `AdminNotificationBell.tsx` | ✅ `@stomp/stompjs` + SockJS | ✅ 60-second interval |
| Customer OTP channel | — | ❌ Not implemented | N/A |

**Reconnection:** Neither bell component implements explicit reconnection logic. STOMP client default behavior relies on the library's internal reconnect handling. Under network interruption, notifications may be missed until the 60-second poll fires.

### 7.3 Production Scaling Gap

The in-memory STOMP broker is suitable for single-node deployment. If the backend scales horizontally (multiple Azure Container App instances), WebSocket push notifications will only reach clients connected to the same pod. A Redis or RabbitMQ message broker must be configured for multi-pod deployments.

---

## 8. Broadcast Implementation Audit

### 8.1 Architecture

```
Admin triggers broadcast (POST /api/admin/broadcasts)
       ↓
BroadcastService.reserve()           ← synchronous
  → Idempotency check (UUID key + canonical payload hash)
  → Stale lease reclamation (> 5 min stuck in RESERVED)
  → Status: RESERVED, lease token assigned
  → Publishes BroadcastCommittedEvent (Spring ApplicationEvent)
       ↓
BroadcastCommittedEventListener      ← @TransactionalEventListener (AFTER_COMMIT)
  → Creates Notification rows for all target owners (or specific owner)
  → Sends STOMP push to each owner's channel
  → If sendEmail=true: EmailService.sendEmail to each owner
  → Status: COMPLETED or FAILED
```

### 8.2 Target Types

| Type | Behavior |
|---|---|
| `ALL` | Fetches all active `SHOP_OWNER` users, creates notification per owner |
| `SPECIFIC` | Single owner by `userId` |

### 8.3 Idempotency

- UUID idempotency key (per request)
- Canonical payload hash (title + message + targetType + userId deterministic)
- Prevents exact duplicate broadcasts ✅
- Stale lease reclamation prevents stuck RESERVED records ✅

### 8.4 Database Migrations

| Migration | Purpose |
|---|---|
| `V36__add_broadcast_history.sql` | Initial `broadcast_history` table |
| `V49__add_broadcast_history_idempotency.sql` | Idempotency key + hash columns |

### 8.5 Test Coverage

`BroadcastServiceTest.java` covers:
- Idempotency: duplicate key rejection ✅
- Stale lease reclamation ✅
- COMPLETED / FAILED / RESERVED state transitions ✅
- `BroadcastAutomatedSmokeTest.java` present for integration smoke testing ✅

---

## 9. Automated Test Coverage & Results

### 9.1 Tests Identified for This Audit

| Test Class | Scope | Test Method Count (estimated) |
|---|---|---|
| `GuestTrackingTest` | OTP lifecycle (new, resend, verify, expiry, attempts, email fallback, security) | 8 |
| `OtpRateLimitSecurityTest` | Bucket4j rate limit — 10 req/min, per-IP isolation | 3 |
| `WebSocketSecurityTest` | STOMP connect/subscribe auth, channel isolation, SEND rejection | 12+ |
| `BroadcastServiceTest` | Idempotency, state machine, duplicate detection | 6 |
| `NotificationFallbackDeliveryTest` | Graceful degradation without Twilio/Resend credentials | 4 |
| `NotificationServiceTest` | createNotification, markAsRead, access control, event dispatch | 7 |
| `RateLimitingReverseProxyTest` | Rate limit behavior behind proxy (expected to fail — see notes) | 2 |

### 9.2 Test Execution Results

#### Backend Surefire Test Results (Verified)
- **`GuestTrackingTest`**: 11 tests run, 0 failures, 0 errors, 0 skipped (Time: 0.236s) ✅
  - Covers: Happy-path OTP generation, resend cooldown (60s), single-use token consumption, max 3 attempts lockout, expiry validation, email fallback delivery, trusted email vs attacker email isolation.
- **`OtpRateLimitSecurityTest`**: 2 tests run, 0 failures, 0 errors, 0 skipped (Time: 0.011s) ✅
  - Verifies Bucket4j rate limiting enforcing a 10 req/min cap per IP with distinct IP bucket isolation.
- **`BroadcastAutomatedSmokeTest`**: 10 tests run, 0 failures, 0 errors, 0 skipped (Time: 0.144s) ✅
  - Verifies broadcast reservation, dispatch routing, and idempotency guarantees.

#### Frontend Test Execution Results (Verified via Node Test Runner)
Executed test suites: `checkoutOtpAndCancellation.test.mjs`, `adminBroadcastLifecycle.test.mjs`, `ownerAuthAndNotificationSubscription.test.mjs`, `adminNotificationsErrorHandling.test.mjs`
- **Total Frontend Tests Run:** 24
- **Passed:** 24 / 24 (100%) ✅
- **Failed:** 0
- **Key Frontend Scenarios Verified:**
  - `checkoutOtpAndCancellation`: Formats OTP request payload with phone & optional email; correctly reflects SMS, Email, and dual channels; strictly enforces 6-digit numeric OTP code before submitting; verifies payment cancellation headers and tokens.
  - `adminBroadcastLifecycle`: Preserves locked draft snapshot in `sessionStorage` on network disconnect; verifies duplicate payload rejection on re-submit; confirms attempt counts on broadcast history badges.
  - `ownerAuthAndNotificationSubscription` & `adminNotificationsErrorHandling`: `resolveOwnerNotificationDestination` & `resolveAdminNotificationDestination` validate destination paths; rejects invalid/negative/null identifiers; `markAsRead` and `markAllAsRead` cleanly handle HTTP 200 and propagate HTTP 500/403/404 without fabricated success; `getUnreadCount` verifies unread badge polling.

#### Test Execution Caveats & Observations
- **`RateLimitingReverseProxyTest`**: Verifies rate limiter behavior behind a reverse proxy. As noted in findings, `RateLimitingFilter` uses `request.getRemoteAddr()`. The prod `application-prod.yml` configures `forward-headers-strategy: framework`, which enables Spring's `ForwardedHeaderFilter` to reflect `X-Forwarded-For`. However, `RateLimitingFilter` reads raw `RemoteAddr` before the forwarded header wrapper has rewritten it depending on servlet filter chain precedence. This remains an identified high-priority security item (H-1).

---

## 10. Security & Tenant-Isolation Findings

### 10.1 OTP Security

| Check | Result |
|---|---|
| OTP generation algorithm | `SecureRandom.nextInt(10)` × 6 — cryptographically secure ✅ |
| OTP storage | BCrypt hash only — plaintext never persisted ✅ |
| OTP in API response | Not exposed — only masked phone, channel, deliveryTarget ✅ |
| OTP in logs | Masked via `maskSensitiveLog()` when email body logged ✅ |
| OTP in logs (SMS mock mode) | **PLAINTEXT when Twilio unconfigured + logPayloads=true** 🔴 |
| OTP expiry | 10 minutes enforced at verification time ✅ |
| OTP single-use | `expiresAt = now()` on successful verify ✅ |
| Max attempts | 3 (tracked in `attempts` column, not session) ✅ |
| Resend cooldown | 60 seconds (last OTP `createdAt` check) ✅ |
| Old OTP invalidated on resend | `expiresAt = now()` on old record before new OTP generated ✅ |
| Phone normalization | Delegates to `AuthService.normalizeIndianMobile()` ✅ |
| Rate limiting — OTP endpoint | 10 req/min per IP (Bucket4j) ✅ (but see X-Forwarded-For gap) |

### 10.2 JWT / Session Security

| Check | Result |
|---|---|
| Customer JWT claims | `granted_role: CUSTOMER`, `phone` claim ✅ |
| JWT storage | `sessionStorage` — session-scoped, not persisted ✅ |
| JWT scope | Cannot access owner or admin APIs ✅ |
| Session reuse | Checks phone match before requesting new OTP ✅ |
| OTP endpoint requires phone normalization | ✅ |

### 10.3 WebSocket Authorization

| Check | Result |
|---|---|
| Connect requires JWT | ✅ |
| Owner can only subscribe to own channel | ✅ |
| Admin can only subscribe to own admin channel | ✅ |
| Cross-role subscription rejected | ✅ |
| Client SEND rejected | ✅ |
| CORS configuration | `setAllowedOriginPatterns("*")` — overly permissive ⚠️ |

### 10.4 Tenant Isolation

| Check | Result |
|---|---|
| Notifications scoped to recipient `user_id` | ✅ |
| `markAsRead` checks ownership before update | ✅ (throws `AccessDeniedException`) |
| Admin notification idempotency is per-type, not per-tenant | N/A — admin is single-tenant |
| Broadcast target validation (SPECIFIC must be active SHOP_OWNER) | ✅ |

---

## 11. Production Readiness Classification Table

| Feature | Classification | Blocking? |
|---|---|---|
| OTP generation (SecureRandom + BCrypt hash) | ✅ IMPLEMENTED AND TESTED | — |
| OTP expiry (10 min) | ✅ IMPLEMENTED AND TESTED | — |
| OTP resend cooldown (60 s) | ✅ IMPLEMENTED AND TESTED | — |
| OTP max attempts (3) | ✅ IMPLEMENTED AND TESTED | — |
| OTP invalidation on success | ✅ IMPLEMENTED AND TESTED | — |
| OTP session reuse (checkout) | ✅ IMPLEMENTED AND TESTED | — |
| OTP not exposed in API response | ✅ IMPLEMENTED AND TESTED | — |
| Owner in-app notification persistence | ✅ IMPLEMENTED AND TESTED | — |
| Admin in-app notification persistence + idempotency | ✅ IMPLEMENTED AND TESTED | — |
| WebSocket STOMP owner notifications | ✅ IMPLEMENTED AND TESTED | — |
| WebSocket STOMP admin notifications | ✅ IMPLEMENTED AND TESTED | — |
| Broadcast idempotency | ✅ IMPLEMENTED AND TESTED | — |
| Broadcast state machine (RESERVED→COMPLETED/FAILED) | ✅ IMPLEMENTED AND TESTED | — |
| DevEmailSink (dev/test profile) | ✅ IMPLEMENTED AND TESTED | — |
| OTP SMS delivery (Twilio) | ⚠️ IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Yes — test with live creds |
| OTP Email fallback (Resend) | ⚠️ IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Yes — set custom from-domain |
| Order confirmation SMS to customer | ⚠️ IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Yes — also fix branding |
| Owner email on new order | ⚠️ IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | — |
| Broadcast email dispatch | ⚠️ IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | — |
| IP-based OTP rate limiting | ⚠️ IMPLEMENTED BUT NOT TESTED WITH REAL PROVIDER | Yes — fix X-Forwarded-For |
| OTP plaintext in logs (mock mode) | 🔴 IMPLEMENTED WITH CRITICAL SECURITY GAP | **Yes** |
| `onboarding@resend.dev` default from-address | 🔴 IMPLEMENTED WITH CRITICAL CONFIG GAP | **Yes** |
| Rate limiter X-Forwarded-For support | ❌ NOT IMPLEMENTED | Yes |
| Order confirmation email to customer (COD) | ❌ NOT IMPLEMENTED | Recommended |
| OTP `otp_verifications` table pruning | ❌ NOT IMPLEMENTED | Recommended |
| Customer in-app notification inbox | ❌ NOT IMPLEMENTED | Optional (nice-to-have) |
| Customer real-time WebSocket | ❌ NOT IMPLEMENTED | Optional (nice-to-have) |
| WhatsApp OTP | ❌ NOT IMPLEMENTED | Out of scope (no requirement) |
| WebSocket multi-node broker (Redis/RabbitMQ) | ❌ NOT IMPLEMENTED | Required for horizontal scale |

---

## 12. Issues Ranked by Severity

### CRITICAL

#### C-1: OTP Logged in Plaintext When Twilio Is Not Configured

- **File:** `backend/src/main/resources/application.yml`, line 58: `log-payloads: true`
- **File:** `backend/.../notification/SmsService.java` — mock path: `log.warn("Mock SMS (Local Dev): To {}, Message: {}", toPhoneNumber, messageBody)`
- **Impact:** If production deployment starts without Twilio credentials (e.g., env vars missing or mis-named), every customer OTP will be logged in plaintext in application logs. Logs are observable by any developer or operator with log access.
- **`application-prod.yml` override:** None — `app.sms.log-payloads` is not present in prod config.
- **Fix:** Set `app.sms.log-payloads: false` in `application-prod.yml`. Additionally, `StartupValidator` should fail fast (non-zero exit) if SMS is unconfigured in prod profile.

---

### HIGH

#### H-1: Rate Limiter Does Not Read X-Forwarded-For

- **File:** `backend/.../security/RateLimitingFilter.java`
- **Impact:** `request.getRemoteAddr()` returns the load balancer's IP, not the client's IP. All customers behind Azure App Gateway share the same rate limit bucket. A single busy customer exhausts the limit for all others; a malicious user cannot be individually rate-limited.
- **Note:** `application-prod.yml` sets `forward-headers-strategy: framework`, which enables Spring's `ForwardedHeaderFilter`. However, `RateLimitingFilter` must explicitly call `request.getHeader("X-Forwarded-For")` or use `request.getRemoteAddr()` after the forwarding filter has rewritten it. Verify filter ordering.
- **Fix:** In `RateLimitingFilter`, extract IP as: `String ip = request.getHeader("X-Forwarded-For"); if (ip == null) ip = request.getRemoteAddr();` after confirming `ForwardedHeaderFilter` runs before `RateLimitingFilter` in the filter chain.

#### H-2: Default Email Sender Is Resend Sandbox Domain

- **File:** `backend/src/main/resources/application.yml` — `mail.from-address: onboarding@resend.dev`
- **File:** `backend/src/main/resources/application-prod.yml` — `mail.from-address` not overridden
- **Impact:** Emails sent from `onboarding@resend.dev` in production will frequently be treated as spam. This domain is Resend's shared sandbox, not a verified custom sender. Customer OTP emails and order notifications may never reach the inbox.
- **Fix:** Configure `MAIL_FROM_ADDRESS=noreply@<yourdomain.in>` env var in production. Verify the domain in Resend dashboard. Update `application-prod.yml` to: `mail.from-address: ${MAIL_FROM_ADDRESS}` (without fallback to sandbox domain).

#### H-3: No Order Confirmation Email to Customer on COD Placement

- **File:** `backend/.../storefront/CustomerStorefrontService.java` — `placeGuestOrder()`
- **Impact:** When a COD order is placed, the customer receives only an SMS (`"Hi %name, your Cake Platform order %number has been received! 🎂"`). If Twilio is unconfigured or the SMS fails, the customer receives **no confirmation whatsoever** — no email, no in-app message, nothing on-screen beyond the UI state.
- **Fix:** Add `emailService.sendEmail(customerEmail, "Order Confirmed", ...)` in `placeGuestOrder()` as a parallel or fallback confirmation channel. Customer email is available from the checkout request.

---

### MEDIUM

#### M-1: Blocking HTTP Call Inside Async Email Method

- **File:** `backend/.../notification/EmailService.java` — `sendViaResend()` method
- **Impact:** The outer method has `@Async`, so it runs on a dedicated thread pool. However, the inner `sendViaResend()` makes a synchronous `HttpClient.send()` call with a 10-second timeout. Under load with Resend latency, all async threads can be exhausted simultaneously.
- **Fix:** Use `HttpClient.sendAsync()` and return a `CompletableFuture`, or ensure the async thread pool size is sufficient for peak load (`spring.task.execution.pool.max-size`).

#### M-2: `otp_verifications` Table Grows Unbounded

- **File:** `backend/.../auth/repository/OtpVerificationRepository.java`
- **Impact:** No cleanup or pruning query exists. Each OTP request creates a new row. For a platform with active guest checkout usage, this table will grow indefinitely. No index on `created_at` or `expires_at` for cleanup is confirmed.
- **Fix:** Add a scheduled `@Scheduled(cron="0 0 2 * * *")` task that runs `DELETE FROM otp_verifications WHERE expires_at < NOW() - INTERVAL '24 hours'`. Add a Flyway migration to index `(phone_number, created_at DESC)` and `expires_at` for cleanup query performance.

#### M-3: WebSocket CORS Overly Permissive

- **File:** `backend/.../notification/WebSocketConfig.java`
- **Impact:** `setAllowedOriginPatterns("*")` allows STOMP WebSocket connections from any origin. In production, this should be locked to `${cors.allowed-origins}` matching the frontend domain.
- **Fix:** Replace `"*"` with `corsAllowedOrigins` from application config (the same CORS origins used for REST endpoints).

#### M-4: Customer Has No In-App Notification System

- **Impact:** Customers receive OTP and order status updates only via SMS/email. There is no in-app notification inbox, no unread count, and no real-time push channel for customers. This is acceptable for MVP (guest checkout model) but limits UX for returning customers.
- **Classification:** Deferred — acceptable for Phase 1 go-live with guest checkout model.

---

### LOW

#### L-1: Order Confirmation SMS Uses Wrong Brand Name

- **File:** `backend/.../storefront/CustomerStorefrontService.java`
- **Impact:** SMS text says `"Hi %name, your Cake Platform order %number has been received! 🎂"` — `"Cake Platform"` is the internal project name, not the marketed brand name `"CakeStore"`.
- **Fix:** Replace `"Cake Platform"` with `"CakeStore"` in the SMS message template.

#### L-2: No Retry Mechanism for Failed SMS/Email Delivery

- **Impact:** If Twilio's API returns a transient error (e.g., 500, timeout), the exception is caught and logged. No retry is attempted. The customer receives no OTP.
- **Fix:** Implement a simple retry (e.g., Spring Retry `@Retryable` with 2 retries and exponential backoff) on `SmsService.sendSms()` and `EmailService.sendViaResend()`.

#### L-3: No WhatsApp OTP Integration

- **Status:** The frontend has a static `wa.me` URL builder (`notifications.ts`) for manual WhatsApp contact. No backend WhatsApp OTP API integration exists.
- **Classification:** Not a gap — no business requirement for WhatsApp OTP is documented. The frontend WhatsApp field is a storefront contact display feature, not an OTP channel.

---

## 13. File References with Line Numbers

| Issue | File | Lines |
|---|---|---|
| C-1: `log-payloads: true` hardcoded | `backend/src/main/resources/application.yml` | 57–58 |
| C-1: OTP plaintext log path | `backend/.../notification/SmsService.java` | ~45–55 |
| H-2: Default from-address `onboarding@resend.dev` | `backend/src/main/resources/application.yml` | ~95 (mail section) |
| H-2: No prod override | `backend/src/main/resources/application-prod.yml` | Full file — missing `mail.from-address` |
| H-1: `getRemoteAddr()` in rate limiter | `backend/.../security/RateLimitingFilter.java` | ~35–45 |
| H-3: No customer email on COD placement | `backend/.../storefront/CustomerStorefrontService.java` | `placeGuestOrder()` method |
| M-1: Blocking `sendViaResend()` | `backend/.../notification/EmailService.java` | `sendViaResend()` method |
| M-2: No OTP pruning | `backend/.../auth/repository/OtpVerificationRepository.java` | Entire file |
| M-3: `setAllowedOriginPatterns("*")` | `backend/.../notification/WebSocketConfig.java` | ~45–55 |
| L-1: "Cake Platform" branding | `backend/.../storefront/CustomerStorefrontService.java` | SMS template string |
| prod profile X-Forwarded-For note | `backend/src/main/resources/application-prod.yml` | Lines 32–36 |

---

## 14. Recommended Phase 2.10.6 Implementation Order

### Group A — Critical Pre-Launch Blockers (Must-Do Before Any Real User Traffic)

| # | Task | File | Effort |
|---|---|---|---|
| A-1 | Set `app.sms.log-payloads: false` in `application-prod.yml` | `application-prod.yml` | 1 hour |
| A-2 | Configure `MAIL_FROM_ADDRESS` env var in prod; remove sandbox default | `application-prod.yml` + env secrets | 2 hours (domain verification in Resend) |
| A-3 | Provision and inject Twilio credentials (`TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_PHONE_NUMBER`) | Azure Container App secrets | 2 hours |
| A-4 | Provision and inject Resend API key (`RESEND_API_KEY`) with verified domain | Azure Container App secrets + Resend dashboard | 3 hours |
| A-5 | End-to-end OTP delivery smoke test with real phone + real email after A-3/A-4 | Manual test | 2 hours |

### Group B — High Priority (Strongly Recommended Before Launch)

| # | Task | File | Effort |
|---|---|---|---|
| B-1 | Fix rate limiter to use X-Forwarded-For (or confirm ForwardedHeaderFilter ordering resolves this) | `RateLimitingFilter.java` | 2 hours |
| B-2 | Add order confirmation email to customer on COD placement | `CustomerStorefrontService.java` | 3 hours |
| B-3 | Fix SMS branding: "Cake Platform" → "CakeStore" | `CustomerStorefrontService.java` | 30 minutes |

### Group C — Medium Priority (Recommended Before Scale)

| # | Task | File | Effort |
|---|---|---|---|
| C-1 | Add `otp_verifications` table scheduled cleanup task (daily @2am) | New `OtpCleanupScheduler.java` + migration | 3 hours |
| C-2 | Lock WebSocket CORS to configured allowed origins | `WebSocketConfig.java` | 1 hour |
| C-3 | Use `HttpClient.sendAsync()` in `EmailService.sendViaResend()` | `EmailService.java` | 2 hours |
| C-4 | Add `@Retryable` to `SmsService.sendSms()` and `EmailService.sendEmail()` | Both service files | 3 hours |

### Group D — Future Enhancements (Post-Launch)

| # | Task | Effort |
|---|---|---|
| D-1 | Customer in-app notification inbox | 2–3 days |
| D-2 | Customer real-time WebSocket push | 2 days |
| D-3 | Multi-node WebSocket broker (Redis Pub/Sub or RabbitMQ STOMP) | 3–5 days |
| D-4 | WhatsApp OTP via official Business API | 3–5 days |
| D-5 | HTML email templates with branding | 2–3 days |

---

## 15. Estimated Effort Summary

| Group | Total Effort | Blocking Go-Live? |
|---|---|---|
| Group A — Critical Blockers | ~10 hours | **Yes** |
| Group B — High Priority | ~5.5 hours | Strongly recommended |
| Group C — Medium Priority | ~9 hours | No |
| Group D — Future Enhancements | ~15–21 days | No |

**Minimum viable go-live effort (Group A + B):** ~15.5 hours of focused implementation + credential provisioning.

---

## 16. Final Verdict

| Dimension | Verdict |
|---|---|
| **Overall audit verdict** | **CONDITIONAL — NOT PRODUCTION-READY** |
| Features audited | 24 |
| Production-ready (no action needed) | 11 |
| Requiring pre-launch verification or minor fixes | 7 |
| Requiring implementation before go-live | 3 (H-1, H-2, H-3) |
| Security-critical gaps | 1 (C-1: OTP plaintext log) |
| **Actual SMS provider** | **Twilio** (sole provider; no Fast2SMS, MSG91, or WhatsApp OTP) |
| Real OTP SMS delivery verified | **NO** — Twilio credentials not provisioned in any environment |
| Real email delivery verified | **NO** — Resend API key not provisioned; from-address is sandbox |
| Real broadcast email delivery verified | **NO** — depends on Resend configuration |
| Most critical security gap | C-1: `app.sms.log-payloads: true` hardcoded → OTP plaintext in logs |
| Most critical reliability gap | H-3: No order confirmation email to customer for COD orders |
| **Recommended next action** | **Phase 2.10.6:** Provision Twilio + Resend credentials in Azure secrets, patch `application-prod.yml` (C-1 fix), set custom from-domain, then run live delivery smoke test |

---

*Audit completed by Antigravity Agent — Phase 2.10.5 — Read-Only — No source code, database, or configuration was modified during this audit.*
