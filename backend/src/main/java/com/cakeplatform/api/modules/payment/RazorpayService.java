package com.cakeplatform.api.modules.payment;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.cakeplatform.api.modules.settings.GlobalSettingsService;

import com.razorpay.RazorpayClient;
import com.razorpay.RazorpayException;
import com.razorpay.Order;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.math.RoundingMode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
@Getter
public class RazorpayService {

    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;

    private final GlobalSettingsService settingsService;

    public RazorpayService(
            @Value("${razorpay.key-id:rzp_test_placeholder}") String keyId,
            @Value("${razorpay.key-secret:secret_placeholder}") String keySecret,
            @Value("${razorpay.webhook-secret:webhook_secret_placeholder}") String webhookSecret,
            GlobalSettingsService settingsService) {
        this.keyId = keyId != null ? keyId.trim() : null;
        this.keySecret = keySecret != null ? keySecret.trim() : null;
        this.webhookSecret = webhookSecret != null ? webhookSecret.trim() : null;
        this.settingsService = settingsService;
    }

    public String getKeyId() {
        return getActiveKeyId();
    }

    private String getActiveKeyId() {
        com.cakeplatform.api.modules.settings.GlobalSettings s = settingsService.getSettings();
        if (s != null && s.getRazorpayKeyId() != null && !s.getRazorpayKeyId().isBlank()) return s.getRazorpayKeyId();
        return this.keyId;
    }

    private String getActiveKeySecret() {
        com.cakeplatform.api.modules.settings.GlobalSettings s = settingsService.getSettings();
        if (s != null && s.getRazorpayKeySecret() != null && !s.getRazorpayKeySecret().isBlank()) return s.getRazorpayKeySecret();
        return this.keySecret;
    }

    private String getActiveWebhookSecret() {
        com.cakeplatform.api.modules.settings.GlobalSettings s = settingsService.getSettings();
        if (s != null && s.getRazorpayWebhookSecret() != null && !s.getRazorpayWebhookSecret().isBlank()) return s.getRazorpayWebhookSecret();
        return this.webhookSecret;
    }

    /**
     * Verifies the payment signature returned by the client-side Razorpay checkout.
     * Expected signature payload: HMAC_SHA256(orderId + "|" + paymentId, keySecret).
     */
    public boolean verifyPaymentSignature(String razorpayOrderId, String razorpayPaymentId, String razorpaySignature) {
        log.info("Starting Razorpay signature verification. OrderId: {}, PaymentId: {}", razorpayOrderId, razorpayPaymentId);
        
        if (razorpayOrderId == null || razorpayPaymentId == null || razorpaySignature == null) {
            log.warn("Missing payment signature component: orderId={}, paymentId={}, signature={}",
                    razorpayOrderId, razorpayPaymentId, (razorpaySignature != null ? "[PRESENT]" : "[NULL]"));
            return false;
        }

        boolean secretPresent = (getActiveKeySecret() != null && !getActiveKeySecret().isBlank());
        int secretLength = secretPresent ? getActiveKeySecret().length() : 0;
        
        String maskedKeyId = (getActiveKeyId() != null && getActiveKeyId().length() > 8) 
            ? getActiveKeyId().substring(0, 8) + "..." 
            : "[MISSING/SHORT]";
            
        log.info("Verification context - KeyId: {}, Secret present: {}, Secret length: {}", 
            maskedKeyId, secretPresent, secretLength);

        String data = razorpayOrderId + "|" + razorpayPaymentId;
        String expectedSignature = calculateHmacSha256(data, getActiveKeySecret());
        if (expectedSignature == null) {
            log.error("Failed to calculate expected HMAC signature (returned null)");
            return false;
        }

        boolean match = constantTimeEquals(expectedSignature, razorpaySignature.trim());
        log.info("Signature match result: {}", match);
        return match;
    }

    /**
     * Verifies the signature of an incoming Razorpay webhook against the exact raw request payload.
     * Expected signature payload: HMAC_SHA256(rawPayload, webhookSecret).
     */
    public boolean verifyWebhookSignature(String rawPayload, String signatureHeader) {
        if (rawPayload == null || signatureHeader == null || signatureHeader.trim().isEmpty()) {
            log.warn("Missing webhook payload or signature header");
            return false;
        }

        String expectedSignature = calculateHmacSha256(rawPayload, getActiveWebhookSecret());
        if (expectedSignature == null) {
            return false;
        }

        return constantTimeEquals(expectedSignature, signatureHeader.trim());
    }

    /**
     * Calculates an HMAC-SHA256 hex digest for the given input and secret.
     */
    public String calculateHmacSha256(String data, String secret) {
        if (data == null || secret == null) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(secretKey);
            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            log.error("Failed to calculate HMAC-SHA256: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Constant-time comparison to prevent timing attacks.
     */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }

    public String createSubscriptionOrder(BigDecimal amount, Long planId, Long shopId, String receiptId) {
        if (!isConfigured()) {
            throw new IllegalStateException("Razorpay credentials not configured.");
        }
        try {
            RazorpayClient razorpayClient = new RazorpayClient(getActiveKeyId(), getActiveKeySecret());
            long amountPaise = amount.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
            
            JSONObject orderRequest = new JSONObject();
            orderRequest.put("amount", amountPaise);
            orderRequest.put("currency", "INR");
            orderRequest.put("receipt", receiptId);
            
            JSONObject notes = new JSONObject();
            notes.put("plan_id", planId);
            notes.put("shop_id", shopId);
            orderRequest.put("notes", notes);
            
            Order order = razorpayClient.orders.create(orderRequest);
            return order.get("id");
        } catch (RazorpayException e) {
            log.error("Failed to create Razorpay order: {}", e.getMessage());
            throw new RuntimeException("Payment initiation failed. Please try again later.");
        }
    }

    public String createCustomerOrder(BigDecimal amount, String orderNumber, Long shopId, String receiptId) {
        log.warn("Blocked attempt to invoke corporate Razorpay createCustomerOrder for customer order {}", orderNumber);
        throw new IllegalStateException("Corporate Razorpay credentials cannot be used for customer bakery orders.");
    }

    public void verifyOrderDetails(String razorpayOrderId, BigDecimal expectedAmount, String expectedCurrency) {
        if (!isConfigured()) {
            return;
        }
        try {
            RazorpayClient client = new RazorpayClient(getActiveKeyId(), getActiveKeySecret());
            Order order = client.orders.fetch(razorpayOrderId);
            long rzpAmount = ((Number) order.get("amount")).longValue();
            String rzpCurrency = order.get("currency");
            
            long expectedPaise = expectedAmount.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
            
            if (rzpAmount != expectedPaise) {
                log.error("Razorpay order amount mismatch. Expected: {}, Actual: {}", expectedPaise, rzpAmount);
                throw new IllegalArgumentException("Payment verification failed. Amount mismatch from provider.");
            }
            if (!expectedCurrency.equalsIgnoreCase(rzpCurrency)) {
                log.error("Razorpay order currency mismatch. Expected: {}, Actual: {}", expectedCurrency, rzpCurrency);
                throw new IllegalArgumentException("Payment verification failed. Currency mismatch from provider.");
            }
        } catch (RazorpayException e) {
            log.error("Failed to fetch order from Razorpay: {}", e.getMessage());
            throw new IllegalArgumentException("Payment verification failed. Could not verify order details.");
        }
    }

    /**
     * Initiates a refund against a captured gateway payment via Razorpay API.
     * In unconfigured non-production environments, generates a simulated gateway refund ID.
     */
    public String initiateGatewayRefund(String gatewayPaymentId, BigDecimal amount, String reason, String idempotencyKey) {
        if (gatewayPaymentId == null || gatewayPaymentId.isBlank()) {
            throw new IllegalArgumentException("Gateway payment ID is required for refund initiation");
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Refund amount must be positive");
        }

        if (!isConfigured()) {
            String mockRefundId = "rfnd_mock_" + java.util.UUID.randomUUID().toString().substring(0, 14);
            log.info("[MOCK/DEV] Initiated simulated Razorpay refund {} for payment {} (amount: ₹{})",
                    mockRefundId, gatewayPaymentId, amount);
            return mockRefundId;
        }

        try {
            RazorpayClient razorpayClient = new RazorpayClient(getActiveKeyId(), getActiveKeySecret());
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                Map<String, String> customHeaders = new java.util.HashMap<>();
                customHeaders.put("X-Refund-Idempotency", idempotencyKey);
                razorpayClient.addHeaders(customHeaders);
            }
            long amountPaise = amount.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.UNNECESSARY).longValueExact();

            JSONObject refundRequest = new JSONObject();
            refundRequest.put("amount", amountPaise);
            refundRequest.put("speed", "normal");
            if (reason != null && !reason.isBlank()) {
                JSONObject notes = new JSONObject();
                notes.put("reason", reason);
                if (idempotencyKey != null) {
                    notes.put("idempotency_key", idempotencyKey);
                }
                refundRequest.put("notes", notes);
            }

            com.razorpay.Refund refund = razorpayClient.payments.refund(gatewayPaymentId, refundRequest);
            return refund.get("id");
        } catch (RazorpayException e) {
            log.error("Failed to initiate Razorpay refund for payment {}: {}", gatewayPaymentId, e.getMessage());
            throw new RuntimeException("Gateway refund initiation failed: " + e.getMessage(), e);
        }
    }

    /**
     * Fetches all refunds for a specific payment from Razorpay API.
     * Used for uncertain outcome recovery and reconciliation.
     */
    public List<Map<String, Object>> fetchPaymentRefunds(String gatewayPaymentId) {
        if (gatewayPaymentId == null || gatewayPaymentId.isBlank()) {
            return List.of();
        }
        if (!isConfigured()) {
            log.info("[MOCK/DEV] Fetching payment refunds for {} (mock mode: returns empty list)", gatewayPaymentId);
            return List.of();
        }
        try {
            RazorpayClient razorpayClient = new RazorpayClient(getActiveKeyId(), getActiveKeySecret());
            List<com.razorpay.Refund> refunds = razorpayClient.payments.fetchAllRefunds(gatewayPaymentId, null);
            List<Map<String, Object>> result = new java.util.ArrayList<>();
            if (refunds != null) {
                for (com.razorpay.Refund r : refunds) {
                    Map<String, Object> map = new java.util.HashMap<>();
                    map.put("id", r.get("id"));
                    map.put("payment_id", r.get("payment_id"));
                    map.put("amount", r.get("amount"));
                    map.put("currency", r.get("currency"));
                    map.put("status", r.get("status"));
                    if (r.has("notes")) {
                        map.put("notes", r.get("notes"));
                    }
                    result.add(map);
                }
            }
            return result;
        } catch (RazorpayException e) {
            log.error("Failed to fetch Razorpay refunds for payment {}: {}", gatewayPaymentId, e.getMessage());
            throw new RuntimeException("Gateway refund lookup failed: " + e.getMessage(), e);
        }
    }

    /**
     * Fetches details of a specific refund by gateway refund ID from Razorpay.
     */
    public Map<String, Object> fetchRefundDetails(String gatewayRefundId) {
        if (gatewayRefundId == null || gatewayRefundId.isBlank()) {
            return null;
        }
        if (!isConfigured()) {
            log.info("[MOCK/DEV] Fetching refund details for {} (mock mode)", gatewayRefundId);
            return null;
        }
        try {
            RazorpayClient razorpayClient = new RazorpayClient(getActiveKeyId(), getActiveKeySecret());
            com.razorpay.Refund refund = razorpayClient.refunds.fetch(gatewayRefundId);
            if (refund != null) {
                Map<String, Object> map = new java.util.HashMap<>();
                map.put("id", refund.get("id"));
                map.put("payment_id", refund.get("payment_id"));
                map.put("amount", refund.get("amount"));
                map.put("currency", refund.get("currency"));
                map.put("status", refund.get("status"));
                if (refund.has("notes")) {
                    map.put("notes", refund.get("notes"));
                }
                return map;
            }
            return null;
        } catch (RazorpayException e) {
            log.error("Failed to fetch Razorpay refund details for {}: {}", gatewayRefundId, e.getMessage());
            throw new RuntimeException("Gateway refund details lookup failed: " + e.getMessage(), e);
        }
    }

    /**
     * Returns true if production or non-placeholder credentials have been configured.
     */
    public boolean isConfigured() {
        String currentKey = getActiveKeyId();
        String currentSecret = getActiveKeySecret();
        return currentKey != null && !currentKey.isBlank() && !currentKey.contains("placeholder")
                && currentSecret != null && !currentSecret.isBlank() && !currentSecret.contains("placeholder");
    }
}
