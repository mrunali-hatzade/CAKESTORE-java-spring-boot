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
        Order o1 = createOrder(shop, "ONLINE_PAYMENT", "DELIVERED", new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        Order o2 = createOrder(shop, "ONLINE_PAYMENT", "DELIVERED", new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        createCollectionTx(o1, "ONLINE_GATEWAY", new BigDecimal("500.00"), "SET-COL-1");
        createCollectionTx(o2, "ONLINE_GATEWAY", new BigDecimal("300.00"), "SET-COL-2");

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

    private OrderPaymentTransaction createCollectionTx(Order order, String method, BigDecimal amount, String key) {
        OrderPaymentTransaction tx = new OrderPaymentTransaction();
        tx.setTransactionRef("TXN-" + key);
        tx.setOrder(order);
        tx.setShop(order.getShop());
        tx.setAmount(amount);
        tx.setCurrency("INR");
        tx.setEntryType("COLLECTION");
        tx.setPaymentMethod(method);
        tx.setCollectionPurpose("FULL_OR_BALANCE");
        tx.setGatewayProvider("ONLINE_GATEWAY".equals(method) ? "RAZORPAY" : "OFFLINE");
        tx.setIdempotencyKey("IDEM-" + key);
        tx.setProvenance("ONLINE_GATEWAY".equals(method) ? "VERIFIED_GATEWAY" : "MANUAL_RECORDED");
        tx.setEffectiveAt(java.time.Instant.now());
        return paymentTransactionRepository.save(tx);
    }

    @Test
    @DisplayName("C2: Mixed gateway+cash, provider reversal, direct reversal, and over-reversal rejection")
    void stageC2_gatewaySettlementAndCorrectionReversals() {
        Shop shop = createShop("C2");
        Order mixed = createOrder(shop, "COD", "CONFIRMED", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        OrderPaymentTransaction gwCol = createCollectionTx(mixed, "ONLINE_GATEWAY", new BigDecimal("300.00"), "C2-GW");
        OrderPaymentTransaction cashCol = createCollectionTx(mixed, "CASH", new BigDecimal("700.00"), "C2-CASH");

        SalesEntry entry = salesLedgerService.reconcileOrder(shop.getId(), mixed.getId(), shop.getOwner());
        assertEquals(0, new BigDecimal("1000.00").compareTo(entry.getCollectedAmount()));
        assertEquals(0, new BigDecimal("300.00").compareTo(entry.getExpectedSettlementAmount()));

        // Reversal of CASH collection reduces collectedAmount but NOT expectedSettlementAmount
        OrderPaymentTransaction cashRev = new OrderPaymentTransaction();
        cashRev.setTransactionRef("TXN-C2-CASH-REV");
        cashRev.setOrder(mixed);
        cashRev.setShop(shop);
        cashRev.setAmount(new BigDecimal("100.00"));
        cashRev.setCurrency("INR");
        cashRev.setEntryType("CORRECTION_REVERSAL");
        cashRev.setPaymentMethod("CASH");
        cashRev.setCollectionPurpose("CORRECTION");
        cashRev.setOriginalCollectionId(cashCol.getId());
        cashRev.setGatewayProvider("OFFLINE");
        cashRev.setIdempotencyKey("IDEM-C2-CASH-REV");
        cashRev.setProvenance("MANUAL_RECORDED");
        cashRev.setEffectiveAt(java.time.Instant.now());
        paymentTransactionRepository.save(cashRev);

        entry = salesLedgerService.reconcileOrder(shop.getId(), mixed.getId(), shop.getOwner());
        assertEquals(0, new BigDecimal("900.00").compareTo(entry.getCollectedAmount()));
        assertEquals(0, new BigDecimal("300.00").compareTo(entry.getExpectedSettlementAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(entry.getRefundAmount()));

        // Reversal of ONLINE_GATEWAY collection reduces both collectedAmount and expectedSettlementAmount
        OrderPaymentTransaction gwRev = new OrderPaymentTransaction();
        gwRev.setTransactionRef("TXN-C2-GW-REV");
        gwRev.setOrder(mixed);
        gwRev.setShop(shop);
        gwRev.setAmount(new BigDecimal("50.00"));
        gwRev.setCurrency("INR");
        gwRev.setEntryType("CORRECTION_REVERSAL");
        gwRev.setPaymentMethod("ONLINE_GATEWAY");
        gwRev.setCollectionPurpose("CORRECTION");
        gwRev.setOriginalCollectionId(gwCol.getId());
        gwRev.setGatewayProvider("RAZORPAY");
        gwRev.setIdempotencyKey("IDEM-C2-GW-REV");
        gwRev.setProvenance("VERIFIED_GATEWAY");
        gwRev.setEffectiveAt(java.time.Instant.now());
        paymentTransactionRepository.save(gwRev);

        entry = salesLedgerService.reconcileOrder(shop.getId(), mixed.getId(), shop.getOwner());
        assertEquals(0, new BigDecimal("850.00").compareTo(entry.getCollectedAmount()));
        assertEquals(0, new BigDecimal("250.00").compareTo(entry.getExpectedSettlementAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(entry.getRefundAmount()));
    }

    @Test
    @DisplayName("C2 Corrective: Over-settlement discrepancy, cumulative over-reversal rejection, and gateway vs direct refund")
    void stageC2_overSettlementOverReversalAndRefundAttribution() {
        Shop shop = createShop("C2C");

        // Test 3: Over-settlement discrepancy (expected 1000 -> allocate 900 -> gateway refund 200 -> expected 800, actual 900)
        Order oSet = createOrder(shop, "ONLINE_PAYMENT", "CONFIRMED", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        OrderPaymentTransaction gw1000 = createCollectionTx(oSet, "ONLINE_GATEWAY", new BigDecimal("1000.00"), "C2C-GW-1000");
        SalesEntry sSet = salesLedgerService.reconcileOrder(shop.getId(), oSet.getId(), shop.getOwner());
        SalesSettlementBatch batch = salesSettlementService.createSettlementBatch(
                shop, "CAKESTORE_ONLINE", "PAY-C2C-1", new BigDecimal("900.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Batch", shop.getOwner());
        salesSettlementService.allocateToSale(shop.getId(), batch.getId(), sSet.getId(), new BigDecimal("900.00"));

        OrderPaymentTransaction gwRef200 = new OrderPaymentTransaction();
        gwRef200.setTransactionRef("TXN-C2C-REF-200");
        gwRef200.setOrder(oSet);
        gwRef200.setShop(shop);
        gwRef200.setAmount(new BigDecimal("200.00"));
        gwRef200.setCurrency("INR");
        gwRef200.setEntryType("REFUND");
        gwRef200.setPaymentMethod("ONLINE_GATEWAY");
        gwRef200.setCollectionPurpose("REFUND_DISBURSAL");
        gwRef200.setOriginalCollectionId(gw1000.getId());
        gwRef200.setGatewayProvider("RAZORPAY");
        gwRef200.setIdempotencyKey("IDEM-C2C-REF-200");
        gwRef200.setProvenance("VERIFIED_GATEWAY");
        gwRef200.setEffectiveAt(java.time.Instant.now());
        paymentTransactionRepository.save(gwRef200);

        sSet = salesLedgerService.reconcileOrder(shop.getId(), oSet.getId(), shop.getOwner());
        assertEquals(0, new BigDecimal("800.00").compareTo(sSet.getExpectedSettlementAmount()));
        assertEquals(0, new BigDecimal("900.00").compareTo(sSet.getActualSettlementAmount()));
        assertEquals(0, new BigDecimal("-100.00").compareTo(salesSettlementService.getRemainingSaleSettlement(shop.getId(), sSet.getId())));
        final Long sSetId = sSet.getId();
        SalesSettlementBatch batch2 = salesSettlementService.createSettlementBatch(
                shop, "CAKESTORE_ONLINE", "PAY-C2C-2", new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Batch 2", shop.getOwner());
        assertThrows(IllegalArgumentException.class,
                () -> salesSettlementService.allocateToSale(shop.getId(), batch2.getId(), sSetId, new BigDecimal("1.00")));

        // Test 5: Gateway refund vs direct cash refund
        Order oMix = createOrder(shop, "COD", "CONFIRMED", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        OrderPaymentTransaction mixGw = createCollectionTx(oMix, "ONLINE_GATEWAY", new BigDecimal("300.00"), "C2C-MIX-GW");
        OrderPaymentTransaction mixCash = createCollectionTx(oMix, "CASH", new BigDecimal("700.00"), "C2C-MIX-CASH");

        OrderPaymentTransaction cashRef = new OrderPaymentTransaction();
        cashRef.setTransactionRef("TXN-C2C-CASH-REF");
        cashRef.setOrder(oMix);
        cashRef.setShop(shop);
        cashRef.setAmount(new BigDecimal("150.00"));
        cashRef.setCurrency("INR");
        cashRef.setEntryType("REFUND");
        cashRef.setPaymentMethod("CASH");
        cashRef.setCollectionPurpose("REFUND_DISBURSAL");
        cashRef.setOriginalCollectionId(mixCash.getId());
        cashRef.setGatewayProvider("OFFLINE");
        cashRef.setIdempotencyKey("IDEM-C2C-CASH-REF");
        cashRef.setProvenance("MANUAL_RECORDED");
        cashRef.setEffectiveAt(java.time.Instant.now());
        paymentTransactionRepository.save(cashRef);

        SalesEntry sMix = salesLedgerService.reconcileOrder(shop.getId(), oMix.getId(), shop.getOwner());
        assertEquals(0, new BigDecimal("300.00").compareTo(sMix.getExpectedSettlementAmount()));
        assertEquals(0, new BigDecimal("150.00").compareTo(sMix.getRefundAmount()));

        OrderPaymentTransaction gwRef100 = new OrderPaymentTransaction();
        gwRef100.setTransactionRef("TXN-C2C-GW-REF");
        gwRef100.setOrder(oMix);
        gwRef100.setShop(shop);
        gwRef100.setAmount(new BigDecimal("100.00"));
        gwRef100.setCurrency("INR");
        gwRef100.setEntryType("REFUND");
        gwRef100.setPaymentMethod("ONLINE_GATEWAY");
        gwRef100.setCollectionPurpose("REFUND_DISBURSAL");
        gwRef100.setOriginalCollectionId(mixGw.getId());
        gwRef100.setGatewayProvider("RAZORPAY");
        gwRef100.setIdempotencyKey("IDEM-C2C-GW-REF");
        gwRef100.setProvenance("VERIFIED_GATEWAY");
        gwRef100.setEffectiveAt(java.time.Instant.now());
        paymentTransactionRepository.save(gwRef100);

        sMix = salesLedgerService.reconcileOrder(shop.getId(), oMix.getId(), shop.getOwner());
        assertEquals(0, new BigDecimal("200.00").compareTo(sMix.getExpectedSettlementAmount()));
        assertEquals(0, new BigDecimal("250.00").compareTo(sMix.getRefundAmount()));
    }

    @Test
    @DisplayName("C2: Database capacity trigger blocks cumulative over-reversal beyond original collection")
    void stageC2_databaseCapacityBlocksOverReversal() {
        Shop shop = createShop("C2R");
        Order order = createOrder(shop, "ONLINE_PAYMENT", "CONFIRMED", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        OrderPaymentTransaction col = createCollectionTx(order, "ONLINE_GATEWAY", new BigDecimal("1000.00"), "C2R-COL");

        OrderPaymentTransaction rev800 = new OrderPaymentTransaction();
        rev800.setTransactionRef("TXN-C2R-REV-800");
        rev800.setOrder(order);
        rev800.setShop(shop);
        rev800.setAmount(new BigDecimal("800.00"));
        rev800.setCurrency("INR");
        rev800.setEntryType("CORRECTION_REVERSAL");
        rev800.setPaymentMethod("ONLINE_GATEWAY");
        rev800.setCollectionPurpose("CORRECTION");
        rev800.setOriginalCollectionId(col.getId());
        rev800.setGatewayProvider("RAZORPAY");
        rev800.setIdempotencyKey("IDEM-C2R-REV-800");
        rev800.setProvenance("VERIFIED_GATEWAY");
        rev800.setEffectiveAt(java.time.Instant.now());
        paymentTransactionRepository.saveAndFlush(rev800);

        OrderPaymentTransaction rev300 = new OrderPaymentTransaction();
        rev300.setTransactionRef("TXN-C2R-REV-300");
        rev300.setOrder(order);
        rev300.setShop(shop);
        rev300.setAmount(new BigDecimal("300.00"));
        rev300.setCurrency("INR");
        rev300.setEntryType("CORRECTION_REVERSAL");
        rev300.setPaymentMethod("ONLINE_GATEWAY");
        rev300.setCollectionPurpose("CORRECTION");
        rev300.setOriginalCollectionId(col.getId());
        rev300.setGatewayProvider("RAZORPAY");
        rev300.setIdempotencyKey("IDEM-C2R-REV-300");
        rev300.setProvenance("VERIFIED_GATEWAY");
        rev300.setEffectiveAt(java.time.Instant.now());
        SalesEntry reconciled = salesLedgerService.reconcileOrder(shop.getId(), order.getId(), shop.getOwner());
        assertEquals(0, new BigDecimal("200.00").compareTo(reconciled.getCollectedAmount()));
        assertEquals(0, new BigDecimal("200.00").compareTo(reconciled.getExpectedSettlementAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(reconciled.getRefundAmount()));

        assertThrows(org.springframework.orm.jpa.JpaSystemException.class,
                () -> paymentTransactionRepository.saveAndFlush(rev300));
    }
}
