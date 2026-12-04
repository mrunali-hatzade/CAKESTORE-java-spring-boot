package com.cakeplatform.api.modules.payment.ledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.audit.backfill.BackfillExecutionGate;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RefundLifecycleDomainTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderPaymentTransactionRepository transactionRepository;
    @Mock
    private OrderRefundRequestRepository refundRequestRepository;
    @Mock
    private OrderPaymentReconciliationRepository reconciliationRepository;
    @Mock
    private OrderPriceAdjustmentRepository priceAdjustmentRepository;
    @Mock
    private OrderPaymentIntentRepository intentRepository;
    @Mock
    private BackfillExecutionGate backfillExecutionGate;

    @InjectMocks
    private OrderPaymentLedgerService ledgerService;

    private Shop shop;
    private Order order;
    private OrderPaymentTransaction origCollection;
    private User owner;

    @BeforeEach
    void setUp() {
        shop = new Shop();
        shop.setId(10L);

        order = new Order();
        order.setId(100L);
        order.setShop(shop);
        order.setTotalAmount(new BigDecimal("1000.00"));
        order.setOrderStatus("CONFIRMED");
        order.setFinancialStatus("SETTLED");

        origCollection = new OrderPaymentTransaction();
        origCollection.setId(200L);
        origCollection.setOrder(order);
        origCollection.setShop(shop);
        origCollection.setAmount(new BigDecimal("1000.00"));
        origCollection.setCurrency("INR");
        origCollection.setEntryType("COLLECTION");
        origCollection.setPaymentMethod("ONLINE_GATEWAY");
        origCollection.setGatewayPaymentId("pay_test_123");

        owner = new User();
        owner.setId(1L);
    }

    @Test
    @DisplayName("Approve customer refund request transitions to APPROVED and reserves capacity")
    void testApproveRefundRequestSuccess() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setOriginalCollectionId(origCollection.getId());
        req.setRequestedAmount(new BigDecimal("400.00"));
        req.setStatus("REQUESTED");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(transactionRepository.findByIdAndOrderIdAndShopIdWithLock(200L, 100L, 10L)).thenReturn(Optional.of(origCollection));
        when(transactionRepository.sumConsumedSettledByOriginalCollectionId(200L)).thenReturn(BigDecimal.ZERO);
        when(refundRequestRepository.findByOriginalCollectionIdAndStatusIn(eq(200L), anyList())).thenReturn(List.of());
        when(refundRequestRepository.saveAndFlush(any(OrderRefundRequest.class))).thenAnswer(i -> i.getArgument(0));

        OrderRefundRequest approved = ledgerService.approveRefundRequest(10L, 100L, 500L, owner);

        assertThat(approved.getStatus()).isEqualTo("APPROVED");
        assertThat(approved.getApprovedByUser()).isEqualTo(owner);
    }

    @Test
    @DisplayName("Reject customer refund request transitions to REJECTED and records justification")
    void testRejectRefundRequestSuccess() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setOriginalCollectionId(origCollection.getId());
        req.setRequestedAmount(new BigDecimal("400.00"));
        req.setStatus("REQUESTED");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(transactionRepository.sumSettledByRefundRequestId(500L)).thenReturn(BigDecimal.ZERO);
        when(refundRequestRepository.saveAndFlush(any(OrderRefundRequest.class))).thenAnswer(i -> i.getArgument(0));

        OrderRefundRequest rejected = ledgerService.rejectRefundRequest(10L, 100L, 500L, "Out of cancellation window", owner);

        assertThat(rejected.getStatus()).isEqualTo("REJECTED");
        assertThat(rejected.getRejectionReason()).isEqualTo("Out of cancellation window");
        assertThat(rejected.getRejectedByUser()).isEqualTo(owner);
    }

    @Test
    @DisplayName("Mark refund processing records gateway refund ID")
    void testMarkRefundProcessingSuccess() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setStatus("APPROVED");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(refundRequestRepository.saveAndFlush(any(OrderRefundRequest.class))).thenAnswer(i -> i.getArgument(0));

        OrderRefundRequest processing = ledgerService.markRefundProcessing(10L, 100L, 500L, "rfnd_test_999");

        assertThat(processing.getStatus()).isEqualTo("PROCESSING");
        assertThat(processing.getGatewayRefundId()).isEqualTo("rfnd_test_999");
    }

    @Test
    @DisplayName("Execute refund creates immutable REFUND ledger transaction and updates request status")
    void testExecuteRefundSuccess() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setOriginalCollectionId(origCollection.getId());
        req.setRequestedAmount(new BigDecimal("500.00"));
        req.setRefundMethod("GATEWAY_REFUND");
        req.setStatus("PROCESSING");
        req.setCurrency("INR");
        req.setReason("Customer requested cancellation");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(transactionRepository.findByIdAndOrderIdAndShopIdWithLock(200L, 100L, 10L)).thenReturn(Optional.of(origCollection));
        when(transactionRepository.sumSettledByRefundRequestId(500L)).thenReturn(BigDecimal.ZERO);
        when(transactionRepository.saveAndFlush(any(OrderPaymentTransaction.class))).thenAnswer(i -> i.getArgument(0));

        OrderPaymentTransaction tx = ledgerService.executeRefund(
                10L,
                100L,
                500L,
                new BigDecimal("500.00"),
                "rfnd_test_999",
                "Razorpay webhook refund.processed",
                "REFUND_EXEC_KEY_1",
                owner
        );

        assertThat(tx.getEntryType()).isEqualTo("REFUND");
        assertThat(tx.getAmount()).isEqualByComparingTo("500.00");
        assertThat(tx.getGatewayRefundId()).isEqualTo("rfnd_test_999");
        assertThat(req.getStatus()).isEqualTo("SETTLED");
    }

    @Test
    @DisplayName("Execute refund throws exception when execution amount exceeds remaining capacity")
    void testExecuteRefundCapacityExceeded() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setOriginalCollectionId(origCollection.getId());
        req.setRequestedAmount(new BigDecimal("500.00"));
        req.setRefundMethod("GATEWAY_REFUND");
        req.setStatus("PROCESSING");
        req.setCurrency("INR");
        req.setReason("Over-capacity refund execution");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(transactionRepository.findByIdAndOrderIdAndShopIdWithLock(200L, 100L, 10L)).thenReturn(Optional.of(origCollection));
        when(transactionRepository.sumSettledByRefundRequestId(500L)).thenReturn(BigDecimal.ZERO);

        assertThatThrownBy(() -> ledgerService.executeRefund(
                10L, 100L, 500L, new BigDecimal("600.00"), "rfnd_test_err", "notes", "KEY_OVER", owner
        )).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("exceeds remaining approved refund amount");
    }

    @Test
    @DisplayName("Cancel refund request succeeds when no partial executions have settled")
    void testCancelRefundRequestSuccess() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setStatus("APPROVED");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(transactionRepository.sumSettledByRefundRequestId(500L)).thenReturn(BigDecimal.ZERO);
        when(refundRequestRepository.save(any(OrderRefundRequest.class))).thenAnswer(i -> i.getArgument(0));

        OrderRefundRequest cancelled = ledgerService.cancelRefundRequest(10L, 100L, 500L);
        assertThat(cancelled.getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("Cancel refund request is rejected when partial executions have already settled")
    void testCancelRefundRequestFailsWhenPartiallySettled() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setStatus("PROCESSING");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(transactionRepository.sumSettledByRefundRequestId(500L)).thenReturn(new BigDecimal("200.00"));

        assertThatThrownBy(() -> ledgerService.cancelRefundRequest(10L, 100L, 500L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already has settled partial executions");
    }

    @Test
    @DisplayName("Mark refund failed records failure message and does not create ledger transaction")
    void testMarkRefundFailedSuccess() {
        OrderRefundRequest req = new OrderRefundRequest();
        req.setId(500L);
        req.setOrder(order);
        req.setShop(shop);
        req.setStatus("PROCESSING");

        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByIdAndOrderIdAndShopIdWithLock(500L, 100L, 10L)).thenReturn(Optional.of(req));
        when(refundRequestRepository.save(any(OrderRefundRequest.class))).thenAnswer(i -> i.getArgument(0));

        OrderRefundRequest failed = ledgerService.markRefundFailed(10L, 100L, 500L, "Gateway account balance insufficient");
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getFailureMessage()).isEqualTo("Gateway account balance insufficient");
        verify(transactionRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Customer REQUESTED refund rejects amount exceeding available capacity")
    void testCustomerRequestedRefundRejectsOverCapacity() {
        when(refundRequestRepository.findByIdempotencyKey("KEY_CUST_OVER")).thenReturn(Optional.empty());
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.findByIdAndOrderIdAndShopIdWithLock(200L, 100L, 10L)).thenReturn(Optional.of(origCollection));
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(transactionRepository.sumConsumedSettledByOriginalCollectionId(200L)).thenReturn(new BigDecimal("600.00"));
        when(refundRequestRepository.findByOriginalCollectionIdAndStatusIn(eq(200L), anyList())).thenReturn(List.of());

        assertThatThrownBy(() -> ledgerService.createRefundRequest(
                10L, 100L, 200L, new BigDecimal("500.00"), "CASH", "Too much", "KEY_CUST_OVER", null, false
        )).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("exceeds available collection capacity");
    }

    @Test
    @DisplayName("Customer REQUESTED refund rejects conflicting duplicate active request with different idempotency key")
    void testCustomerRequestedRefundRejectsDuplicateActive() {
        OrderRefundRequest active = new OrderRefundRequest();
        active.setId(777L);
        active.setStatus("REQUESTED");

        when(refundRequestRepository.findByIdempotencyKey("KEY_CUST_DUP_2")).thenReturn(Optional.empty());
        when(orderRepository.findByIdAndShopIdWithLock(100L, 10L)).thenReturn(Optional.of(order));
        when(transactionRepository.findByIdAndOrderIdAndShopIdWithLock(200L, 100L, 10L)).thenReturn(Optional.of(origCollection));
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of(active));

        assertThatThrownBy(() -> ledgerService.createRefundRequest(
                10L, 100L, 200L, new BigDecimal("200.00"), "CASH", "Duplicate", "KEY_CUST_DUP_2", null, false
        )).isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("active refund request already exists");
    }

    @Test
    @DisplayName("Repeated customer refund submission with same idempotency key returns existing request idempotently")
    void testCustomerRefundIdempotentReplay() {
        OrderRefundRequest existing = new OrderRefundRequest();
        existing.setId(888L);
        existing.setOrder(order);
        existing.setShop(shop);
        existing.setStatus("REQUESTED");
        existing.setIdempotencyKey("KEY_SAME_1");

        when(refundRequestRepository.findByIdempotencyKey("KEY_SAME_1")).thenReturn(Optional.of(existing));

        OrderRefundRequest result = ledgerService.createRefundRequest(
                10L, 100L, 200L, new BigDecimal("200.00"), "CASH", "Retry", "KEY_SAME_1", null, false
        );

        assertThat(result).isSameAs(existing);
        verify(refundRequestRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Cross-order idempotency key replay throws conflict")
    void testCrossOrderIdempotencyKeyConflict() {
        Order otherOrder = new Order();
        otherOrder.setId(999L);
        OrderRefundRequest existing = new OrderRefundRequest();
        existing.setId(889L);
        existing.setOrder(otherOrder);
        existing.setShop(shop);

        when(refundRequestRepository.findByIdempotencyKey("KEY_CROSS")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> ledgerService.createRefundRequest(
                10L, 100L, 200L, new BigDecimal("200.00"), "CASH", "Cross", "KEY_CROSS", null, false
        )).isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("Idempotency key conflict");
    }

    @Test
    @DisplayName("recomputeAndPersistFinancialStatus syncs legacy paymentStatus to REFUNDED only on full refund")
    void testFinancialAndPaymentStatusConsistency() {
        order.setPaymentStatus("PAID");
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "COLLECTION")).thenReturn(new BigDecimal("1000.00"));
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "CORRECTION_REVERSAL")).thenReturn(BigDecimal.ZERO);
        when(intentRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        when(reconciliationRepository.existsByOrderIdAndShopIdAndStatus(100L, 10L, "DISCREPANCY")).thenReturn(false);

        // 1. Partial refund -> PARTIALLY_REFUNDED, paymentStatus remains PAID
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND")).thenReturn(new BigDecimal("400.00"));
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        String partialStatus = ledgerService.recomputeAndPersistFinancialStatus(order);
        assertThat(partialStatus).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(order.getFinancialStatus()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(order.getPaymentStatus()).isEqualTo("PAID");

        // 2. Pending refund execution -> REFUND_PENDING, paymentStatus remains PAID
        OrderRefundRequest pendingReq = new OrderRefundRequest();
        pendingReq.setId(901L);
        pendingReq.setStatus("APPROVED");
        pendingReq.setRequestedAmount(new BigDecimal("600.00"));
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of(pendingReq));
        when(transactionRepository.sumSettledByRefundRequestId(901L)).thenReturn(BigDecimal.ZERO);
        String pendingStatus = ledgerService.recomputeAndPersistFinancialStatus(order);
        assertThat(pendingStatus).isEqualTo("REFUND_PENDING");
        assertThat(order.getPaymentStatus()).isEqualTo("PAID");

        // 3. Full refund settled -> REFUNDED and paymentStatus synced to REFUNDED
        when(transactionRepository.sumAmountByOrderIdAndShopIdAndEntryType(100L, 10L, "REFUND")).thenReturn(new BigDecimal("1000.00"));
        when(refundRequestRepository.findByOrderIdAndShopIdAndStatusIn(eq(100L), eq(10L), anyList())).thenReturn(List.of());
        String fullStatus = ledgerService.recomputeAndPersistFinancialStatus(order);
        assertThat(fullStatus).isEqualTo("REFUNDED");
        assertThat(order.getFinancialStatus()).isEqualTo("REFUNDED");
        assertThat(order.getPaymentStatus()).isEqualTo("REFUNDED");
    }
}
