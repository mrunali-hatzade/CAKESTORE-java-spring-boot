package com.cakeplatform.api.modules.order.controller;

import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.payment.WebhookEventRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequest;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequestRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WebhookMatchingAmbiguityTest {

    @Mock private OrderRepository orderRepository;
    @Mock private ShopRepository shopRepository;
    @Mock private RazorpayService razorpayService;
    @Mock private ActivityLoggerService activityLogger;
    @Mock private WebhookEventRepository webhookEventRepository;
    @Mock private OrderPaymentLedgerService ledgerService;
    @Mock private OrderRefundRequestRepository refundRequestRepository;
    @Mock private OrderPaymentTransactionRepository transactionRepository;

    private WebhookController controller;

    private Shop shop;
    private Order order;
    private OrderPaymentTransaction origCollection;

    @BeforeEach
    void setUp() {
        controller = new WebhookController(
                orderRepository, null, null, shopRepository,
                razorpayService, null, null, null,
                activityLogger, webhookEventRepository, ledgerService,
                refundRequestRepository, transactionRepository
        );

        shop = new Shop();
        shop.setId(10L);

        order = new Order();
        order.setId(100L);
        order.setShop(shop);
        order.setOrderNumber("ORD-100");

        origCollection = new OrderPaymentTransaction();
        origCollection.setId(200L);
        origCollection.setOrder(order);
        origCollection.setShop(shop);
        origCollection.setGatewayPaymentId("pay_test_2000");
        origCollection.setAmount(new BigDecimal("2000.00"));
        origCollection.setCurrency("INR");
    }

    private String createWebhookPayloadJson(String event, String refundId, String paymentId, long amountPaise) {
        return String.format(
                "{\"event\":\"%s\",\"payload\":{\"refund\":{\"entity\":{\"id\":\"%s\",\"payment_id\":\"%s\",\"amount\":%d,\"currency\":\"INR\"}}}}",
                event, refundId, paymentId, amountPaise
        );
    }

    @Test
    @DisplayName("Single qualifying candidate is disambiguated and settled")
    void testSingleCandidateDisambiguated() {
        OrderRefundRequest reqA = new OrderRefundRequest();
        reqA.setId(501L);
        reqA.setOrder(order);
        reqA.setShop(shop);
        reqA.setOriginalCollectionId(origCollection.getId());
        reqA.setRequestedAmount(new BigDecimal("500.00"));
        reqA.setStatus("PROCESSING");
        reqA.setCurrency("INR");

        when(razorpayService.getWebhookSecret()).thenReturn("real_secret_123");
        when(razorpayService.verifyWebhookSignature(anyString(), anyString())).thenReturn(true);
        when(webhookEventRepository.existsByEventId("evt_1")).thenReturn(false);
        when(refundRequestRepository.findByGatewayRefundId("rfnd_123")).thenReturn(Optional.empty());
        when(refundRequestRepository.findByStatusIn(List.of("PROCESSING", "APPROVED"))).thenReturn(List.of(reqA));
        when(transactionRepository.findById(200L)).thenReturn(Optional.of(origCollection));

        String payload = createWebhookPayloadJson("refund.processed", "rfnd_123", "pay_test_2000", 50000L);

        ResponseEntity<String> response = controller.handleRazorpayWebhook("sig", "evt_1", payload);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        verify(ledgerService).executeRefund(
                eq(10L), eq(100L), eq(501L), eq(new BigDecimal("500.00")),
                eq("rfnd_123"), anyString(), anyString(), isNull()
        );
    }

    @Test
    @DisplayName("Multiple candidates with differing amounts are correctly disambiguated by exact amount")
    void testMultipleCandidatesDisambiguatedByAmount() {
        OrderRefundRequest reqA = new OrderRefundRequest();
        reqA.setId(501L);
        reqA.setOrder(order);
        reqA.setShop(shop);
        reqA.setOriginalCollectionId(origCollection.getId());
        reqA.setRequestedAmount(new BigDecimal("500.00"));
        reqA.setStatus("PROCESSING");
        reqA.setCurrency("INR");

        OrderRefundRequest reqB = new OrderRefundRequest();
        reqB.setId(502L);
        reqB.setOrder(order);
        reqB.setShop(shop);
        reqB.setOriginalCollectionId(origCollection.getId());
        reqB.setRequestedAmount(new BigDecimal("700.00"));
        reqB.setStatus("PROCESSING");
        reqB.setCurrency("INR");

        when(razorpayService.getWebhookSecret()).thenReturn("real_secret_123");
        when(razorpayService.verifyWebhookSignature(anyString(), anyString())).thenReturn(true);
        when(webhookEventRepository.existsByEventId("evt_2")).thenReturn(false);
        when(refundRequestRepository.findByGatewayRefundId("rfnd_700")).thenReturn(Optional.empty());
        when(refundRequestRepository.findByStatusIn(List.of("PROCESSING", "APPROVED"))).thenReturn(List.of(reqA, reqB));
        when(transactionRepository.findById(200L)).thenReturn(Optional.of(origCollection));

        // Webhook arrives for 700.00 INR (70000 paise)
        String payload = createWebhookPayloadJson("refund.processed", "rfnd_700", "pay_test_2000", 70000L);

        ResponseEntity<String> response = controller.handleRazorpayWebhook("sig", "evt_2", payload);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        verify(ledgerService).executeRefund(
                eq(10L), eq(100L), eq(502L), eq(new BigDecimal("700.00")),
                eq("rfnd_700"), anyString(), anyString(), isNull()
        );
        verify(ledgerService, never()).executeRefund(
                anyLong(), anyLong(), eq(501L), any(), any(), any(), any(), any()
        );
    }

    @Test
    @DisplayName("Ambiguous candidates with identical amounts prevent settlement and flag for reconciliation")
    void testAmbiguousCandidatesFlaggedForReconciliation() {
        OrderRefundRequest reqA = new OrderRefundRequest();
        reqA.setId(501L);
        reqA.setOrder(order);
        reqA.setShop(shop);
        reqA.setOriginalCollectionId(origCollection.getId());
        reqA.setRequestedAmount(new BigDecimal("500.00"));
        reqA.setStatus("PROCESSING");
        reqA.setCurrency("INR");

        OrderRefundRequest reqB = new OrderRefundRequest();
        reqB.setId(502L);
        reqB.setOrder(order);
        reqB.setShop(shop);
        reqB.setOriginalCollectionId(origCollection.getId());
        reqB.setRequestedAmount(new BigDecimal("500.00")); // duplicate amount
        reqB.setStatus("PROCESSING");
        reqB.setCurrency("INR");

        when(razorpayService.getWebhookSecret()).thenReturn("real_secret_123");
        when(razorpayService.verifyWebhookSignature(anyString(), anyString())).thenReturn(true);
        when(webhookEventRepository.existsByEventId("evt_3")).thenReturn(false);
        when(refundRequestRepository.findByGatewayRefundId("rfnd_dup")).thenReturn(Optional.empty());
        when(refundRequestRepository.findByStatusIn(List.of("PROCESSING", "APPROVED"))).thenReturn(List.of(reqA, reqB));
        when(transactionRepository.findById(200L)).thenReturn(Optional.of(origCollection));

        String payload = createWebhookPayloadJson("refund.processed", "rfnd_dup", "pay_test_2000", 50000L);

        ResponseEntity<String> response = controller.handleRazorpayWebhook("sig", "evt_3", payload);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).contains("ambiguous refund candidates flagged for reconciliation");

        // ZERO executions must take place
        verify(ledgerService, never()).executeRefund(anyLong(), anyLong(), anyLong(), any(), any(), any(), any(), any());
        verify(activityLogger).logActivity(isNull(), isNull(), eq("AMBIGUOUS_REFUND_WEBHOOK_DISCREPANCY"), eq("WEBHOOK"), isNull(), anyString());
    }

    @Test
    @DisplayName("Zero qualifying candidates acknowledge webhook without settling any refund")
    void testZeroCandidatesDoNotSettle() {
        when(razorpayService.getWebhookSecret()).thenReturn("real_secret_123");
        when(razorpayService.verifyWebhookSignature(anyString(), anyString())).thenReturn(true);
        when(webhookEventRepository.existsByEventId("evt_zero")).thenReturn(false);
        when(refundRequestRepository.findByGatewayRefundId("rfnd_none")).thenReturn(Optional.empty());
        when(refundRequestRepository.findByStatusIn(List.of("PROCESSING", "APPROVED"))).thenReturn(List.of());

        String payload = createWebhookPayloadJson("refund.processed", "rfnd_none", "pay_test_2000", 50000L);

        ResponseEntity<String> response = controller.handleRazorpayWebhook("sig", "evt_zero", payload);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        verify(ledgerService, never()).executeRefund(anyLong(), anyLong(), anyLong(), any(), any(), any(), any(), any());
    }
}
