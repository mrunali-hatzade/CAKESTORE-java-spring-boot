package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@ActiveProfiles("test")
@Transactional
class SalesLedgerServiceIntegrationTest {

    @Autowired
    private SalesLedgerService salesLedgerService;

    @Autowired
    private SalesSettlementService salesSettlementService;

    @Autowired
    private SalesEntryRepository salesEntryRepository;

    @Autowired
    private SalesLedgerAdjustmentRepository adjustmentRepository;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderPaymentTransactionRepository paymentTransactionRepository;

    private Shop createShop(String label) {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User owner = new User();
        owner.setEmail("m12." + label + "." + uniq + "@cakestore.test");
        owner.setFullName("M1.2 " + label);
        owner.setPasswordHash("hashed");
        owner.setRole(UserRole.SHOP_OWNER);
        owner.setStatus(UserStatus.ACTIVE);
        owner = userRepository.save(owner);

        Shop shop = new Shop();
        shop.setOwner(owner);
        shop.setBusinessName("M1.2 Bakery " + label + " " + uniq);
        shop.setStatus(ShopStatus.ACTIVE);
        return shopRepository.save(shop);
    }

    private Order createOrder(Shop shop, String paymentMethod, String status, BigDecimal subtotal, BigDecimal discount, BigDecimal delivery) {
        Order order = new Order();
        order.setShop(shop);
        order.setOrderNumber("ORD-M12-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        order.setCustomerName("Test Buyer");
        order.setCustomerPhone("9876500000");
        order.setPaymentMethod(paymentMethod);
        order.setPaymentStatus("PENDING");
        order.setOrderStatus(status);
        order.setSubtotal(subtotal);
        order.setDiscountAmount(discount);
        order.setDeliveryCharge(delivery);
        order.setTotalAmount(subtotal.subtract(discount).add(delivery));
        return orderRepository.save(order);
    }

    @Test
    @DisplayName("M1.2: Reconciles order idempotently, preserves NULL tax, separates COD collection from settlement, and enforces tenant isolation")
    void reconcilesOrderIdempotentlyAndSeparatesCodFromSettlement() {
        Shop shopA = createShop("A");
        Shop shopB = createShop("B");

        Order codOrder = createOrder(shopA, "COD", "DELIVERED",
                new BigDecimal("1000.00"), new BigDecimal("100.00"), new BigDecimal("50.00"));

        // Customer paid COD (COLLECTION), but bakery has NOT received settlement yet
        OrderPaymentTransaction col = new OrderPaymentTransaction();
        col.setOrder(codOrder);
        col.setShop(shopA);
        col.setTransactionRef("TXN-COL-" + UUID.randomUUID().toString().substring(0, 6));
        col.setEntryType("COLLECTION");
        col.setPaymentMethod("CASH");
        col.setGatewayProvider("CASH_MANUAL");
        col.setIdempotencyKey("IDEM-COL-" + UUID.randomUUID().toString().substring(0, 8));
        col.setAmount(new BigDecimal("950.00"));
        col.setEffectiveAt(Instant.now());
        paymentTransactionRepository.save(col);

        SalesEntry first = salesLedgerService.reconcileOrder(shopA.getId(), codOrder.getId(), shopA.getOwner());
        SalesEntry second = salesLedgerService.reconcileOrder(shopA.getId(), codOrder.getId(), shopA.getOwner());

        assertEquals(first.getId(), second.getId(), "Repeated reconciliation must not duplicate SalesEntry");
        assertEquals("CAKESTORE_COD", first.getSourceChannel());
        assertNull(first.getTaxAmount(), "Unknown historical tax must remain NULL");
        assertEquals(0, new BigDecimal("900.00").compareTo(first.getNetRevenue())); // 1000 - 100 (delivery excluded)
        assertEquals(0, new BigDecimal("950.00").compareTo(first.getCollectedAmount()));
        assertEquals(0, new BigDecimal("0.00").compareTo(first.getActualSettlementAmount()),
                "COD collection must not mark bakery settlement as received");

        // Cross-tenant reconciliation must fail
        assertThrows(IllegalArgumentException.class,
                () -> salesLedgerService.reconcileOrder(shopB.getId(), codOrder.getId(), shopB.getOwner()));
    }

    @Test
    @DisplayName("M1.2: Supports partial refunds idempotently and zeroes net revenue on cancelled orders")
    void handlesPartialRefundsIdempotentlyAndCancelledOrders() {
        Shop shop = createShop("REF");
        Order order = createOrder(shop, "ONLINE", "CONFIRMED",
                new BigDecimal("800.00"), new BigDecimal("50.00"), BigDecimal.ZERO);

        SalesEntry entry = salesLedgerService.reconcileOrder(shop.getId(), order.getId(), shop.getOwner());

        SalesLedgerAdjustment adj1 = salesLedgerService.recordRefundAdjustment(
                shop.getId(), entry.getId(), new BigDecimal("200.00"), null, "Partial refund", "RFD-KEY-1", shop.getOwner());
        SalesLedgerAdjustment adj2 = salesLedgerService.recordRefundAdjustment(
                shop.getId(), entry.getId(), new BigDecimal("200.00"), null, "Partial refund retry", "RFD-KEY-1", shop.getOwner());

        assertEquals(adj1.getId(), adj2.getId(), "Duplicate idempotency key must reuse existing adjustment");

        SalesEntry updated = salesLedgerService.getSalesEntry(shop.getId(), entry.getId());
        assertEquals(0, new BigDecimal("200.00").compareTo(updated.getRefundAmount()));
        assertEquals(0, new BigDecimal("550.00").compareTo(updated.getNetRevenue())); // 800 - 50 - 200

        // Cancelled order contributes 0 to net revenue
        Order cancelled = createOrder(shop, "COD", "CANCELLED",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        SalesEntry cancelledEntry = salesLedgerService.reconcileOrder(shop.getId(), cancelled.getId(), shop.getOwner());
        assertEquals("CANCELLED", cancelledEntry.getStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(cancelledEntry.getNetRevenue()));
    }

    @Test
    @DisplayName("M1.2: Enforces many-to-many settlement allocation caps and prevents duplicate or over-allocations")
    void enforcesSettlementAllocationCapsAndManyToMany() {
        Shop shop = createShop("SET");
        Order o1 = createOrder(shop, "COD", "DELIVERED", new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        Order o2 = createOrder(shop, "COD", "DELIVERED", new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO);

        SalesEntry s1 = salesLedgerService.reconcileOrder(shop.getId(), o1.getId(), shop.getOwner());
        SalesEntry s2 = salesLedgerService.reconcileOrder(shop.getId(), o2.getId(), shop.getOwner());

        // Batch 1: net payout 600 -> allocate 300 to s1, 300 to s2
        SalesSettlementBatch b1 = salesSettlementService.createSettlementBatch(
                shop, "CAKESTORE_COD", "PAY-B1", new BigDecimal("600.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Batch 1", shop.getOwner());
        salesSettlementService.allocateToSale(shop.getId(), b1.getId(), s1.getId(), new BigDecimal("300.00"));
        salesSettlementService.allocateToSale(shop.getId(), b1.getId(), s2.getId(), new BigDecimal("300.00"));

        assertEquals(0, BigDecimal.ZERO.compareTo(salesSettlementService.getRemainingBatchPayout(shop.getId(), b1.getId())));

        // Duplicate batch->sale allocation rejected
        assertThrows(IllegalStateException.class,
                () -> salesSettlementService.allocateToSale(shop.getId(), b1.getId(), s1.getId(), new BigDecimal("10.00")));

        // Batch 2: net payout 250 -> allocate remaining 200 to s1, reject 250 (exceeds s1 remaining 200)
        SalesSettlementBatch b2 = salesSettlementService.createSettlementBatch(
                shop, "CAKESTORE_COD", "PAY-B2", new BigDecimal("250.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Batch 2", shop.getOwner());
        assertThrows(IllegalArgumentException.class,
                () -> salesSettlementService.allocateToSale(shop.getId(), b2.getId(), s1.getId(), new BigDecimal("250.00")));

        salesSettlementService.allocateToSale(shop.getId(), b2.getId(), s1.getId(), new BigDecimal("200.00"));
        assertEquals(0, new BigDecimal("500.00").compareTo(salesLedgerService.getSalesEntry(shop.getId(), s1.getId()).getActualSettlementAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(salesSettlementService.getRemainingSaleSettlement(shop.getId(), s1.getId())));
    }
}
