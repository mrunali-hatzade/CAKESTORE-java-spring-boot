package com.cakeplatform.api.modules.payment.controller;

import com.cakeplatform.api.modules.order.InvoiceService;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.payment.dto.OwnerPaymentResponse;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.subscription.SubscriptionPlan;
import com.cakeplatform.api.modules.subscription.SubscriptionPlanRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionService;
import com.cakeplatform.api.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/owner/payments")
@PreAuthorize("hasAuthority('ROLE_SHOP_OWNER')")
@RequiredArgsConstructor
@Slf4j
public class OwnerPaymentController {

    @Value("${spring.profiles.active:}")
    private String activeProfiles;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.core.env.Environment environment;

    public void setEnvironment(org.springframework.core.env.Environment environment) {
        this.environment = environment;
    }

    private boolean isAllowedMockEnvironment() {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile) || "staging".equalsIgnoreCase(profile)) {
                return false;
            }
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("test".equalsIgnoreCase(profile) || "dev".equalsIgnoreCase(profile) || "local".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    private final SubscriptionService subscriptionService;
    private final PaymentRepository paymentRepository;
    private final ShopAccessValidator shopAccessValidator;
    private final RazorpayService razorpayService;
    private final InvoiceService invoiceService;
    private final SubscriptionPlanRepository subscriptionPlanRepository;

    /**
     * C3: Retrieve billing and payment history for the authenticated shop owner.
     * Enforces database-level tenant isolation and server-side pagination.
     */
    @GetMapping
    public ResponseEntity<Page<OwnerPaymentResponse>> getMyPayments(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        int boundedSize = Math.min(Math.max(size, 1), 50);
        int boundedPage = Math.max(page, 0);
        Pageable pageable = PageRequest.of(boundedPage, boundedSize);

        Shop shop = shopAccessValidator.getShopByOwnerId(userDetails.getId());
        Page<Payment> payments = paymentRepository.findSubscriptionPaymentsByShopId(shop.getId(), pageable);

        Page<OwnerPaymentResponse> response = payments.map(p -> {
            String planName = "Pro Baker Studio";
            if (p.getSubscription() != null && p.getSubscription().getPlan() != null) {
                planName = p.getSubscription().getPlan().getName();
            } else if (p.getPlan() != null) {
                planName = p.getPlan().getName();
            }
            return OwnerPaymentResponse.builder()
                    .id(p.getId())
                    .amount(p.getAmount())
                    .currency(p.getCurrency() != null ? p.getCurrency() : "INR")
                    .provider(p.getProvider())
                    .providerOrderId(p.getProviderOrderId())
                    .providerPaymentId(p.getProviderPaymentId())
                    .status(p.getStatus())
                    .failureReason(p.getFailureReason())
                    .paidAt(p.getPaidAt())
                    .createdAt(p.getCreatedAt())
                    .subscriptionPlanName(planName)
                    .invoiceAvailable("COMPLETED".equalsIgnoreCase(p.getStatus()))
                    .build();
        });

        return ResponseEntity.ok(response);
    }

    public ResponseEntity<Page<OwnerPaymentResponse>> getMyPayments(CustomUserDetails userDetails) {
        return getMyPayments(userDetails, 0, 10);
    }

    /**
     * C5: Download official tax invoice PDF for a specific subscription payment.
     * Enforces tenant isolation (payment must belong to owner's shop).
     */
    @GetMapping("/{paymentId}/invoice")
    public ResponseEntity<byte[]> downloadSubscriptionInvoice(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable Long paymentId) throws Exception {
        Shop shop = shopAccessValidator.getShopByOwnerId(userDetails.getId());
        Payment payment = paymentRepository.findByIdAndShopId(paymentId, shop.getId())
                .orElseThrow(() -> new IllegalArgumentException("Payment record not found or does not belong to your bakery"));

        if (!"COMPLETED".equalsIgnoreCase(payment.getStatus())) {
            throw new IllegalStateException("Invoice is only available for completed payments");
        }

        if (payment.getSubscription() == null && payment.getPlan() == null) {
            throw new IllegalArgumentException("Invoice is only available for subscription payments");
        }

        byte[] pdfBytes = invoiceService.generateSubscriptionInvoice(payment);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDispositionFormData("attachment", "invoice-SUB-" + payment.getId() + ".pdf");

        return ResponseEntity.ok().headers(headers).body(pdfBytes);
    }

    /**
     * C1: Initiate subscription payment with server-authoritative pricing.
     */
    @PostMapping("/initiate-subscription")
    public ResponseEntity<Map<String, Object>> initiateSubscriptionPayment(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestBody Map<String, Object> payload) {
        Shop shop = shopAccessValidator.validateBillingAccess(userDetails.getId());

        Number planIdNum = (Number) payload.get("planId");
        if (planIdNum == null) {
            throw new IllegalArgumentException("planId is required");
        }

        SubscriptionPlan plan = subscriptionPlanRepository.findById(planIdNum.longValue())
                .orElseThrow(() -> new IllegalArgumentException("Invalid subscription plan"));

        if (!plan.getIsActive()) {
            throw new IllegalStateException("Selected subscription plan is no longer active");
        }

        BigDecimal amount = plan.getPrice();
        int durationDays = plan.getDurationDays();

        // Create local Payment record in PENDING state
        Payment payment = new Payment();
        payment.setShop(shop);
        payment.setPlan(plan);
        payment.setAmount(amount);
        payment.setCurrency("INR");
        payment.setProvider("RAZORPAY");
        payment.setStatus("PENDING");
        payment = paymentRepository.save(payment);

        String receiptId = "sub_rcpt_" + payment.getId();
        String orderId;
        if (!razorpayService.isConfigured()) {
            if (isAllowedMockEnvironment()) {
                orderId = "order_mock_sub_" + payment.getId();
                log.info("[TEST/DEV MOCK] Generated simulated Razorpay order ID {} for unconfigured non-production environment", orderId);
            } else {
                throw new IllegalStateException("Razorpay credentials not configured.");
            }
        } else {
            orderId = razorpayService.createSubscriptionOrder(amount, plan.getId(), shop.getId(), receiptId);
        }
        
        // Save the razorpay order id back to payment
        payment.setProviderOrderId(orderId);
        paymentRepository.save(payment);

        return ResponseEntity.ok(Map.of(
                "paymentId", payment.getId(),
                "razorpayOrderId", orderId,
                "amount", amount,
                "amountPaise", amount.multiply(BigDecimal.valueOf(100)).longValue(),
                "currency", "INR",
                "keyId", razorpayService.getKeyId(),
                "durationDays", durationDays,
                "shopName", shop.getBusinessName()
        ));
    }

    /**
     * C1: Verify subscription payment signature and update subscription & shop state.
     * Uses the server-recorded PENDING Payment record as the authoritative reference
     * for plan, amount, and currency so legitimate payments initiated before a plan
     * deactivation or price update can still complete safely.
     */
    @PostMapping("/verify-subscription")
    public ResponseEntity<Map<String, Object>> verifySubscriptionPayment(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestBody Map<String, Object> payload) {
        String razorpayOrderId = (String) payload.get("razorpayOrderId");
        String razorpayPaymentId = (String) payload.get("razorpayPaymentId");
        String razorpaySignature = (String) payload.get("razorpaySignature");

        Number planIdNum = (Number) payload.get("planId");
        if (planIdNum == null) {
            throw new IllegalArgumentException("planId is required for verification");
        }
        long requestedPlanId = planIdNum.longValue();

        if (razorpayOrderId == null || razorpayOrderId.isBlank()
                || razorpayPaymentId == null || razorpayPaymentId.isBlank()
                || razorpaySignature == null || razorpaySignature.isBlank()) {
            throw new IllegalArgumentException("Missing required payment verification parameters");
        }

        Shop shop = shopAccessValidator.validateBillingAccess(userDetails.getId());
        Payment payment = paymentRepository.findByProviderOrderId(razorpayOrderId)
                .orElseThrow(() -> new IllegalArgumentException("Payment order not found"));

        if (payment.getShop() == null || !payment.getShop().getId().equals(shop.getId())) {
            throw new IllegalArgumentException("Payment does not belong to this shop");
        }

        if (payment.getProviderOrderId() == null || !payment.getProviderOrderId().equals(razorpayOrderId)) {
            throw new IllegalArgumentException("Payment order ID mismatch. Security check failed.");
        }

        if ("COMPLETED".equalsIgnoreCase(payment.getStatus())) {
            return ResponseEntity.ok(Map.of(
                    "status", "SUCCESS",
                    "message", "Payment already verified",
                    "paymentId", payment.getId()
            ));
        }

        if (!"PENDING".equalsIgnoreCase(payment.getStatus())) {
            throw new IllegalStateException("Payment is not in a pending state");
        }

        SubscriptionPlan initiatedPlan = payment.getPlan();
        if (initiatedPlan == null || initiatedPlan.getId() == null) {
            throw new IllegalStateException("Payment is missing associated subscription plan.");
        }

        if (!initiatedPlan.getId().equals(requestedPlanId)) {
            throw new IllegalArgumentException("Payment plan mismatch. Security check failed.");
        }

        if (payment.getAmount() == null || payment.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Payment record has an invalid amount.");
        }

        String expectedCurrency = (payment.getCurrency() != null && !payment.getCurrency().isBlank())
                ? payment.getCurrency()
                : "INR";

        // Signature and authoritative provider order verification against the initiated Payment snapshot
        if (!razorpayService.isConfigured()) {
            if (isAllowedMockEnvironment() && "simulated_test_sig".equals(razorpaySignature)) {
                log.info("[TEST/DEV MOCK] Bypassing Razorpay signature check in non-production environment for orderId={}", razorpayOrderId);
            } else {
                throw new IllegalArgumentException("Razorpay is not configured for production use.");
            }
        } else {
            boolean valid = razorpayService.verifyPaymentSignature(razorpayOrderId, razorpayPaymentId, razorpaySignature);
            if (!valid) {
                log.warn("Subscription payment signature verification failed for user {}", userDetails.getId());
                throw new IllegalArgumentException("Payment verification failed. Invalid signature.");
            }
            // Verify that Razorpay recorded the exact server-initiated payment amount and currency
            // (not a subsequently edited live plan price)
            razorpayService.verifyOrderDetails(razorpayOrderId, payment.getAmount(), expectedCurrency);
        }

        payment = subscriptionService.processSuccessfulPayment(
                userDetails.getId(),
                initiatedPlan,
                razorpayOrderId,
                razorpayPaymentId,
                payment
        );

        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "message", "Subscription payment verified successfully",
                "paymentId", payment.getId(),
                "providerPaymentId", razorpayPaymentId
        ));
    }

}
