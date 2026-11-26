package com.cakeplatform.api.modules.payment;

import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.notification.AdminNotificationService;
import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.order.controller.WebhookController;
import com.cakeplatform.api.modules.payment.controller.CustomerPaymentController;
import com.cakeplatform.api.modules.settings.GlobalSettingsService;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.storefront.CustomerStorefrontService;
import com.cakeplatform.api.modules.storefront.dto.GuestOrderRequest;
import com.cakeplatform.api.modules.subscription.SubscriptionPlanRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Slice1CustomerPaymentContainmentTest {

    private RazorpayService razorpayService;

    @Mock private OrderRepository orderRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private NotificationService notificationService;
    @Mock private AdminNotificationService adminNotificationService;
    @Mock private SubscriptionService subscriptionService;
    @Mock private ShopRepository shopRepository;
    @Mock private SubscriptionPlanRepository subscriptionPlanRepository;
    @Mock private ActivityLoggerService activityLogger;
    @Mock private WebhookEventRepository webhookEventRepository;

    private CustomerPaymentController customerPaymentController;
    private WebhookController webhookController;

    @BeforeEach
    void setUp() {
        razorpayService = spy(new RazorpayService(
                "rzp_test_corpKey",
                "corp_secret_123",
                "whsec_corp_123",
                mock(GlobalSettingsService.class)
        ));

        customerPaymentController = new CustomerPaymentController(
                orderRepository,
                paymentRepository,
                razorpayService,
                notificationService,
                adminNotificationService
        );

        webhookController = new WebhookController(
                orderRepository,
                paymentRepository,
                subscriptionService,
                shopRepository,
                razorpayService,
                notificationService,
                subscriptionPlanRepository,
                adminNotificationService,
                activityLogger,
                webhookEventRepository
        );
    }

    @Test
    @DisplayName("Slice 1: RazorpayService.createCustomerOrder is blocked with IllegalStateException")
    void razorpayService_createCustomerOrder_isBlocked() {
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                razorpayService.createCustomerOrder(new BigDecimal("500.00"), "ORD-1", 10L, "rcpt_1")
        );
        assertTrue(ex.getMessage().contains("Corporate Razorpay credentials cannot be used"));
    }

    @Test
    @DisplayName("Slice 1: CustomerPaymentController.createCustomerPaymentOrder returns 400 ONLINE_PAYMENT_UNAVAILABLE")
    void customerPaymentController_createPaymentOrder_isBlocked() {
        ResponseEntity<Map<String, Object>> response = customerPaymentController.createCustomerPaymentOrder("ORD-123");
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("UNAVAILABLE", response.getBody().get("status"));
        assertEquals("ONLINE_PAYMENT_UNAVAILABLE", response.getBody().get("error"));
        verifyNoInteractions(orderRepository);
        verifyNoInteractions(paymentRepository);
    }

    @Test
    @DisplayName("Slice 1: WebhookController rejects payment.captured attempting to hijack a COD order")
    void webhookController_rejectsCodOrderHijack() throws Exception {
        Shop shop = new Shop();
        shop.setId(10L);
        shop.setBusinessName("Test Bakery");

        Order codOrder = new Order();
        codOrder.setId(1L);
        codOrder.setOrderNumber("ORD-COD-1");
        codOrder.setShop(shop);
        codOrder.setPaymentMethod("COD");
        codOrder.setPaymentStatus("PENDING");
        codOrder.setOrderStatus("NEW");
        codOrder.setTotalAmount(new BigDecimal("500.00"));
        codOrder.setTransactionId(null);

        when(orderRepository.findByOrderNumberWithLock("ORD-COD-1")).thenReturn(Optional.of(codOrder));
        when(webhookEventRepository.existsByEventId("evt_cod_hijack")).thenReturn(false);
        doReturn(true).when(razorpayService).verifyWebhookSignature(anyString(), anyString());

        Map<String, Object> payload = new HashMap<>();
        payload.put("event", "payment.captured");
        Map<String, Object> entity = new HashMap<>();
        entity.put("id", "pay_123");
        entity.put("order_id", "order_123");
        entity.put("amount", 50000L);
        entity.put("currency", "INR");
        entity.put("notes", Map.of("internal_order_number", "ORD-COD-1"));
        payload.put("payload", Map.of("payment", Map.of("entity", entity)));

        String raw = new ObjectMapper().writeValueAsString(payload);
        ResponseEntity<String> res = webhookController.handleRazorpayWebhook("valid_sig", "evt_cod_hijack", raw);

        assertEquals(HttpStatus.BAD_REQUEST, res.getStatusCode());
        assertEquals("PENDING", codOrder.getPaymentStatus());
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Slice 1: WebhookController rejects payment.captured with amount mismatch")
    void webhookController_rejectsAmountMismatch() throws Exception {
        Shop shop = new Shop();
        shop.setId(10L);

        Order pendingOnlineOrder = new Order();
        pendingOnlineOrder.setId(2L);
        pendingOnlineOrder.setOrderNumber("ORD-ONL-1");
        pendingOnlineOrder.setShop(shop);
        pendingOnlineOrder.setPaymentMethod("RAZORPAY");
        pendingOnlineOrder.setPaymentStatus("PENDING");
        pendingOnlineOrder.setOrderStatus("PAYMENT_PENDING");
        pendingOnlineOrder.setTotalAmount(new BigDecimal("1000.00"));
        pendingOnlineOrder.setTransactionId("order_rzp_1");

        when(orderRepository.findByOrderNumberWithLock("ORD-ONL-1")).thenReturn(Optional.of(pendingOnlineOrder));
        when(webhookEventRepository.existsByEventId("evt_amt_mismatch")).thenReturn(false);
        doReturn(true).when(razorpayService).verifyWebhookSignature(anyString(), anyString());

        Map<String, Object> payload = new HashMap<>();
        payload.put("event", "payment.captured");
        Map<String, Object> entity = new HashMap<>();
        entity.put("id", "pay_123");
        entity.put("order_id", "order_rzp_1");
        entity.put("amount", 50000L); // 500 instead of 1000
        entity.put("currency", "INR");
        entity.put("notes", Map.of("internal_order_number", "ORD-ONL-1"));
        payload.put("payload", Map.of("payment", Map.of("entity", entity)));

        String raw = new ObjectMapper().writeValueAsString(payload);
        ResponseEntity<String> res = webhookController.handleRazorpayWebhook("valid_sig", "evt_amt_mismatch", raw);

        assertEquals(HttpStatus.BAD_REQUEST, res.getStatusCode());
        assertEquals("PENDING", pendingOnlineOrder.getPaymentStatus());
        verify(orderRepository, never()).save(any());
    }
}
