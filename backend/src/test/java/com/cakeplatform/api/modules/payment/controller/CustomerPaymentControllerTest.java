package com.cakeplatform.api.modules.payment.controller;

import com.cakeplatform.api.modules.notification.AdminNotificationService;
import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.notification.NotificationType;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class CustomerPaymentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OrderRepository orderRepository;

    @MockBean
    private PaymentRepository paymentRepository;

    @MockBean
    private RazorpayService razorpayService;

    @MockBean
    private NotificationService notificationService;

    @MockBean
    private AdminNotificationService adminNotificationService;

    @MockBean
    private com.cakeplatform.api.modules.shop.CouponRepository couponRepository;

    @MockBean
    private com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService ledgerService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private com.cakeplatform.api.security.JwtService jwtService;

    @Autowired(required = false)
    private com.cakeplatform.api.security.RateLimitingFilter rateLimitingFilter;

    private Shop testShop;
    private User testOwner;
    private Order testOrder;

    @BeforeEach
    void setUp() {
        if (rateLimitingFilter != null) {
            rateLimitingFilter.resetBucketsForTesting();
        }
        testOwner = new User();
        testOwner.setId(100L);
        testOwner.setEmail("baker@test.com");

        testShop = new Shop();
        testShop.setId(10L);
        testShop.setBusinessName("Sweet Delights");
        testShop.setOwner(testOwner);

        testOrder = new Order();
        testOrder.setId(500L);
        testOrder.setOrderNumber("ORD-TEST-1234");
        testOrder.setShop(testShop);
        testOrder.setCustomerName("Jane Doe");
        testOrder.setCustomerEmail("jane@example.com");
        testOrder.setCustomerPhone("9876543210");
        testOrder.setSubtotal(new BigDecimal("1200.00"));
        testOrder.setDeliveryCharge(new BigDecimal("50.00"));
        testOrder.setDiscountAmount(BigDecimal.ZERO);
        testOrder.setTotalAmount(new BigDecimal("1250.00"));
        testOrder.setOrderStatus("NEW");
        testOrder.setPaymentStatus("PENDING");

        when(razorpayService.getKeyId()).thenReturn("rzp_test_mockKey");
        when(razorpayService.isConfigured()).thenReturn(true);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.findByOrderNumberWithLock(anyString())).thenAnswer(inv -> orderRepository.findByOrderNumber(inv.getArgument(0)));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) p.setId(888L);
            return p;
        });
    }

    @Test
    void createCustomerPaymentOrder_BlockedByContainment_ReturnsUnavailable() throws Exception {
        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/create-payment-order")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is("UNAVAILABLE")))
                .andExpect(jsonPath("$.error", is("ONLINE_PAYMENT_UNAVAILABLE")))
                .andExpect(jsonPath("$.orderNumber", is("ORD-TEST-1234")));

        verify(razorpayService, never()).createCustomerOrder(any(), any(), any(), any());
        verify(paymentRepository, never()).save(any(Payment.class));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void createCustomerPaymentOrder_RejectsCancelledOrder() throws Exception {
        testOrder.setOrderStatus("CANCELLED");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/create-payment-order")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void createCustomerPaymentOrder_RejectsAlreadyPaidOrder() throws Exception {
        testOrder.setPaymentStatus("PAID");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/create-payment-order")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void createCustomerPaymentOrder_RejectsNonExistentOrder() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-UNKNOWN")).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/storefront/orders/ORD-UNKNOWN/create-payment-order")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void verifyCustomerPayment_SuccessfulVerificationUpdatesOrderAndPayment() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature("order_rzp_real_9999", "pay_real_7777", "valid_signature_abc"))
                .thenReturn(true);

        Payment pendingPayment = new Payment();
        pendingPayment.setId(888L);
        pendingPayment.setShop(testShop);
        pendingPayment.setAmount(new BigDecimal("1250.00"));
        pendingPayment.setProviderOrderId("order_rzp_real_9999");
        pendingPayment.setStatus("PENDING");
        when(paymentRepository.findByProviderOrderId("order_rzp_real_9999")).thenReturn(Optional.of(pendingPayment));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_signature_abc"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("SUCCESS")))
                .andExpect(jsonPath("$.orderNumber", is("ORD-TEST-1234")))
                .andExpect(jsonPath("$.paymentId", is(888)));

        // Verify Order is updated to PAID + CONFIRMED
        org.junit.jupiter.api.Assertions.assertEquals("PAID", testOrder.getPaymentStatus());
        org.junit.jupiter.api.Assertions.assertEquals("CONFIRMED", testOrder.getOrderStatus());
        org.junit.jupiter.api.Assertions.assertEquals("pay_real_7777", testOrder.getTransactionId());

        // Verify Payment is marked COMPLETED
        org.junit.jupiter.api.Assertions.assertEquals("COMPLETED", pendingPayment.getStatus());
        org.junit.jupiter.api.Assertions.assertEquals("pay_real_7777", pendingPayment.getProviderPaymentId());

        // Verify Owner notification was dispatched
        verify(notificationService, times(1)).createNotification(
                eq(testOwner),
                any(),
                contains("Payment Received"),
                any(),
                any(),
                eq(true)
        );
    }

    @Test
    void verifyCustomerPayment_FailsOnInvalidSignature() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature("order_rzp_real_9999", "pay_real_7777", "invalid_signature"))
                .thenReturn(false);

        Payment pendingPayment = new Payment();
        pendingPayment.setProviderOrderId("order_rzp_real_9999");
        pendingPayment.setStatus("PENDING");
        when(paymentRepository.findByProviderOrderId("order_rzp_real_9999")).thenReturn(Optional.of(pendingPayment));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "invalid_signature"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().is4xxClientError());

        // Verify order does NOT become PAID
        org.junit.jupiter.api.Assertions.assertEquals("PENDING", testOrder.getPaymentStatus());
        org.junit.jupiter.api.Assertions.assertEquals("NEW", testOrder.getOrderStatus());
        // Verify payment is recorded as FAILED
        org.junit.jupiter.api.Assertions.assertEquals("FAILED", pendingPayment.getStatus());
    }

    @Test
    void verifyCustomerPayment_FailsOnMismatchedOrderId() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_DIFFERENT_1111",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().is4xxClientError());

        // Verify order remains PENDING
        org.junit.jupiter.api.Assertions.assertEquals("PENDING", testOrder.getPaymentStatus());
    }

    @Test
    void verifyCustomerPayment_IsIdempotentWhenAlreadyPaid() throws Exception {
        testOrder.setPaymentStatus("PAID");
        testOrder.setOrderStatus("CONFIRMED");
        testOrder.setTransactionId("pay_real_7777");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Payment completedPayment = new Payment();
        completedPayment.setId(888L);
        completedPayment.setStatus("COMPLETED");
        when(paymentRepository.findByProviderPaymentId("pay_real_7777")).thenReturn(Optional.of(completedPayment));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "any_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("SUCCESS")))
                .andExpect(jsonPath("$.message", containsString("already verified")));

        // No duplicate notifications or saves
        verify(notificationService, never()).createNotification(any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void cancelCustomerPayment_SuccessfullyCancelsOrderAndSetsPaymentFailed() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        String checkoutToken = jwtService.generateCheckoutToken("ORD-TEST-1234", "9876543210");

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .header("X-Checkout-Token", checkoutToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Customer closed payment modal"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")))
                .andExpect(jsonPath("$.orderNumber", is("ORD-TEST-1234")));

        assertEquals("CANCELLED", testOrder.getOrderStatus());
        assertEquals("FAILED", testOrder.getPaymentStatus());
        verify(orderRepository).save(testOrder);
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(username = "9876543210", roles = {"CUSTOMER"})
    void cancelCustomerPayment_AuthorizedCustomer_CanCancelOwnOrder() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Customer cancelled own order"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")));

        assertEquals("CANCELLED", testOrder.getOrderStatus());
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(username = "9111111111", roles = {"CUSTOMER"})
    void cancelCustomerPayment_DifferentCustomer_RejectedWithForbidden() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Malicious customer cancellation"))))
                .andExpect(status().isForbidden());

        // Must not modify the order
        assertNotEquals("CANCELLED", testOrder.getOrderStatus());
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(username = "9111111111", roles = {"CUSTOMER"})
    void cancelCustomerPayment_MismatchedPayloadPhone_CannotOverrideAuthenticatedCustomer() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        // Even though payload has phone 9876543210, caller is authenticated as 9111111111
        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "phone", "9876543210",
                                "reason", "Spoofed payload phone"
                        ))))
                .andExpect(status().isForbidden());

        assertNotEquals("CANCELLED", testOrder.getOrderStatus());
    }

    @Test
    void cancelCustomerPayment_UnauthenticatedWithoutValidToken_RejectedWithUnauthorized() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        // Guessing order number + phone without server checkout token must fail
        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "phone", "9876543210",
                                "reason", "Guessed order number and phone"
                        ))))
                .andExpect(status().isUnauthorized());

        assertNotEquals("CANCELLED", testOrder.getOrderStatus());
    }

    @Test
    void cancelCustomerPayment_UnauthenticatedWithValidCheckoutToken_CanCancel() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        String checkoutToken = jwtService.generateCheckoutToken("ORD-TEST-1234", "9876543210");

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "checkoutToken", checkoutToken,
                                "reason", "Guest checkout dismissed modal"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")));

        assertEquals("CANCELLED", testOrder.getOrderStatus());
    }

    @Test
    void cancelCustomerPayment_FailsIfOrderIsAlreadyPaid() throws Exception {
        testOrder.setPaymentStatus("PAID");
        testOrder.setOrderStatus("CONFIRMED");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        String checkoutToken = jwtService.generateCheckoutToken("ORD-TEST-1234", "9876543210");

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .header("X-Checkout-Token", checkoutToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Customer requested cancellation"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void cancelCustomerPayment_IsIdempotentWhenAlreadyCancelled() throws Exception {
        testOrder.setPaymentStatus("FAILED");
        testOrder.setOrderStatus("CANCELLED");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        String checkoutToken = jwtService.generateCheckoutToken("ORD-TEST-1234", "9876543210");

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/cancel-payment")
                        .header("X-Checkout-Token", checkoutToken)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")))
                .andExpect(jsonPath("$.message", containsString("already cancelled")));
    }

    @Test
    void verifyCustomerPayment_OnCancelledOrder_RetainsCancelledStatusAndFlagsReconciliation() throws Exception {
        testOrder.setOrderStatus("CANCELLED");
        testOrder.setPaymentStatus("PENDING");
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature("order_rzp_real_9999", "pay_real_7777", "valid_signature_abc"))
                .thenReturn(true);

        Payment pendingPayment = new Payment();
        pendingPayment.setId(888L);
        pendingPayment.setShop(testShop);
        pendingPayment.setAmount(new BigDecimal("1250.00"));
        pendingPayment.setProviderOrderId("order_rzp_real_9999");
        pendingPayment.setStatus("PENDING");
        when(paymentRepository.findByProviderOrderId("order_rzp_real_9999")).thenReturn(Optional.of(pendingPayment));
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_signature_abc"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("RECONCILIATION_REQUIRED")))
                .andExpect(jsonPath("$.orderNumber", is("ORD-TEST-1234")));

        // MUST retain CANCELLED order status - NEVER automatically CONFIRMED
        assertEquals("CANCELLED", testOrder.getOrderStatus());
        assertEquals("PAID", testOrder.getPaymentStatus());

        // Bakery owner notified of action required
        verify(notificationService, times(1)).createNotification(
                eq(testOwner),
                eq(NotificationType.PAYMENT_SUCCESS),
                contains("Action Required"),
                any(),
                any(),
                eq(true)
        );

        // Platform admin alerted for reconciliation
        verify(adminNotificationService, times(1)).dispatchAdminNotification(
                eq(com.cakeplatform.api.modules.notification.AdminNotificationType.PAYMENT_RECEIVED),
                contains("Payment on Cancelled Order"),
                any(),
                any(),
                any(),
                any(),
                any(),
                any()
        );
    }

    @Test
    void verifyCustomerPayment_RejectsRefundedOrder() throws Exception {
        testOrder.setPaymentStatus("REFUNDED");
        testOrder.setOrderStatus("CANCELLED");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_signature_abc"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void verifyCustomerPayment_CancelledOrder_IdempotentWhenAlreadyPaid() throws Exception {
        testOrder.setPaymentStatus("PAID");
        testOrder.setOrderStatus("CANCELLED");
        testOrder.setTransactionId("pay_real_7777");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Payment completedPayment = new Payment();
        completedPayment.setId(888L);
        completedPayment.setStatus("COMPLETED");
        when(paymentRepository.findByProviderPaymentId("pay_real_7777")).thenReturn(Optional.of(completedPayment));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "any_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("RECONCILIATION_REQUIRED")))
                .andExpect(jsonPath("$.message", containsString("Payment verified on cancelled order")));

        // No duplicate owner notifications
        verify(notificationService, never()).createNotification(any(), any(), any(), any(), any(), anyBoolean());
    }

    // =========================================================================
    // Phase 2.10.3A Focused Security Tests (Scenarios 1-10)
    // =========================================================================

    @Test
    void security1_RazorpayNotConfigured_VerificationRejected() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.isConfigured()).thenReturn(false);

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "any_signature"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Payment gateway is not configured")));

        // MUST assert order is NOT marked PAID or CONFIRMED
        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
        assertEquals("PENDING", testOrder.getPaymentStatus());
        assertEquals("NEW", testOrder.getOrderStatus());
    }

    @Test
    void security2_MissingSignature_Rejected() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", ""
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Missing required payment verification parameters")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
    }

    @Test
    void security5_IncorrectAmount_Rejected() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature(any(), any(), any())).thenReturn(true);

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig",
                "amount", "999.00" // Mismatched amount
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Amount mismatch")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
    }

    @Test
    void security6_IncorrectCurrency_Rejected() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature(any(), any(), any())).thenReturn(true);

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig",
                "currency", "USD" // Unsupported currency
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Unsupported currency")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(username = "9111111111", roles = {"CUSTOMER"})
    void security7_DifferentCustomer_RejectedWithForbidden() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", containsString("You do not have permission")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
    }

    @Test
    void security8_OrderNotInPendingPaymentState_Rejected() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        testOrder.setPaymentStatus("FAILED");
        testOrder.setOrderStatus("CANCELLED");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Order is not in a pending payment state")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
    }

    @Test
    void security8b_OrderAlreadyCompleted_Rejected() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        testOrder.setOrderStatus("COMPLETED");
        testOrder.setPaymentStatus("PENDING");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Cannot verify payment for an already completed or delivered order")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(username = "owner@test.com", roles = {"SHOP_OWNER"})
    void security_ShopOwnerCannotVerifyCustomerPayment_ReturnsForbidden() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", containsString("You do not have permission")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
    }

    @Test
    @org.springframework.security.test.context.support.WithMockUser(username = "admin@cakestore.com", roles = {"ADMIN"})
    void security_AdminCannotVerifyCustomerPaymentWithoutCustomerAuth_ReturnsForbidden() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", containsString("You do not have permission")));

        assertNotEquals("PAID", testOrder.getPaymentStatus());
        assertNotEquals("CONFIRMED", testOrder.getOrderStatus());
    }

    @Test
    void phase2_10_8L1_SuccessfulVerification_InvokesLedgerCollectionWithExpectedIdempotencyKey() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(orderRepository.findByOrderNumberWithLock("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature("order_rzp_real_9999", "pay_real_7777", "valid_sig")).thenReturn(true);

        String checkoutToken = jwtService.generateCheckoutToken("ORD-TEST-1234", "9876543210");

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .header("X-Checkout-Token", checkoutToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("SUCCESS")))
                .andExpect(jsonPath("$.orderNumber", is("ORD-TEST-1234")));

        assertEquals("PAID", testOrder.getPaymentStatus());
        assertEquals("CONFIRMED", testOrder.getOrderStatus());
        verify(ledgerService, times(1)).recordVerifiedGatewayCollection(
                eq(testShop.getId()),
                eq(testOrder.getId()),
                eq(testOrder.getTotalAmount()),
                eq("RAZORPAY"),
                eq("order_rzp_real_9999"),
                eq("pay_real_7777"),
                eq("GATEWAY_VERIFY_pay_real_7777"),
                any(),
                contains("Customer checkout verified")
        );
    }

    @Test
    void phase2_10_8L1_CancelledOrderVerification_InvokesLedgerCollectionWithReconciliationReason() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        testOrder.setOrderStatus("CANCELLED");
        testOrder.setPaymentStatus("PENDING");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(orderRepository.findByOrderNumberWithLock("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature("order_rzp_real_9999", "pay_real_7777", "valid_sig")).thenReturn(true);

        String checkoutToken = jwtService.generateCheckoutToken("ORD-TEST-1234", "9876543210");

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "valid_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .header("X-Checkout-Token", checkoutToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("RECONCILIATION_REQUIRED")));

        assertEquals("PAID", testOrder.getPaymentStatus());
        assertEquals("CANCELLED", testOrder.getOrderStatus()); // slot preserved
        verify(ledgerService, times(1)).recordVerifiedGatewayCollection(
                eq(testShop.getId()),
                eq(testOrder.getId()),
                eq(testOrder.getTotalAmount()),
                eq("RAZORPAY"),
                eq("order_rzp_real_9999"),
                eq("pay_real_7777"),
                eq("GATEWAY_VERIFY_pay_real_7777"),
                any(),
                contains("cancelled order")
        );
    }

    @Test
    void phase2_10_8L1_InvalidSignature_DoesNotInvokeLedgerService() throws Exception {
        testOrder.setTransactionId("order_rzp_real_9999");
        when(orderRepository.findByOrderNumber("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(orderRepository.findByOrderNumberWithLock("ORD-TEST-1234")).thenReturn(Optional.of(testOrder));
        when(razorpayService.verifyPaymentSignature(any(), any(), any())).thenReturn(false);

        String checkoutToken = jwtService.generateCheckoutToken("ORD-TEST-1234", "9876543210");

        Map<String, String> payload = Map.of(
                "razorpayOrderId", "order_rzp_real_9999",
                "razorpayPaymentId", "pay_real_7777",
                "razorpaySignature", "bad_sig"
        );

        mockMvc.perform(post("/api/storefront/orders/ORD-TEST-1234/verify-payment")
                        .header("X-Checkout-Token", checkoutToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest());

        verify(ledgerService, never()).recordVerifiedGatewayCollection(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }
}

