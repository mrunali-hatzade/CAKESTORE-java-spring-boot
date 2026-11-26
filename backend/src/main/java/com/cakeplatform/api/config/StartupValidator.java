package com.cakeplatform.api.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@Profile("prod")
@Slf4j
public class StartupValidator implements ApplicationRunner {

    @Value("${app.encryption.secret:${APP_ENCRYPTION_SECRET:}}")
    private String encryptionSecret;

    @Value("${jwt.secret:${JWT_SECRET:}}")
    private String jwtSecret;

    @Value("${razorpay.key-id:${RAZORPAY_KEY_ID:}}")
    private String razorpayKeyId;

    @Value("${razorpay.key-secret:${RAZORPAY_KEY_SECRET:}}")
    private String razorpayKeySecret;

    @Value("${razorpay.webhook-secret:${RAZORPAY_WEBHOOK_SECRET:}}")
    private String razorpayWebhookSecret;

    @Value("${mail.resend.api-key:${RESEND_API_KEY:}}")
    private String resendApiKey;

    @Value("${mail.from-address:${MAIL_FROM_ADDRESS:}}")
    private String mailFromAddress;

    @Value("${twilio.account-sid:#{null}}")
    private String twilioAccountSid;

    @Value("${twilio.auth-token:#{null}}")
    private String twilioAuthToken;

    @Value("${twilio.phone-number:#{null}}")
    private String twilioPhoneNumber;

    @Value("${app.sms.log-payloads:false}")
    private boolean smsLogPayloads;

    @Value("${app.storage.provider:local}")
    private String storageProvider;

    @Value("${azure.storage.account-name:}")
    private String azureStorageAccountName;

    @Override
    public void run(ApplicationArguments args) {
        log.info("Validating production environment variables...");

        boolean failed = false;

        if (!StringUtils.hasText(encryptionSecret)) {
            log.error("CRITICAL: APP_ENCRYPTION_SECRET is missing or empty.");
            failed = true;
        }

        if (!StringUtils.hasText(jwtSecret) 
                || isKnownInsecureJwtSecret(jwtSecret) 
                || isWeakJwtSecret(jwtSecret)) {
            log.error("CRITICAL: JWT_SECRET is missing, empty, weak, or using default dev value.");
            failed = true;
        }

        if (!StringUtils.hasText(razorpayKeyId)) {
            log.error("CRITICAL: RAZORPAY_KEY_ID is missing or empty.");
            failed = true;
        }

        if (!StringUtils.hasText(razorpayKeySecret)) {
            log.error("CRITICAL: RAZORPAY_KEY_SECRET is missing or empty.");
            failed = true;
        }

        if (!StringUtils.hasText(razorpayWebhookSecret)) {
            log.error("CRITICAL: RAZORPAY_WEBHOOK_SECRET is missing or empty.");
            failed = true;
        }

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

        if (!StringUtils.hasText(twilioAccountSid) || !StringUtils.hasText(twilioAuthToken) || !StringUtils.hasText(twilioPhoneNumber)) {
            log.error("CRITICAL: Twilio credentials (twilio.account-sid, twilio.auth-token, twilio.phone-number) are missing. SMS delivery is unavailable.");
            failed = true;
        }

        if (smsLogPayloads) {
            log.error("CRITICAL: app.sms.log-payloads is enabled in production. SMS payload logging must be disabled.");
            failed = true;
        }

        if ("azure_blob".equals(storageProvider)) {
            if (!StringUtils.hasText(azureStorageAccountName) || "devstoreaccount1".equals(azureStorageAccountName)) {
                log.error("CRITICAL: AZURE_STORAGE_ACCOUNT_NAME is missing or using default devstoreaccount1.");
                failed = true;
            }
        }

        if (failed) {
            String errorMessage = "Production environment validation FAILED: Required environment configurations (including Twilio SMS delivery and Resend email sender) are missing, insecure, or invalid.";
            log.error(errorMessage);
            throw new IllegalStateException(errorMessage);
        } else {
            log.info("Production environment validation PASSED.");
        }
    }

    public static boolean isResendSandboxAddress(String address) {
        if (!StringUtils.hasText(address)) {
            return false;
        }
        String normalized = address.trim().toLowerCase();
        return normalized.contains("@resend.dev") 
                || normalized.endsWith("resend.dev");
    }

    private boolean isKnownInsecureJwtSecret(String secret) {
        if (secret == null) return false;
        String trimmed = secret.trim();
        return "45f4f9e809b96ece4dc9605067190fe487d40b41e2f701098420bdfa4739f82b".equalsIgnoreCase(trimmed)
                || "ZGV2LWxvY2FsLW5vbi1wcm9kdWN0aW9uLWp3dC1zZWNyZXQta2V5LTMyYnl0ZXM=".equals(trimmed);
    }

    private boolean isWeakJwtSecret(String secret) {
        if (secret == null) return true;
        String trimmed = secret.trim();
        try {
            byte[] decoded = io.jsonwebtoken.io.Decoders.BASE64.decode(trimmed);
            if (decoded != null && decoded.length >= 32) {
                return false;
            }
        } catch (Exception ignored) {
            // Not valid Base64; check raw bytes length
        }
        return trimmed.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32;
    }
}
