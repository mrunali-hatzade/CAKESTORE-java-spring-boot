package com.cakeplatform.api.modules.order.service;

import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.interaction.CustomCakeRequestRepository;
import com.cakeplatform.api.modules.notification.EmailService;
import com.cakeplatform.api.modules.notification.SmsService;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderFinancialSummary;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private ShopAccessValidator shopAccessValidator;
    @Mock
    private ActivityLoggerService activityLogger;
    @Mock
    private EmailService emailService;
    @Mock
    private SmsService smsService;
    @Mock
    private CustomCakeRequestRepository customCakeRequestRepository;
    @Mock
    private OrderPaymentLedgerService ledgerService;
    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private OrderService orderService;

    private Shop shop;
    private Order order;
    private final Long OWNER_ID = 1L;
    private final Long SHOP_ID = 10L;
    private final Long ORDER_ID = 100L;

    @BeforeEach
    void setUp() {
        shop = new Shop();
        shop.setId(SHOP_ID);
        shop.setBusinessName("Test Bakery");

        order = new Order();
        order.setId(ORDER_ID);
        order.setOrderNumber("ORD-123");
        order.setShop(shop);
        order.setCustomerName("Test Customer");
        order.setCustomerEmail("customer@test.com");
        order.setCustomerPhone("1234567890");
        order.setOrderStatus("NEW");
        order.setPaymentStatus("PENDING");
        order.setPaymentMethod("COD");
        order.setTotalAmount(new java.math.BigDecimal("1000.00"));
        order.setFinancialStatus("UNCOLLECTED");
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // --- 1. Order Status Transitions ---

    @Test
    @DisplayName("Valid transition updates status and saves order")
    void testValidTransition() {
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopId(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));

        Order result = orderService.updateOrderStatus(OWNER_ID, ORDER_ID, "PREPARING");

        assertEquals("PREPARING", result.getOrderStatus());
        verify(orderRepository).save(order);
        verify(activityLogger).logActivity(eq(OWNER_ID), eq(SHOP_ID), eq("ORDER_STATUS_CHANGED"), eq("ORDER"), eq(ORDER_ID), contains("PREPARING"));
    }

    @Test
    @DisplayName("Invalid transition throws exception and does not save")
    void testInvalidTransition() {
        order.setOrderStatus("DELIVERED");
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopId(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> 
            orderService.updateOrderStatus(OWNER_ID, ORDER_ID, "PREPARING")
        );

        assertTrue(ex.getMessage().contains("Invalid status transition"));
        verify(orderRepository, never()).save(any());
        verify(emailService, never()).sendEmail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Terminal states cannot be modified")
    void testTerminalStateCannotTransition() {
        order.setOrderStatus("COMPLETED");
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopId(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> 
            orderService.updateOrderStatus(OWNER_ID, ORDER_ID, "CANCELLED")
        );

        assertTrue(ex.getMessage().contains("terminal state"));
        verify(orderRepository, never()).save(any());
    }

    // --- 2. Payment Status Updates & Containment ---

    @Test
    @DisplayName("Update payment to PAID records manual collection in ledger and sets authoritative txn ref")
    void testUpdatePaymentToPaid() {
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopIdWithLock(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));

        OrderFinancialSummary summary = OrderFinancialSummary.builder()
                .authorizedPayable(new java.math.BigDecimal("1000.00"))
                .settledCollections(java.math.BigDecimal.ZERO)
                .settledRefunds(java.math.BigDecimal.ZERO)
                .netCollections(java.math.BigDecimal.ZERO)
                .outstandingBalance(new java.math.BigDecimal("1000.00"))
                .financialStatus("UNCOLLECTED")
                .hasDiscrepancy(false)
                .build();
        when(ledgerService.computeSummaryInternal(order)).thenReturn(summary);

        OrderPaymentTransaction tx = new OrderPaymentTransaction();
        tx.setTransactionRef("TXN-TEST-COLLECTION-001");
        when(ledgerService.recordManualCollection(
                eq(SHOP_ID), eq(ORDER_ID), eq(new java.math.BigDecimal("1000.00")),
                eq("CASH"), eq("FULL_OR_BALANCE"), eq("NOTE_123"),
                eq("MANUAL_COLLECTION_ORDER_" + ORDER_ID), any(), any(), eq("NOTE_123")))
                .thenReturn(tx);

        Order result = orderService.updatePaymentStatus(OWNER_ID, ORDER_ID, "PAID", "NOTE_123");

        assertEquals("PAID", result.getPaymentStatus());
        assertNotNull(result.getPaidAt());
        assertEquals("TXN-TEST-COLLECTION-001", result.getTransactionId());
        assertEquals("SETTLED", result.getFinancialStatus());
        verify(orderRepository).save(order);
        verify(ledgerService).recordManualCollection(
                eq(SHOP_ID), eq(ORDER_ID), eq(new java.math.BigDecimal("1000.00")),
                eq("CASH"), eq("FULL_OR_BALANCE"), eq("NOTE_123"),
                eq("MANUAL_COLLECTION_ORDER_" + ORDER_ID), any(), any(), eq("NOTE_123"));
    }

    @Test
    @DisplayName("Online gateway orders cannot be manually marked as PAID")
    void testOnlineOrderCannotBeManuallyUpdatedToPaid() {
        order.setPaymentMethod("RAZORPAY");
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopIdWithLock(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            orderService.updatePaymentStatus(OWNER_ID, ORDER_ID, "PAID", null)
        );

        assertTrue(ex.getMessage().contains("Online gateway orders cannot be manually marked as PAID"));
        verify(ledgerService, never()).recordManualCollection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Cancelled order cannot be updated with payment collection")
    void testCancelledOrderCannotBeUpdated() {
        order.setOrderStatus("CANCELLED");
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopIdWithLock(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
            orderService.updatePaymentStatus(OWNER_ID, ORDER_ID, "PAID", null)
        );

        assertTrue(ex.getMessage().contains("Cannot record payment collection on a cancelled order"));
        verify(ledgerService, never()).recordManualCollection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Manual refund status mutation is strictly rejected (refunds reserved for refund workflow)")
    void testManualRefundStatusMutationIsRejected() {
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopIdWithLock(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            orderService.updatePaymentStatus(OWNER_ID, ORDER_ID, "REFUNDED", "REFUND_ISSUED")
        );

        assertTrue(ex.getMessage().contains("Manual refund status mutation is not permitted"));
        verify(ledgerService, never()).recordManualCollection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Reverting completed payment to PENDING is strictly rejected")
    void testRevertingPaymentToPendingIsRejected() {
        order.setPaymentStatus("PAID");
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopIdWithLock(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
            orderService.updatePaymentStatus(OWNER_ID, ORDER_ID, "PENDING", null)
        );

        assertTrue(ex.getMessage().contains("Completed or recorded payment collections cannot be reverted to PENDING"));
        verify(ledgerService, never()).recordManualCollection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Already REFUNDED order throws exception and prevents duplicate refund or status changes")
    void testAlreadyRefundedOrderCannotBeChanged() {
        order.setPaymentStatus("REFUNDED");
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopIdWithLock(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
            orderService.updatePaymentStatus(OWNER_ID, ORDER_ID, "PAID", "ATTEMPT_REOPEN")
        );

        assertTrue(ex.getMessage().contains("already REFUNDED and cannot be changed"));
        verify(ledgerService, never()).recordManualCollection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("Already PAID and SETTLED order returns existing state idempotently")
    void testAlreadyPaidAndSettledReturnsIdempotently() {
        order.setPaymentStatus("PAID");
        order.setFinancialStatus("SETTLED");
        order.setTransactionId("TXN-EXISTING-001");
        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopIdWithLock(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));

        Order result = orderService.updatePaymentStatus(OWNER_ID, ORDER_ID, "PAID", null);

        assertEquals("PAID", result.getPaymentStatus());
        assertEquals("SETTLED", result.getFinancialStatus());
        assertEquals("TXN-EXISTING-001", result.getTransactionId());
        verify(ledgerService, never()).recordManualCollection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(orderRepository, never()).save(any());
    }

    // --- 3. Tenant Isolation ---

    @Test
    @DisplayName("Accessing an order not belonging to owner's shop throws exception")
    void testTenantIsolation() {
        when(shopAccessValidator.validateOrderArchiveAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopId(ORDER_ID, SHOP_ID)).thenReturn(Optional.empty());

        RuntimeException ex = assertThrows(RuntimeException.class, () -> 
            orderService.getOrderDetails(OWNER_ID, ORDER_ID)
        );

        assertEquals("Order not found or unauthorized", ex.getMessage());
    }

    // --- 4. Transaction and Notification Safety ---

    @Test
    @DisplayName("Notifications are registered but not sent until transaction commits")
    void testNotificationTransactionSafety_Commit() {
        // Activate Spring transaction sync
        TransactionSynchronizationManager.initSynchronization();

        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopId(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));

        orderService.updateOrderStatus(OWNER_ID, ORDER_ID, "PREPARING");

        // Assert no notification sent yet
        verify(emailService, never()).sendEmail(anyString(), anyString(), anyString());

        // Get the registered sync and simulate commit
        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, syncs.size());
        
        syncs.get(0).afterCommit();

        // Now notification should be sent
        verify(emailService).sendEmail(eq("customer@test.com"), anyString(), anyString());
    }

    @Test
    @DisplayName("Notifications are discarded when transaction rolls back")
    void testNotificationTransactionSafety_Rollback() {
        TransactionSynchronizationManager.initSynchronization();

        when(shopAccessValidator.validateOrderFulfillmentAccess(OWNER_ID)).thenReturn(shop);
        when(orderRepository.findByIdAndShopId(ORDER_ID, SHOP_ID)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));

        orderService.updateOrderStatus(OWNER_ID, ORDER_ID, "PREPARING");

        // Simulate rollback - just clear syncs without calling afterCommit
        TransactionSynchronizationManager.clearSynchronization();

        verify(emailService, never()).sendEmail(anyString(), anyString(), anyString());
    }
}
