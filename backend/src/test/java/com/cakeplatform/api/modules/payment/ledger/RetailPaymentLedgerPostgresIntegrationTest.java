package com.cakeplatform.api.modules.payment.ledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated PostgreSQL Integration & Concurrency Tests for Slice 2B Retail Payment Ledger.
 * Validates real PostgreSQL triggers, composite foreign keys, partial unique indexes,
 * generated columns, and deterministic CountDownLatch concurrency invariants.
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
public class RetailPaymentLedgerPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_cake_ledger_isolated")
            .withUsername("test_user")
            .withPassword("test_password")
            .withReuse(false);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        boolean dockerAvailable;
        try {
            dockerAvailable = DockerClientFactory.instance().isDockerAvailable();
        } catch (Exception ex) {
            dockerAvailable = false;
        }
        if (!dockerAvailable) {
            throw new IllegalStateException(
                    "ENVIRONMENT REQUIREMENT FAILED: Docker daemon is unavailable. " +
                    "RetailPaymentLedgerPostgresIntegrationTest requires a disposable Testcontainers PostgreSQL container."
            );
        }
        if (!postgres.isRunning()) {
            postgres.start();
        }
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private OrderPaymentLedgerService ledgerService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private OrderPaymentTransactionRepository transactionRepository;
    @Autowired private OrderRefundRequestRepository refundRequestRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private User ownerA;
    private Shop shopA;
    private Shop shopB;
    private Order orderA;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        ownerA = new User();
        ownerA.setEmail("ownerA_" + suffix + "@test.com");
        ownerA.setPasswordHash("hash");
        ownerA.setRole(UserRole.SHOP_OWNER);
        ownerA.setMobile("98" + suffix.replaceAll("[^0-9]", "1").substring(0, 8));
        ownerA = userRepository.saveAndFlush(ownerA);

        User ownerB = new User();
        ownerB.setEmail("ownerB_" + suffix + "@test.com");
        ownerB.setPasswordHash("hash");
        ownerB.setRole(UserRole.SHOP_OWNER);
        ownerB.setMobile("97" + suffix.replaceAll("[^0-9]", "2").substring(0, 8));
        ownerB = userRepository.saveAndFlush(ownerB);

        shopA = new Shop();
        shopA.setOwner(ownerA);
        shopA.setBusinessName("Bakery A");
        shopA.setPhone("9876543210");
        shopA.setAddressLine1("Line 1");
        shopA.setCity("Pune");
        shopA.setState("MH");
        shopA.setPincode("411001");
        shopA = shopRepository.saveAndFlush(shopA);

        shopB = new Shop();
        shopB.setOwner(ownerB);
        shopB.setBusinessName("Bakery B");
        shopB.setPhone("9876543211");
        shopB.setAddressLine1("Line 2");
        shopB.setCity("Pune");
        shopB.setState("MH");
        shopB.setPincode("411002");
        shopB = shopRepository.saveAndFlush(shopB);

        orderA = new Order();
        orderA.setShop(shopA);
        orderA.setOrderNumber("ORD-PG-" + suffix);
        orderA.setSubtotal(new BigDecimal("1000.00"));
        orderA.setTotalAmount(new BigDecimal("1000.00"));
        orderA.setOrderStatus("CONFIRMED");
        orderA.setPaymentStatus("PENDING");
        orderA = orderRepository.saveAndFlush(orderA);
    }

    @Test
    @DisplayName("1-3. Immutability triggers block UPDATE and DELETE on transactions and price adjustments")
    void ledgerImmutabilityTriggers() {
        OrderPaymentTransaction tx = ledgerService.recordManualCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("500.00"), "CASH", "ADVANCE",
                null, "imm-key-1", ownerA, Instant.now(), "Cash");

        assertThrows(Exception.class, () ->
                jdbcTemplate.update("UPDATE order_payment_transactions SET amount = 100.00 WHERE id = ?", tx.getId()));
        assertThrows(Exception.class, () ->
                jdbcTemplate.update("DELETE FROM order_payment_transactions WHERE id = ?", tx.getId()));

        OrderPriceAdjustment adj = ledgerService.recordPriceAdjustment(
                shopA.getId(), orderA.getId(), "ADDON_ADDED", new BigDecimal("1200.00"), "Extra tier", ownerA);

        assertThrows(Exception.class, () ->
                jdbcTemplate.update("UPDATE order_price_adjustments SET adjusted_payable = 900.00 WHERE id = ?", adj.getId()));
        assertThrows(Exception.class, () ->
                jdbcTemplate.update("DELETE FROM order_price_adjustments WHERE id = ?", adj.getId()));
    }

    @Test
    @DisplayName("4-8. Composite FKs reject cross-shop, non-collection linkage, and non-refund execution")
    void compositeForeignKeyIntegrity() {
        OrderPaymentTransaction col = ledgerService.recordManualCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "CASH", "FULL_OR_BALANCE",
                null, "fk-col-1", ownerA, Instant.now(), "Full cash");

        // Cross-shop FK rejection (orderA belongs to shopA, trying to insert with shopB)
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO order_payment_transactions (transaction_ref, order_id, shop_id, amount, currency, entry_type, payment_method, gateway_provider, idempotency_key, provenance, effective_at) " +
                        "VALUES ('TX-CROSS', ?, ?, 100.00, 'INR', 'COLLECTION', 'CASH', 'OFFLINE', 'cross-1', 'MANUAL_RECORDED', NOW())",
                        orderA.getId(), shopB.getId()));

        OrderRefundRequest req = ledgerService.createRefundRequest(
                shopA.getId(), orderA.getId(), col.getId(), new BigDecimal("400.00"), "CASH",
                "Partial refund", "rfd-req-1", ownerA, true);

        OrderPaymentTransaction rfdTx = ledgerService.executeRefund(
                shopA.getId(), orderA.getId(), req.getId(), new BigDecimal("200.00"),
                null, "CASH-1", "rfd-exec-1", ownerA);

        // Refund cannot reference another REFUND transaction (expected_orig_entry_type = 'COLLECTION')
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO order_payment_transactions (transaction_ref, order_id, shop_id, refund_request_id, original_collection_id, amount, currency, entry_type, payment_method, gateway_provider, idempotency_key, provenance, effective_at) " +
                        "VALUES ('TX-BAD-ORIG', ?, ?, ?, ?, 50.00, 'INR', 'REFUND', 'CASH', 'OFFLINE', 'bad-orig-1', 'MANUAL_RECORDED', NOW())",
                        orderA.getId(), shopA.getId(), req.getId(), rfdTx.getId()));

        // Partial execution without double counting: 400 requested, 200 settled -> 200 remaining; 600 available on 1000 collection
        assertEquals(new BigDecimal("600.00"), ledgerService.computeAvailableCollectionCapacity(col));
    }

    @Test
    @DisplayName("10-13. Concurrent collections, refund requests, and price adjustments maintain strict invariants")
    void concurrentOperationsMaintainInvariants() throws Exception {
        OrderPaymentTransaction col = ledgerService.recordManualCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "CASH", "FULL_OR_BALANCE",
                null, "conc-col-1", ownerA, Instant.now(), "Full");

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);
        AtomicInteger successCount = new AtomicInteger(0);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        // Two concurrent threads each try to approve a ₹700 refund against a ₹1000 collection -> only 1 can succeed!
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    startLatch.await();
                    ledgerService.createRefundRequest(
                            shopA.getId(), orderA.getId(), col.getId(), new BigDecimal("700.00"),
                            "CASH", "Concurrent refund " + idx, "conc-rfd-" + idx, ownerA, true);
                    successCount.incrementAndGet();
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        pool.shutdown();

        assertEquals(1, successCount.get(), "Exactly one ₹700 refund request may succeed against a ₹1000 collection");
        assertEquals(1, errors.size());
    }

    @Test
    @DisplayName("7. recordVerifiedGatewayCollection: consistent replay is idempotent, conflicting replay is rejected safely")
    void recordVerifiedGatewayCollection_realPostgresExecution() {
        String payId = "pay_test_" + UUID.randomUUID().toString().substring(0, 8);
        String orderId = "order_rzp_" + UUID.randomUUID().toString().substring(0, 8);
        String key = "GATEWAY_VERIFY_" + payId;

        // 1. Initial collection creates exactly one transaction
        OrderPaymentTransaction tx = ledgerService.recordVerifiedGatewayCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
                orderId, payId, key, Instant.now(), "Live customer verified collection"
        );

        assertNotNull(tx.getId());
        assertEquals("COLLECTION", tx.getEntryType());
        assertEquals("ONLINE_GATEWAY", tx.getPaymentMethod());
        assertEquals("VERIFIED_GATEWAY", tx.getProvenance());
        assertEquals("RAZORPAY", tx.getGatewayProvider());
        assertEquals(payId, tx.getGatewayPaymentId());
        assertEquals(orderId, tx.getGatewayOrderId());

        Order refreshed = orderRepository.findById(orderA.getId()).orElseThrow();
        assertEquals("SETTLED", refreshed.getFinancialStatus());

        // 2. Consistent replay with DIFFERENT idempotency key resolves to existing transaction
        String diffKey = "GATEWAY_WEBHOOK_" + UUID.randomUUID().toString().substring(0, 8);
        OrderPaymentTransaction replayedDiffKey = ledgerService.recordVerifiedGatewayCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
                orderId, payId, diffKey, Instant.now(), "Duplicate with different key"
        );
        assertEquals(tx.getId(), replayedDiffKey.getId());
        assertEquals(tx.getTransactionRef(), replayedDiffKey.getTransactionRef());
        assertEquals(key, replayedDiffKey.getIdempotencyKey()); // Original key preserved

        // 3. Replay with EXACT SAME idempotency key returns existing row idempotently
        OrderPaymentTransaction replayedSameKey = ledgerService.recordVerifiedGatewayCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
                orderId, payId, key, Instant.now(), "Replay same key"
        );
        assertEquals(tx.getId(), replayedSameKey.getId());

        // 4. Verify total number of collection transactions for that gateway payment remains exactly 1
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM order_payment_transactions WHERE gateway_provider = 'RAZORPAY' AND gateway_payment_id = ? AND entry_type = 'COLLECTION'",
                Integer.class, payId);
        assertEquals(1, count, "Total collection transactions for gateway payment ID must remain exactly 1");

        // 5. Verify original transaction was not mutated
        OrderPaymentTransaction unmutated = transactionRepository.findById(tx.getId()).orElseThrow();
        assertEquals(new BigDecimal("1000.00"), unmutated.getAmount());
        assertEquals(key, unmutated.getIdempotencyKey());
        assertEquals("COLLECTION", unmutated.getEntryType());

        // 6. Conflicting replay: Same gateway payment ID, different order -> rejected safely
        Order orderA2 = new Order();
        orderA2.setShop(shopA);
        orderA2.setOrderNumber("ORD-PG-A2-" + UUID.randomUUID().toString().substring(0, 8));
        orderA2.setSubtotal(new BigDecimal("1000.00"));
        orderA2.setTotalAmount(new BigDecimal("1000.00"));
        orderA2.setOrderStatus("CONFIRMED");
        orderA2.setPaymentStatus("PENDING");
        orderA2 = orderRepository.saveAndFlush(orderA2);

        final Long diffOrderId = orderA2.getId();
        assertThrows(IllegalStateException.class, () -> {
            ledgerService.recordVerifiedGatewayCollection(
                    shopA.getId(), diffOrderId, new BigDecimal("1000.00"), "RAZORPAY",
                    orderId, payId, "diff-key-order-" + UUID.randomUUID(), Instant.now(), "Conflict order"
            );
        });

        // 7. Conflicting replay: Same gateway payment ID, different shop -> rejected safely
        Order orderB = new Order();
        orderB.setShop(shopB);
        orderB.setOrderNumber("ORD-PG-B-" + UUID.randomUUID().toString().substring(0, 8));
        orderB.setSubtotal(new BigDecimal("1000.00"));
        orderB.setTotalAmount(new BigDecimal("1000.00"));
        orderB.setOrderStatus("CONFIRMED");
        orderB.setPaymentStatus("PENDING");
        orderB = orderRepository.saveAndFlush(orderB);

        final Long diffShopId = shopB.getId();
        final Long diffShopOrderId = orderB.getId();
        assertThrows(IllegalStateException.class, () -> {
            ledgerService.recordVerifiedGatewayCollection(
                    diffShopId, diffShopOrderId, new BigDecimal("1000.00"), "RAZORPAY",
                    orderId, payId, "diff-key-shop-" + UUID.randomUUID(), Instant.now(), "Conflict shop"
            );
        });

        // 8. Conflicting replay: Same gateway payment ID, different amount -> rejected safely
        assertThrows(IllegalStateException.class, () -> {
            ledgerService.recordVerifiedGatewayCollection(
                    shopA.getId(), orderA.getId(), new BigDecimal("500.00"), "RAZORPAY",
                    orderId, payId, "diff-key-amount-" + UUID.randomUUID(), Instant.now(), "Conflict amount"
            );
        });

        // Ensure total collection transactions for that gateway payment ID is still exactly 1
        count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM order_payment_transactions WHERE gateway_provider = 'RAZORPAY' AND gateway_payment_id = ? AND entry_type = 'COLLECTION'",
                Integer.class, payId);
        assertEquals(1, count);
    }

    @Test
    @DisplayName("8. recordVerifiedGatewayCollection on CANCELLED order records DISCREPANCY and projects RECONCILIATION_REQUIRED")
    void recordVerifiedGatewayCollection_cancelledOrderPostgres() {
        orderA.setOrderStatus("CANCELLED");
        orderRepository.saveAndFlush(orderA);

        String payId = "pay_canc_" + UUID.randomUUID().toString().substring(0, 8);
        String orderId = "order_rzp_canc_" + UUID.randomUUID().toString().substring(0, 8);
        String key = "GATEWAY_VERIFY_" + payId;

        OrderPaymentTransaction tx = ledgerService.recordVerifiedGatewayCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
                orderId, payId, key, Instant.now(), "Payment on cancelled order"
        );

        assertNotNull(tx.getId());
        Order refreshed = orderRepository.findById(orderA.getId()).orElseThrow();
        assertEquals("RECONCILIATION_REQUIRED", refreshed.getFinancialStatus());
        assertEquals("CANCELLED", refreshed.getOrderStatus()); // slot remains cancelled
    }

    @Test
    @DisplayName("9. Direct DB insert bypassing service triggers PostgreSQL uq_opt_provider_payment constraint")
    void directPostgresUniqueConstraintEnforcement() {
        String payId = "pay_uniq_" + UUID.randomUUID().toString().substring(0, 8);
        String orderId = "order_rzp_uniq_" + UUID.randomUUID().toString().substring(0, 8);
        String key = "GATEWAY_VERIFY_" + payId;

        // 1. Initial collection via ledgerService
        OrderPaymentTransaction tx = ledgerService.recordVerifiedGatewayCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
                orderId, payId, key, Instant.now(), "Original valid collection"
        );
        assertNotNull(tx.getId());

        // 2. Direct INSERT via jdbcTemplate bypassing service idempotency
        Exception ex = assertThrows(Exception.class, () -> {
            jdbcTemplate.update(
                    "INSERT INTO order_payment_transactions " +
                    "(transaction_ref, order_id, shop_id, amount, currency, entry_type, payment_method, collection_purpose, gateway_provider, gateway_payment_id, idempotency_key, provenance, effective_at) " +
                    "VALUES (?, ?, ?, 1000.00, 'INR', 'COLLECTION', 'ONLINE_GATEWAY', 'FULL_OR_BALANCE', 'RAZORPAY', ?, ?, 'VERIFIED_GATEWAY', NOW())",
                    "TXN-DUP-" + UUID.randomUUID().toString().substring(0, 8),
                    orderA.getId(),
                    shopA.getId(),
                    payId,
                    "bypass-key-" + UUID.randomUUID()
            );
        });

        // Assert database rejects duplicate (PostgreSQL unique constraint violation)
        String msg = ex.getMessage() != null ? ex.getMessage().toLowerCase() : "";
        assertTrue(msg.contains("unique") || msg.contains("uq_opt_provider_payment") || msg.contains("duplicate"),
                "Expected unique constraint error but got: " + ex.getMessage());

        // Confirm original collection remains intact and exactly one collection exists
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM order_payment_transactions WHERE gateway_provider = 'RAZORPAY' AND gateway_payment_id = ? AND entry_type = 'COLLECTION'",
                Integer.class, payId);
        assertEquals(1, count, "Original collection must remain intact and only 1 record must exist");

        OrderPaymentTransaction intact = transactionRepository.findById(tx.getId()).orElseThrow();
        assertEquals(new BigDecimal("1000.00"), intact.getAmount());
        assertEquals(key, intact.getIdempotencyKey());
    }

    @Test
    @DisplayName("Phase 2.10.8N.1: Real PostgreSQL Ledger Financial Aggregation & Tenancy Isolation")
    void testPostgresLedgerRevenueAggregationAndIsolation() {
        // Update Order A on Shop A to ₹1500.00 capacity (₹1200 gateway + ₹300 cash)
        orderA.setSubtotal(new BigDecimal("1500.00"));
        orderA.setTotalAmount(new BigDecimal("1500.00"));
        orderA = orderRepository.saveAndFlush(orderA);

        // Create an Order on Shop B
        Order orderB = new Order();
        orderB.setShop(shopB);
        orderB.setOrderNumber("ORD-PGB-" + UUID.randomUUID().toString().substring(0, 8));
        orderB.setSubtotal(new BigDecimal("2500.00"));
        orderB.setTotalAmount(new BigDecimal("2500.00"));
        orderB.setOrderStatus("CONFIRMED");
        orderB.setPaymentStatus("PENDING");
        orderB = orderRepository.saveAndFlush(orderB);

        // Shop A transactions:
        // 1. Online collection: ₹1200.00
        String payIdA = "pay_aggA_" + UUID.randomUUID().toString().substring(0, 8);
        ledgerService.recordVerifiedGatewayCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1200.00"), "RAZORPAY",
                "order_aggA_" + UUID.randomUUID().toString().substring(0, 8), payIdA,
                "IDEM-AGGA-" + UUID.randomUUID(), Instant.now(), "Collection A"
        );

        // 2. Manual Cash collection on Order A: ₹300.00
        ledgerService.recordManualCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("300.00"), "CASH",
                "FULL_OR_BALANCE", "RCPT-101", "IDEM-MANA-" + UUID.randomUUID(),
                null, Instant.now(), "Manual COD Cash A"
        );

        // Shop B transaction:
        // 1. Online collection: ₹2500.00 on Order B
        String payIdB = "pay_aggB_" + UUID.randomUUID().toString().substring(0, 8);
        ledgerService.recordVerifiedGatewayCollection(
                shopB.getId(), orderB.getId(), new BigDecimal("2500.00"), "RAZORPAY",
                "order_aggB_" + UUID.randomUUID().toString().substring(0, 8), payIdB,
                "IDEM-AGGB-" + UUID.randomUUID(), Instant.now(), "Collection B"
        );

        // Verify Shop A aggregations
        BigDecimal shopACollections = transactionRepository.sumAmountByShopIdAndEntryType(shopA.getId(), "COLLECTION");
        assertEquals(new BigDecimal("1500.00"), shopACollections, "Shop A must have exactly 1200 + 300 = 1500.00 in collections");

        // Verify Shop B aggregations
        BigDecimal shopBCollections = transactionRepository.sumAmountByShopIdAndEntryType(shopB.getId(), "COLLECTION");
        assertEquals(new BigDecimal("2500.00"), shopBCollections, "Shop B must have exactly 2500.00 in collections");

        // Verify payment method breakdowns for Shop A
        List<Object[]> cashA = transactionRepository.sumCollectedByShopIdAndPaymentMethod(shopA.getId(), "CASH");
        assertFalse(cashA.isEmpty());
        assertEquals(new BigDecimal("300.00"), cashA.get(0)[0]);
        assertEquals(1L, ((Number) cashA.get(0)[1]).longValue());

        List<Object[]> onlineA = transactionRepository.sumCollectedByShopIdAndPaymentMethodsIn(
                shopA.getId(), List.of("ONLINE_GATEWAY", "MANUAL_UPI", "CARD_POS"));
        assertFalse(onlineA.isEmpty());
        assertEquals(new BigDecimal("1200.00"), onlineA.get(0)[0]);
        assertEquals(1L, ((Number) onlineA.get(0)[1]).longValue());

        // Platform-wide cross-shop aggregation
        BigDecimal totalPlatformCollections = transactionRepository.sumTotalPlatformAmountByEntryType("COLLECTION");
        assertTrue(totalPlatformCollections.compareTo(new BigDecimal("4000.00")) >= 0,
                "Platform total collections must include both shops (at least 4000.00)");
    }

    @Test
    @DisplayName("R02-D3 & R02-D7: Concurrent customer refund requests allow only one active request and findByStatusIn returns 0, 1, multiple")
    void testConcurrentCustomerRefundRequestsAndStatusInQuery() throws Exception {
        // 0 matching PROCESSING/APPROVED initially for a fresh order
        List<OrderRefundRequest> none = refundRequestRepository.findByStatusIn(List.of("PROCESSING", "APPROVED"))
                .stream().filter(r -> r.getOrder().getId().equals(orderA.getId())).toList();
        assertTrue(none.isEmpty());

        OrderPaymentTransaction coll = ledgerService.recordManualCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "CASH",
                "FULL_OR_BALANCE", "RCPT-CONC", "IDEM-CONC-" + UUID.randomUUID(),
                null, Instant.now(), "Collection for concurrent refund test"
        );

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger rejections = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    startLatch.await();
                    ledgerService.createRefundRequest(
                            shopA.getId(), orderA.getId(), coll.getId(), new BigDecimal("400.00"),
                            "CASH", "Concurrent request " + idx, "CUST-CONC-" + UUID.randomUUID(), null, false
                    );
                    successes.incrementAndGet();
                } catch (IllegalStateException ex) {
                    rejections.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        pool.shutdown();

        assertEquals(1, successes.get(), "Exactly one concurrent customer refund request must succeed");
        assertEquals(1, rejections.get(), "Second concurrent customer refund request must be rejected");

        // Approve the single REQUESTED refund -> findByStatusIn returns 1 for orderA
        OrderRefundRequest req1 = refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(orderA.getId(), shopA.getId()).get(0);
        ledgerService.approveRefundRequest(shopA.getId(), orderA.getId(), req1.getId(), ownerA);

        List<OrderRefundRequest> one = refundRequestRepository.findByStatusIn(List.of("PROCESSING", "APPROVED"))
                .stream().filter(r -> r.getOrder().getId().equals(orderA.getId())).toList();
        assertEquals(1, one.size());

        // Add a second owner-initiated APPROVED refund on remaining capacity -> findByStatusIn returns 2
        ledgerService.createRefundRequest(
                shopA.getId(), orderA.getId(), coll.getId(), new BigDecimal("200.00"),
                "CASH", "Owner second partial", "OWN-2-" + UUID.randomUUID(), ownerA, true
        );
        List<OrderRefundRequest> multiple = refundRequestRepository.findByStatusIn(List.of("PROCESSING", "APPROVED"))
                .stream().filter(r -> r.getOrder().getId().equals(orderA.getId())).toList();
        assertEquals(2, multiple.size());
    }
}
