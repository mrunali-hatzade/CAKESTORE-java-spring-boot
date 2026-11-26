package com.cakeplatform.api.modules.notification;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.cakeplatform.api.config.StartupValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.test.util.ReflectionTestUtils;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class SmsLoggingSecurityTest {

    private static final String TEST_OTP = "948271";
    private static final String TEST_PHONE = "+919876543210";
    private static final String TEST_MESSAGE_BODY = "Your CakeStore order tracking code is: " + TEST_OTP + ".";

    @Test
    @DisplayName("SEC-01: Production configuration explicitly disables SMS payload logging")
    void testProductionConfigurationDisablesSmsPayloadLogging() {
        Yaml yaml = new Yaml();
        try (InputStream in = getClass().getResourceAsStream("/application-prod.yml")) {
            assertNotNull(in, "application-prod.yml must exist on classpath");
            Map<String, Object> root = yaml.load(in);
            assertNotNull(root, "Parsed application-prod.yml root must not be null");

            @SuppressWarnings("unchecked")
            Map<String, Object> app = (Map<String, Object>) root.get("app");
            assertNotNull(app, "app section must exist in application-prod.yml");

            @SuppressWarnings("unchecked")
            Map<String, Object> sms = (Map<String, Object>) app.get("sms");
            assertNotNull(sms, "app.sms section must exist in application-prod.yml");

            Object logPayloads = sms.get("log-payloads");
            assertNotNull(logPayloads, "app.sms.log-payloads must be present in application-prod.yml");
            assertEquals(Boolean.FALSE, logPayloads, "app.sms.log-payloads must be explicitly false in production");
        } catch (Exception e) {
            fail("Failed to parse and verify application-prod.yml: " + e.getMessage());
        }
    }

    @Test
    @DisplayName("SEC-02: Missing logging configuration defaults safely to false")
    void testMissingLoggingConfigurationDefaultsToFalse() {
        SmsService smsService = new SmsService();
        assertFalse(smsService.isLogPayloads(), "SmsService.logPayloads must default to false for safety");
    }

    @Test
    @DisplayName("SEC-03: Mock SMS delivery with log-payloads=true NEVER logs raw OTP or full message body")
    void testMockSmsDeliveryDoesNotLogOtpOrFullMessageWhenLogPayloadsTrue() {
        SmsService smsService = new SmsService();
        smsService.setLogPayloads(true);
        // Twilio unconfigured -> isConfigured = false

        Logger smsLogger = (Logger) LoggerFactory.getLogger(SmsService.class);
        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.start();
        smsLogger.addAppender(listAppender);

        try {
            smsService.sendSms(TEST_PHONE, TEST_MESSAGE_BODY);

            List<ILoggingEvent> logs = listAppender.list;
            assertFalse(logs.isEmpty(), "At least one log event should be emitted");

            for (ILoggingEvent event : logs) {
                String formatted = event.getFormattedMessage();
                assertFalse(formatted.contains(TEST_OTP),
                        "CRITICAL SECURITY FAILURE: Raw OTP appeared in log message: " + formatted);
                assertFalse(formatted.contains(TEST_MESSAGE_BODY),
                        "CRITICAL SECURITY FAILURE: Complete message body appeared in log message: " + formatted);
                assertFalse(formatted.contains(TEST_PHONE),
                        "Raw customer phone number must not appear in log message: " + formatted);
                assertTrue(formatted.contains("[MOCK_SMS]"),
                        "Mock mode must be clearly identified with [MOCK_SMS]");
            }
        } finally {
            smsLogger.detachAppender(listAppender);
        }
    }

    @Test
    @DisplayName("SEC-04: Mock SMS delivery with log-payloads=false redacts message completely")
    void testMockSmsDeliveryRedactsCompletelyWhenLogPayloadsFalse() {
        SmsService smsService = new SmsService();
        smsService.setLogPayloads(false);

        Logger smsLogger = (Logger) LoggerFactory.getLogger(SmsService.class);
        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.start();
        smsLogger.addAppender(listAppender);

        try {
            smsService.sendSms(TEST_PHONE, TEST_MESSAGE_BODY);

            List<ILoggingEvent> logs = listAppender.list;
            assertFalse(logs.isEmpty());

            for (ILoggingEvent event : logs) {
                String formatted = event.getFormattedMessage();
                assertFalse(formatted.contains(TEST_OTP), "OTP must not appear in logs");
                assertFalse(formatted.contains(TEST_MESSAGE_BODY), "Message body must not appear in logs");
                assertFalse(formatted.contains(TEST_PHONE), "Raw phone must not appear in logs");
                assertTrue(formatted.contains("Payload logging disabled"),
                        "Should indicate payload logging disabled");
            }
        } finally {
            smsLogger.detachAppender(listAppender);
        }
    }

    @Test
    @DisplayName("SEC-05: Real SMS delivery path masks phone and does not log OTP or message body")
    void testRealSmsDeliveryDoesNotLogOtpOrMessageBody() {
        SmsService smsService = new SmsService();
        // Configure simulated Twilio credentials
        ReflectionTestUtils.setField(smsService, "accountSid", "AC_test_account_sid_valid_format");
        ReflectionTestUtils.setField(smsService, "authToken", "test_auth_token_secret");
        ReflectionTestUtils.setField(smsService, "fromPhoneNumber", "+15005550006");
        ReflectionTestUtils.setField(smsService, "isConfigured", true);

        Logger smsLogger = (Logger) LoggerFactory.getLogger(SmsService.class);
        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.start();
        smsLogger.addAppender(listAppender);

        try {
            // Invoking with simulated credentials will hit Twilio creator and catch/log sanitized error
            smsService.sendSms(TEST_PHONE, TEST_MESSAGE_BODY);

            List<ILoggingEvent> logs = listAppender.list;
            assertFalse(logs.isEmpty());

            for (ILoggingEvent event : logs) {
                String formatted = event.getFormattedMessage();
                assertFalse(formatted.contains(TEST_OTP), "Raw OTP must not appear in real SMS delivery logs");
                assertFalse(formatted.contains(TEST_MESSAGE_BODY), "Message body must not appear in real SMS delivery logs");
                assertFalse(formatted.contains(TEST_PHONE), "Raw phone must not appear in real SMS delivery logs");
            }
        } finally {
            smsLogger.detachAppender(listAppender);
        }
    }

    @Test
    @DisplayName("SEC-06: Production startup fails with non-sensitive error when Twilio is unconfigured")
    void testStartupValidatorFailsWhenTwilioUnconfiguredInProd() {
        StartupValidator validator = new StartupValidator();
        // Set all required prod properties EXCEPT Twilio credentials
        ReflectionTestUtils.setField(validator, "encryptionSecret", "a1b2c3d4e5f60718293a4b5c6d7e8f90");
        ReflectionTestUtils.setField(validator, "jwtSecret", "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=");
        ReflectionTestUtils.setField(validator, "razorpayKeyId", "rzp_live_testkey123");
        ReflectionTestUtils.setField(validator, "razorpayKeySecret", "testsecret1234567890");
        ReflectionTestUtils.setField(validator, "razorpayWebhookSecret", "testwebhooksecret1234");
        ReflectionTestUtils.setField(validator, "resendApiKey", "re_test_live_key");
        ReflectionTestUtils.setField(validator, "mailFromAddress", "noreply@cakestore.in");
        // Twilio credentials left null/empty
        ReflectionTestUtils.setField(validator, "twilioAccountSid", null);
        ReflectionTestUtils.setField(validator, "twilioAuthToken", null);
        ReflectionTestUtils.setField(validator, "twilioPhoneNumber", null);
        ReflectionTestUtils.setField(validator, "smsLogPayloads", false);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                validator.run(new DefaultApplicationArguments()));

        assertTrue(ex.getMessage().contains("Production environment validation FAILED"));
        // Confirm error message does not expose credential values or secrets
        assertFalse(ex.getMessage().contains("testsecret"));
        assertFalse(ex.getMessage().contains("YWJjZGVm"));
    }

    @Test
    @DisplayName("SEC-07: Production startup fails when app.sms.log-payloads is true")
    void testStartupValidatorFailsWhenSmsLogPayloadsTrueInProd() {
        StartupValidator validator = new StartupValidator();
        ReflectionTestUtils.setField(validator, "encryptionSecret", "a1b2c3d4e5f60718293a4b5c6d7e8f90");
        ReflectionTestUtils.setField(validator, "jwtSecret", "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=");
        ReflectionTestUtils.setField(validator, "razorpayKeyId", "rzp_live_testkey123");
        ReflectionTestUtils.setField(validator, "razorpayKeySecret", "testsecret1234567890");
        ReflectionTestUtils.setField(validator, "razorpayWebhookSecret", "testwebhooksecret1234");
        ReflectionTestUtils.setField(validator, "resendApiKey", "re_test_live_key");
        ReflectionTestUtils.setField(validator, "mailFromAddress", "noreply@cakestore.in");
        ReflectionTestUtils.setField(validator, "twilioAccountSid", "AC_valid_account_sid");
        ReflectionTestUtils.setField(validator, "twilioAuthToken", "valid_auth_token_secret");
        ReflectionTestUtils.setField(validator, "twilioPhoneNumber", "+15005550006");
        // Insecure configuration: log-payloads enabled in prod
        ReflectionTestUtils.setField(validator, "smsLogPayloads", true);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                validator.run(new DefaultApplicationArguments()));

        assertTrue(ex.getMessage().contains("Production environment validation FAILED"));
    }

    @Test
    @DisplayName("SEC-08: Production startup passes when all credentials valid and log-payloads disabled")
    void testStartupValidatorPassesWhenAllConfiguredProperly() {
        StartupValidator validator = new StartupValidator();
        ReflectionTestUtils.setField(validator, "encryptionSecret", "a1b2c3d4e5f60718293a4b5c6d7e8f90");
        ReflectionTestUtils.setField(validator, "jwtSecret", "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=");
        ReflectionTestUtils.setField(validator, "razorpayKeyId", "rzp_live_testkey123");
        ReflectionTestUtils.setField(validator, "razorpayKeySecret", "testsecret1234567890");
        ReflectionTestUtils.setField(validator, "razorpayWebhookSecret", "testwebhooksecret1234");
        ReflectionTestUtils.setField(validator, "resendApiKey", "re_test_live_key");
        ReflectionTestUtils.setField(validator, "mailFromAddress", "noreply@cakestore.in");
        ReflectionTestUtils.setField(validator, "twilioAccountSid", "AC_valid_account_sid");
        ReflectionTestUtils.setField(validator, "twilioAuthToken", "valid_auth_token_secret");
        ReflectionTestUtils.setField(validator, "twilioPhoneNumber", "+15005550006");
        ReflectionTestUtils.setField(validator, "smsLogPayloads", false);
        ReflectionTestUtils.setField(validator, "storageProvider", "local");

        assertDoesNotThrow(() -> validator.run(new DefaultApplicationArguments()));
    }

    @Test
    @DisplayName("SEC-09: Phone number masking formats correctly across formats")
    void testPhoneNumberMasking() {
        assertEquals("[EMPTY]", SmsService.maskPhoneNumber(null));
        assertEquals("[EMPTY]", SmsService.maskPhoneNumber(""));
        assertEquals("****", SmsService.maskPhoneNumber("123"));
        assertEquals("****", SmsService.maskPhoneNumber("1234"));
        assertEquals("+91****10", SmsService.maskPhoneNumber("+919876543210"));
        assertEquals("987****10", SmsService.maskPhoneNumber("9876543210"));
    }

    @Test
    @DisplayName("SEC-10: Exception sanitizer redacts numeric codes and credential tokens")
    void testSanitizeErrorMessage() {
        assertEquals("[No error details]", SmsService.sanitizeErrorMessage(null));
        assertEquals("[No error details]", SmsService.sanitizeErrorMessage(""));
        String sensitiveErr = "Failed sending OTP 592817 with auth token=secret123 to Twilio";
        String sanitized = SmsService.sanitizeErrorMessage(sensitiveErr);
        assertFalse(sanitized.contains("592817"), "OTP code must be redacted from error message");
        assertFalse(sanitized.contains("secret123"), "Token must be redacted from error message");
        assertTrue(sanitized.contains("[REDACTED]"));
    }
}
