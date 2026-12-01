package com.cakeplatform.api.modules.order.controller;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.WebhookEventRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.subscription.SubscriptionService;
import com.cakeplatform.api.modules.notification.NotificationService;
import com.cakeplatform.api.modules.notification.NotificationType;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.security.CustomUserDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(SpringExtension.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class WebhookControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private WebhookEventRepository webhookEventRepository;

    @Autowired
    private com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository transactionRepository;

    @Autowired
    private com.cakeplatform.api.modules.payment.ledger.OrderPaymentReconciliationRepository reconciliationRepository;

    @MockBean
    private RazorpayService razorpayService; // mock signature verification & secret handling

    @MockBean
    private SubscriptionService subscriptionService; // stub to avoid side effects

    @MockBean
    private NotificationService notificationService; // stub

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private UserRepository userRepository;

    @MockBean
    private ActivityLoggerService activityLogger;

    private String eventId;
    private String orderNumber;
    private String razorpayOrderId;
    private String transactionId;
    private Shop testShop;

    @BeforeEach
    public void setUp() {
        long timestamp = System.currentTimeMillis();
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        eventId = "evt_" + timestamp + "_" + suffix;
        orderNumber = "ORD-" + timestamp + "-" + suffix;
        razorpayOrderId = "order_" + timestamp + "_" + suffix;
        transactionId = "pay_" + timestamp + "_" + suffix;

        // Ensure razorpay service behaves as if secret is configured and signature is valid.
        Mockito.when(razorpayService.getWebhookSecret()).thenReturn("test_secret");
        Mockito.when(razorpayService.verifyWebhookSignature(Mockito.anyString(), Mockito.anyString()))
                .thenReturn(true);

        User owner = new User();
        owner.setEmail("owner" + suffix + "@test.com");
        owner.setRole(UserRole.SHOP_OWNER);
        owner.setMobile("9" + suffix.replaceAll("[^0-9]", "1").substring(0, 8) + "0");
        owner.setFullName("First Last");
        owner.setPasswordHash("pass");
        owner = userRepository.saveAndFlush(owner);

        Shop shop = new Shop();
        shop.setBusinessName("Test Shop " + suffix);
        shop.setOwner(owner);
        shop.setPhone("1234567890");
        shop.setAddressLine1("Address");
        shop.setCity("City");
        shop.setState("State");
        shop.setPincode("123456");
        testShop = shopRepository.saveAndFlush(shop);
    }

    private String buildPayload(String event) {
        return buildCustomPayload(event, transactionId, razorpayOrderId, 105000L, "INR", orderNumber);
    }

    private String buildCustomPayload(String event, String txId, String rzpOrderId, Long amountPaise, String currency, String ordNum) {
        Map<String, Object> entity = new HashMap<>();
        entity.put("id", txId);
        entity.put("order_id", rzpOrderId);
        entity.put("amount", amountPaise);
        entity.put("currency", currency);
        Map<String, Object> notes = new HashMap<>();
        if (ordNum != null) {
            notes.put("internal_order_number", ordNum);
        }
        entity.put("notes", notes);
        Map<String, Object> payment = new HashMap<>();
        payment.put("entity", entity);
        Map<String, Object> payload = new HashMap<>();
        payload.put("event", event);
        Map<String, Object> payloadWrapper = new HashMap<>();
        payloadWrapper.put("payment", payment);
        payload.put("payload", payloadWrapper);
        try {
            return new ObjectMapper().writeValueAsString(payload);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void testValidSignatureFirstDeliveryProcessesOrder() throws Exception {
        // Arrange: persist an order that matches the internal_order_number.
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);

        String payload = buildPayload("payment.captured");

        // Act & Assert
        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("order confirmed")));

        // Verify DB state
        Order updated = orderRepository.findByOrderNumber(orderNumber).orElseThrow();
        org.assertj.core.api.Assertions.assertThat(updated.getPaymentStatus()).isEqualTo("PAID");
        org.assertj.core.api.Assertions.assertThat(updated.getOrderStatus()).isEqualTo("CONFIRMED");
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isPresent();
        org.assertj.core.api.Assertions.assertThat(webhookEventRepository.existsByEventId(eventId)).isTrue();

        // Verify modern retail payment ledger collection and reconciliation
        var ledgerTx = transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION");
        org.assertj.core.api.Assertions.assertThat(ledgerTx).isPresent();
        org.assertj.core.api.Assertions.assertThat(ledgerTx.get().getAmount()).isEqualByComparingTo(new BigDecimal("1050"));
        org.assertj.core.api.Assertions.assertThat(ledgerTx.get().getOrder().getId()).isEqualTo(updated.getId());
        org.assertj.core.api.Assertions.assertThat(ledgerTx.get().getShop().getId()).isEqualTo(updated.getShop().getId());
        org.assertj.core.api.Assertions.assertThat(ledgerTx.get().getProvenance()).isEqualTo("VERIFIED_GATEWAY");
        org.assertj.core.api.Assertions.assertThat(ledgerTx.get().getIdempotencyKey()).isEqualTo("GATEWAY_VERIFY_" + transactionId);
        org.assertj.core.api.Assertions.assertThat(updated.getFinancialStatus()).isEqualTo("SETTLED");
    }

    @Test
    public void testInvalidSignatureNoDatabaseChanges() throws Exception {
        Mockito.when(razorpayService.verifyWebhookSignature(Mockito.anyString(), Mockito.anyString()))
                .thenReturn(false);
        String payload = buildPayload("payment.captured");
        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "invalid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Invalid webhook signature")));

        // Ensure nothing was persisted for this webhook delivery
        org.assertj.core.api.Assertions.assertThat(orderRepository.findByOrderNumber(orderNumber)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(webhookEventRepository.existsByEventId(eventId)).isFalse();
        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
        ).isEmpty();
    }

    @Test
    public void testDuplicateDeliveryIsIdempotent() throws Exception {
        // First successful delivery
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);
        String payload = buildPayload("payment.captured");
        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk());

        // Second duplicate delivery
        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("duplicate")));

        // Verify only one payment record exists for this payment ID
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isPresent();
        org.assertj.core.api.Assertions.assertThat(
                paymentRepository.findAll().stream().filter(p -> transactionId.equals(p.getProviderPaymentId())).count()
        ).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
        ).isPresent();
        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findAll().stream().filter(t -> transactionId.equals(t.getGatewayPaymentId())).count()
        ).isEqualTo(1);
    }

    @Test
    public void testProcessingFailureRollsBackAllChanges() throws Exception {
        // Simulate a failure after the webhook event is saved by forcing orderRepository.save to throw.
        Mockito.doThrow(new RuntimeException("forced failure"))
                .when(activityLogger).logActivity(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());

        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);
        String payload = buildPayload("payment.captured");

        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isInternalServerError());

        // Verify that the order update, payment, ledger transaction, and webhook event rolled back.
        Order savedOrder = orderRepository.findByOrderNumber(orderNumber).orElseThrow();
        org.assertj.core.api.Assertions.assertThat(savedOrder.getPaymentStatus()).isEqualTo("PENDING");
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
        ).isEmpty();
        org.assertj.core.api.Assertions.assertThat(webhookEventRepository.existsByEventId(eventId)).isFalse();
    }

    @Test
    public void testPaymentOnCancelledOrderPreservesCancelledStatusAndRecordsDiscrepancy() throws Exception {
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("CANCELLED");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);

        String payload = buildPayload("payment.captured");

        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("reconciliation")));

        Order updated = orderRepository.findByOrderNumber(orderNumber).orElseThrow();
        org.assertj.core.api.Assertions.assertThat(updated.getOrderStatus()).isEqualTo("CANCELLED");
        org.assertj.core.api.Assertions.assertThat(updated.getPaymentStatus()).isEqualTo("PAID");
        org.assertj.core.api.Assertions.assertThat(updated.getFinancialStatus()).isEqualTo("RECONCILIATION_REQUIRED");

        var ledgerTx = transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION");
        org.assertj.core.api.Assertions.assertThat(ledgerTx).isPresent();
        org.assertj.core.api.Assertions.assertThat(ledgerTx.get().getProvenance()).isEqualTo("VERIFIED_GATEWAY");

        var rec = reconciliationRepository.findByTransactionId(ledgerTx.get().getId());
        org.assertj.core.api.Assertions.assertThat(rec).isPresent();
        org.assertj.core.api.Assertions.assertThat(rec.get().getStatus()).isEqualTo("DISCREPANCY");
    }

    @Test
    public void testOrderAlreadyPaidByCustomerVerificationReplaysIdempotentlyInLedger() throws Exception {
        // Arrange: order is already marked PAID
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PAID");
        order.setOrderStatus("CONFIRMED");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setTransactionId(transactionId);
        order.setShop(testShop);
        order = orderRepository.save(order);

        // Pre-existing ledger entry (simulating customer checkout verification completed first)
        com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction preTx = new com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction();
        preTx.setTransactionRef("TXN-PRE-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 5));
        preTx.setOrder(order);
        preTx.setShop(order.getShop());
        preTx.setAmount(new BigDecimal("1050.00"));
        preTx.setCurrency("INR");
        preTx.setEntryType("COLLECTION");
        preTx.setPaymentMethod("ONLINE_GATEWAY");
        preTx.setGatewayProvider("RAZORPAY");
        preTx.setGatewayOrderId(razorpayOrderId);
        preTx.setGatewayPaymentId(transactionId);
        preTx.setIdempotencyKey("GATEWAY_VERIFY_" + transactionId);
        preTx.setProvenance("VERIFIED_GATEWAY");
        preTx.setEffectiveAt(java.time.Instant.now());
        transactionRepository.saveAndFlush(preTx);

        String payload = buildPayload("payment.captured");

        // Act
        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("order already paid")));

        // Assert exactly one collection remains in the ledger for this payment ID
        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findAll().stream().filter(t -> transactionId.equals(t.getGatewayPaymentId())).count()
        ).isEqualTo(1);
    }

    @Test
    public void testAmountMismatchRejectsAndDoesNotRecordInLedger() throws Exception {
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);

        // 500.00 INR (50000 paise) instead of 1050.00 INR (105000 paise)
        String payload = buildCustomPayload("payment.captured", transactionId, razorpayOrderId, 50000L, "INR", orderNumber);

        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Amount mismatch")));

        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
        ).isEmpty();
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isEmpty();
        Order unaffected = orderRepository.findByOrderNumber(orderNumber).orElseThrow();
        org.assertj.core.api.Assertions.assertThat(unaffected.getPaymentStatus()).isEqualTo("PENDING");
    }

    @Test
    public void testCurrencyMismatchRejectsAndDoesNotRecordInLedger() throws Exception {
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);

        String payload = buildCustomPayload("payment.captured", transactionId, razorpayOrderId, 105000L, "USD", orderNumber);

        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Currency mismatch")));

        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
        ).isEmpty();
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isEmpty();
    }

    @Test
    public void testCodWithoutOnlineInitiationRejectsAndDoesNotRecordInLedger() throws Exception {
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setPaymentMethod("COD");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);

        String payload = buildPayload("payment.captured");

        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Order is not initiated for online payment")));

        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
        ).isEmpty();
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isEmpty();
    }

    @Test
    public void testRetryAfterFailureSucceeds() throws Exception {
        // First request fails due to mocked exception.
        Mockito.doThrow(new RuntimeException("forced failure"))
                .when(activityLogger).logActivity(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);
        String payload = buildPayload("payment.captured");
        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isInternalServerError());

        // Reset mock to succeed.
        Mockito.reset(activityLogger);
        // Persist order again for retry.
        orderRepository.save(order);
        mockMvc.perform(post("/api/webhooks/razorpay")
                .header("X-Razorpay-Signature", "valid_sig")
                .header("X-Razorpay-Event-Id", eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk());

        // Verify successful processing.
        org.assertj.core.api.Assertions.assertThat(orderRepository.findByOrderNumber(orderNumber)).isPresent();
        org.assertj.core.api.Assertions.assertThat(paymentRepository.findByProviderPaymentId(transactionId)).isPresent();
        org.assertj.core.api.Assertions.assertThat(
                paymentRepository.findAll().stream().filter(p -> transactionId.equals(p.getProviderPaymentId())).count()
        ).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat(webhookEventRepository.existsByEventId(eventId)).isTrue();
        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", transactionId, "COLLECTION")
        ).isPresent();
    }

    @Test
    public void testConcurrentDuplicateDeliveryOnlyOneProcessing() throws Exception {
        // Prepare order.
        Order order = new Order();
        order.setOrderNumber(orderNumber);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1050"));
        order.setSubtotal(new BigDecimal("1050"));
        order.setShop(testShop);
        orderRepository.save(order);
        String payload = buildPayload("payment.captured");

        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    mockMvc.perform(post("/api/webhooks/razorpay")
                            .header("X-Razorpay-Signature", "valid_sig")
                            .header("X-Razorpay-Event-Id", eventId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                            .andExpect(status().isOk());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await();
        executor.shutdown();

        // Only one payment record should exist for this payment.
        org.assertj.core.api.Assertions.assertThat(
                paymentRepository.findAll().stream().filter(p -> transactionId.equals(p.getProviderPaymentId())).count()
        ).isEqualTo(1);
        // Webhook event should exist only once.
        org.assertj.core.api.Assertions.assertThat(webhookEventRepository.existsByEventId(eventId)).isTrue();
        org.assertj.core.api.Assertions.assertThat(
                transactionRepository.findAll().stream().filter(t -> transactionId.equals(t.getGatewayPaymentId())).count()
        ).isEqualTo(1);
    }
}
