package com.cakeplatform.api.modules.payment.controller;

import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.notification.NotificationType;
import jakarta.validation.Valid;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;

@RestController
@RequestMapping("/api/storefront/orders")
@Slf4j
public class CustomerPaymentController {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final RazorpayService razorpayService;
    private final NotificationService notificationService;
    private final com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService;
    private final com.cakeplatform.api.modules.shop.CouponRepository couponRepository;
    private final OrderPaymentLedgerService ledgerService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.payment.ledger.OrderRefundRequestRepository refundRequestRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository transactionRepository;

    public void setRefundRepositories(
            com.cakeplatform.api.modules.payment.ledger.OrderRefundRequestRepository refundRequestRepository,
            com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository transactionRepository) {
        this.refundRequestRepository = refundRequestRepository;
        this.transactionRepository = transactionRepository;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.notification.EmailService emailService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.notification.SmsService smsService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.audit.ActivityLoggerService activityLogger;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.security.JwtService jwtService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.cakeplatform.api.modules.user.UserRepository userRepository;

    public void setEmailService(com.cakeplatform.api.modules.notification.EmailService emailService) {
        this.emailService = emailService;
    }

    public void setSmsService(com.cakeplatform.api.modules.notification.SmsService smsService) {
        this.smsService = smsService;
    }

    public void setActivityLogger(com.cakeplatform.api.modules.audit.ActivityLoggerService activityLogger) {
        this.activityLogger = activityLogger;
    }

    public void setJwtService(com.cakeplatform.api.security.JwtService jwtService) {
        this.jwtService = jwtService;
    }

    public void setUserRepository(com.cakeplatform.api.modules.user.UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CustomerPaymentController(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            RazorpayService razorpayService,
            NotificationService notificationService,
            com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) com.cakeplatform.api.modules.shop.CouponRepository couponRepository,
            OrderPaymentLedgerService ledgerService) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.razorpayService = razorpayService;
        this.notificationService = notificationService;
        this.adminNotificationService = adminNotificationService;
        this.couponRepository = couponRepository;
        this.ledgerService = ledgerService;
    }

    public CustomerPaymentController(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            RazorpayService razorpayService,
            NotificationService notificationService,
            com.cakeplatform.api.modules.notification.AdminNotificationService adminNotificationService) {
        this(orderRepository, paymentRepository, razorpayService, notificationService, adminNotificationService, null, null);
    }

    /**
     * C1 (CONTAINED - Phase 2.10.8B Slice 1):
     * Corporate Razorpay credentials must NOT be used for new bakery customer-order payments.
     * Returns a structured 400 response indicating online payment is unavailable.
     */
    @PostMapping("/{orderNumber}/create-payment-order")
    public ResponseEntity<Map<String, Object>> createCustomerPaymentOrder(
            @PathVariable String orderNumber) {
        log.warn("Blocked attempt to create corporate Razorpay payment order for customer order {}", orderNumber);
        return ResponseEntity.status(org.springframework.http.HttpStatus.BAD_REQUEST).body(Map.of(
                "status", "UNAVAILABLE",
                "error", "ONLINE_PAYMENT_UNAVAILABLE",
                "orderNumber", orderNumber,
                "message", "Online payment is currently unavailable for bakery orders. Please place your order using Cash on Delivery (COD) or Store Pickup."
        ));
    }

    /**
     * Overload for direct programmatic / testing invocation without explicit HTTP header.
     */
    public ResponseEntity<Map<String, Object>> verifyCustomerPayment(
            String orderNumber,
            Map<String, String> payload) {
        return verifyCustomerPayment(orderNumber, null, payload);
    }

    /**
     * C1: Verify payment signature for customer order and update state idempotently.
     * Wrapped in a transaction boundary with pessimistic row locking to prevent race conditions.
     */
    @Transactional
    @PostMapping("/{orderNumber}/verify-payment")
    public ResponseEntity<Map<String, Object>> verifyCustomerPayment(
            @PathVariable String orderNumber,
            @RequestHeader(value = "X-Checkout-Token", required = false) String checkoutTokenHeader,
            @RequestBody Map<String, String> payload) {
        Order order = orderRepository.findByOrderNumberWithLock(orderNumber)
                .or(() -> orderRepository.findByOrderNumber(orderNumber))
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderNumber));

        // 1. Reject refunded orders immediately
        if ("REFUNDED".equalsIgnoreCase(order.getPaymentStatus())) {
            throw new IllegalStateException("Cannot verify payment for a refunded order");
        }

        // 2. Enforce server-side customer ownership authorization
        validatePaymentVerificationAuthorization(order, checkoutTokenHeader, payload);

        // 3. Reject completed or delivered orders
        if ("COMPLETED".equalsIgnoreCase(order.getOrderStatus()) || "DELIVERED".equalsIgnoreCase(order.getOrderStatus())) {
            throw new IllegalStateException("Cannot verify payment for an already completed or delivered order.");
        }

        // 4. Reject COD orders that were not initiated for online payment
        if ("COD".equalsIgnoreCase(order.getPaymentMethod()) && order.getTransactionId() == null) {
            throw new IllegalStateException("Cannot verify online payment for a Cash on Delivery order.");
        }

        String razorpayOrderId = payload != null ? payload.get("razorpayOrderId") : null;
        String razorpayPaymentId = payload != null ? payload.get("razorpayPaymentId") : null;
        String razorpaySignature = payload != null ? payload.get("razorpaySignature") : null;

        if (razorpayOrderId == null || razorpayOrderId.isBlank()
                || razorpayPaymentId == null || razorpayPaymentId.isBlank()
                || razorpaySignature == null || razorpaySignature.isBlank()) {
            throw new IllegalArgumentException("Missing required payment verification parameters");
        }

        // 5. Verify Razorpay order ID belongs to this local order
        if (order.getTransactionId() == null 
                || (!order.getTransactionId().equals(razorpayOrderId) && !order.getTransactionId().equals(razorpayPaymentId))) {
            log.warn("Razorpay order ID mismatch for order {}. Expected {}, got {}", 
                    orderNumber, order.getTransactionId(), razorpayOrderId);
            throw new IllegalArgumentException("Payment verification failed. Razorpay order ID does not match local order.");
        }

        boolean wasCancelled = "CANCELLED".equalsIgnoreCase(order.getOrderStatus());

        // 6. Idempotency: if already PAID, return success or reconciliation status without duplicate actions
        if ("PAID".equalsIgnoreCase(order.getPaymentStatus())) {
            Payment existingPayment = paymentRepository.findByProviderPaymentId(razorpayPaymentId)
                    .or(() -> paymentRepository.findByProviderOrderId(razorpayOrderId))
                    .orElse(null);
            return ResponseEntity.ok(Map.of(
                    "status", wasCancelled ? "RECONCILIATION_REQUIRED" : "SUCCESS",
                    "message", wasCancelled ? "Payment verified on cancelled order; bakery review required" : "Order already verified and paid",
                    "orderNumber", order.getOrderNumber(),
                    "paymentId", existingPayment != null ? existingPayment.getId() : 0L
            ));
        }

        // 7. Verify order is in a valid pending payment state
        if (!"PENDING".equalsIgnoreCase(order.getPaymentStatus())) {
            throw new IllegalStateException("Order is not in a pending payment state. Current payment status: " + order.getPaymentStatus());
        }

        // 8. Validate payload amount & currency if provided (do not trust frontend-supplied values)
        if (payload != null && payload.containsKey("amount") && payload.get("amount") != null && !payload.get("amount").isBlank()) {
            try {
                BigDecimal payloadAmount = new BigDecimal(payload.get("amount").trim());
                if (payloadAmount.compareTo(order.getTotalAmount()) != 0) {
                    log.warn("Payment verification rejected: Payload amount {} does not match order total {}",
                            payloadAmount, order.getTotalAmount());
                    throw new IllegalArgumentException("Payment verification failed. Amount mismatch.");
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Payment verification failed. Invalid amount format.");
            }
        }
        if (payload != null && payload.containsKey("currency") && payload.get("currency") != null && !payload.get("currency").isBlank()) {
            if (!"INR".equalsIgnoreCase(payload.get("currency").trim())) {
                log.warn("Payment verification rejected: Unsupported currency {}", payload.get("currency"));
                throw new IllegalArgumentException("Payment verification failed. Unsupported currency: " + payload.get("currency"));
            }
        }

        // 9. Fail-closed Razorpay gateway configuration check
        if (!razorpayService.isConfigured()) {
            log.error("Payment verification rejected: Razorpay gateway credentials are not configured.");
            throw new IllegalStateException("Payment verification failed. Payment gateway is not configured.");
        }

        // 10. Verify HMAC-SHA256 signature and authoritative order details via gateway
        boolean valid = razorpayService.verifyPaymentSignature(razorpayOrderId, razorpayPaymentId, razorpaySignature);
        if (!valid) {
            log.warn("Payment verification failed for customer order {}: invalid signature", orderNumber);
            Payment failedPayment = paymentRepository.findByProviderOrderId(razorpayOrderId).orElse(null);
            if (failedPayment != null && "PENDING".equalsIgnoreCase(failedPayment.getStatus())) {
                failedPayment.setStatus("FAILED");
                failedPayment.setFailureReason("Invalid signature");
                paymentRepository.save(failedPayment);
            }
            throw new IllegalArgumentException("Payment verification failed. Invalid signature.");
        }
        // Double check that Razorpay recorded the expected amount and currency
        razorpayService.verifyOrderDetails(razorpayOrderId, order.getTotalAmount(), "INR");

        // Update Order
        order.setPaymentStatus("PAID");
        order.setPaymentMethod("RAZORPAY");
        order.setTransactionId(razorpayPaymentId);
        order.setPaidAt(LocalDateTime.now());
        if (!wasCancelled) {
            if ("NEW".equalsIgnoreCase(order.getOrderStatus()) 
                    || "PENDING".equalsIgnoreCase(order.getOrderStatus()) 
                    || "PAYMENT_PENDING".equalsIgnoreCase(order.getOrderStatus())) {
                order.setOrderStatus("CONFIRMED");
            }
        } else {
            // Retain CANCELLED status! Never automatically change to CONFIRMED.
            log.warn("Payment verified for previously CANCELLED order {}. Retaining CANCELLED status to prevent slot overbooking. Flagged for reconciliation.", order.getOrderNumber());
        }
        orderRepository.save(order);

        // Record / Update Payment idempotently with unique index race protection (legacy compatibility)
        Payment payment = savePaymentRecordIdempotent(order, razorpayPaymentId, razorpayOrderId);

        // Record collection in the immutable retail payment ledger (V60)
        if (ledgerService != null) {
            String idempotencyKey = "GATEWAY_VERIFY_" + razorpayPaymentId;
            ledgerService.recordVerifiedGatewayCollection(
                    order.getShop().getId(),
                    order.getId(),
                    order.getTotalAmount(),
                    "RAZORPAY",
                    razorpayOrderId,
                    razorpayPaymentId,
                    idempotencyKey,
                    java.time.Instant.now(),
                    wasCancelled ? "Verified online payment on cancelled order" : "Customer checkout verified online payment"
            );
        }

        if (!wasCancelled) {
            // Dispatch Notification to Bakery Owner
            if (order.getShop() != null && order.getShop().getOwner() != null && notificationService != null) {
                notificationService.createNotification(
                        order.getShop().getOwner(),
                        NotificationType.NEW_ORDER,
                        "Payment Received (Razorpay)",
                        String.format("Payment of ₹%s for Order %s has been confirmed.", order.getTotalAmount(), order.getOrderNumber()),
                        order.getId().toString(),
                        true
                );
            }
            if (activityLogger != null && order.getShop() != null) {
                activityLogger.logActivity(null, order.getShop().getId(), "PAYMENT_VERIFIED_CLIENT", "ORDER", order.getId(), "Tx: " + razorpayPaymentId);
            }
            return ResponseEntity.ok(Map.of(
                    "status", "SUCCESS",
                    "message", "Payment verified and order confirmed",
                    "orderNumber", order.getOrderNumber(),
                    "paymentId", payment.getId() != null ? payment.getId() : 0L
            ));
        } else {
            // Cancelled order payment: Notify owner, admin, customer, and log activity
            handlePaymentOnCancelledOrder(order, razorpayPaymentId);
            return ResponseEntity.ok(Map.of(
                    "status", "RECONCILIATION_REQUIRED",
                    "message", "Payment verified for cancelled order. Delivery slot was not preserved; bakery review required.",
                    "orderNumber", order.getOrderNumber(),
                    "paymentId", payment.getId() != null ? payment.getId() : 0L
            ));
        }
    }

    /**
     * Cancel an uncompleted customer payment checkout and mark order as cancelled.
     * Prevents abandoned or customer-cancelled checkouts from showing up as pending orders.
     */
    @PostMapping("/{orderNumber}/cancel-payment")
    @Transactional
    public ResponseEntity<Map<String, Object>> cancelCustomerPayment(
            @PathVariable String orderNumber,
            @RequestHeader(value = "X-Checkout-Token", required = false) String checkoutTokenHeader,
            @RequestBody(required = false) Map<String, String> payload) {
        Order order = orderRepository.findByOrderNumberWithLock(orderNumber)
                .or(() -> orderRepository.findByOrderNumber(orderNumber))
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderNumber));

        // Enforce server-side ownership authorization
        validateCancellationAuthorization(order, checkoutTokenHeader, payload);

        if ("PAID".equalsIgnoreCase(order.getPaymentStatus())) {
            throw new IllegalStateException("Cannot cancel payment for an already paid order");
        }

        // Idempotency: if already cancelled, return success immediately
        if ("CANCELLED".equalsIgnoreCase(order.getOrderStatus()) && "FAILED".equalsIgnoreCase(order.getPaymentStatus())) {
            return ResponseEntity.ok(Map.of(
                    "status", "CANCELLED",
                    "message", "Payment already cancelled",
                    "orderNumber", order.getOrderNumber()
            ));
        }

        String reason = (payload != null && payload.get("reason") != null && !payload.get("reason").isBlank())
                ? payload.get("reason")
                : "Payment cancelled by customer during checkout";

        order.setOrderStatus("CANCELLED");
        order.setPaymentStatus("FAILED");
        orderRepository.save(order);

        // Update payment record if present
        if (order.getTransactionId() != null) {
            Payment payment = paymentRepository.findByProviderOrderId(order.getTransactionId()).orElse(null);
            if (payment != null && !"COMPLETED".equalsIgnoreCase(payment.getStatus())) {
                payment.setStatus("FAILED");
                payment.setFailureReason(reason);
                paymentRepository.save(payment);
            }
        }

        // Restore coupon usage if a coupon was used
        if (order.getCouponCode() != null && !order.getCouponCode().isBlank() && order.getShop() != null && couponRepository != null) {
            try {
                couponRepository.findByShopIdAndCodeIgnoreCase(order.getShop().getId(), order.getCouponCode())
                        .ifPresent(c -> couponRepository.decrementUsedCount(c.getId()));
            } catch (Exception e) {
                log.warn("Failed to decrement coupon usage on payment cancellation for order {}: {}", orderNumber, e.getMessage());
            }
        }

        log.info("Payment cancelled for customer order {}: {}", orderNumber, reason);

        return ResponseEntity.ok(Map.of(
                "status", "CANCELLED",
                "message", "Payment process was cancelled. Order has not been placed.",
                "orderNumber", order.getOrderNumber()
        ));
    }

    private void validatePaymentVerificationAuthorization(Order order, String checkoutTokenHeader, Map<String, String> payload) {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();

        boolean isAuthenticated = auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal());

        if (isAuthenticated) {
            // Principle of Least Privilege: Storefront customer payment verification is strictly for
            // the customer who placed the order. Admin or Shop Owner roles do not participate in
            // client-side checkout verification and cannot verify another customer's order.
            String callerPhone = null;
            if (auth.getPrincipal() instanceof com.cakeplatform.api.security.CustomUserDetails cud && cud.getUser() != null) {
                callerPhone = cud.getUser().getMobile();
            }
            if ((callerPhone == null || callerPhone.isBlank()) && userRepository != null) {
                String identifier = auth.getName();
                com.cakeplatform.api.modules.user.User user = userRepository.findByEmailIgnoreCase(identifier)
                        .orElseGet(() -> userRepository.findByMobile(identifier).orElse(null));
                if (user != null) {
                    callerPhone = user.getMobile();
                }
            }
            if (callerPhone == null || callerPhone.isBlank()) {
                callerPhone = auth.getName();
            }

            String normalizedCallerPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(callerPhone);
            String normalizedOrderPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(order.getCustomerPhone());

            if (normalizedCallerPhone == null || !normalizedCallerPhone.equals(normalizedOrderPhone)) {
                // Request phone in payload must NOT override authenticated identity
                throw new org.springframework.security.access.AccessDeniedException("Unauthorized: You do not have permission to verify payment for this order");
            }
            // Customer phone matches authenticated identity
            return;
        }

        // Unauthenticated guest checkout: require trustworthy server-validated checkout session
        String token = checkoutTokenHeader;
        if ((token == null || token.isBlank()) && payload != null) {
            token = payload.get("checkoutToken");
        }

        // 1. Validate signed server checkout session token
        if (token != null && !token.isBlank() && jwtService != null) {
            boolean valid = jwtService.validateCheckoutToken(token, order.getOrderNumber(), order.getCustomerPhone());
            if (valid) {
                return;
            }
        }

        // 2. Validate server-generated payment transaction ID (razorpayOrderId or razorpayPaymentId)
        String candidateOrderId = (payload != null) ? payload.get("razorpayOrderId") : null;
        String candidatePaymentId = (payload != null) ? payload.get("razorpayPaymentId") : null;
        if (candidateOrderId == null || candidateOrderId.isBlank()) {
            candidateOrderId = token;
        }

        boolean matchesTx = order.getTransactionId() != null &&
                (order.getTransactionId().equals(candidateOrderId) || order.getTransactionId().equals(candidatePaymentId));

        if (matchesTx) {
            // Verify caller provided matching customer phone if phone field was provided
            String reqPhone = (payload != null) ? payload.get("phone") : null;
            if (reqPhone != null && !reqPhone.isBlank()) {
                String normReqPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(reqPhone);
                String normOrderPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(order.getCustomerPhone());
                if (normReqPhone != null && normReqPhone.equals(normOrderPhone)) {
                    return;
                }
            } else {
                return;
            }
        }

        // If neither authenticated nor presenting a valid server-validated checkout session token:
        throw new org.springframework.security.access.AccessDeniedException("Unauthorized: Valid checkout session token or customer authentication required to verify payment");
    }

    private void validateCancellationAuthorization(Order order, String checkoutTokenHeader, Map<String, String> payload) {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();

        boolean isAuthenticated = auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal());

        if (isAuthenticated) {
            // Check if caller is platform admin
            boolean isAdmin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
            if (isAdmin) {
                return;
            }

            // Check if caller is the shop owner of this shop
            boolean isShopOwner = auth.getAuthorities().stream().anyMatch(a -> "ROLE_SHOP_OWNER".equals(a.getAuthority()));
            if (isShopOwner && order.getShop() != null && order.getShop().getOwner() != null) {
                String ownerEmail = order.getShop().getOwner().getEmail();
                if (ownerEmail != null && ownerEmail.equalsIgnoreCase(auth.getName())) {
                    return;
                }
            }

            // Authenticated Customer: Resolve phone strictly server-side from security context
            String callerPhone = null;
            if (auth.getPrincipal() instanceof com.cakeplatform.api.security.CustomUserDetails cud && cud.getUser() != null) {
                callerPhone = cud.getUser().getMobile();
            }
            if ((callerPhone == null || callerPhone.isBlank()) && userRepository != null) {
                String identifier = auth.getName();
                com.cakeplatform.api.modules.user.User user = userRepository.findByEmailIgnoreCase(identifier)
                        .orElseGet(() -> userRepository.findByMobile(identifier).orElse(null));
                if (user != null) {
                    callerPhone = user.getMobile();
                }
            }
            if (callerPhone == null || callerPhone.isBlank()) {
                callerPhone = auth.getName();
            }

            String normalizedCallerPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(callerPhone);
            String normalizedOrderPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(order.getCustomerPhone());

            if (normalizedCallerPhone == null || !normalizedCallerPhone.equals(normalizedOrderPhone)) {
                // Request phone in payload must NOT override authenticated identity
                throw new org.springframework.security.access.AccessDeniedException("Unauthorized: You do not have permission to cancel this order");
            }
            // Customer phone matches authenticated identity
            return;
        }

        // Unauthenticated guest checkout: require trustworthy server-validated checkout session
        String token = checkoutTokenHeader;
        if ((token == null || token.isBlank()) && payload != null) {
            token = payload.get("checkoutToken");
        }

        // 1. Validate signed server checkout session token
        if (token != null && !token.isBlank() && jwtService != null) {
            boolean valid = jwtService.validateCheckoutToken(token, order.getOrderNumber(), order.getCustomerPhone());
            if (valid) {
                return;
            }
        }

        // 2. Validate server-generated payment transaction ID (razorpayOrderId or razorpayPaymentId)
        String candidateOrderId = (payload != null) ? payload.get("razorpayOrderId") : null;
        String candidatePaymentId = (payload != null) ? payload.get("razorpayPaymentId") : null;
        if (candidateOrderId == null || candidateOrderId.isBlank()) {
            candidateOrderId = token;
        }

        boolean matchesTx = order.getTransactionId() != null &&
                (order.getTransactionId().equals(candidateOrderId) || order.getTransactionId().equals(candidatePaymentId));

        if (matchesTx) {
            // Verify caller provided matching customer phone if phone field was provided
            String reqPhone = (payload != null) ? payload.get("phone") : null;
            if (reqPhone != null && !reqPhone.isBlank()) {
                String normReqPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(reqPhone);
                String normOrderPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(order.getCustomerPhone());
                if (normReqPhone != null && normReqPhone.equals(normOrderPhone)) {
                    return;
                }
            } else {
                return;
            }
        }

        // If neither authenticated nor presenting a valid server-validated checkout session token:
        // Do not rely solely on a caller-supplied phone number plus order number.
        throw new org.springframework.security.access.AccessDeniedException("Unauthorized: Valid checkout session token or customer authentication required to cancel payment");
    }

    private Payment savePaymentRecordIdempotent(Order order, String transactionId, String razorpayOrderId) {
        Payment payment = paymentRepository.findByProviderPaymentId(transactionId)
                .or(() -> paymentRepository.findByProviderOrderId(razorpayOrderId))
                .orElseGet(Payment::new);
        payment.setShop(order.getShop());
        payment.setAmount(order.getTotalAmount());
        payment.setCurrency("INR");
        payment.setProvider("RAZORPAY");
        payment.setProviderOrderId(razorpayOrderId);
        payment.setProviderPaymentId(transactionId);
        payment.setStatus("COMPLETED");
        payment.setPaidAt(LocalDateTime.now());
        payment.setFailureReason("ORDER:" + order.getOrderNumber());
        try {
            Payment saved = paymentRepository.save(payment);
            return saved != null ? saved : payment;
        } catch (DataIntegrityViolationException ex) {
            log.info("Concurrent payment insert detected for txId {}. Retrieving existing record.", transactionId);
            return paymentRepository.findByProviderPaymentId(transactionId)
                    .orElse(payment);
        }
    }

    private void handlePaymentOnCancelledOrder(Order order, String transactionId) {
        // 1. Owner action-required alert
        if (order.getShop() != null && order.getShop().getOwner() != null && notificationService != null) {
            notificationService.createNotification(
                    order.getShop().getOwner(),
                    NotificationType.PAYMENT_SUCCESS,
                    "Action Required: Payment Received on Cancelled Order",
                    String.format("Payment of ₹%s received for cancelled Order %s (Tx: %s). Delivery slot was not preserved. Please review order in your dashboard to fulfill or refund.",
                            order.getTotalAmount(), order.getOrderNumber(), transactionId),
                    order.getId().toString(),
                    true
            );
        }

        // 2. Admin action-required alert
        if (adminNotificationService != null) {
            try {
                adminNotificationService.dispatchAdminNotification(
                        com.cakeplatform.api.modules.notification.AdminNotificationType.PAYMENT_RECEIVED,
                        "Payment on Cancelled Order",
                        String.format("Payment of ₹%s received for CANCELLED order %s (Shop: %s, Tx: %s). Requires reconciliation or refund.",
                                order.getTotalAmount(), order.getOrderNumber(),
                                order.getShop() != null ? order.getShop().getBusinessName() : "N/A",
                                transactionId),
                        com.cakeplatform.api.modules.notification.AdminNotificationPriority.HIGH,
                        com.cakeplatform.api.modules.notification.AdminNotificationCategory.PAYMENTS,
                        "RECON_ORD_" + order.getOrderNumber(),
                        "ORDER",
                        "/admin/orders"
                );
            } catch (Exception ignored) {}
        }

        // 3. Customer notification (email and SMS): Inform that payment was received for cancelled order and is in review. DO NOT claim refund.
        notifyCustomerPaymentOnCancelledOrder(order, transactionId);

        // 4. Activity log
        if (activityLogger != null) {
            activityLogger.logActivity(null, order.getShop() != null ? order.getShop().getId() : null,
                    "PAYMENT_VERIFIED_CANCELLED_ORDER", "ORDER", order.getId(),
                    "Tx: " + transactionId + " - Payment recorded on cancelled order; flagged for reconciliation");
        }
    }

    private void notifyCustomerPaymentOnCancelledOrder(Order order, String transactionId) {
        try {
            String shopName = (order.getShop() != null && order.getShop().getBusinessName() != null)
                    ? order.getShop().getBusinessName()
                    : "CakeStore Bakery";
            String customerName = order.getCustomerName() != null ? order.getCustomerName() : "Customer";
            String subject = String.format("Payment Received for Cancelled Order #%s - Review in Progress", order.getOrderNumber());
            String body = String.format(
                    "Hello %s,\n\n" +
                    "We have received your payment of ₹%s (Transaction ID: %s) for order #%s at %s.\n\n" +
                    "Please note: Your checkout session had previously been cancelled, so this order is currently under review by the bakery. " +
                    "The bakery will review whether fulfillment is possible or if a refund will be processed.\n\n" +
                    "For assistance or inquiries, please contact %s directly.\n\n" +
                    "Thank you for your patience!",
                    customerName, order.getTotalAmount(), transactionId, order.getOrderNumber(), shopName, shopName
            );

            if (emailService != null && order.getCustomerEmail() != null && !order.getCustomerEmail().isBlank()) {
                emailService.sendEmail(order.getCustomerEmail(), subject, body);
            }

            if (smsService != null && order.getCustomerPhone() != null && !order.getCustomerPhone().isBlank()) {
                String smsBody = String.format("Payment of ₹%s received for cancelled order #%s at %s. The bakery is reviewing fulfillment or refund options.",
                        order.getTotalAmount(), order.getOrderNumber(), shopName);
                smsService.sendSms(order.getCustomerPhone(), smsBody);
            }
        } catch (Exception e) {
            log.warn("Non-blocking notification error for cancelled order {}: {}", order.getOrderNumber(), e.getMessage());
        }
    }

    /**
     * Enforces authenticated customer session and ownership verification for customer refund endpoints.
     * Rejects unauthenticated callers before order lookup to prevent order enumeration, and returns
     * a uniform AccessDeniedException for both missing and non-owned orders.
     */
    private Order requireAuthenticatedCustomerOrder(String orderNumber) {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean isAuthenticated = auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal());

        if (!isAuthenticated) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Customer authentication required. Please verify your mobile number via OTP.");
        }

        Order order = orderRepository.findByOrderNumber(orderNumber)
                .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException(
                        "Order not found or access denied"));

        String callerPhone = null;
        String callerEmail = null;
        if (auth.getPrincipal() instanceof com.cakeplatform.api.security.CustomUserDetails cud && cud.getUser() != null) {
            callerPhone = cud.getUser().getMobile();
            callerEmail = cud.getUser().getEmail();
        }
        if ((callerPhone == null || callerPhone.isBlank()) && userRepository != null) {
            String identifier = auth.getName();
            if (identifier != null && !identifier.isBlank()) {
                com.cakeplatform.api.modules.user.User user = userRepository.findByEmailIgnoreCase(identifier)
                        .orElseGet(() -> userRepository.findByMobile(identifier).orElse(null));
                if (user != null) {
                    callerPhone = user.getMobile();
                    callerEmail = user.getEmail();
                }
            }
        }

        String normCallerPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(callerPhone);
        String normOrderPhone = com.cakeplatform.api.modules.auth.service.AuthService.normalizeIndianMobile(order.getCustomerPhone());

        boolean verified = false;
        if (normCallerPhone != null && normCallerPhone.equals(normOrderPhone)) {
            verified = true;
        } else if (callerEmail != null && !callerEmail.isBlank()
                && order.getCustomerEmail() != null
                && callerEmail.trim().equalsIgnoreCase(order.getCustomerEmail().trim())) {
            verified = true;
        }

        if (!verified) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Order not found or access denied");
        }

        return order;
    }

    /**
     * Customer Storefront: Submit a refund request for an order.
     * Requires authenticated customer identity matching order phone or email.
     */
    @PostMapping("/{orderNumber}/refund-request")
    public ResponseEntity<com.cakeplatform.api.modules.payment.dto.CustomerRefundStatusDTO> requestRefund(
            @PathVariable String orderNumber,
            @Valid @RequestBody com.cakeplatform.api.modules.payment.dto.CustomerRefundRequestDTO request) {

        Order order = requireAuthenticatedCustomerOrder(orderNumber);

        if (transactionRepository == null || refundRequestRepository == null || ledgerService == null) {
            throw new IllegalStateException("Refund service temporarily unavailable");
        }

        // Locate eligible original collection without blindly picking the last collection
        List<com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction> collections =
                transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(order.getId(), order.getShop().getId())
                        .stream()
                        .filter(tx -> "COLLECTION".equals(tx.getEntryType()))
                        .collect(java.util.stream.Collectors.toList());

        if (collections.isEmpty()) {
            throw new IllegalStateException("Order has no verified collections eligible for refund");
        }

        BigDecimal totalAvailable = BigDecimal.ZERO;
        List<com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction> eligibleSingleCollections = new java.util.ArrayList<>();
        for (com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction tx : collections) {
            BigDecimal avail = ledgerService.computeAvailableCollectionCapacity(tx);
            if (avail != null && avail.compareTo(BigDecimal.ZERO) > 0) {
                totalAvailable = totalAvailable.add(avail);
                if (avail.compareTo(request.getAmount()) >= 0) {
                    eligibleSingleCollections.add(tx);
                }
            }
        }

        if (request.getAmount().compareTo(totalAvailable) > 0) {
            throw new IllegalArgumentException(String.format(
                    "Requested refund ₹%s exceeds available refundable capacity ₹%s",
                    request.getAmount(), totalAvailable));
        }

        if (eligibleSingleCollections.size() != 1) {
            throw new IllegalArgumentException(
                    "Order has multiple payment collections; please contact the bakery to process or split this refund across collections.");
        }

        com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction origCollection = eligibleSingleCollections.get(0);
        String idempotencyKey = request.getIdempotencyKey();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            idempotencyKey = "CUST_REFUND_" + UUID.randomUUID().toString();
        }

        String method = "ONLINE_GATEWAY".equals(origCollection.getPaymentMethod()) ? "GATEWAY_REFUND" : origCollection.getPaymentMethod();

        ledgerService.createRefundRequest(
                order.getShop().getId(),
                order.getId(),
                origCollection.getId(),
                request.getAmount(),
                method,
                request.getReason(),
                idempotencyKey,
                null,
                false // Customer request requires owner approval
        );

        return getRefundStatus(orderNumber, null, null);
    }

    /**
     * Customer Storefront: Query refund status and eligibility for an order.
     * Requires authenticated customer identity matching order phone or email.
     */
    @GetMapping("/{orderNumber}/refund-status")
    public ResponseEntity<com.cakeplatform.api.modules.payment.dto.CustomerRefundStatusDTO> getRefundStatus(
            @PathVariable String orderNumber,
            @RequestParam(required = false) String customerPhone,
            @RequestParam(required = false) String customerEmail) {

        Order order = requireAuthenticatedCustomerOrder(orderNumber);

        var summary = ledgerService.computeSummaryInternal(order);
        List<com.cakeplatform.api.modules.payment.ledger.OrderRefundRequest> requests = refundRequestRepository != null
                ? refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(order.getId(), order.getShop().getId())
                : List.of();

        List<com.cakeplatform.api.modules.payment.dto.CustomerRefundStatusDTO.CustomerRefundItemDTO> items = requests.stream()
                .map(r -> com.cakeplatform.api.modules.payment.dto.CustomerRefundStatusDTO.CustomerRefundItemDTO.builder()
                        .refundRef(r.getRefundRef())
                        .requestedAmount(r.getRequestedAmount())
                        .status(r.getStatus())
                        .reason(r.getReason())
                        .rejectionReason("REJECTED".equalsIgnoreCase(r.getStatus()) ? r.getRejectionReason() : null)
                        .refundMethod(r.getRefundMethod())
                        .createdAt(r.getCreatedAt())
                        .updatedAt(r.getUpdatedAt())
                        .build())
                .collect(java.util.stream.Collectors.toList());

        BigDecimal refundableCapacity = summary.getSettledCollections()
                .subtract(summary.getSettledRefunds())
                .subtract(summary.getPendingRefundExecution())
                .max(BigDecimal.ZERO);

        var dto = com.cakeplatform.api.modules.payment.dto.CustomerRefundStatusDTO.builder()
                .orderNumber(order.getOrderNumber())
                .orderStatus(order.getOrderStatus())
                .financialStatus(summary.getFinancialStatus())
                .totalOrderAmount(order.getTotalAmount())
                .settledCollections(summary.getSettledCollections())
                .settledRefunds(summary.getSettledRefunds())
                .refundableCapacity(refundableCapacity)
                .refundRequests(items)
                .build();

        return ResponseEntity.ok(dto);
    }
}

