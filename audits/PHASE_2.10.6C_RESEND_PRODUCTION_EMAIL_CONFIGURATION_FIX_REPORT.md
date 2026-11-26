# CakeStore SaaS Platform — Phase 2.10.6C Engineering Fix Report
## Resend Production Email Configuration Hardening (Audit Finding H-2)

**Report Date:** 2026-11-09  
**Execution Phase:** Phase 2.10.6C  
**Target Environment:** Staging / Pre-Production Validation  
**Severity Addressed:** High (Audit Finding H-2)  
**Status:** **RESOLVED & VERIFIED** (44/44 Automated Security & Regression Tests Passing)

---

## 1. Executive Summary & Objective

During the **Phase 2.10.5 Customer OTP & Notification Delivery Readiness Audit**, finding **H-2** revealed a critical misconfiguration risk in email delivery:
- `backend/src/main/resources/application.yml` defined `mail.from-address: ${MAIL_FROM_ADDRESS:onboarding@resend.dev}`.
- `backend/src/main/resources/application-prod.yml` lacked an explicit override for `mail.from-address`, silently inheriting `onboarding@resend.dev` if the `MAIL_FROM_ADDRESS` environment variable was omitted in production.
- Resend restricts `onboarding@resend.dev` strictly to sending test emails to the account owner's single registered email address. If production booted with this default, all customer transactional emails (order confirmations, invoices, guest tracking OTPs) to external domains would fail silently or be dropped by Resend, while exposing customer data to an unverified sandbox sender.

**Phase 2.10.6C** successfully hardens the production email configuration to enforce:
1. **Explicit Production Configuration:** `application-prod.yml` strictly binds `mail.from-address: ${MAIL_FROM_ADDRESS:}` without falling back to `onboarding@resend.dev`.
2. **Fail-Fast Startup Validation:** `StartupValidator.java` enforces that `RESEND_API_KEY` and `MAIL_FROM_ADDRESS` are explicitly configured and non-empty, and verifies that `MAIL_FROM_ADDRESS` does **not** use `onboarding@resend.dev` or any `@resend.dev` sandbox domain.
3. **Non-Sensitive Failure Guard:** Startup failures throw a sanitized `IllegalStateException` without leaking API keys, secrets, or credential tokens into logs or stack traces.
4. **Development Compatibility:** Local development and testing retain the fallback for mock and sandbox execution without impacting developer productivity.

---

## 2. Root Cause & Architectural Audit

### 2.1 Configuration Hierarchy Analysis
```
application.yml (Base / Dev Defaults)
   ├── mail.from-address: ${MAIL_FROM_ADDRESS:onboarding@resend.dev}   <-- Intended for dev convenience
   └── mail.resend.api-key: ${RESEND_API_KEY:}

application-prod.yml (Prior to Fix)
   └── (Missing mail configuration entirely)
         └── SILENTLY INHERITED onboarding@resend.dev when MAIL_FROM_ADDRESS was unset!
```

### 2.2 Operational Risk of `onboarding@resend.dev`
1. **Deliverability Wall:** Resend allows `onboarding@resend.dev` to deliver **only** to the email address that registered the Resend account. Attempting to deliver to real customer email addresses returns HTTP 403 Forbidden with `{"statusCode": 403, "message": "You can only send testing emails to your own email address..."}`.
2. **Silent Failure in Async Dispatch:** `EmailService.java` runs asynchronously (`@Async`) and swallows delivery exceptions so database transactions are not rolled back. In production, customers would never receive tracking OTPs or order confirmation emails, causing severe support escalations.
3. **Sender Reputation & Spoofing:** Emails sent from a shared sandbox domain lack SPF/DKIM alignment with the platform's brand domain.

---

## 3. Engineering Fixes Implemented

### 3.1 Production Profile Configuration Hardening
**File Modified:** `backend/src/main/resources/application-prod.yml`

Added explicit configuration overrides in the `prod` profile:
```yaml
mail:
  from-address: ${MAIL_FROM_ADDRESS:}
  resend:
    api-key: ${RESEND_API_KEY:}
```
- If `MAIL_FROM_ADDRESS` is not defined in the production container environment, `mail.from-address` evaluates to an empty string `""` rather than falling back to `onboarding@resend.dev`.
- Retains `application.yml` default for local development.

### 3.2 Startup Gate Enforcement
**File Modified:** `backend/src/main/java/com/cakeplatform/api/config/StartupValidator.java`

1. **Injected Configuration Properties:**
   ```java
   @Value("${mail.from-address:${MAIL_FROM_ADDRESS:}}")
   private String mailFromAddress;
   ```

2. **Validation Logic in `run()` (Activated under `@Profile("prod")`):**
   ```java
   if (!StringUtils.hasText(resendApiKey)) {
       log.error("CRITICAL: RESEND_API_KEY is missing or empty. Emails will silently fail.");
       failed = true;
   }

   if (!StringUtils.hasText(mailFromAddress)) {
       log.error("CRITICAL: MAIL_FROM_ADDRESS is missing or empty. An explicit production sender address is required.");
       failed = true;
   } else if (isResendSandboxAddress(mailFromAddress)) {
       log.error("CRITICAL: MAIL_FROM_ADDRESS is configured with Resend sandbox domain (resend.dev). A verified custom production domain is required.");
       failed = true;
   }
   ```

3. **Detector Helper Method:**
   ```java
   public static boolean isResendSandboxAddress(String address) {
       if (!StringUtils.hasText(address)) {
           return false;
       }
       String normalized = address.trim().toLowerCase();
       return normalized.contains("@resend.dev") 
               || normalized.endsWith("resend.dev");
   }
   ```

4. **Fail-Safe Sanitization:**
   ```java
   if (failed) {
       String errorMessage = "Production environment validation FAILED: Required environment configurations (including Twilio SMS delivery and Resend email sender) are missing, insecure, or invalid.";
       log.error(errorMessage);
       throw new IllegalStateException(errorMessage);
   }
   ```
   No API keys, JWT secrets, passwords, or sensitive credentials are ever printed in log statements or exception messages.

---

## 4. Automated Verification & Test Results

A dedicated security test suite `EmailConfigurationSecurityTest.java` was authored to validate all configuration and gate requirements. In addition, the complete notification and security regression test suite was executed.

### 4.1 Test Execution Command
```bash
mvn -f backend/pom.xml test "-Dtest=EmailConfigurationSecurityTest,SmsLoggingSecurityTest,RateLimitingReverseProxyTest,GuestTrackingTest,OtpRateLimitSecurityTest,GuestTrackingRateLimitTest"
```

### 4.2 Test Suite Breakdown

| Test Suite | Tests Run | Failures | Errors | Result |
| :--- | :---: | :---: | :---: | :---: |
| **`EmailConfigurationSecurityTest`** | 8 | 0 | 0 | **PASS** |
| `SmsLoggingSecurityTest` | 10 | 0 | 0 | **PASS** |
| `RateLimitingReverseProxyTest` | 9 | 0 | 0 | **PASS** |
| `GuestTrackingTest` | 11 | 0 | 0 | **PASS** |
| `GuestTrackingRateLimitTest` | 4 | 0 | 0 | **PASS** |
| `OtpRateLimitSecurityTest` | 2 | 0 | 0 | **PASS** |
| **Total Test Execution** | **44** | **0** | **0** | **BUILD SUCCESS** |

### 4.3 Detailed Email Security Tests Summary
- **`EMAIL-SEC-01`:** Verified `application-prod.yml` binds `mail.from-address` to `${MAIL_FROM_ADDRESS:}` without falling back to `onboarding@resend.dev`.
- **`EMAIL-SEC-02`:** Verified `application.yml` retains `onboarding@resend.dev` fallback for local development.
- **`EMAIL-SEC-03`:** Verified `StartupValidator` aborts production startup with `IllegalStateException` when `mailFromAddress` is missing or empty.
- **`EMAIL-SEC-04`:** Verified `StartupValidator` aborts production startup when `mailFromAddress` matches `onboarding@resend.dev`, `test@resend.dev`, `orders@sub.resend.dev`, or `CakeStore Orders <onboarding@resend.dev>`.
- **`EMAIL-SEC-05`:** Verified `StartupValidator` aborts production startup when `RESEND_API_KEY` is missing or empty.
- **`EMAIL-SEC-06`:** Verified `StartupValidator` passes when valid custom domain sender addresses are provided (`noreply@cakestore.in`, `orders@mybakery.com`, `CakeStore Support <support@cakestore.io>`).
- **`EMAIL-SEC-07`:** Verified `StartupValidator.isResendSandboxAddress` correctly classifies all test vectors.
- **`EMAIL-SEC-08`:** Verified that upon startup validation failure, no API keys (`re_secret_*`) or JWT secrets appear in error logs or exception messages.

---

## 5. Security & Operational Checklist for Deployment

Before deploying to Azure Container Apps or any production environment:

1. **Verify Custom Domain in Resend:**
   - Add and verify the sender domain (e.g. `cakestore.in`) in the Resend dashboard with proper DKIM, SPF, and DMARC DNS records.
2. **Configure Environment Variables in Production Vault:**
   - `MAIL_FROM_ADDRESS`: e.g. `CakeStore <noreply@cakestore.in>` (Must **not** contain `resend.dev`).
   - `RESEND_API_KEY`: e.g. `re_123456789...` (Production API key with sending permissions).
3. **Verify Container Boot:**
   - Launch with `SPRING_PROFILES_ACTIVE=prod`.
   - Inspect startup logs: confirm `Production environment validation PASSED.`

---

## 6. Summary of Files Changed

| File Path | Action | Description |
| :--- | :---: | :--- |
| `backend/src/main/resources/application-prod.yml` | Modified | Explicitly mapped `mail.from-address: ${MAIL_FROM_ADDRESS:}` without sandbox fallback. |
| `backend/src/main/java/com/cakeplatform/api/config/StartupValidator.java` | Modified | Added validation check for `mailFromAddress` and `isResendSandboxAddress()`. |
| `backend/src/test/java/com/cakeplatform/api/modules/notification/EmailConfigurationSecurityTest.java` | Created | Comprehensive test suite with 8 security tests for email configuration. |
| `backend/src/test/java/com/cakeplatform/api/modules/notification/SmsLoggingSecurityTest.java` | Modified | Updated test validator fixtures to supply compliant sender address. |

---

## 7. Next Steps & Sign-off

Phase 2.10.6C is complete. Finding **H-2** is fully resolved and sealed with automated regression tests.

Per the instructions, no database records, migrations, `.env` files, or production secrets have been altered. The platform is ready for review and subsequent operational deployment configuration.
