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

public class EmailConfigurationSecurityTest {

    private StartupValidator createValidBaseValidator() {
        StartupValidator validator = new StartupValidator();
        ReflectionTestUtils.setField(validator, "encryptionSecret", "a1b2c3d4e5f60718293a4b5c6d7e8f90");
        ReflectionTestUtils.setField(validator, "jwtSecret", "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=");
        ReflectionTestUtils.setField(validator, "razorpayKeyId", "rzp_live_testkey123");
        ReflectionTestUtils.setField(validator, "razorpayKeySecret", "testsecret1234567890");
        ReflectionTestUtils.setField(validator, "razorpayWebhookSecret", "testwebhooksecret1234");
        ReflectionTestUtils.setField(validator, "resendApiKey", "re_test_live_key_999");
        ReflectionTestUtils.setField(validator, "mailFromAddress", "noreply@cakestore.in");
        ReflectionTestUtils.setField(validator, "twilioAccountSid", "AC_valid_account_sid");
        ReflectionTestUtils.setField(validator, "twilioAuthToken", "valid_auth_token_secret");
        ReflectionTestUtils.setField(validator, "twilioPhoneNumber", "+15005550006");
        ReflectionTestUtils.setField(validator, "smsLogPayloads", false);
        ReflectionTestUtils.setField(validator, "storageProvider", "local");
        return validator;
    }

    @Test
    @DisplayName("EMAIL-SEC-01: Production configuration explicitly overrides mail from-address without sandbox fallback")
    void testProductionConfigurationRemovesSandboxDefault() {
        Yaml yaml = new Yaml();
        try (InputStream in = getClass().getResourceAsStream("/application-prod.yml")) {
            assertNotNull(in, "application-prod.yml must exist on classpath");
            Map<String, Object> root = yaml.load(in);
            assertNotNull(root, "Parsed application-prod.yml root must not be null");

            @SuppressWarnings("unchecked")
            Map<String, Object> mail = (Map<String, Object>) root.get("mail");
            assertNotNull(mail, "mail section must exist in application-prod.yml");

            Object fromAddress = mail.get("from-address");
            assertNotNull(fromAddress, "mail.from-address must be explicitly declared in application-prod.yml");
            String fromAddressStr = fromAddress.toString();
            assertTrue(fromAddressStr.contains("MAIL_FROM_ADDRESS"),
                    "mail.from-address must bind to MAIL_FROM_ADDRESS environment variable: " + fromAddressStr);
            assertFalse(fromAddressStr.contains("onboarding@resend.dev"),
                    "mail.from-address in production MUST NOT fall back to onboarding@resend.dev");

            @SuppressWarnings("unchecked")
            Map<String, Object> resend = (Map<String, Object>) mail.get("resend");
            assertNotNull(resend, "mail.resend section must exist in application-prod.yml");
            Object apiKey = resend.get("api-key");
            assertNotNull(apiKey, "mail.resend.api-key must be present in application-prod.yml");
        } catch (Exception e) {
            fail("Failed to parse and verify application-prod.yml: " + e.getMessage());
        }
    }

    @Test
    @DisplayName("EMAIL-SEC-02: Base application.yml retains sandbox default for local development")
    void testBaseConfigurationRetainsDevSandboxDefault() {
        Yaml yaml = new Yaml();
        try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
            assertNotNull(in, "application.yml must exist on classpath");
            Map<String, Object> root = yaml.load(in);
            assertNotNull(root, "Parsed application.yml root must not be null");

            @SuppressWarnings("unchecked")
            Map<String, Object> mail = (Map<String, Object>) root.get("mail");
            assertNotNull(mail, "mail section must exist in application.yml");

            Object fromAddress = mail.get("from-address");
            assertNotNull(fromAddress, "mail.from-address must exist in application.yml");
            assertTrue(fromAddress.toString().contains("onboarding@resend.dev"),
                    "application.yml should maintain onboarding@resend.dev fallback for dev/test environments");
        } catch (Exception e) {
            fail("Failed to parse and verify application.yml: " + e.getMessage());
        }
    }

    @Test
    @DisplayName("EMAIL-SEC-03: Startup fails in production when mailFromAddress is null or empty")
    void testStartupFailsWhenMailFromAddressMissing() {
        StartupValidator validator = createValidBaseValidator();
        ReflectionTestUtils.setField(validator, "mailFromAddress", null);

        Logger validatorLogger = (Logger) LoggerFactory.getLogger(StartupValidator.class);
        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.start();
        validatorLogger.addAppender(listAppender);

        try {
            IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                    validator.run(new DefaultApplicationArguments()));

            assertTrue(ex.getMessage().contains("Production environment validation FAILED"));

            boolean errorLogged = listAppender.list.stream()
                    .anyMatch(ev -> ev.getFormattedMessage().contains("MAIL_FROM_ADDRESS is missing or empty"));
            assertTrue(errorLogged, "Must log critical error about missing MAIL_FROM_ADDRESS");
        } finally {
            validatorLogger.detachAppender(listAppender);
        }
    }

    @Test
    @DisplayName("EMAIL-SEC-04: Startup fails in production when mailFromAddress uses Resend sandbox domain")
    void testStartupFailsWhenMailFromAddressUsesResendSandbox() {
        String[] sandboxAddresses = {
                "onboarding@resend.dev",
                "test@resend.dev",
                "orders@sub.resend.dev",
                "CakeStore Orders <onboarding@resend.dev>"
        };

        for (String address : sandboxAddresses) {
            StartupValidator validator = createValidBaseValidator();
            ReflectionTestUtils.setField(validator, "mailFromAddress", address);

            IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                    validator.run(new DefaultApplicationArguments()),
                    "Must reject sandbox address: " + address);

            assertTrue(ex.getMessage().contains("Production environment validation FAILED"));
        }
    }

    @Test
    @DisplayName("EMAIL-SEC-05: Startup fails in production when RESEND_API_KEY is missing or empty")
    void testStartupFailsWhenResendApiKeyMissing() {
        StartupValidator validator = createValidBaseValidator();
        ReflectionTestUtils.setField(validator, "resendApiKey", "");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                validator.run(new DefaultApplicationArguments()));

        assertTrue(ex.getMessage().contains("Production environment validation FAILED"));
    }

    @Test
    @DisplayName("EMAIL-SEC-06: Startup passes in production when verified custom domain sender address is configured")
    void testStartupPassesWithValidCustomDomain() {
        String[] validAddresses = {
                "noreply@cakestore.in",
                "orders@mybakery.com",
                "CakeStore Support <support@cakestore.io>"
        };

        for (String address : validAddresses) {
            StartupValidator validator = createValidBaseValidator();
            ReflectionTestUtils.setField(validator, "mailFromAddress", address);

            assertDoesNotThrow(() -> validator.run(new DefaultApplicationArguments()),
                    "Must accept valid sender address: " + address);
        }
    }

    @Test
    @DisplayName("EMAIL-SEC-07: isResendSandboxAddress detector correctly classifies test vectors")
    void testIsResendSandboxAddressDetector() {
        assertTrue(StartupValidator.isResendSandboxAddress("onboarding@resend.dev"));
        assertTrue(StartupValidator.isResendSandboxAddress("ONBOARDING@RESEND.DEV"));
        assertTrue(StartupValidator.isResendSandboxAddress("test@resend.dev"));
        assertTrue(StartupValidator.isResendSandboxAddress("orders@staging.resend.dev"));
        assertTrue(StartupValidator.isResendSandboxAddress("CakeStore <onboarding@resend.dev>"));

        assertFalse(StartupValidator.isResendSandboxAddress("noreply@cakestore.in"));
        assertFalse(StartupValidator.isResendSandboxAddress("orders@mybakery.com"));
        assertFalse(StartupValidator.isResendSandboxAddress("resend@mycompany.com"));
        assertFalse(StartupValidator.isResendSandboxAddress(null));
        assertFalse(StartupValidator.isResendSandboxAddress(""));
        assertFalse(StartupValidator.isResendSandboxAddress("   "));
    }

    @Test
    @DisplayName("EMAIL-SEC-08: Startup validation error logs and exceptions never leak API keys or secrets")
    void testStartupValidationDoesNotLeakSecrets() {
        String secretApiKey = "re_secret_live_api_key_123456789";
        String secretJwt = "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=";

        StartupValidator validator = createValidBaseValidator();
        ReflectionTestUtils.setField(validator, "resendApiKey", secretApiKey);
        ReflectionTestUtils.setField(validator, "jwtSecret", secretJwt);
        // Force failure via sandbox address
        ReflectionTestUtils.setField(validator, "mailFromAddress", "onboarding@resend.dev");

        Logger validatorLogger = (Logger) LoggerFactory.getLogger(StartupValidator.class);
        ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
        listAppender.start();
        validatorLogger.addAppender(listAppender);

        try {
            IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                    validator.run(new DefaultApplicationArguments()));

            assertFalse(ex.getMessage().contains(secretApiKey), "Exception message must not leak API key");
            assertFalse(ex.getMessage().contains(secretJwt), "Exception message must not leak JWT secret");

            for (ILoggingEvent event : listAppender.list) {
                String logMsg = event.getFormattedMessage();
                assertFalse(logMsg.contains(secretApiKey), "Logs must not leak API key");
                assertFalse(logMsg.contains(secretJwt), "Logs must not leak JWT secret");
            }
        } finally {
            validatorLogger.detachAppender(listAppender);
        }
    }
}
