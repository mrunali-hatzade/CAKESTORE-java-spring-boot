package com.cakeplatform.api.config.e2e;

import com.cakeplatform.api.modules.auth.service.AuthService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * E2E-only in-memory OTP capture store.
 * Captures OTP codes at the SmsService mock delivery boundary without logging
 * raw OTPs or altering GuestOtpService hashing/expiry/rate-limit rules.
 */
@Service
@Profile("e2e")
public class E2eOtpCaptureService {

    private static final Duration CAPTURE_TTL = Duration.ofMinutes(10);
    private static final Pattern OTP_PATTERN = Pattern.compile("\\b(\\d{6})\\b");

    private record CapturedOtp(String otp, Instant expiresAt) {}

    private final Map<String, CapturedOtp> capturedByPhone = new ConcurrentHashMap<>();

    public void captureFromSms(String rawPhone, String messageBody) {
        if (rawPhone == null || messageBody == null) {
            return;
        }
        String normalizedPhone = AuthService.normalizeIndianMobile(rawPhone);
        if (normalizedPhone == null || normalizedPhone.isBlank()) {
            return;
        }
        Matcher matcher = OTP_PATTERN.matcher(messageBody);
        if (!matcher.find()) {
            return;
        }
        purgeExpired();
        capturedByPhone.put(normalizedPhone, new CapturedOtp(matcher.group(1), Instant.now().plus(CAPTURE_TTL)));
    }

    public Optional<String> getCapturedOtp(String rawPhone) {
        purgeExpired();
        String normalizedPhone = AuthService.normalizeIndianMobile(rawPhone);
        if (normalizedPhone == null || normalizedPhone.isBlank()) {
            return Optional.empty();
        }
        CapturedOtp entry = capturedByPhone.get(normalizedPhone);
        if (entry == null || entry.expiresAt().isBefore(Instant.now())) {
            capturedByPhone.remove(normalizedPhone);
            return Optional.empty();
        }
        return Optional.of(entry.otp());
    }

    /**
     * Test-only helper for verifying expired OTP rejection.
     */
    void putWithExpiryForTest(String rawPhone, String otp, Instant expiresAt) {
        String normalizedPhone = AuthService.normalizeIndianMobile(rawPhone);
        if (normalizedPhone != null) {
            capturedByPhone.put(normalizedPhone, new CapturedOtp(otp, expiresAt));
        }
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        capturedByPhone.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
    }
}
