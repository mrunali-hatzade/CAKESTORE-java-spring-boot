package com.cakeplatform.api.config.e2e;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class E2eOtpCaptureTest {

    @Test
    void captureComponentsAreStrictlyScopedToE2eProfile() {
        Profile serviceProfile = E2eOtpCaptureService.class.getAnnotation(Profile.class);
        Profile controllerProfile = E2eInternalController.class.getAnnotation(Profile.class);
        Profile provisionerProfile = E2eAccountProvisioner.class.getAnnotation(Profile.class);

        assertNotNull(serviceProfile);
        assertNotNull(controllerProfile);
        assertNotNull(provisionerProfile);
        assertArrayEquals(new String[]{"e2e"}, serviceProfile.value());
        assertArrayEquals(new String[]{"e2e"}, controllerProfile.value());
        assertArrayEquals(new String[]{"e2e"}, provisionerProfile.value());
    }

    @Test
    void capturesOtpFromSmsAndRejectsExpiredEntries() {
        E2eOtpCaptureService service = new E2eOtpCaptureService();
        service.captureFromSms("+919990001234", "Your CakeStore order tracking code is: 482910.");

        assertEquals("482910", service.getCapturedOtp("9990001234").orElse(null));

        service.putWithExpiryForTest("9990009999", "112233", Instant.now().minusSeconds(5));
        assertTrue(service.getCapturedOtp("9990009999").isEmpty());
    }

    @Test
    void controllerRejectsMissingOrInvalidTokenAndReturnsCapturedOtpForValidToken() {
        E2eOtpCaptureService service = new E2eOtpCaptureService();
        E2eAccountProvisioner provisioner = mock(E2eAccountProvisioner.class);
        E2eInternalController controller = new E2eInternalController(service, provisioner);
        ReflectionTestUtils.setField(controller, "expectedToken", "secret-e2e-token");

        ResponseEntity<?> missingTokenRes = controller.getCapturedOtp(null, "9990001234");
        assertEquals(HttpStatus.UNAUTHORIZED, missingTokenRes.getStatusCode());

        ResponseEntity<?> wrongTokenRes = controller.getCapturedOtp("wrong-token", "9990001234");
        assertEquals(HttpStatus.UNAUTHORIZED, wrongTokenRes.getStatusCode());

        ResponseEntity<?> notFoundRes = controller.getCapturedOtp("secret-e2e-token", "9990001234");
        assertEquals(HttpStatus.NOT_FOUND, notFoundRes.getStatusCode());

        service.captureFromSms("+919990001234", "Your CakeStore order tracking code is: 739201.");
        ResponseEntity<?> okRes = controller.getCapturedOtp("secret-e2e-token", "9990001234");
        assertEquals(HttpStatus.OK, okRes.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) okRes.getBody();
        assertNotNull(body);
        assertEquals("739201", body.get("otp"));
        assertFalse(body.containsValue("secret-e2e-token"));
    }
}
