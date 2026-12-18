package com.cakeplatform.api.modules.shop.service;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderItem;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.salesledger.SalesEntry;
import com.cakeplatform.api.modules.salesledger.SalesLedgerService;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.CreateManualPosSaleCommand;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.RecordCollectionCommand;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.dto.DailyDashboardDto.DailyDashboardResponse;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class OwnerDailyDashboardServiceTest {

    @Autowired
    private OwnerDailyDashboardService dailyDashboardService;

    @Autowired
    private SalesLedgerService salesLedgerService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderPaymentTransactionRepository paymentTransactionRepository;

    private Shop createShop(String suffix, String timezone) {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User owner = new User();
        owner.setFullName("Owner " + suffix);
        owner.setEmail("m3-" + suffix + "-" + uniq + "@test.com");
        owner.setPasswordHash("hashed");
        owner.setRole(com.cakeplatform.api.modules.user.UserRole.SHOP_OWNER);
        owner.setStatus(com.cakeplatform.api.modules.user.UserStatus.ACTIVE);
        owner = userRepository.save(owner);

        Shop shop = new Shop();
        shop.setOwner(owner);
        shop.setBusinessName("Bakery " + suffix + " " + uniq);
        shop.setEmail(owner.getEmail());
        shop.setAddress("123 Cake St");
        shop.setCity("Bengaluru");
        shop.setState("Karnataka");
        shop.setPincode("560001");
        shop.setTimezone(timezone);
        shop.setStatus(ShopStatus.ACTIVE);
        return shopRepository.save(shop);
    }

    private Order createOrder(Shop shop, String method, String status, String paymentStatus,
                              BigDecimal subtotal, BigDecimal discount, BigDecimal delivery) {
        Order o = new Order();
        o.setOrderNumber("ORD-M3-" + UUID.randomUUID().toString().substring(0, 8));
        o.setShop(shop);
        o.setCustomerName("Customer");
        o.setCustomerPhone("9876543210");
        o.setPaymentMethod(method);
        o.setOrderStatus(status);
        o.setPaymentStatus(paymentStatus);
        o.setSubtotal(subtotal);
        o.setDiscountAmount(discount);
        o.setDeliveryCharge(delivery);
        o.setTotalAmount(subtotal.subtract(discount).add(delivery).max(BigDecimal.ZERO));

        OrderItem item = new OrderItem();
        item.setOrder(o);
        item.setProductNameSnapshot("Chocolate Truffle");
        item.setQuantity(2);
        item.setUnitPrice(subtotal.divide(BigDecimal.valueOf(2)));
        item.setTotalPrice(subtotal);
        o.getItems().add(item);

        return orderRepository.save(o);
    }

    private OrderPaymentTransaction createTx(Order order, String entryType, String method, BigDecimal amount,
                                             Long origCollectionId, Instant effectiveAt) {
        OrderPaymentTransaction tx = new OrderPaymentTransaction();
        tx.setTransactionRef("TXN-" + UUID.randomUUID().toString().substring(0, 10));
        tx.setOrder(order);
        tx.setShop(order.getShop());
        tx.setAmount(amount);
        tx.setCurrency("INR");
        tx.setEntryType(entryType);
        tx.setPaymentMethod(method);
        tx.setCollectionPurpose("CORRECTION_REVERSAL".equals(entryType) ? "CORRECTION" : "FULL_OR_BALANCE");
        tx.setOriginalCollectionId(origCollectionId);
        tx.setGatewayProvider("ONLINE_GATEWAY".equals(method) ? "RAZORPAY" : "OFFLINE");
        tx.setIdempotencyKey("IDEM-" + UUID.randomUUID());
        tx.setProvenance("ONLINE_GATEWAY".equals(method) ? "VERIFIED_GATEWAY" : "MANUAL_RECORDED");
        tx.setEffectiveAt(effectiveAt);
        return paymentTransactionRepository.save(tx);
    }

    @Test
    @DisplayName("M3.1: Unifies reconciled orders, unreconciled orders, POS, reversals, refunds, and tenant isolation")
    void unifiesSalesCollectionsSettlementAndIsolatesTenants() {
        Shop shopA = createShop("A", "Asia/Kolkata");
        Shop shopB = createShop("B", "Asia/Kolkata");
        ZoneId zone = ZoneId.of("Asia/Kolkata");
        LocalDate today = LocalDate.now(zone);
        Instant nowInstant = today.atStartOfDay(zone).plusHours(10).toInstant();

        // 1. Reconciled online order (1000 gross, 100 disc, 50 deliv) + gateway collection 950 - reversal 150
        Order recOrder = createOrder(shopA, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("1000.00"), new BigDecimal("100.00"), new BigDecimal("50.00"));
        OrderPaymentTransaction gwCol = createTx(recOrder, "COLLECTION", "ONLINE_GATEWAY",
                new BigDecimal("950.00"), null, nowInstant);
        createTx(recOrder, "CORRECTION_REVERSAL", "ONLINE_GATEWAY",
                new BigDecimal("150.00"), gwCol.getId(), nowInstant);
        SalesEntry reconciled = salesLedgerService.reconcileOrder(shopA.getId(), recOrder.getId(), shopA.getOwner());
        assertNotNull(reconciled.getId());

        // 2. Unreconciled COD order (600 gross, 0 disc, 40 deliv) with partial cash collection 200 & refund 100
        Order unrecCod = createOrder(shopA, "COD", "CONFIRMED", "PENDING",
                new BigDecimal("600.00"), BigDecimal.ZERO, new BigDecimal("40.00"));
        OrderPaymentTransaction codCol = createTx(unrecCod, "COLLECTION", "CASH", new BigDecimal("200.00"), null, nowInstant);
        createTx(unrecCod, "REFUND", "CASH", new BigDecimal("100.00"), codCol.getId(), nowInstant);

        // 3. Cancelled order & unpaid online order (both must be excluded)
        createOrder(shopA, "COD", "CANCELLED", "PENDING",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        createOrder(shopA, "ONLINE_PAYMENT", "PENDING", "PENDING",
                new BigDecimal("700.00"), BigDecimal.ZERO, BigDecimal.ZERO);

        // 4. Manual POS QUICK_TOTAL with mixed CARD 300 + CASH 200
        salesLedgerService.createManualPosSale(shopA.getId(),
                new CreateManualPosSaleCommand("WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("500.00"), BigDecimal.ZERO, null, "M3-POS-1", List.of(),
                        List.of(
                                new RecordCollectionCommand("CARD", new BigDecimal("300.00"), "C1", "M3-COL-1"),
                                new RecordCollectionCommand("CASH", new BigDecimal("200.00"), null, "M3-COL-2")
                        )),
                shopA.getOwner());

        // 5. Shop B order (must not leak into Shop A)
        createOrder(shopB, "COD", "CONFIRMED", "PAID",
                new BigDecimal("9999.00"), BigDecimal.ZERO, BigDecimal.ZERO);

        DailyDashboardResponse res = dailyDashboardService.getDailyDashboard(shopA.getOwner().getId(), today, today);

        assertFalse(res.refundComponentAttributionSupported());
        assertEquals(3L, res.activeTransactionCount());
        assertEquals(2L, res.onlineOrderCount());
        assertEquals(1L, res.posTransactionCount());
        assertEquals(0, new BigDecimal("2100.00").compareTo(res.productGrossSales()));
        assertEquals(0, new BigDecimal("100.00").compareTo(res.productDiscounts()));
        assertEquals(0, new BigDecimal("90.00").compareTo(res.deliveryIncome()));
        assertEquals(0, new BigDecimal("100.00").compareTo(res.totalCustomerRefunds()));
        assertEquals(0, new BigDecimal("1900.00").compareTo(res.netRevenue()));

        // Collections: ONLINE_GATEWAY (950 - 150 = 800) + CASH (200 + 200 = 400) + CARD (300) = 1500
        assertEquals(0, new BigDecimal("1500.00").compareTo(res.totalCollected()));
        // Expected settlement: reconciled ONLINE_GATEWAY (800) + POS CARD (300) = 1100
        assertEquals(0, new BigDecimal("1100.00").compareTo(res.expectedSettlement()));
        assertEquals(1L, res.unitemizedQuickTotalCount());
        assertEquals(0, new BigDecimal("500.00").compareTo(res.unitemizedQuickTotalGross()));
    }

    @Test
    @DisplayName("M3.1: Rejects invalid and >366 day date ranges")
    void rejectsInvalidDateRanges() {
        Shop shop = createShop("DR", "Asia/Kolkata");
        LocalDate today = LocalDate.now();
        assertThrows(IllegalArgumentException.class,
                () -> dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), today, today.minusDays(1)));
        assertThrows(IllegalArgumentException.class,
                () -> dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), today.minusDays(366), today));
    }

    @Test
    @DisplayName("M3.1.1: Enforces SUSPENDED 403 vs EXPIRED allowed, unreconciled gateway, and over-refund discrepancy")
    void m311_accessPoliciesUnreconciledGatewayAndOverRefund() {
        Shop suspended = createShop("SUSP", "Asia/Kolkata");
        suspended.setStatus(ShopStatus.SUSPENDED);
        shopRepository.save(suspended);
        assertThrows(com.cakeplatform.api.exception.SubscriptionExpiredException.class,
                () -> dailyDashboardService.getDailyDashboard(suspended.getOwner().getId(), null, null));

        Shop expired = createShop("EXP", "Asia/Kolkata");
        expired.setStatus(ShopStatus.EXPIRED);
        shopRepository.save(expired);

        ZoneId zone = ZoneId.of("Asia/Kolkata");
        LocalDate today = LocalDate.now(zone);
        Instant nowInstant = today.atStartOfDay(zone).plusHours(11).toInstant();

        // Unreconciled online order (500 gross) with 500 gateway collection
        Order unrecGw = createOrder(expired, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        createTx(unrecGw, "COLLECTION", "ONLINE_GATEWAY", new BigDecimal("500.00"), null, nowInstant);

        // Unreconciled COD order (300 gross) with 400 cash collection & 400 refund -> 100 over-refund discrepancy
        Order overRef = createOrder(expired, "COD", "CONFIRMED", "PAID",
                new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        OrderPaymentTransaction col400 = createTx(overRef, "COLLECTION", "CASH", new BigDecimal("400.00"), null, nowInstant);
        createTx(overRef, "REFUND", "CASH", new BigDecimal("400.00"), col400.getId(), nowInstant);

        DailyDashboardResponse res = dailyDashboardService.getDailyDashboard(expired.getOwner().getId(), today, today);
        assertEquals(0, new BigDecimal("500.00").compareTo(res.pendingReconciliationGatewayAmount()));
        assertEquals(0, new BigDecimal("100.00").compareTo(res.overRefundDiscrepancyAmount()));
    }
}
