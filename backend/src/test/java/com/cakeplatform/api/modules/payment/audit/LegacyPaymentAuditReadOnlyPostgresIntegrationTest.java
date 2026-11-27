package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionPlan;
import com.cakeplatform.api.modules.subscription.SubscriptionPlanRepository;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.security.CustomUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Slice 2C-1 Read-Only PostgreSQL Integration Test.
 * Verifies the full controller -> service -> repository -> classifier call chain
 * against a real PostgreSQL V60 schema and proves zero database mutations occur.
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
public class LegacyPaymentAuditReadOnlyPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_cake_audit_readonly")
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
                    "LegacyPaymentAuditReadOnlyPostgresIntegrationTest requires Testcontainers PostgreSQL."
            );
        }
        if (!postgres.isRunning()) {
            postgres.start();
        }
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private LegacyPaymentAuditController auditController;
    @Autowired private OrderPaymentLedgerService ledgerService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SubscriptionPlanRepository subscriptionPlanRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private User ownerA;
    private Shop shopA;
    private Shop shopB;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        ownerA = new User();
        ownerA.setEmail("auditOwnerA_" + suffix + "@test.com");
        ownerA.setPasswordHash("hash");
        ownerA.setRole(UserRole.SHOP_OWNER);
        ownerA.setMobile("91" + suffix.replaceAll("[^0-9]", "1").substring(0, 8));
        ownerA = userRepository.saveAndFlush(ownerA);

        User ownerB = new User();
        ownerB.setEmail("auditOwnerB_" + suffix + "@test.com");
        ownerB.setPasswordHash("hash");
        ownerB.setRole(UserRole.SHOP_OWNER);
        ownerB.setMobile("92" + suffix.replaceAll("[^0-9]", "2").substring(0, 8));
        ownerB = userRepository.saveAndFlush(ownerB);

        shopA = new Shop();
        shopA.setOwner(ownerA);
        shopA.setBusinessName("Audit Bakery A");
        shopA.setPhone("9876500001");
        shopA.setAddressLine1("Line 1");
        shopA.setCity("Pune");
        shopA.setState("MH");
        shopA.setPincode("411001");
        shopA = shopRepository.saveAndFlush(shopA);

        shopB = new Shop();
        shopB.setOwner(ownerB);
        shopB.setBusinessName("Audit Bakery B");
        shopB.setPhone("9876500002");
        shopB.setAddressLine1("Line 2");
        shopB.setCity("Pune");
        shopB.setState("MH");
        shopB.setPincode("411002");
        shopB = shopRepository.saveAndFlush(shopB);

        // 1. Verified gateway order on Shop A (with existing V60 ledger entry)
        Order oVerified = createOrder(shopA, "AUD-1-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("1000.00"), "pay_aud_1_" + suffix, "order_aud_1_" + suffix);
        Payment pVerified = new Payment();
        pVerified.setShop(shopA);
        pVerified.setAmount(new BigDecimal("1000.00"));
        pVerified.setProvider("RAZORPAY");
        pVerified.setProviderOrderId("order_aud_1_" + suffix);
        pVerified.setProviderPaymentId("pay_aud_1_" + suffix);
        pVerified.setStatus("COMPLETED");
        paymentRepository.saveAndFlush(pVerified);

        ledgerService.recordManualCollection(
                shopA.getId(), oVerified.getId(), new BigDecimal("1000.00"),
                "CASH", "FULL_OR_BALANCE", "pay_aud_1_" + suffix,
                "leg-aud-" + suffix, ownerA, Instant.now(), "Seeded ledger collection"
        );

        // 2. Second verified gateway order on Shop A (NOT yet in ledger -> ELIGIBLE_FOR_PREVIEW)
        Order oEligible = createOrder(shopA, "AUD-ELIG-" + suffix, "CONFIRMED", "PAID", "RAZORPAY",
                new BigDecimal("1250.00"), "pay_elig_" + suffix, "order_elig_" + suffix);
        Payment pEligible = new Payment();
        pEligible.setShop(shopA);
        pEligible.setAmount(new BigDecimal("1250.00"));
        pEligible.setProvider("RAZORPAY");
        pEligible.setProviderOrderId("order_elig_" + suffix);
        pEligible.setProviderPaymentId("pay_elig_" + suffix);
        pEligible.setStatus("COMPLETED");
        paymentRepository.saveAndFlush(pEligible);

        // 3. COD order with CASH_COLLECTED sentinel on Shop A
        Order oCod = createOrder(shopA, "AUD-2-" + suffix, "DELIVERED", "PAID", "COD",
                new BigDecimal("500.00"), "CASH_COLLECTED", null);
        oCod.setPaidAt(LocalDateTime.now());
        orderRepository.saveAndFlush(oCod);

        // 3. Subscription Payment on Shop A (must be excluded from retail audit)
        SubscriptionPlan plan = new SubscriptionPlan();
        plan.setName("Pro-" + suffix);
        plan.setPrice(new BigDecimal("999.00"));
        plan.setDurationDays(30);
        plan = subscriptionPlanRepository.saveAndFlush(plan);

        Payment subPay = new Payment();
        subPay.setShop(shopA);
        subPay.setPlan(plan);
        subPay.setAmount(new BigDecimal("999.00"));
        subPay.setProvider("RAZORPAY");
        subPay.setProviderPaymentId("pay_sub_" + suffix);
        subPay.setStatus("COMPLETED");
        paymentRepository.saveAndFlush(subPay);

        // 4. Cross-shop order on Shop B (must NOT appear in Shop A's audit)
        createOrder(shopB, "AUD-B1-" + suffix, "NEW", "PAID", "RAZORPAY",
                new BigDecimal("750.00"), "pay_b_" + suffix, null);
    }

    private Order createOrder(Shop shop, String orderNumber, String orderStatus, String paymentStatus,
                              String method, BigDecimal total, String txId, String rzpOrderId) {
        Order o = new Order();
        o.setShop(shop);
        o.setOrderNumber(orderNumber);
        o.setCustomerName("Test Customer");
        o.setCustomerPhone("9999999999");
        o.setDeliveryAddress("Address 1");
        o.setSubtotal(total);
        o.setDeliveryCharge(BigDecimal.ZERO);
        o.setTotalAmount(total);
        o.setOrderStatus(orderStatus);
        o.setPaymentStatus(paymentStatus);
        o.setPaymentMethod(method);
        o.setTransactionId(txId);
        o.setRazorpayOrderId(rzpOrderId);
        return orderRepository.saveAndFlush(o);
    }

    @Test
    @DisplayName("Full audit call chain is strictly read-only, tenant-isolated, and leaves all DB tables untouched")
    void auditEndpoint_isStrictlyReadOnlyAndTenantIsolated() {
        long ordersBefore = count("orders");
        long paymentsBefore = count("payments");
        long ledgerBefore = count("order_payment_transactions");
        long intentsBefore = count("order_payment_intents");
        long refundsBefore = count("order_refund_requests");
        long adjustmentsBefore = count("order_price_adjustments");
        List<Map<String, Object>> orderStateBefore = jdbcTemplate.queryForList(
                "SELECT id, payment_status, order_status, financial_status, total_amount FROM orders ORDER BY id");

        CustomUserDetails principal = new CustomUserDetails(ownerA);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        ResponseEntity<LegacyPaymentAuditReport> response;
        ResponseEntity<BackfillPreviewReport> previewResponse1;
        ResponseEntity<BackfillPreviewReport> previewResponse2;
        try {
            response = auditController.getLegacyPaymentDryRunAudit(principal, 0, 50);
            previewResponse1 = auditController.getBackfillPreview(principal, 0, 50);
            previewResponse2 = auditController.getBackfillPreview(principal, 0, 50);
        } finally {
            SecurityContextHolder.clearContext();
        }

        assertEquals(200, response.getStatusCode().value());
        LegacyPaymentAuditReport report = response.getBody();
        assertNotNull(report);
        assertTrue(report.isDryRun());
        assertEquals(shopA.getId(), report.getShopId());
        assertEquals(3L, report.getTotalRecordsExamined());
        assertEquals(1L, report.getAlreadyInLedgerCount());
        assertEquals(2L, report.getCountsByClassification().get(LegacyPaymentClassification.VERIFIED_GATEWAY_PAYMENT));
        assertEquals(1L, report.getCountsByClassification().get(LegacyPaymentClassification.LEGACY_COD));

        // Verify Slice 2C-2 Backfill Preview determinism, eligibility, and tenant isolation
        assertEquals(200, previewResponse1.getStatusCode().value());
        BackfillPreviewReport preview1 = previewResponse1.getBody();
        BackfillPreviewReport preview2 = previewResponse2.getBody();
        assertNotNull(preview1);
        assertNotNull(preview2);
        assertTrue(preview1.isDryRun());
        assertTrue(preview1.isReadOnly());
        assertEquals(3L, preview1.getTotalOrdersExamined());
        assertEquals(1L, preview1.getEligibleForPreviewCount());
        assertEquals(1L, preview1.getAlreadyInLedgerCount());
        assertEquals(1L, preview1.getRequiresManualReviewCount());
        assertEquals(preview1.getItems(), preview2.getItems(), "Backfill preview must be deterministic across repeated runs");

        // Every COD item must require manual review
        report.getItems().stream()
                .filter(i -> i.getClassification() == LegacyPaymentClassification.LEGACY_COD)
                .forEach(i -> assertTrue(i.isRequiresManualReview()));

        // Verify zero mutations across all order, payment, and V60 ledger tables
        assertEquals(ordersBefore, count("orders"));
        assertEquals(paymentsBefore, count("payments"));
        assertEquals(ledgerBefore, count("order_payment_transactions"));
        assertEquals(intentsBefore, count("order_payment_intents"));
        assertEquals(refundsBefore, count("order_refund_requests"));
        assertEquals(adjustmentsBefore, count("order_price_adjustments"));

        List<Map<String, Object>> orderStateAfter = jdbcTemplate.queryForList(
                "SELECT id, payment_status, order_status, financial_status, total_amount FROM orders ORDER BY id");
        assertEquals(orderStateBefore, orderStateAfter);
    }

    private long count(String table) {
        Long cnt = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return cnt != null ? cnt : 0L;
    }
}
