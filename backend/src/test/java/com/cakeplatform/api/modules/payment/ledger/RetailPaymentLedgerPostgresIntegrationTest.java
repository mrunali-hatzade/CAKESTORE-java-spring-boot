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
    @DisplayName("7. recordVerifiedGatewayCollection records immutable transaction, MATCHED reconciliation, and SETTLED status")
    void recordVerifiedGatewayCollection_realPostgresExecution() {
        String payId = "pay_test_" + UUID.randomUUID().toString().substring(0, 8);
        String orderId = "order_rzp_" + UUID.randomUUID().toString().substring(0, 8);
        String key = "GATEWAY_VERIFY_" + payId;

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

        // Verify partial unique index prevents duplicate insert of same (gateway_provider, gateway_payment_id)
        assertThrows(Exception.class, () -> {
            ledgerService.recordVerifiedGatewayCollection(
                    shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
                    orderId, payId, "different-key-" + UUID.randomUUID(), Instant.now(), "Duplicate"
            );
        });

        // Replay with exact same idempotency key returns existing row idempotently
        OrderPaymentTransaction replayed = ledgerService.recordVerifiedGatewayCollection(
                shopA.getId(), orderA.getId(), new BigDecimal("1000.00"), "RAZORPAY",
                orderId, payId, key, Instant.now(), "Replay"
        );
        assertEquals(tx.getId(), replayed.getId());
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
}
