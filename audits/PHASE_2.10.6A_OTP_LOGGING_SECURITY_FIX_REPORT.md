# Phase 2.10.6A — Critical Security Fix: Prevent OTP Exposure in Application Logs

**Audit Finding Addressed:** C-1 (Phase 2.10.5 Customer OTP & Notification Delivery Readiness Audit)  
**Security Category:** Sensitive Data Exposure / CWE-532 (Insertion of Sensitive Information into Log File)  
**Date:** 2026-11-09  
**Status:** COMPLETE & VERIFIED  

---

## 1. Original Vulnerability & Root Cause

### 1.1 Vulnerability Description
In Phase 2.10.5 finding C-1, it was identified that when Twilio SMS credentials are not configured or incomplete, `SmsService.java` automatically fell back to mock mode. In this mode, if `app.sms.log-payloads` evaluated to `true`, the service logged the complete SMS message body using:
```java
log.warn("Mock SMS (Local Dev): To {}, Message: {}", toPhoneNumber, messageBody);
```
During customer guest checkout and order tracking lookups, `messageBody` contains the customer's raw 6-digit one-time password (OTP), for example:
`"Your CakeStore order tracking code is: 948271."`

### 1.2 Root Cause
1. **Insecure Configuration Default:** `backend/src/main/resources/application.yml` had `app.sms.log-payloads: true` hardcoded.
2. **Missing Production Override:** `backend/src/main/resources/application-prod.yml` had no `app.sms` configuration, causing production to inherit `log-payloads: true`.
3. **No Redaction or Masking in Mock Path:** `SmsService.java` logged the raw `messageBody` and raw `toPhoneNumber` directly to application logs.
4. **Permissive Startup Validator:** `StartupValidator.java` logged an error if Twilio was missing under `prod` but called `System.exit(1)`, which did not fail with a standard Spring exception and did not assert that `app.sms.log-payloads` was disabled in production.

---

## 2. Exact Files Modified & Created

| File | Status | Description |
|---|---|---|
| `backend/src/main/resources/application.yml` | Modified | Changed `log-payloads: true` to `log-payloads: ${APP_SMS_LOG_PAYLOADS:false}` (fail-safe default) |
| `backend/src/main/resources/application-prod.yml` | Modified | Explicitly set `app.sms.log-payloads: false` under the `prod` profile |
| `backend/src/main/java/com/cakeplatform/api/modules/notification/SmsService.java` | Modified | Secured mock SMS logging, added phone masking, added metadata classification, removed plaintext payload logging, and sanitized exception messages |
| `backend/src/main/java/com/cakeplatform/api/config/StartupValidator.java` | Modified | Added validation check for `app.sms.log-payloads: false`, replaced `System.exit(1)` with standard `IllegalStateException` preventing silent or insecure startup |
| `backend/src/test/java/com/cakeplatform/api/modules/notification/SmsLoggingSecurityTest.java` | Created | 10 automated unit tests verifying zero OTP leakage, phone masking, mock/real delivery logging, and production startup enforcement |

---

## 3. Exact Security Changes

### 3.1 Production & Base Configuration
- **`backend/src/main/resources/application-prod.yml`**:
  ```yaml
  app:
    sms:
      log-payloads: false
    storage:
      provider: ${APP_STORAGE_PROVIDER:azure_blob}
  ```
- **`backend/src/main/resources/application.yml`**:
  ```yaml
    sms:
      log-payloads: ${APP_SMS_LOG_PAYLOADS:false}
  ```
  Missing configuration now always defaults to `false` across all environments.

### 3.2 `SmsService.java` Hardening
- **Fail-Safe Property Binding:**
  ```java
  @Value("${app.sms.log-payloads:false}")
  private boolean logPayloads = false;
  ```
- **Redacted Mock Delivery:** Plaintext logging of `messageBody` was completely eliminated. The service now logs only the masked customer phone and sanitized high-level message classification:
  ```java
  if (!isConfigured) {
      if (logPayloads) {
          String messageType = classifyMessageType(messageBody);
          log.info("[MOCK_SMS] Simulated delivery to {}: Length={} chars, Type={}",
                  maskedPhone, bodyLength, messageType);
      } else {
          log.info("[MOCK_SMS] Simulated delivery to {}: Twilio unconfigured. Payload logging disabled.",
                  maskedPhone);
      }
      return;
  }
  ```
- **Phone Number Masking:**
  Added `maskPhoneNumber(String phone)` to redact customer phone numbers across all SMS logs (e.g., `+919876543210` -> `+91****10`).
- **Message Classification (No OTP or Content Leakage):**
  Added `classifyMessageType(String message)` which returns non-sensitive metadata (`VERIFICATION_OTP`, `ORDER_CONFIRMATION`, `ORDER_READY`, or `GENERAL_NOTIFICATION`) without exposing message text or digits.
- **Exception Sanitizer:**
  Added `sanitizeErrorMessage(String errorMessage)` to strip 4–8 digit tokens, credentials, or keys if reflected by upstream exception handlers.
- **Clear Prefix Isolation:**
  Logs are explicitly prefixed with `[MOCK_SMS]`, `[SMS_PROVIDER]`, or `[SMS_DELIVERY]` to ensure simulated delivery is never confused with live delivery.

### 3.3 `StartupValidator.java` Production Enforcement
- Added validation to verify that `app.sms.log-payloads` is `false` in production. If enabled, startup fails immediately:
  ```java
  if (smsLogPayloads) {
      log.error("CRITICAL: app.sms.log-payloads is enabled in production. SMS payload logging must be disabled.");
      failed = true;
  }
  ```
- Verified that Twilio credentials (`twilioAccountSid`, `twilioAuthToken`, `twilioPhoneNumber`) are present.
- Replaced `System.exit(1)` with a clear, non-sensitive `IllegalStateException`:
  ```java
  if (failed) {
      String errorMessage = "Production environment validation FAILED: Required environment configurations (including Twilio SMS delivery) are missing, insecure, or invalid.";
      log.error(errorMessage);
      throw new IllegalStateException(errorMessage);
  }
  ```

---

## 4. Production Behavior When Twilio Is Missing

If the application is deployed under `SPRING_PROFILES_ACTIVE=prod` without Twilio credentials:
1. `StartupValidator` intercepts the container bootstrap during `ApplicationRunner.run()`.
2. It logs non-sensitive diagnostic errors identifying missing SMS configuration without reflecting secret values:
   `CRITICAL: Twilio credentials (twilio.account-sid, twilio.auth-token, twilio.phone-number) are missing. SMS delivery is unavailable.`
3. It throws an `IllegalStateException`, halting Spring Boot startup cleanly with non-zero exit code.
4. The container pod fails health probes and will not accept live customer traffic in a broken or insecure state.

---

## 5. Mock SMS Logging Behavior (Dev & Test Profiles)

In local development and test environments where Twilio credentials are not provided:
- **When `app.sms.log-payloads: false` (Default):**
  Log output:
  `[main] INFO com.cakeplatform.api.modules.notification.SmsService -- [MOCK_SMS] Simulated delivery to +91****10: Twilio unconfigured. Payload logging disabled.`
- **When `app.sms.log-payloads: true` (Explicitly enabled for debugging):**
  Log output:
  `[main] INFO com.cakeplatform.api.modules.notification.SmsService -- [MOCK_SMS] Simulated delivery to +91****10: Length=46 chars, Type=VERIFICATION_OTP`
  *(Note: Even with `log-payloads: true`, the raw OTP, complete message body, and raw phone number are NEVER emitted).*

---

## 6. Automated Security Tests & Results

A new dedicated test suite `SmsLoggingSecurityTest.java` was created and executed:

| Test ID | Method | Description | Result |
|---|---|---|---|
| SEC-01 | `testProductionConfigurationDisablesSmsPayloadLogging` | Verifies `application-prod.yml` explicitly sets `app.sms.log-payloads: false` | PASS ✅ |
| SEC-02 | `testMissingLoggingConfigurationDefaultsToFalse` | Verifies `SmsService` defaults `logPayloads` to `false` when omitted | PASS ✅ |
| SEC-03 | `testMockSmsDeliveryDoesNotLogOtpOrFullMessageWhenLogPayloadsTrue` | Captures log output with `logPayloads=true` and asserts test OTP (`948271`), full message body, and raw phone never appear | PASS ✅ |
| SEC-04 | `testMockSmsDeliveryRedactsCompletelyWhenLogPayloadsFalse` | Verifies mock logs state payload logging disabled when `logPayloads=false` | PASS ✅ |
| SEC-05 | `testRealSmsDeliveryDoesNotLogOtpOrMessageBody` | Verifies real delivery path masks phone and does not log OTP or message body | PASS ✅ |
| SEC-06 | `testStartupValidatorFailsWhenTwilioUnconfiguredInProd` | Asserts `StartupValidator` throws `IllegalStateException` when Twilio is missing in `prod` | PASS ✅ |
| SEC-07 | `testStartupValidatorFailsWhenSmsLogPayloadsTrueInProd` | Asserts `StartupValidator` throws `IllegalStateException` if `log-payloads` is enabled in `prod` | PASS ✅ |
| SEC-08 | `testStartupValidatorPassesWhenAllConfiguredProperly` | Asserts `StartupValidator` passes cleanly when all credentials and `log-payloads: false` are configured | PASS ✅ |
| SEC-09 | `testPhoneNumberMasking` | Verifies phone masking across null, short, 10-digit, and +91 international formats | PASS ✅ |
| SEC-10 | `testSanitizeErrorMessage` | Verifies exception sanitizer redacts 4–8 digit numeric codes and credential tokens | PASS ✅ |

**Suite Result:** `Tests run: 10, Failures: 0, Errors: 0, Skipped: 0` (Execution time: 0.429s).

---

## 7. OTP Regression Test Results

Existing OTP and security regression suites were executed to verify backward compatibility:

1. **`GuestTrackingTest`** (11 tests):
   - `testRequestOtp_NewPhone`: PASS ✅
   - `testRequestOtp_ResendCooldown`: PASS ✅
   - `testRequestOtp_PreviousOtpInvalidation`: PASS ✅
   - `testVerifyOtp_SuccessSingleUse`: PASS ✅
   - `testVerifyOtp_WrongOtp`: PASS ✅
   - `testVerifyOtp_TooManyAttempts`: PASS ✅
   - `testVerifyOtp_Expired`: PASS ✅
   - `testRequestOtp_EmailFallback_WhenSmsUnconfigured`: PASS ✅
   - `testRequestOtp_BothChannels_WhenSmsAndEmailConfigured`: PASS ✅
   - `testRequestOtp_ReusesTrustedAccountEmail_DoesNotOverrideWithUntrusted`: PASS ✅
   - `testRequestOtp_InvalidEmailHandledSafely`: PASS ✅
   *(11 / 11 tests passed in 2.615s)*

2. **`OtpRateLimitSecurityTest`** (2 tests):
   - IP-isolated token bucket rate limit enforcement: PASS ✅
   *(2 / 2 tests passed in 0.086s)*

**Total Combined Tests Executed:** 23 tests, 0 failures, 0 errors.

---

## 8. Confirmation of Zero Secret/OTP Exposure

- Captured log outputs were inspected via Logback `ListAppender`:
  - Test OTP `"948271"` appeared **0 times**.
  - Message body `"Your CakeStore order tracking code is: 948271."` appeared **0 times**.
  - Customer mobile `"+919876543210"` appeared **0 times** (masked as `+91****10`).
  - Error messages with simulated credentials showed `AccountSid=[REDACTED] AuthToken=[REDACTED]`.

---

## 9. Scope Adherence & Non-Disruption Confirmation

- **Database records:** No database records were added, updated, or deleted.
- **Database schema:** Zero Flyway migrations were created or modified.
- **Environment files:** No `.env` or production secret files were touched.
- **External SMS/Email Providers:** No provider was added or changed; Twilio and Resend integrations remain intact.
- **Frontend / Storefront UI:** No frontend code was modified; customer OTP modal and checkout UX are completely unchanged.
- **Deployment:** No Azure Container Apps or Vercel deployments were triggered.

---

## 10. Remaining Limitations & Next Steps

- This phase strictly addressed **Finding C-1** (OTP log exposure).
- High-priority audit items remaining for subsequent phases:
  - **H-1:** Rate limiter proxy configuration (reading `X-Forwarded-For`).
  - **H-2:** Resend custom sender domain configuration (`MAIL_FROM_ADDRESS`).
  - **H-3:** Customer order confirmation email dispatch on COD placement.
  - **Live Twilio Verification:** Provisioning live Twilio test credentials in Azure secrets to verify real SMS delivery to physical mobile devices.

---

*Phase 2.10.6A fix completed and certified.*
