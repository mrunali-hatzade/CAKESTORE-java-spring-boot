package com.cakeplatform.api.modules.notification;

import com.cakeplatform.api.config.e2e.E2eOtpCaptureService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.twilio.Twilio;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import jakarta.annotation.PostConstruct;

@Service
@Slf4j
public class SmsService {

    @Value("${twilio.account-sid:#{null}}")
    private String accountSid;

    @Value("${twilio.auth-token:#{null}}")
    private String authToken;

    @Value("${twilio.phone-number:#{null}}")
    private String fromPhoneNumber;

    @Value("${app.sms.log-payloads:false}")
    private boolean logPayloads = false;

    @Autowired(required = false)
    private E2eOtpCaptureService e2eOtpCaptureService;

    private boolean isConfigured = false;

    public boolean isConfigured() {
        return isConfigured;
    }

    public boolean isLogPayloads() {
        return logPayloads;
    }

    public void setLogPayloads(boolean logPayloads) {
        this.logPayloads = logPayloads;
    }

    @PostConstruct
    public void init() {
        if (accountSid != null && authToken != null && fromPhoneNumber != null && !accountSid.isBlank()) {
            try {
                Twilio.init(accountSid, authToken);
                isConfigured = true;
                log.info("[SMS_PROVIDER] Twilio SMS Service successfully configured and initialized.");
            } catch (Exception e) {
                isConfigured = false;
                log.error("[SMS_PROVIDER] Failed to initialize Twilio SMS provider: {}", sanitizeErrorMessage(e.getMessage()));
            }
        } else {
            isConfigured = false;
            log.warn("[SMS_PROVIDER] Twilio SMS credentials are not configured. Operating in mock fallback mode.");
        }
    }

    @Async
    public void sendSms(String toPhoneNumber, String messageBody) {
        String maskedPhone = maskPhoneNumber(toPhoneNumber);
        int bodyLength = (messageBody != null) ? messageBody.length() : 0;

        if (!isConfigured) {
            if (e2eOtpCaptureService != null) {
                e2eOtpCaptureService.captureFromSms(toPhoneNumber, messageBody);
            }
            if (logPayloads) {
                // In local dev with log-payloads enabled: log sanitized message metadata only.
                // NEVER log raw OTP codes or complete message bodies.
                String messageType = classifyMessageType(messageBody);
                log.info("[MOCK_SMS] Simulated delivery to {}: Length={} chars, Type={}",
                        maskedPhone, bodyLength, messageType);
            } else {
                log.info("[MOCK_SMS] Simulated delivery to {}: Twilio unconfigured. Payload logging disabled.",
                        maskedPhone);
            }
            return;
        }

        try {
            Message message = Message.creator(
                    new PhoneNumber(toPhoneNumber),
                    new PhoneNumber(fromPhoneNumber),
                    messageBody
            ).create();
            log.info("[SMS_DELIVERY] Successfully sent SMS to {}. SID: {}", maskedPhone, message.getSid());
        } catch (Exception e) {
            log.error("[SMS_DELIVERY] Failed to send SMS to {}: {}", maskedPhone, sanitizeErrorMessage(e.getMessage()));
        }
    }

    /**
     * Masks customer phone number to protect customer privacy and PII in application logs.
     * Example: "+919876543210" -> "+91****10", "9876543210" -> "987****10".
     */
    public static String maskPhoneNumber(String phone) {
        if (phone == null || phone.isBlank()) {
            return "[EMPTY]";
        }
        String trimmed = phone.trim();
        if (trimmed.length() <= 4) {
            return "****";
        }
        int visiblePrefix = Math.min(3, trimmed.length() - 2);
        int visibleSuffix = Math.min(2, trimmed.length() - visiblePrefix);
        return trimmed.substring(0, visiblePrefix) + "****" + trimmed.substring(trimmed.length() - visibleSuffix);
    }

    /**
     * Classifies the SMS message purpose without exposing message text, OTP codes, or customer data.
     */
    public static String classifyMessageType(String message) {
        if (message == null || message.isBlank()) {
            return "EMPTY";
        }
        if (message.contains("tracking code") || message.contains("verification code") || message.contains("OTP")) {
            return "VERIFICATION_OTP";
        } else if (message.contains("order") && message.contains("received")) {
            return "ORDER_CONFIRMATION";
        } else if (message.contains("ready") || message.contains("pickup")) {
            return "ORDER_READY";
        }
        return "GENERAL_NOTIFICATION";
    }

    /**
     * Sanitizes exception error messages to prevent potential reflection of OTPs or sensitive credentials.
     */
    public static String sanitizeErrorMessage(String errorMessage) {
        if (errorMessage == null || errorMessage.isBlank()) {
            return "[No error details]";
        }
        // Redact any numbers with 4 to 8 digits (possible OTP codes)
        String sanitized = errorMessage.replaceAll("\\b\\d{4,8}\\b", "[REDACTED]");
        // Redact any credential/token fragments
        sanitized = sanitized.replaceAll("(?i)(key|secret|token|password|auth|sid)[=:\\s]+[^\\s,;]+", "$1=[REDACTED]");
        return sanitized;
    }
}
