package com.cakeplatform.api.modules.payment.ledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderPaymentLedgerServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderPaymentTransactionRepository transactionRepository;
    @Mock private OrderRefundRequestRepository refundRequestRepository;
    @Mock private OrderPaymentReconciliationRepository reconciliationRepository;
    @Mock private OrderPriceAdjustmentRepository priceAdjustmentRepository;
    @Mock private OrderPaymentIntentRepository intentRepository;

    @InjectMocks
    private OrderPaymentLedgerService ledgerService;

    private Shop shop;
    private Order order;
    private User owner;

    @BeforeEach
    void setUp() {
        owner = new User();
        owner.setId(1L);

        shop = new Shop();
        shop.setId(10L);
        shop.setOwner(owner);

        order = new Order();
        order.setId(100L);
        order.setShop(shop);
        order.setOrderNumber("ORD-100");
        order.setOrderStatus("NEW");
        order.setTotalAmount(new BigDecimal("1500.00"));
        order.setFinancialStatus("UNCOLLECTED");
    }

    @Test
    @DisplayName("Should record partial manual collection and project PARTIALLY_COLLECTED")
    void recordManualCollection_partialAdvance() {
        when(transactionRepository.findByIdempotencyKey("key-1")).thenReturn(Optional.empty());
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "COLLECTION"))
                .thenReturn(BigDecimal.ZERO)
                .thenReturn(new BigDecimal("500.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "CORRECTION_REVERSAL"))
                .thenReturn(BigDecimal.ZERO);
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND"))
                .thenReturn(BigDecimal.ZERO);
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(false);
        when(transactionRepository.saveAndFlush(any())).thenAnswer(inv -> {
            OrderPaymentTransaction tx = inv.getArgument(0);
            tx.setId(1L);
            return tx;
        });

        OrderPaymentTransaction saved = ledgerService.recordManualCollection(
                10L, 100L, new BigDecimal("500.00"), "CASH", "ADVANCE",
                null, "key-1", owner, Instant.now(), "Advance cash");

        assertEquals(new BigDecimal("500.00"), saved.getAmount());
        assertEquals("COLLECTION", saved.getEntryType());
        assertEquals("CASH", saved.getPaymentMethod());
        assertEquals("PARTIALLY_COLLECTED", order.getFinancialStatus());
        verify(reconciliationRepository, times(1)).save(any(OrderPaymentReconciliation.class));
    }

    @Test
    @DisplayName("Should normalize COD payment method to CASH in manual collection")
    void recordManualCollection_normalizesCodToCash() {
        when(transactionRepository.findByIdempotencyKey("cod-key-1")).thenReturn(Optional.empty());
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "COLLECTION"))
                .thenReturn(BigDecimal.ZERO)
                .thenReturn(new BigDecimal("1500.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "CORRECTION_REVERSAL"))
                .thenReturn(BigDecimal.ZERO);
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND"))
                .thenReturn(BigDecimal.ZERO);
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(false);
        when(transactionRepository.saveAndFlush(any())).thenAnswer(inv -> {
            OrderPaymentTransaction tx = inv.getArgument(0);
            tx.setId(2L);
            return tx;
        });

        OrderPaymentTransaction saved = ledgerService.recordManualCollection(
                10L, 100L, new BigDecimal("1500.00"), "COD", "FULL_OR_BALANCE",
                null, "cod-key-1", owner, Instant.now(), "COD delivery collection");

        assertEquals(new BigDecimal("1500.00"), saved.getAmount());
        assertEquals("COLLECTION", saved.getEntryType());
        assertEquals("CASH", saved.getPaymentMethod(), "COD method must be normalized to CASH for DB constraint compliance");
        assertEquals("SETTLED", order.getFinancialStatus());
        verify(reconciliationRepository, times(1)).save(any(OrderPaymentReconciliation.class));
    }

    @Test
    @DisplayName("Should reject manual collection exceeding remaining outstanding balance")
    void recordManualCollection_rejectsOverpayment() {
        when(transactionRepository.findByIdempotencyKey("key-over")).thenReturn(Optional.empty());
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "COLLECTION"))
                .thenReturn(new BigDecimal("1000.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "CORRECTION_REVERSAL"))
                .thenReturn(BigDecimal.ZERO);
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND"))
                .thenReturn(BigDecimal.ZERO);
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                ledgerService.recordManualCollection(
                        10L, 100L, new BigDecimal("600.00"), "MANUAL_UPI", "FULL_OR_BALANCE",
                        "UTR123", "key-over", owner, Instant.now(), null));
        assertTrue(ex.getMessage().contains("exceeds remaining outstanding balance"));
        verify(transactionRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Should return existing transaction idempotently when idempotencyKey already exists")
    void recordManualCollection_idempotentReplay() {
        OrderPaymentTransaction existing = new OrderPaymentTransaction();
        existing.setId(99L);
        existing.setIdempotencyKey("dup-key");
        when(transactionRepository.findByIdempotencyKey("dup-key")).thenReturn(Optional.of(existing));

        OrderPaymentTransaction result = ledgerService.recordManualCollection(
                10L, 100L, new BigDecimal("500.00"), "CASH", "ADVANCE",
                null, "dup-key", owner, Instant.now(), null);

        assertEquals(99L, result.getId());
        verify(orderRepository, never()).findByIdAndShopIdWithLock(any(), any());
    }

    @Test
    @DisplayName("Correction reversal reduces C_settled without polluting R_settled")
    void computeSummary_correctionReversalVsRefund() {
        when(orderRepository.findByIdAndShopId(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "COLLECTION"))
                .thenReturn(new BigDecimal("1500.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "CORRECTION_REVERSAL"))
                .thenReturn(new BigDecimal("500.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND"))
                .thenReturn(new BigDecimal("200.00"));
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(false);

        OrderFinancialSummary summary = ledgerService.getOrderFinancialSummary(10L, 100L);

        assertEquals(new BigDecimal("1500.00"), summary.getGrossCollections());
        assertEquals(new BigDecimal("500.00"), summary.getCorrectionReversals());
        assertEquals(new BigDecimal("1000.00"), summary.getSettledCollections()); // 1500 - 500
        assertEquals(new BigDecimal("200.00"), summary.getSettledRefunds());
        assertEquals(new BigDecimal("800.00"), summary.getNetCollections()); // 1000 - 200
        assertEquals(new BigDecimal("500.00"), summary.getOutstandingBalance()); // max(0, 1500 - 1000)
        assertEquals("PARTIALLY_REFUNDED", summary.getFinancialStatus());
    }

    @Test
    @DisplayName("Partial refund execution does not double-count active refund reservation")
    void computeAvailableCollectionCapacity_noDoubleCounting() {
        OrderPaymentTransaction origCollection = new OrderPaymentTransaction();
        origCollection.setId(55L);
        origCollection.setAmount(new BigDecimal("1000.00"));

        OrderRefundRequest activePartialReq = new OrderRefundRequest();
        activePartialReq.setId(77L);
        activePartialReq.setRequestedAmount(new BigDecimal("600.00"));
        activePartialReq.setStatus("PARTIALLY_SETTLED");

        // 200 already settled on the 600 request -> 200 in settledUsed, 400 remaining reservation
        when(transactionRepository.sumConsumedSettledByOriginalCollectionId(55L)).thenReturn(new BigDecimal("200.00"));
        when(refundRequestRepository.findByOriginalCollectionIdAndStatusIn(eq(55L), anyList()))
                .thenReturn(List.of(activePartialReq));
        when(transactionRepository.sumSettledByRefundRequestId(77L)).thenReturn(new BigDecimal("200.00"));

        BigDecimal available = ledgerService.computeAvailableCollectionCapacity(origCollection);
        assertEquals(new BigDecimal("400.00"), available); // 1000 - 200 - (600 - 200) = 400
    }

    @Test
    @DisplayName("Price adjustment cancels open intents and increments sequence_no")
    void recordPriceAdjustment_cancelsOpenIntents() {
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(priceAdjustmentRepository.findMaxSequenceNoByOrderId(100L)).thenReturn(0);
        when(priceAdjustmentRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        OrderPaymentIntent openIntent = new OrderPaymentIntent();
        openIntent.setId(88L);
        openIntent.setAmount(new BigDecimal("1500.00"));
        openIntent.setStatus("INITIATED");
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList()))
                .thenReturn(List.of(openIntent));

        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(any(), any(), any())).thenReturn(BigDecimal.ZERO);
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(any(), any(), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(false);

        OrderPriceAdjustment adj = ledgerService.recordPriceAdjustment(
                10L, 100L, "ADDON_ADDED", new BigDecimal("1800.00"), "Added photo print", owner);

        assertEquals(1, adj.getSequenceNo());
        assertEquals(new BigDecimal("1500.00"), adj.getPreviousPayable());
        assertEquals(new BigDecimal("1800.00"), adj.getAdjustedPayable());
        assertEquals(new BigDecimal("300.00"), adj.getNetChange());
        assertEquals(new BigDecimal("1800.00"), order.getTotalAmount());
        assertEquals("CANCELLED", openIntent.getStatus());
    }

    @Test
    @DisplayName("recordVerifiedGatewayCollection: records live gateway collection and projects SETTLED")
    void recordVerifiedGatewayCollection_success() {
        when(transactionRepository.findByIdempotencyKey("gw-key-1")).thenReturn(Optional.empty());
        when(transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", "pay_live_123", "COLLECTION"))
                .thenReturn(Optional.empty());
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "COLLECTION"))
                .thenReturn(BigDecimal.ZERO)
                .thenReturn(new BigDecimal("1500.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "CORRECTION_REVERSAL"))
                .thenReturn(BigDecimal.ZERO);
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND"))
                .thenReturn(BigDecimal.ZERO);
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(false);
        when(transactionRepository.saveAndFlush(any())).thenAnswer(inv -> {
            OrderPaymentTransaction tx = inv.getArgument(0);
            tx.setId(777L);
            return tx;
        });

        OrderPaymentTransaction saved = ledgerService.recordVerifiedGatewayCollection(
                10L, 100L, new BigDecimal("1500.00"), "RAZORPAY",
                "order_rzp_123", "pay_live_123", "gw-key-1", Instant.now(), "Verified capture");

        assertEquals(777L, saved.getId());
        assertEquals(new BigDecimal("1500.00"), saved.getAmount());
        assertEquals("COLLECTION", saved.getEntryType());
        assertEquals("ONLINE_GATEWAY", saved.getPaymentMethod());
        assertEquals("VERIFIED_GATEWAY", saved.getProvenance());
        assertEquals("SETTLED", order.getFinancialStatus());
        verify(reconciliationRepository, times(1)).save(argThat(rec -> "MATCHED".equals(rec.getStatus())));
    }

    @Test
    @DisplayName("recordVerifiedGatewayCollection: cancelled order records discrepancy and projects RECONCILIATION_REQUIRED")
    void recordVerifiedGatewayCollection_cancelledOrder_projectsReconciliationRequired() {
        order.setOrderStatus("CANCELLED");
        when(transactionRepository.findByIdempotencyKey("gw-key-canc")).thenReturn(Optional.empty());
        when(transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", "pay_canc_456", "COLLECTION"))
                .thenReturn(Optional.empty());
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "COLLECTION"))
                .thenReturn(BigDecimal.ZERO)
                .thenReturn(new BigDecimal("1500.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "CORRECTION_REVERSAL"))
                .thenReturn(BigDecimal.ZERO);
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND"))
                .thenReturn(BigDecimal.ZERO);
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(true);
        when(transactionRepository.saveAndFlush(any())).thenAnswer(inv -> {
            OrderPaymentTransaction tx = inv.getArgument(0);
            tx.setId(888L);
            return tx;
        });

        OrderPaymentTransaction saved = ledgerService.recordVerifiedGatewayCollection(
                10L, 100L, new BigDecimal("1500.00"), "RAZORPAY",
                "order_rzp_canc", "pay_canc_456", "gw-key-canc", Instant.now(), "Cancelled order capture");

        assertEquals(888L, saved.getId());
        assertEquals("RECONCILIATION_REQUIRED", order.getFinancialStatus());
        verify(reconciliationRepository, times(1)).save(argThat(rec ->
                "DISCREPANCY".equals(rec.getStatus()) && rec.getDiscrepancyReason().contains("previously cancelled")));
    }

    @Test
    @DisplayName("recordVerifiedGatewayCollection: duplicate idempotency key returns existing transaction without re-execution")
    void recordVerifiedGatewayCollection_idempotentByKey() {
        OrderPaymentTransaction existing = new OrderPaymentTransaction();
        existing.setId(999L);
        existing.setIdempotencyKey("dup-gw-key");
        existing.setOrder(order);
        existing.setShop(order.getShop());
        existing.setAmount(new BigDecimal("1500.00"));
        existing.setCurrency("INR");
        existing.setEntryType("COLLECTION");
        existing.setGatewayProvider("RAZORPAY");
        existing.setGatewayOrderId("order_rzp_123");
        existing.setGatewayPaymentId("pay_live_123");
        when(transactionRepository.findByIdempotencyKey("dup-gw-key")).thenReturn(Optional.of(existing));

        OrderPaymentTransaction result = ledgerService.recordVerifiedGatewayCollection(
                10L, 100L, new BigDecimal("1500.00"), "RAZORPAY",
                "order_rzp_123", "pay_live_123", "dup-gw-key", Instant.now(), null);

        assertEquals(999L, result.getId());
        verify(orderRepository, never()).findByIdAndShopIdWithLock(any(), any());
        verify(transactionRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("recordVerifiedGatewayCollection: duplicate gatewayPaymentId returns existing collection idempotently")
    void recordVerifiedGatewayCollection_idempotentByGatewayPaymentId() {
        when(transactionRepository.findByIdempotencyKey("different-key")).thenReturn(Optional.empty());
        OrderPaymentTransaction existing = new OrderPaymentTransaction();
        existing.setId(555L);
        existing.setGatewayPaymentId("pay_already_captured");
        existing.setOrder(order);
        existing.setShop(order.getShop());
        existing.setAmount(new BigDecimal("1500.00"));
        existing.setCurrency("INR");
        existing.setEntryType("COLLECTION");
        existing.setGatewayProvider("RAZORPAY");
        existing.setGatewayOrderId("order_rzp_123");
        when(transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", "pay_already_captured", "COLLECTION"))
                .thenReturn(Optional.of(existing));

        OrderPaymentTransaction result = ledgerService.recordVerifiedGatewayCollection(
                10L, 100L, new BigDecimal("1500.00"), "RAZORPAY",
                "order_rzp_123", "pay_already_captured", "different-key", Instant.now(), null);

        assertEquals(555L, result.getId());
        verify(orderRepository, never()).findByIdAndShopIdWithLock(any(), any());
        verify(transactionRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("recordVerifiedGatewayCollection: duplicate gatewayPaymentId with conflicting order throws IllegalStateException")
    void recordVerifiedGatewayCollection_conflictingOrder_throws() {
        when(transactionRepository.findByIdempotencyKey("diff-key-order")).thenReturn(Optional.empty());
        OrderPaymentTransaction existing = new OrderPaymentTransaction();
        existing.setId(555L);
        existing.setGatewayPaymentId("pay_already_captured");
        existing.setOrder(order); // orderId = 100L
        existing.setShop(order.getShop()); // shopId = 10L
        existing.setAmount(new BigDecimal("1500.00"));
        existing.setCurrency("INR");
        existing.setEntryType("COLLECTION");
        existing.setGatewayProvider("RAZORPAY");
        when(transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", "pay_already_captured", "COLLECTION"))
                .thenReturn(Optional.of(existing));

        assertThrows(IllegalStateException.class, () -> {
            ledgerService.recordVerifiedGatewayCollection(
                    10L, 200L, new BigDecimal("1500.00"), "RAZORPAY",
                    "order_rzp_123", "pay_already_captured", "diff-key-order", Instant.now(), null);
        });
    }

    @Test
    @DisplayName("recordVerifiedGatewayCollection: duplicate gatewayPaymentId with conflicting shop throws IllegalStateException")
    void recordVerifiedGatewayCollection_conflictingShop_throws() {
        when(transactionRepository.findByIdempotencyKey("diff-key-shop")).thenReturn(Optional.empty());
        OrderPaymentTransaction existing = new OrderPaymentTransaction();
        existing.setId(555L);
        existing.setGatewayPaymentId("pay_already_captured");
        existing.setOrder(order); // orderId = 100L
        existing.setShop(order.getShop()); // shopId = 10L
        existing.setAmount(new BigDecimal("1500.00"));
        existing.setCurrency("INR");
        existing.setEntryType("COLLECTION");
        existing.setGatewayProvider("RAZORPAY");
        when(transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", "pay_already_captured", "COLLECTION"))
                .thenReturn(Optional.of(existing));

        assertThrows(IllegalStateException.class, () -> {
            ledgerService.recordVerifiedGatewayCollection(
                    20L, 100L, new BigDecimal("1500.00"), "RAZORPAY",
                    "order_rzp_123", "pay_already_captured", "diff-key-shop", Instant.now(), null);
        });
    }

    @Test
    @DisplayName("recordVerifiedGatewayCollection: duplicate gatewayPaymentId with conflicting amount throws IllegalStateException")
    void recordVerifiedGatewayCollection_conflictingAmount_throws() {
        when(transactionRepository.findByIdempotencyKey("diff-key-amount")).thenReturn(Optional.empty());
        OrderPaymentTransaction existing = new OrderPaymentTransaction();
        existing.setId(555L);
        existing.setGatewayPaymentId("pay_already_captured");
        existing.setOrder(order); // orderId = 100L
        existing.setShop(order.getShop()); // shopId = 10L
        existing.setAmount(new BigDecimal("1500.00"));
        existing.setCurrency("INR");
        existing.setEntryType("COLLECTION");
        existing.setGatewayProvider("RAZORPAY");
        when(transactionRepository.findByGatewayProviderAndGatewayPaymentIdAndEntryType("RAZORPAY", "pay_already_captured", "COLLECTION"))
                .thenReturn(Optional.of(existing));

        assertThrows(IllegalStateException.class, () -> {
            ledgerService.recordVerifiedGatewayCollection(
                    10L, 100L, new BigDecimal("999.00"), "RAZORPAY",
                    "order_rzp_123", "pay_already_captured", "diff-key-amount", Instant.now(), null);
        });
    }
}
