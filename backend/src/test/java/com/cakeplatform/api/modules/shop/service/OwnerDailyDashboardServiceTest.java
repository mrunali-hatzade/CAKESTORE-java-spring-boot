package com.cakeplatform.api.modules.shop.service;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderItem;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.salesledger.SalesEntry;
import com.cakeplatform.api.modules.salesledger.SalesEntryCollection;
import com.cakeplatform.api.modules.salesledger.SalesEntryCollectionRepository;
import com.cakeplatform.api.modules.salesledger.SalesEntryRepository;
import com.cakeplatform.api.modules.salesledger.SalesLedgerAdjustment;
import com.cakeplatform.api.modules.salesledger.SalesLedgerAdjustmentRepository;
import com.cakeplatform.api.modules.salesledger.SalesLedgerService;
import com.cakeplatform.api.modules.salesledger.SalesSettlementAllocation;
import com.cakeplatform.api.modules.salesledger.SalesSettlementAllocationRepository;
import com.cakeplatform.api.modules.salesledger.SalesSettlementBatch;
import com.cakeplatform.api.modules.salesledger.SalesSettlementBatchRepository;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.CreateManualPosSaleCommand;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.RecordCollectionCommand;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderPaymentTransactionRepository paymentTransactionRepository;

    @Autowired
    private SalesEntryCollectionRepository salesEntryCollectionRepository;

    @Autowired
    private SalesSettlementBatchRepository settlementBatchRepository;

    @Autowired
    private SalesSettlementAllocationRepository settlementAllocationRepository;

    @Autowired
    private SalesEntryRepository salesEntryRepository;

    @Autowired
    private SalesLedgerAdjustmentRepository adjustmentRepository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private void setOrderCreatedAtUtc(Order order, Instant utcInstant) {
        LocalDateTime utcLdt = LocalDateTime.ofInstant(utcInstant, ZoneOffset.UTC);
        order.setCreatedAt(utcLdt);
        entityManager.flush();
        entityManager.createNativeQuery("UPDATE orders SET created_at = :ts WHERE id = :id")
                .setParameter("ts", java.sql.Timestamp.valueOf(utcLdt))
                .setParameter("id", order.getId())
                .executeUpdate();
    }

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

    @Test
    @DisplayName("M3 TZ: UTC-persisted orders near midnight and crossing UTC/local calendar days respect shop timezone (IST & America/New_York)")
    void timezoneBoundary_reconciliationAndDashboardAgree() {
        assertEquals(ZoneOffset.UTC, ZoneId.systemDefault().getRules().getOffset(Instant.now()),
                "Application JVM must be pinned to canonical UTC");

        LocalDate day = LocalDate.of(2026, 12, 18);

        // --- Shop in Asia/Kolkata (UTC+05:30) ---
        Shop istShop = createShop("ISTTZ", "Asia/Kolkata");
        ZoneId ist = ZoneId.of("Asia/Kolkata");

        // 22:55:00 IST on Dec 18 == 17:25:00 UTC on Dec 18 (reconciled)
        Instant ist2255 = day.atTime(22, 55, 0).atZone(ist).toInstant();
        Order o2255 = createOrder(istShop, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        o2255.setCreatedAt(LocalDateTime.ofInstant(ist2255, ZoneOffset.UTC));
        SalesEntry s2255 = salesLedgerService.reconcileOrder(istShop.getId(), o2255.getId(), istShop.getOwner());
        assertEquals(ist2255, s2255.getSaleDate());

        // Idempotent re-reconciliation must keep the exact same saleDate and entry ID
        SalesEntry s2255Retry = salesLedgerService.reconcileOrder(istShop.getId(), o2255.getId(), istShop.getOwner());
        assertEquals(s2255.getId(), s2255Retry.getId());
        assertEquals(s2255.getSaleDate(), s2255Retry.getSaleDate());

        // 23:59:59 IST on Dec 18 == 18:29:59 UTC on Dec 18 (unreconciled COD)
        Instant ist2359 = day.atTime(23, 59, 59).atZone(ist).toInstant();
        Order o2359 = createOrder(istShop, "COD", "CONFIRMED", "PENDING",
                new BigDecimal("400.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        setOrderCreatedAtUtc(o2359, ist2359);

        // 00:00:01 IST on Dec 19 == 18:30:01 UTC on Dec 18 (same UTC day, NEXT IST business day; reconciled)
        Instant ist0000 = day.plusDays(1).atTime(0, 0, 1).atZone(ist).toInstant();
        Order o0000 = createOrder(istShop, "COD", "CONFIRMED", "PENDING",
                new BigDecimal("250.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        o0000.setCreatedAt(LocalDateTime.ofInstant(ist0000, ZoneOffset.UTC));
        SalesEntry s0000 = salesLedgerService.reconcileOrder(istShop.getId(), o0000.getId(), istShop.getOwner());
        assertEquals(ist0000, s0000.getSaleDate());

        // 02:00:00 IST on Dec 19 == 20:30:00 UTC on Dec 18 (same UTC day, NEXT IST business day; unreconciled COD)
        Instant ist0200 = day.plusDays(1).atTime(2, 0, 0).atZone(ist).toInstant();
        Order o0200 = createOrder(istShop, "COD", "CONFIRMED", "PENDING",
                new BigDecimal("150.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        setOrderCreatedAtUtc(o0200, ist0200);

        DailyDashboardResponse istToday = dailyDashboardService.getDailyDashboard(istShop.getOwner().getId(), day, day);
        assertEquals(2L, istToday.activeTransactionCount());
        assertEquals(0, new BigDecimal("1400.00").compareTo(istToday.productGrossSales()));

        DailyDashboardResponse istTomorrow = dailyDashboardService.getDailyDashboard(istShop.getOwner().getId(), day.plusDays(1), day.plusDays(1));
        assertEquals(2L, istTomorrow.activeTransactionCount());
        assertEquals(0, new BigDecimal("400.00").compareTo(istTomorrow.productGrossSales()));

        // --- Shop in America/New_York (UTC-05:00 in Dec) ---
        Shop nyShop = createShop("NYTZ", "America/New_York");
        ZoneId ny = ZoneId.of("America/New_York");

        // 22:55:00 EST on Dec 18 == 03:55:00 UTC on Dec 19 (NEXT UTC day, same EST business day; reconciled)
        Instant ny2255 = day.atTime(22, 55, 0).atZone(ny).toInstant();
        Order oNyLate = createOrder(nyShop, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("800.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        oNyLate.setCreatedAt(LocalDateTime.ofInstant(ny2255, ZoneOffset.UTC));
        SalesEntry sNyLate = salesLedgerService.reconcileOrder(nyShop.getId(), oNyLate.getId(), nyShop.getOwner());
        assertEquals(ny2255, sNyLate.getSaleDate());

        // 23:59:59 EST on Dec 18 == 04:59:59 UTC on Dec 19 (NEXT UTC day, same EST business day; unreconciled COD)
        Instant ny2359 = day.atTime(23, 59, 59).atZone(ny).toInstant();
        Order oNy2359 = createOrder(nyShop, "COD", "CONFIRMED", "PENDING",
                new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        setOrderCreatedAtUtc(oNy2359, ny2359);

        // 00:00:01 EST on Dec 19 == 05:00:01 UTC on Dec 19 (NEXT EST business day; reconciled)
        Instant ny0000 = day.plusDays(1).atTime(0, 0, 1).atZone(ny).toInstant();
        Order oNyNext = createOrder(nyShop, "COD", "CONFIRMED", "PENDING",
                new BigDecimal("200.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        oNyNext.setCreatedAt(LocalDateTime.ofInstant(ny0000, ZoneOffset.UTC));
        SalesEntry sNyNext = salesLedgerService.reconcileOrder(nyShop.getId(), oNyNext.getId(), nyShop.getOwner());
        assertEquals(ny0000, sNyNext.getSaleDate());

        DailyDashboardResponse nyToday = dailyDashboardService.getDailyDashboard(nyShop.getOwner().getId(), day, day);
        assertEquals(2L, nyToday.activeTransactionCount());
        assertEquals(0, new BigDecimal("1100.00").compareTo(nyToday.productGrossSales()));

        DailyDashboardResponse nyTomorrow = dailyDashboardService.getDailyDashboard(nyShop.getOwner().getId(), day.plusDays(1), day.plusDays(1));
        assertEquals(1L, nyTomorrow.activeTransactionCount());
        assertEquals(0, new BigDecimal("200.00").compareTo(nyTomorrow.productGrossSales()));
    }

    @Test
    @DisplayName("M3 TZ: Hibernate @CreationTimestamp persists UTC wall-clock time and reconciles cleanly")
    void hibernateCreationTimestamp_persistsInUtcAndReconcilesToShopDay() {
        Shop shop = createShop("UTCPERSIST", "America/New_York");
        Instant before = Instant.now().minusSeconds(2);
        Order persisted = createOrder(shop, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        orderRepository.flush();
        entityManager.clear();
        Order reloaded = orderRepository.findById(persisted.getId()).orElseThrow();
        Instant after = Instant.now().plusSeconds(2);

        assertNotNull(reloaded.getCreatedAt());
        Instant persistedAsUtc = reloaded.getCreatedAt().toInstant(ZoneOffset.UTC);
        assertFalse(persistedAsUtc.isBefore(before), "Order.createdAt must be generated and reloaded in UTC");
        assertFalse(persistedAsUtc.isAfter(after), "Order.createdAt must be generated and reloaded in UTC");

        SalesEntry entry = salesLedgerService.reconcileOrder(shop.getId(), reloaded.getId(), shop.getOwner());
        assertEquals(persistedAsUtc, entry.getSaleDate());

        LocalDate nyToday = LocalDate.now(ZoneId.of("America/New_York"));
        DailyDashboardResponse res = dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), nyToday, nyToday);
        assertEquals(1L, res.activeTransactionCount());
        assertEquals(0, new BigDecimal("500.00").compareTo(res.productGrossSales()));
    }

    @Test
    @DisplayName("Stage 2.1: Collection, payout, and sale-date boundaries are [start, end) and tenant-isolated")
    void stage2_1_dateBoundariesAndTenantIsolation() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        Shop shopA = createShop("21A", "Asia/Kolkata");
        Shop shopB = createShop("21B", "Asia/Kolkata");

        LocalDate targetDay = LocalDate.of(2026, 12, 10);
        Instant startInstant = targetDay.atStartOfDay(ist).toInstant();
        Instant endInstant = targetDay.plusDays(1).atStartOfDay(ist).toInstant();

        // Sale A1 on inclusive lower boundary (startInstant)
        SalesEntry entryA1 = salesLedgerService.createManualPosSale(shopA.getId(), new CreateManualPosSaleCommand(
                "WALK_IN", "QUICK_TOTAL", null, null, new BigDecimal("500.00"), BigDecimal.ZERO, null,
                null, List.of(), List.of()
        ), shopA.getOwner());
        entryA1.setSaleDate(startInstant);

        // Sale A2 on exclusive upper boundary (endInstant -> excluded from targetDay)
        SalesEntry entryA2 = salesLedgerService.createManualPosSale(shopA.getId(), new CreateManualPosSaleCommand(
                "WALK_IN", "QUICK_TOTAL", null, null, new BigDecimal("700.00"), BigDecimal.ZERO, null,
                null, List.of(), List.of()
        ), shopA.getOwner());
        entryA2.setSaleDate(endInstant);

        // Voided Sale A3 with collection inside window (must preserve real money movement in totalCollected)
        SalesEntry entryA3 = salesLedgerService.createManualPosSale(shopA.getId(), new CreateManualPosSaleCommand(
                "WALK_IN", "QUICK_TOTAL", null, null, new BigDecimal("200.00"), BigDecimal.ZERO, null,
                null, List.of(), List.of()
        ), shopA.getOwner());
        entryA3.setSaleDate(startInstant.plusSeconds(60));
        entryA3.setStatus("VOIDED");

        // Shop B overlapping sale & collection
        SalesEntry entryB = salesLedgerService.createManualPosSale(shopB.getId(), new CreateManualPosSaleCommand(
                "WALK_IN", "QUICK_TOTAL", null, null, new BigDecimal("999.00"), BigDecimal.ZERO, null,
                null, List.of(), List.of()
        ), shopB.getOwner());
        entryB.setSaleDate(startInstant);

        entityManager.flush();

        // Collections: inclusive lower, exclusive upper, voided entry collection, and Shop B isolation
        SalesEntryCollection colStart = new SalesEntryCollection();
        colStart.setShop(shopA);
        colStart.setSalesEntry(entryA1);
        colStart.setPaymentMethod("CASH");
        colStart.setCollectionSource("BAKERY_DIRECT");
        colStart.setAmount(new BigDecimal("300.00"));
        colStart.setCollectedAt(startInstant);
        salesEntryCollectionRepository.save(colStart);

        SalesEntryCollection colEnd = new SalesEntryCollection();
        colEnd.setShop(shopA);
        colEnd.setSalesEntry(entryA1);
        colEnd.setPaymentMethod("UPI");
        colEnd.setCollectionSource("BAKERY_DIRECT");
        colEnd.setAmount(new BigDecimal("200.00"));
        colEnd.setCollectedAt(endInstant);
        salesEntryCollectionRepository.save(colEnd);

        SalesEntryCollection colVoided = new SalesEntryCollection();
        colVoided.setShop(shopA);
        colVoided.setSalesEntry(entryA3);
        colVoided.setPaymentMethod("CASH");
        colVoided.setCollectionSource("BAKERY_DIRECT");
        colVoided.setAmount(new BigDecimal("150.00"));
        colVoided.setCollectedAt(startInstant.plusSeconds(120));
        salesEntryCollectionRepository.save(colVoided);

        SalesEntryCollection colShopB = new SalesEntryCollection();
        colShopB.setShop(shopB);
        colShopB.setSalesEntry(entryB);
        colShopB.setPaymentMethod("CASH");
        colShopB.setCollectionSource("BAKERY_DIRECT");
        colShopB.setAmount(new BigDecimal("888.00"));
        colShopB.setCollectedAt(startInstant.plusSeconds(120));
        salesEntryCollectionRepository.save(colShopB);

        // Settlement Batches & Allocations: NULL category + NATIVE_GATEWAY + exclusive upper boundary + Shop B
        SalesSettlementBatch batchLower = new SalesSettlementBatch();
        batchLower.setShop(shopA);
        batchLower.setSourceChannel("RAZORPAY");
        batchLower.setSettlementCategory(null); // historical NULL category
        batchLower.setPayoutDate(startInstant);
        batchLower.setGrossPayoutAmount(new BigDecimal("120.00"));
        batchLower.setNetPayoutAmount(new BigDecimal("120.00"));
        batchLower = settlementBatchRepository.save(batchLower);

        SalesSettlementAllocation allocNullCat = new SalesSettlementAllocation();
        allocNullCat.setShop(shopA);
        allocNullCat.setSettlementBatch(batchLower);
        allocNullCat.setSalesEntry(entryA1);
        allocNullCat.setSettlementCategory(null);
        allocNullCat.setAllocatedAmount(new BigDecimal("120.00"));
        settlementAllocationRepository.save(allocNullCat);

        SalesSettlementBatch batchNative = new SalesSettlementBatch();
        batchNative.setShop(shopA);
        batchNative.setSourceChannel("RAZORPAY");
        batchNative.setSettlementCategory("NATIVE_GATEWAY");
        batchNative.setPayoutDate(startInstant.plusSeconds(3600));
        batchNative.setGrossPayoutAmount(new BigDecimal("80.00"));
        batchNative.setNetPayoutAmount(new BigDecimal("80.00"));
        batchNative = settlementBatchRepository.save(batchNative);

        SalesSettlementAllocation allocNative = new SalesSettlementAllocation();
        allocNative.setShop(shopA);
        allocNative.setSettlementBatch(batchNative);
        allocNative.setSalesEntry(entryA1);
        allocNative.setSettlementCategory("NATIVE_GATEWAY");
        allocNative.setAllocatedAmount(new BigDecimal("80.00"));
        settlementAllocationRepository.save(allocNative);

        SalesSettlementBatch batchUpper = new SalesSettlementBatch();
        batchUpper.setShop(shopA);
        batchUpper.setSourceChannel("ZOMATO");
        batchUpper.setSettlementCategory("AGGREGATOR");
        batchUpper.setPayoutDate(endInstant); // exclusive upper boundary
        batchUpper.setGrossPayoutAmount(new BigDecimal("500.00"));
        batchUpper.setNetPayoutAmount(new BigDecimal("500.00"));
        batchUpper = settlementBatchRepository.save(batchUpper);

        SalesSettlementAllocation allocUpper = new SalesSettlementAllocation();
        allocUpper.setShop(shopA);
        allocUpper.setSettlementBatch(batchUpper);
        allocUpper.setSalesEntry(entryA1);
        allocUpper.setSettlementCategory("AGGREGATOR");
        allocUpper.setAllocatedAmount(new BigDecimal("500.00"));
        settlementAllocationRepository.save(allocUpper);

        SalesSettlementBatch batchShopB = new SalesSettlementBatch();
        batchShopB.setShop(shopB);
        batchShopB.setSourceChannel("ZOMATO");
        batchShopB.setSettlementCategory("AGGREGATOR");
        batchShopB.setPayoutDate(startInstant);
        batchShopB.setGrossPayoutAmount(new BigDecimal("777.00"));
        batchShopB.setNetPayoutAmount(new BigDecimal("777.00"));
        batchShopB = settlementBatchRepository.save(batchShopB);

        SalesSettlementAllocation allocShopB = new SalesSettlementAllocation();
        allocShopB.setShop(shopB);
        allocShopB.setSettlementBatch(batchShopB);
        allocShopB.setSalesEntry(entryB);
        allocShopB.setSettlementCategory("AGGREGATOR");
        allocShopB.setAllocatedAmount(new BigDecimal("777.00"));
        settlementAllocationRepository.save(allocShopB);

        entityManager.flush();
        entityManager.clear();

        // Repository verification: historical NULL and NATIVE_GATEWAY remain distinguishable
        List<SalesSettlementAllocation> repoAllocs = settlementAllocationRepository
                .findAllocationsByPayoutDateWindow(shopA.getId(), startInstant, endInstant);
        assertEquals(2, repoAllocs.size());
        assertNull(repoAllocs.get(0).getSettlementCategory());
        assertEquals("NATIVE_GATEWAY", repoAllocs.get(1).getSettlementCategory());

        // Dashboard verification for Shop A on targetDay
        DailyDashboardResponse resA = dailyDashboardService.getDailyDashboard(shopA.getOwner().getId(), targetDay, targetDay);
        assertEquals(1L, resA.activeTransactionCount());
        assertEquals(1L, resA.voidedOrCancelledCount());
        assertEquals(0, new BigDecimal("500.00").compareTo(resA.productGrossSales()));
        assertEquals(0, new BigDecimal("450.00").compareTo(resA.totalCollected())); // 300 + 150 voided, excludes 200 @ endInstant and 888 Shop B
        assertEquals(0, new BigDecimal("200.00").compareTo(resA.actualSettlement())); // 120 NULL + 80 NATIVE_GATEWAY, excludes 500 @ endInstant and 777 Shop B

        // Empty date range verification (no batches, no sales, no collections)
        LocalDate emptyDay = LocalDate.of(2026, 11, 1);
        DailyDashboardResponse emptyRes = dailyDashboardService.getDailyDashboard(shopA.getOwner().getId(), emptyDay, emptyDay);
        assertEquals(0L, emptyRes.activeTransactionCount());
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.totalCollected()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.actualSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.bakeryDirectCollected()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.aggregatorCollected()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.cardAcquirerCollected()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.unknownLegacyCollected()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.expectedAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.expectedCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.actualAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.actualCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.outstandingAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.outstandingCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.overSettledAggregatorAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(emptyRes.overSettledCardAcquirerAmount()));
        assertEquals(0L, emptyRes.unresolvedLegacyFeeEntryCount());
    }

    @Test
    @DisplayName("Stage 2.1: Bulk queries eliminate N+1 scaling as entries/orders/batches grow")
    void stage2_1_bulkQueriesDoNotScaleNPlusOne() {
        Shop shop = createShop("BULK21", "Asia/Kolkata");
        LocalDate day = LocalDate.of(2026, 12, 15);
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        Instant startInstant = day.atStartOfDay(ist).toInstant();

        for (int i = 0; i < 10; i++) {
            SalesEntry se = salesLedgerService.createManualPosSale(shop.getId(), new CreateManualPosSaleCommand(
                    "WALK_IN", "QUICK_TOTAL", null, null, new BigDecimal("100.00"), BigDecimal.ZERO, null,
                    null, List.of(), List.of()
            ), shop.getOwner());
            se.setSaleDate(startInstant.plusSeconds(i * 60L));

            SalesEntryCollection col = new SalesEntryCollection();
            col.setShop(shop);
            col.setSalesEntry(se);
            col.setPaymentMethod("CASH");
            col.setCollectionSource("BAKERY_DIRECT");
            col.setAmount(new BigDecimal("100.00"));
            col.setCollectedAt(startInstant.plusSeconds(i * 60L));
            salesEntryCollectionRepository.save(col);

            SalesSettlementBatch batch = new SalesSettlementBatch();
            batch.setShop(shop);
            batch.setSourceChannel("ZOMATO");
            batch.setSettlementCategory("AGGREGATOR");
            batch.setPayoutDate(startInstant.plusSeconds(i * 60L));
            batch.setGrossPayoutAmount(new BigDecimal("50.00"));
            batch.setNetPayoutAmount(new BigDecimal("50.00"));
            batch = settlementBatchRepository.save(batch);

            SalesSettlementAllocation alloc = new SalesSettlementAllocation();
            alloc.setShop(shop);
            alloc.setSettlementBatch(batch);
            alloc.setSalesEntry(se);
            alloc.setSettlementCategory("AGGREGATOR");
            alloc.setAllocatedAmount(new BigDecimal("50.00"));
            settlementAllocationRepository.save(alloc);

            Order ord = createOrder(shop, "COD", "CONFIRMED", "PENDING",
                    new BigDecimal("200.00"), BigDecimal.ZERO, BigDecimal.ZERO);
            setOrderCreatedAtUtc(ord, startInstant.plusSeconds(i * 60L));
            createTx(ord, "COLLECTION", "CASH", new BigDecimal("200.00"), null, startInstant.plusSeconds(i * 60L));
        }

        entityManager.flush();
        entityManager.clear();

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        DailyDashboardResponse res = dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), day, day);
        long queryCount = stats.getPrepareStatementCount();

        assertEquals(20L, res.activeTransactionCount());
        assertEquals(0, new BigDecimal("3000.00").compareTo(res.totalCollected()));
        assertEquals(0, new BigDecimal("500.00").compareTo(res.actualSettlement()));
        // With 10 POS entries + 10 collections + 10 batches + 10 unreconciled orders, N+1 would be 40+ queries.
        // Bulk + date-bounded queries keep total prepared statements bounded (well under 15).
        assertTrue(queryCount <= 15, "Expected bounded bulk query count <= 15, but was " + queryCount);
    }

    @Test
    @DisplayName("Stage 2.2: Category-split collections, expected/actual settlements, distinct date bases, and legacy visibility")
    void stage2_2_categorySplitCollectionsSettlementsAndLegacyVisibility() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        Shop shop = createShop("STAGE22", "Asia/Kolkata");
        Shop otherShop = createShop("STAGE22B", "Asia/Kolkata");

        LocalDate saleDay = LocalDate.of(2026, 12, 5);
        LocalDate collectionDay = LocalDate.of(2026, 12, 6);
        LocalDate payoutDay = LocalDate.of(2026, 12, 7);

        Instant saleInstant = saleDay.atTime(10, 0).atZone(ist).toInstant();
        Instant collectionInstant = collectionDay.atTime(11, 0).atZone(ist).toInstant();
        Instant payoutInstant = payoutDay.atTime(14, 0).atZone(ist).toInstant();

        // 1. Direct bakery entry with CASH (100), UPI (150), CARD_POS (200), BAKERY_DIRECT ONLINE_GATEWAY (50)
        //    Card acquirer fee = 10 -> expectedCardAcquirerSettlement = 250 - 10 = 240
        SalesEntry directEntry = new SalesEntry();
        directEntry.setShop(shop);
        directEntry.setSourceChannel("WALK_IN");
        directEntry.setEntryMode("QUICK_TOTAL");
        directEntry.setStatus("RECORDED");
        directEntry.setGrossAmount(new BigDecimal("500.00"));
        directEntry.setFeeAttributionStatus("EXPLICIT");
        directEntry.setCardAcquirerFeeAmount(new BigDecimal("10.00"));
        directEntry.setSaleDate(saleInstant);
        directEntry = salesEntryRepository.save(directEntry);

        saveCol(shop, directEntry, "CASH", "BAKERY_DIRECT", "100.00", collectionInstant);
        saveCol(shop, directEntry, "UPI", "BAKERY_DIRECT", "150.00", collectionInstant);
        saveCol(shop, directEntry, "CARD", "BAKERY_DIRECT", "250.00", collectionInstant);
        salesLedgerService.recomputeProjections(directEntry);
        directEntry = salesEntryRepository.save(directEntry);

        // 2. Aggregator entries: ZOMATO (400), SWIGGY (300), OTHER_AGGREGATOR (100), explicit aggregator ONLINE_GATEWAY (200)
        //    Platform fee = 120, Gateway fee = 30, Deduction = 50, Recovery = 20
        //    expectedAggregatorSettlement = 1000 - 50 + 20 - 120 - 30 = 820
        SalesEntry aggEntry = new SalesEntry();
        aggEntry.setShop(shop);
        aggEntry.setSourceChannel("ZOMATO");
        aggEntry.setEntryMode("QUICK_TOTAL");
        aggEntry.setStatus("RECORDED");
        aggEntry.setGrossAmount(new BigDecimal("1000.00"));
        aggEntry.setFeeAttributionStatus("EXPLICIT");
        aggEntry.setAggregatorPlatformFeeAmount(new BigDecimal("120.00"));
        aggEntry.setAggregatorGatewayFeeAmount(new BigDecimal("30.00"));
        aggEntry.setSaleDate(saleInstant);
        aggEntry = salesEntryRepository.save(aggEntry);

        saveCol(shop, aggEntry, "OTHER", "ZOMATO", "400.00", collectionInstant);
        saveCol(shop, aggEntry, "OTHER", "SWIGGY", "300.00", collectionInstant);
        saveCol(shop, aggEntry, "OTHER", "OTHER_AGGREGATOR", "100.00", collectionInstant);
        saveCol(shop, aggEntry, "OTHER", "ONLINE_GATEWAY", "200.00", collectionInstant);

        SalesLedgerAdjustment ded = new SalesLedgerAdjustment();
        ded.setShop(shop);
        ded.setSalesEntry(aggEntry);
        ded.setAdjustmentType("SETTLEMENT_DEDUCTION");
        ded.setSettlementCategory("AGGREGATOR");
        ded.setSettlementProvider("ZOMATO");
        ded.setReason("Zomato penalty deduction");
        ded.setAmount(new BigDecimal("50.00"));
        adjustmentRepository.save(ded);

        SalesLedgerAdjustment rec = new SalesLedgerAdjustment();
        rec.setShop(shop);
        rec.setSalesEntry(aggEntry);
        rec.setAdjustmentType("SETTLEMENT_RECOVERY");
        rec.setSettlementCategory("AGGREGATOR");
        rec.setSettlementProvider("ZOMATO");
        rec.setReason("Zomato penalty recovery");
        rec.setAmount(new BigDecimal("20.00"));
        adjustmentRepository.save(rec);

        salesLedgerService.recomputeProjections(aggEntry);
        aggEntry = salesEntryRepository.save(aggEntry);

        // 3. UNKNOWN_LEGACY collection (75) + UNKNOWN_LEGACY fee entries (1 non-zero, 1 zero)
        SalesEntry legacyNonZero = new SalesEntry();
        legacyNonZero.setShop(shop);
        legacyNonZero.setSourceChannel("ZOMATO");
        legacyNonZero.setEntryMode("QUICK_TOTAL");
        legacyNonZero.setStatus("RECORDED");
        legacyNonZero.setGrossAmount(new BigDecimal("200.00"));
        legacyNonZero.setFeeAttributionStatus("UNKNOWN_LEGACY");
        legacyNonZero.setPlatformFeeAmount(new BigDecimal("25.00"));
        legacyNonZero.setSaleDate(saleInstant);
        legacyNonZero = salesEntryRepository.save(legacyNonZero);
        saveCol(shop, legacyNonZero, "OTHER", "UNKNOWN_LEGACY", "75.00", collectionInstant);

        SalesEntry legacyZero = new SalesEntry();
        legacyZero.setShop(shop);
        legacyZero.setSourceChannel("WALK_IN");
        legacyZero.setEntryMode("QUICK_TOTAL");
        legacyZero.setStatus("RECORDED");
        legacyZero.setGrossAmount(new BigDecimal("100.00"));
        legacyZero.setFeeAttributionStatus("UNKNOWN_LEGACY");
        legacyZero.setPlatformFeeAmount(BigDecimal.ZERO);
        legacyZero.setGatewayFeeAmount(BigDecimal.ZERO);
        legacyZero.setSaleDate(saleInstant);
        salesEntryRepository.save(legacyZero);

        // 4. Native CakeStore online order (must NOT inflate aggregator/card-acquirer expected or actual)
        Order nativeOrder = createOrder(shop, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        setOrderCreatedAtUtc(nativeOrder, saleInstant);
        SalesEntry nativeEntry = salesLedgerService.reconcileOrder(shop.getId(), nativeOrder.getId(), shop.getOwner());

        // 5. Settlement allocations on payoutDay:
        //    - AGGREGATOR: 900.00 (over-settled vs 820.00 -> overSettledAggregatorAmount = 80.00 on combined range)
        //    - CARD_ACQUIRER: 140.00 (outstanding vs 240.00 -> outstandingCardAcquirerSettlement = 100.00 on combined range)
        //    - Historical NULL: 60.00 (combined actualSettlement only)
        //    - NATIVE_GATEWAY: 300.00 (combined actualSettlement only)
        saveAlloc(shop, aggEntry, "ZOMATO", "AGGREGATOR", "900.00", payoutInstant);
        saveAlloc(shop, directEntry, "CARD_POS", "CARD_ACQUIRER", "140.00", payoutInstant);
        saveAlloc(shop, directEntry, "RAZORPAY", null, "60.00", payoutInstant);
        saveAlloc(shop, nativeEntry, "CAKESTORE_ONLINE", "NATIVE_GATEWAY", "300.00", payoutInstant);

        // 6. Other shop isolation data on all three days
        SalesEntry otherEntry = new SalesEntry();
        otherEntry.setShop(otherShop);
        otherEntry.setSourceChannel("ZOMATO");
        otherEntry.setEntryMode("QUICK_TOTAL");
        otherEntry.setStatus("RECORDED");
        otherEntry.setGrossAmount(new BigDecimal("999.00"));
        otherEntry.setFeeAttributionStatus("UNKNOWN_LEGACY");
        otherEntry.setPlatformFeeAmount(new BigDecimal("99.00"));
        otherEntry.setSaleDate(saleInstant);
        otherEntry = salesEntryRepository.save(otherEntry);
        saveCol(otherShop, otherEntry, "OTHER", "ZOMATO", "999.00", collectionInstant);
        saveAlloc(otherShop, otherEntry, "ZOMATO", "AGGREGATOR", "999.00", payoutInstant);

        entityManager.flush();
        entityManager.clear();

        // Check Sale-Date only (saleDay)
        DailyDashboardResponse saleDayRes = dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), saleDay, saleDay);
        assertEquals(0, new BigDecimal("820.00").compareTo(saleDayRes.expectedAggregatorSettlement()));
        assertEquals(0, new BigDecimal("240.00").compareTo(saleDayRes.expectedCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(saleDayRes.bakeryDirectCollected()));
        assertEquals(0, BigDecimal.ZERO.compareTo(saleDayRes.aggregatorCollected()));
        assertEquals(0, BigDecimal.ZERO.compareTo(saleDayRes.actualAggregatorSettlement()));
        assertEquals(1L, saleDayRes.unresolvedLegacyFeeEntryCount()); // only legacyNonZero, not legacyZero or otherShop

        // Check Collection-Date only (collectionDay)
        DailyDashboardResponse colDayRes = dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), collectionDay, collectionDay);
        assertEquals(0, new BigDecimal("500.00").compareTo(colDayRes.bakeryDirectCollected())); // 100+150+200+50
        assertEquals(0, new BigDecimal("250.00").compareTo(colDayRes.cardAcquirerCollected())); // 200+50
        assertEquals(0, new BigDecimal("1000.00").compareTo(colDayRes.aggregatorCollected())); // 400+300+100+200
        assertEquals(0, new BigDecimal("75.00").compareTo(colDayRes.unknownLegacyCollected()));
        assertEquals(0, new BigDecimal("1575.00").compareTo(colDayRes.totalCollected())); // 500 + 1000 + 75
        assertEquals(0, BigDecimal.ZERO.compareTo(colDayRes.expectedAggregatorSettlement()));

        // Check Payout-Date only (payoutDay)
        DailyDashboardResponse payDayRes = dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), payoutDay, payoutDay);
        assertEquals(0, new BigDecimal("900.00").compareTo(payDayRes.actualAggregatorSettlement()));
        assertEquals(0, new BigDecimal("140.00").compareTo(payDayRes.actualCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("1400.00").compareTo(payDayRes.actualSettlement())); // 900 + 140 + 60 + 300

        // Check Combined Range [saleDay..payoutDay] reconciliation independence
        DailyDashboardResponse fullRes = dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), saleDay, payoutDay);
        assertEquals(0, new BigDecimal("820.00").compareTo(fullRes.expectedAggregatorSettlement()));
        assertEquals(0, new BigDecimal("900.00").compareTo(fullRes.actualAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(fullRes.outstandingAggregatorSettlement()));
        assertEquals(0, new BigDecimal("80.00").compareTo(fullRes.overSettledAggregatorAmount()));

        assertEquals(0, new BigDecimal("240.00").compareTo(fullRes.expectedCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("140.00").compareTo(fullRes.actualCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("100.00").compareTo(fullRes.outstandingCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(fullRes.overSettledCardAcquirerAmount()));

        // Backward-compatible combined totals: expected = 820 + 240 = 1060, actual = 1400
        assertEquals(0, new BigDecimal("1060.00").compareTo(fullRes.expectedSettlement()));
        assertEquals(0, new BigDecimal("1400.00").compareTo(fullRes.actualSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(fullRes.outstandingSettlement()));
        assertEquals(0, new BigDecimal("340.00").compareTo(fullRes.overSettledAmount()));
    }

    @Test
    @DisplayName("Stage 3 Step 4D: Unbounded cohort reconciliation eliminates false payout-day over-settlements")
    void stage3_4d_cohortReconciliation_partialFullAndPayoutOnlyDays() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        Shop shopA = createShop("4DA", "Asia/Kolkata");
        Shop shopB = createShop("4DB", "Asia/Kolkata");

        LocalDate saleDay = LocalDate.of(2026, 12, 10);
        LocalDate colDay = LocalDate.of(2026, 12, 11);
        LocalDate payDay1 = LocalDate.of(2026, 12, 12);
        LocalDate payDay2 = LocalDate.of(2026, 12, 13);

        Instant saleAt = saleDay.atTime(10, 0).atZone(ist).toInstant();
        Instant colAt = colDay.atTime(11, 0).atZone(ist).toInstant();
        Instant pay1At = payDay1.atTime(14, 0).atZone(ist).toInstant();
        Instant pay2At = payDay2.atTime(14, 0).atZone(ist).toInstant();

        // S1: WALK_IN, expectedCardAcquirer = 500 - 20 = 480
        SalesEntry s1 = new SalesEntry();
        s1.setShop(shopA);
        s1.setSourceChannel("WALK_IN");
        s1.setEntryMode("QUICK_TOTAL");
        s1.setStatus("RECORDED");
        s1.setGrossAmount(new BigDecimal("1500.00"));
        s1.setFeeAttributionStatus("EXPLICIT");
        s1.setCardAcquirerFeeAmount(new BigDecimal("20.00"));
        s1.setSaleDate(saleAt);
        s1 = salesEntryRepository.save(s1);
        saveCol(shopA, s1, "CASH", "BAKERY_DIRECT", "400.00", colAt);
        saveCol(shopA, s1, "UPI", "BAKERY_DIRECT", "600.00", colAt);
        saveCol(shopA, s1, "CARD", "BAKERY_DIRECT", "500.00", colAt);
        salesLedgerService.recomputeProjections(s1);
        s1 = salesEntryRepository.save(s1);

        // S2: ZOMATO, expectedAggregator = 1000 - 100 + 40 - 150 - 30 = 760 (refund 200 separate)
        SalesEntry s2 = new SalesEntry();
        s2.setShop(shopA);
        s2.setSourceChannel("ZOMATO");
        s2.setEntryMode("QUICK_TOTAL");
        s2.setStatus("RECORDED");
        s2.setGrossAmount(new BigDecimal("1000.00"));
        s2.setFeeAttributionStatus("EXPLICIT");
        s2.setAggregatorPlatformFeeAmount(new BigDecimal("150.00"));
        s2.setAggregatorGatewayFeeAmount(new BigDecimal("30.00"));
        s2.setSaleDate(saleAt.plusSeconds(1800));
        s2 = salesEntryRepository.save(s2);
        saveCol(shopA, s2, "OTHER", "ZOMATO", "1000.00", colAt);

        SalesLedgerAdjustment ded = new SalesLedgerAdjustment();
        ded.setShop(shopA);
        ded.setSalesEntry(s2);
        ded.setAdjustmentType("SETTLEMENT_DEDUCTION");
        ded.setSettlementCategory("AGGREGATOR");
        ded.setSettlementProvider("ZOMATO");
        ded.setReason("Order penalty");
        ded.setAmount(new BigDecimal("100.00"));
        adjustmentRepository.save(ded);

        SalesLedgerAdjustment rec = new SalesLedgerAdjustment();
        rec.setShop(shopA);
        rec.setSalesEntry(s2);
        rec.setAdjustmentType("SETTLEMENT_RECOVERY");
        rec.setSettlementCategory("AGGREGATOR");
        rec.setSettlementProvider("ZOMATO");
        rec.setReason("Penalty reversal");
        rec.setAmount(new BigDecimal("40.00"));
        adjustmentRepository.save(rec);

        salesLedgerService.recomputeProjections(s2);
        s2 = salesEntryRepository.save(s2);

        // S3: SWIGGY, expectedAggregator = 800 - 80 = 720
        SalesEntry s3 = new SalesEntry();
        s3.setShop(shopA);
        s3.setSourceChannel("SWIGGY");
        s3.setEntryMode("QUICK_TOTAL");
        s3.setStatus("RECORDED");
        s3.setGrossAmount(new BigDecimal("800.00"));
        s3.setFeeAttributionStatus("EXPLICIT");
        s3.setAggregatorPlatformFeeAmount(new BigDecimal("80.00"));
        s3.setSaleDate(saleAt.plusSeconds(3600));
        s3 = salesEntryRepository.save(s3);
        saveCol(shopA, s3, "OTHER", "SWIGGY", "800.00", colAt);
        salesLedgerService.recomputeProjections(s3);
        s3 = salesEntryRepository.save(s3);

        // S5: Native CakeStore online order, gateway fee 10 -> expectedSettlement = 490
        Order s5Order = createOrder(shopA, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        setOrderCreatedAtUtc(s5Order, saleAt.plusSeconds(7200));
        createTx(s5Order, "COLLECTION", "ONLINE_GATEWAY", new BigDecimal("500.00"), null, colAt);
        SalesEntry s5 = salesLedgerService.reconcileOrder(shopA.getId(), s5Order.getId(), shopA.getOwner());
        s5.setGatewayFeeAmount(new BigDecimal("10.00"));
        salesLedgerService.recomputeProjections(s5);
        s5 = salesEntryRepository.save(s5);

        // Shop B overlapping data (must never leak into Shop A cohort)
        SalesEntry bEntry = new SalesEntry();
        bEntry.setShop(shopB);
        bEntry.setSourceChannel("SWIGGY");
        bEntry.setEntryMode("QUICK_TOTAL");
        bEntry.setStatus("RECORDED");
        bEntry.setGrossAmount(new BigDecimal("500.00"));
        bEntry.setFeeAttributionStatus("EXPLICIT");
        bEntry.setAggregatorPlatformFeeAmount(new BigDecimal("50.00"));
        bEntry.setSaleDate(saleAt);
        bEntry = salesEntryRepository.save(bEntry);
        saveCol(shopB, bEntry, "OTHER", "SWIGGY", "500.00", colAt);
        salesLedgerService.recomputeProjections(bEntry);
        bEntry = salesEntryRepository.save(bEntry);
        saveAlloc(shopB, bEntry, "SWIGGY", "AGGREGATOR", "450.00", pay1At);

        // Phase 1: Partial payouts on Dec 12 (S1 CARD 480, S2 AGG 500)
        saveAlloc(shopA, s1, "CARD_POS", "CARD_ACQUIRER", "480.00", pay1At);
        saveAlloc(shopA, s2, "ZOMATO", "AGGREGATOR", "500.00", pay1At);

        entityManager.flush();
        entityManager.clear();

        // Partial cohort check on Dec 10 sales
        DailyDashboardResponse dec10Partial = dailyDashboardService.getDailyDashboard(shopA.getOwner().getId(), saleDay, saleDay);
        assertEquals(0, new BigDecimal("1480.00").compareTo(dec10Partial.expectedAggregatorSettlement()));
        assertEquals(0, new BigDecimal("480.00").compareTo(dec10Partial.expectedCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("2450.00").compareTo(dec10Partial.expectedSettlement()));
        assertEquals(0, new BigDecimal("980.00").compareTo(dec10Partial.outstandingAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Partial.outstandingCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("1470.00").compareTo(dec10Partial.outstandingSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Partial.overSettledAggregatorAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Partial.overSettledCardAcquirerAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Partial.overSettledAmount()));

        // Payout-only day Dec 12: NO false over-settlement!
        DailyDashboardResponse dec12 = dailyDashboardService.getDailyDashboard(shopA.getOwner().getId(), payDay1, payDay1);
        assertEquals(0, new BigDecimal("500.00").compareTo(dec12.actualAggregatorSettlement()));
        assertEquals(0, new BigDecimal("480.00").compareTo(dec12.actualCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("980.00").compareTo(dec12.actualSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec12.outstandingAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec12.outstandingCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec12.outstandingSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec12.overSettledAggregatorAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec12.overSettledCardAcquirerAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec12.overSettledAmount()));

        // Phase 2: Final payouts on Dec 13 (S2 AGG 260, S3 AGG 720, S5 NATIVE_GATEWAY 490)
        SalesEntry s2Ref = salesEntryRepository.findById(s2.getId()).orElseThrow();
        SalesEntry s3Ref = salesEntryRepository.findById(s3.getId()).orElseThrow();
        SalesEntry s5Ref = salesEntryRepository.findById(s5.getId()).orElseThrow();
        saveAlloc(shopA, s2Ref, "ZOMATO", "AGGREGATOR", "260.00", pay2At);
        saveAlloc(shopA, s3Ref, "SWIGGY", "AGGREGATOR", "720.00", pay2At);
        saveAlloc(shopA, s5Ref, "CAKESTORE_ONLINE", "NATIVE_GATEWAY", "490.00", pay2At);

        entityManager.flush();
        entityManager.clear();

        // Second payout-only day Dec 13: NO false over-settlement!
        DailyDashboardResponse dec13 = dailyDashboardService.getDailyDashboard(shopA.getOwner().getId(), payDay2, payDay2);
        assertEquals(0, new BigDecimal("980.00").compareTo(dec13.actualAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec13.actualCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("1470.00").compareTo(dec13.actualSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec13.outstandingAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec13.outstandingCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec13.outstandingSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec13.overSettledAggregatorAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec13.overSettledCardAcquirerAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec13.overSettledAmount()));

        // Fully settled cohort on Dec 10 (unbounded cohort includes Dec 12 + Dec 13 payouts)
        DailyDashboardResponse dec10Full = dailyDashboardService.getDailyDashboard(shopA.getOwner().getId(), saleDay, saleDay);
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Full.outstandingAggregatorSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Full.outstandingCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Full.outstandingSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Full.overSettledAggregatorAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Full.overSettledCardAcquirerAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(dec10Full.overSettledAmount()));
    }

    @Test
    @DisplayName("Stage 3 Step 4D: Genuine over-settlement and NULL/NATIVE_GATEWAY cohort category isolation")
    void stage3_4d_cohortReconciliation_genuineOverSettlementAndCategoryIsolation() {
        ZoneId ist = ZoneId.of("Asia/Kolkata");
        Shop shop = createShop("4DOV", "Asia/Kolkata");
        LocalDate saleDay = LocalDate.of(2026, 12, 8);
        LocalDate payoutDay = LocalDate.of(2026, 12, 9);
        Instant saleAt = saleDay.atTime(10, 0).atZone(ist).toInstant();
        Instant payoutAt = payoutDay.atTime(15, 0).atZone(ist).toInstant();

        // Aggregator sale: expected 500, direct fixture allocation 550 (+50 genuine over-settlement)
        SalesEntry agg = new SalesEntry();
        agg.setShop(shop);
        agg.setSourceChannel("ZOMATO");
        agg.setEntryMode("QUICK_TOTAL");
        agg.setStatus("RECORDED");
        agg.setGrossAmount(new BigDecimal("550.00"));
        agg.setFeeAttributionStatus("EXPLICIT");
        agg.setAggregatorPlatformFeeAmount(new BigDecimal("50.00"));
        agg.setSaleDate(saleAt);
        agg = salesEntryRepository.save(agg);
        saveCol(shop, agg, "OTHER", "ZOMATO", "550.00", saleAt);
        salesLedgerService.recomputeProjections(agg);
        agg = salesEntryRepository.save(agg);
        saveAlloc(shop, agg, "ZOMATO", "AGGREGATOR", "550.00", payoutAt);

        // Card sale: expected 300, allocations: CARD_ACQUIRER 200 + historical NULL 100
        // NULL must NOT inflate card-acquirer cohort total -> outstandingCard = 100
        SalesEntry card = new SalesEntry();
        card.setShop(shop);
        card.setSourceChannel("WALK_IN");
        card.setEntryMode("QUICK_TOTAL");
        card.setStatus("RECORDED");
        card.setGrossAmount(new BigDecimal("300.00"));
        card.setFeeAttributionStatus("EXPLICIT");
        card.setSaleDate(saleAt);
        card = salesEntryRepository.save(card);
        saveCol(shop, card, "CARD", "BAKERY_DIRECT", "300.00", saleAt);
        salesLedgerService.recomputeProjections(card);
        card = salesEntryRepository.save(card);
        saveAlloc(shop, card, "CARD_POS", "CARD_ACQUIRER", "200.00", payoutAt);
        saveAlloc(shop, card, "RAZORPAY", null, "100.00", payoutAt);

        // Native order: expected 400, allocation NATIVE_GATEWAY 400 (must NOT affect AGGREGATOR or CARD_ACQUIRER)
        Order ord = createOrder(shop, "ONLINE_PAYMENT", "CONFIRMED", "PAID",
                new BigDecimal("400.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        setOrderCreatedAtUtc(ord, saleAt);
        createTx(ord, "COLLECTION", "ONLINE_GATEWAY", new BigDecimal("400.00"), null, saleAt);
        SalesEntry nat = salesLedgerService.reconcileOrder(shop.getId(), ord.getId(), shop.getOwner());
        saveAlloc(shop, nat, "CAKESTORE_ONLINE", "NATIVE_GATEWAY", "400.00", payoutAt);

        entityManager.flush();
        entityManager.clear();

        // Check saleDay cohort (payouts occurred on payoutDay!)
        DailyDashboardResponse res = dailyDashboardService.getDailyDashboard(shop.getOwner().getId(), saleDay, saleDay);
        assertEquals(0, new BigDecimal("500.00").compareTo(res.expectedAggregatorSettlement()));
        assertEquals(0, new BigDecimal("300.00").compareTo(res.expectedCardAcquirerSettlement()));
        assertEquals(0, new BigDecimal("1200.00").compareTo(res.expectedSettlement())); // 500 + 300 + 400
        assertEquals(0, BigDecimal.ZERO.compareTo(res.actualSettlement())); // payout was on payoutDay

        assertEquals(0, BigDecimal.ZERO.compareTo(res.outstandingAggregatorSettlement()));
        assertEquals(0, new BigDecimal("50.00").compareTo(res.overSettledAggregatorAmount()));
        assertEquals(0, new BigDecimal("100.00").compareTo(res.outstandingCardAcquirerSettlement()));
        assertEquals(0, BigDecimal.ZERO.compareTo(res.overSettledCardAcquirerAmount()));
        assertEquals(0, BigDecimal.ZERO.compareTo(res.outstandingSettlement()));
        assertEquals(0, new BigDecimal("50.00").compareTo(res.overSettledAmount())); // 1250 - 1200
    }

    private void saveCol(Shop shop, SalesEntry entry, String method, String source, String amount, Instant at) {
        SalesEntryCollection col = new SalesEntryCollection();
        col.setShop(shop);
        col.setSalesEntry(entry);
        col.setPaymentMethod(method);
        col.setCollectionSource(source);
        col.setAmount(new BigDecimal(amount));
        col.setCollectedAt(at);
        salesEntryCollectionRepository.save(col);
    }

    private void saveAlloc(Shop shop, SalesEntry entry, String channel, String category, String amount, Instant payoutAt) {
        SalesSettlementBatch batch = new SalesSettlementBatch();
        batch.setShop(shop);
        batch.setSourceChannel(channel);
        batch.setSettlementCategory(category);
        batch.setPayoutDate(payoutAt);
        batch.setGrossPayoutAmount(new BigDecimal(amount));
        batch.setNetPayoutAmount(new BigDecimal(amount));
        batch = settlementBatchRepository.save(batch);

        SalesSettlementAllocation alloc = new SalesSettlementAllocation();
        alloc.setShop(shop);
        alloc.setSettlementBatch(batch);
        alloc.setSalesEntry(entry);
        alloc.setSettlementCategory(category);
        alloc.setAllocatedAmount(new BigDecimal(amount));
        settlementAllocationRepository.save(alloc);
    }
}
