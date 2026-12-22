package com.cakeplatform.api.config.e2e;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Strictly E2E-profile internal endpoints for Playwright OTP retrieval
 * and deterministic synthetic account provisioning.
 * Protected by constant-time comparison against E2E_OTP_CAPTURE_TOKEN.
 */
@RestController
@RequestMapping("/__e2e__")
@Profile("e2e")
@RequiredArgsConstructor
public class E2eInternalController {

    private final E2eOtpCaptureService otpCaptureService;
    private final E2eAccountProvisioner accountProvisioner;

    @Value("${e2e.otp-capture.token:}")
    private String expectedToken;

    @GetMapping("/otp")
    public ResponseEntity<?> getCapturedOtp(
            @RequestHeader(value = "X-E2E-Otp-Token", required = false) String suppliedToken,
            @RequestParam("phone") String phone
    ) {
        if (!isAuthorized(suppliedToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }

        return otpCaptureService.getCapturedOtp(phone)
                .<ResponseEntity<?>>map(otp -> ResponseEntity.ok(Map.of("phone", phone, "otp", otp)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "No active OTP captured for phone")));
    }

    @PostMapping("/accounts/provision")
    public ResponseEntity<?> provisionAccounts(
            @RequestHeader(value = "X-E2E-Otp-Token", required = false) String suppliedToken
    ) {
        if (!isAuthorized(suppliedToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }
        return ResponseEntity.ok(accountProvisioner.ensureSyntheticAccounts());
    }

    @PostMapping("/catalog/seed")
    public ResponseEntity<?> seedCatalog(
            @RequestHeader(value = "X-E2E-Otp-Token", required = false) String suppliedToken
    ) {
        if (!isAuthorized(suppliedToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }
        return ResponseEntity.ok(accountProvisioner.ensureSyntheticAccounts());
    }

    @PostMapping("/subscription-fixtures/seed")
    public ResponseEntity<?> seedSubscriptionFixtures(
            @RequestHeader(value = "X-E2E-Otp-Token", required = false) String suppliedToken
    ) {
        if (!isAuthorized(suppliedToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }
        return ResponseEntity.ok(accountProvisioner.provisionLifecycleSubscriptionFixtures());
    }

    @PostMapping("/subscription-fixtures/reset")
    public ResponseEntity<?> resetSubscriptionFixtures(
            @RequestHeader(value = "X-E2E-Otp-Token", required = false) String suppliedToken
    ) {
        if (!isAuthorized(suppliedToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }
        return ResponseEntity.ok(accountProvisioner.resetLifecycleSubscriptionFixtures());
    }

    private boolean isAuthorized(String suppliedToken) {
        if (expectedToken == null || expectedToken.isBlank() || suppliedToken == null || suppliedToken.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                expectedToken.getBytes(StandardCharsets.UTF_8),
                suppliedToken.getBytes(StandardCharsets.UTF_8)
        );
    }
}
