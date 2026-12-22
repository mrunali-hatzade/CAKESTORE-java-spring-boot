package com.cakeplatform.api.modules.subscription;

import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Isolated PostgreSQL Testcontainers verification for M4.2.3b flush ordering.
 * Creates the proposed partial unique index (uq_subscriptions_one_active_per_shop)
 * solely inside this disposable container without modifying Flyway migrations.
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class SubscriptionFlushOrderingPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_m423b_isolated")
            .withUsername("test_user")
            .withPassword("test_password")
            .withReuse(false);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private SubscriptionService subscriptionService;
    @Autowired
    private SubscriptionRepository subscriptionRepository;
    @Autowired
    private SubscriptionPlanRepository planRepository;
    @Autowired
    private PaymentRepository paymentRepository;
    @Autowired
    private ShopRepository shopRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<Long> createdShopIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<Long> createdPlanIds = new ArrayList<>();

    private SubscriptionPlan monthlyPlan;
    private SubscriptionPlan yearlyPlan;

    @BeforeEach
    void setUp() {
        // Apply proposed V69 partial unique index ONLY in this isolated Testcontainers DB
        jdbcTemplate.execute(
                "CREATE UNIQUE INDEX IF NOT EXISTS uq_subscriptions_one_active_per_shop " +
                "ON subscriptions (shop_id) WHERE status = 'ACTIVE'"
        );

        monthlyPlan = new SubscriptionPlan();
        monthlyPlan.setName("M4.2.3b Monthly " + UUID.randomUUID().toString().substring(0, 6));
        monthlyPlan.setDescription("Monthly test plan");
        monthlyPlan.setPrice(new BigDecimal("350.00"));
        monthlyPlan.setDurationDays(30);
        monthlyPlan.setBillingCycle("monthly");
        monthlyPlan.setIsActive(true);
        monthlyPlan = planRepository.save(monthlyPlan);
        createdPlanIds.add(monthlyPlan.getId());

        yearlyPlan = new SubscriptionPlan();
        yearlyPlan.setName("M4.2.3b Yearly " + UUID.randomUUID().toString().substring(0, 6));
        yearlyPlan.setDescription("Yearly test plan");
        yearlyPlan.setPrice(new BigDecimal("3500.00"));
        yearlyPlan.setDurationDays(365);
        yearlyPlan.setBillingCycle("yearly");
        yearlyPlan.setIsActive(true);
        yearlyPlan = planRepository.save(yearlyPlan);
        createdPlanIds.add(yearlyPlan.getId());
    }

    @AfterEach
    void cleanup() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            for (Long shopId : createdShopIds) {
                jdbcTemplate.update("DELETE FROM payments WHERE shop_id = ?", shopId);
                jdbcTemplate.update("DELETE FROM subscriptions WHERE shop_id = ?", shopId);
                jdbcTemplate.update("DELETE FROM shops WHERE id = ?", shopId);
            }
            createdShopIds.clear();
            for (Long userId : createdUserIds) {
                jdbcTemplate.update("DELETE FROM notifications WHERE recipient_id = ?", userId);
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
            createdUserIds.clear();
            for (Long planId : createdPlanIds) {
                jdbcTemplate.update("DELETE FROM subscription_plans WHERE id = ?", planId);
            }
            createdPlanIds.clear();
        });
    }

    private Shop createTestShop(ShopStatus status) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User owner = new User();
        owner.setEmail("m423b-" + suffix + "@test.cakestore.local");
        owner.setFullName("M4.2.3b Owner " + suffix);
        owner.setMobile("99999" + String.format("%05d", Math.abs(suffix.hashCode() % 100000)));
        owner.setPasswordHash("hashed");
        owner.setRole(UserRole.SHOP_OWNER);
        owner.setStatus(UserStatus.ACTIVE);
        owner = userRepository.save(owner);
        createdUserIds.add(owner.getId());

        Shop shop = new Shop();
        shop.setOwner(owner);
        shop.setBusinessName("M4.2.3b Bakery " + suffix);
        shop.setEmail(owner.getEmail());
        shop.setPhone(owner.getMobile());
        shop.setCity("Bengaluru");
        shop.setState("Karnataka");
        shop.setPincode("560001");
        shop.setStatus(status);
        shop.setVerificationStatus(VerificationStatus.VERIFIED);
        shop = shopRepository.save(shop);
        createdShopIds.add(shop.getId());
        return shop;
    }

    private Payment createPendingPayment(Shop shop, SubscriptionPlan plan) {
        Payment payment = new Payment();
        payment.setShop(shop);
        payment.setPlan(plan);
        payment.setAmount(plan.getPrice());
        payment.setCurrency("INR");
        payment.setProvider("RAZORPAY");
        payment.setProviderOrderId("order_m423b_" + UUID.randomUUID().toString().substring(0, 8));
        payment.setStatus("PENDING");
        return paymentRepository.save(payment);
    }

    @Test
    @DisplayName("Test A: Pre-scheduler renewal after expiry flushes EXPIRED before inserting ACTIVE")
    void testA_preSchedulerRenewal_respectsPartialUniqueIndex() {
        Shop shop = createTestShop(ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Subscription overdue = new Subscription();
        overdue.setShop(shop);
        overdue.setPlan(monthlyPlan);
        overdue.setStatus(SubscriptionStatus.ACTIVE);
        overdue.setAmount(monthlyPlan.getPrice());
        overdue.setStartDate(now.minusDays(35));
        overdue.setExpiryDate(now.minusDays(5));
        overdue = subscriptionRepository.saveAndFlush(overdue);

        Payment payment = createPendingPayment(shop, monthlyPlan);

        Payment completed = subscriptionService.processSuccessfulPayment(
                shop.getOwner().getId(),
                monthlyPlan,
                payment.getProviderOrderId(),
                "pay_m423b_renew_" + UUID.randomUUID().toString().substring(0, 6),
                payment
        );

        assertEquals("COMPLETED", completed.getStatus());
        Subscription reloadedOld = subscriptionRepository.findById(overdue.getId()).orElseThrow();
        assertEquals(SubscriptionStatus.EXPIRED, reloadedOld.getStatus());

        List<Subscription> activeRows = subscriptionRepository
                .findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
        assertEquals(1, activeRows.size());
        assertNotEquals(overdue.getId(), activeRows.get(0).getId());
        assertTrue(activeRows.get(0).getExpiryDate().isAfter(now));
    }

    @Test
    @DisplayName("Test B: Queued-plan rollover flushes EXPIRED before promoting due PENDING to ACTIVE")
    void testB_queuedPlanRollover_respectsPartialUniqueIndex() {
        Shop shop = createTestShop(ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Subscription overdue = new Subscription();
        overdue.setShop(shop);
        overdue.setPlan(monthlyPlan);
        overdue.setStatus(SubscriptionStatus.ACTIVE);
        overdue.setAmount(monthlyPlan.getPrice());
        overdue.setStartDate(now.minusDays(31));
        overdue.setExpiryDate(now.minusMinutes(10));
        overdue = subscriptionRepository.saveAndFlush(overdue);

        Subscription queuedDue = new Subscription();
        queuedDue.setShop(shop);
        queuedDue.setPlan(yearlyPlan);
        queuedDue.setStatus(SubscriptionStatus.PENDING);
        queuedDue.setAmount(yearlyPlan.getPrice());
        queuedDue.setStartDate(now.minusMinutes(10));
        queuedDue.setExpiryDate(now.plusDays(365));
        queuedDue = subscriptionRepository.saveAndFlush(queuedDue);

        subscriptionService.expireSubscription(overdue.getId());

        assertEquals(SubscriptionStatus.EXPIRED, subscriptionRepository.findById(overdue.getId()).orElseThrow().getStatus());
        assertEquals(SubscriptionStatus.ACTIVE, subscriptionRepository.findById(queuedDue.getId()).orElseThrow().getStatus());

        List<Subscription> activeRows = subscriptionRepository
                .findByShopIdAndStatusOrderByExpiryDateDesc(shop.getId(), SubscriptionStatus.ACTIVE);
        assertEquals(1, activeRows.size());
        assertEquals(queuedDue.getId(), activeRows.get(0).getId());
    }

    @Test
    @DisplayName("Test C: Renewal failure after flushed EXPIRED rolls back entire transaction")
    void testC_renewalRollback_restoresOriginalActiveState() {
        Shop shop = createTestShop(ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Subscription overdue = new Subscription();
        overdue.setShop(shop);
        overdue.setPlan(monthlyPlan);
        overdue.setStatus(SubscriptionStatus.ACTIVE);
        overdue.setAmount(monthlyPlan.getPrice());
        overdue.setStartDate(now.minusDays(35));
        overdue.setExpiryDate(now.minusDays(2));
        overdue = subscriptionRepository.saveAndFlush(overdue);
        final Long overdueId = overdue.getId();

        Payment payment = createPendingPayment(shop, monthlyPlan);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            Subscription managed = subscriptionRepository.findById(overdueId).orElseThrow();
            managed.setStatus(SubscriptionStatus.EXPIRED);
            subscriptionRepository.saveAndFlush(managed);
            throw new IllegalStateException("Simulated replacement activation failure");
        }));

        // After rollback, original row MUST still be ACTIVE in PostgreSQL
        Subscription afterRollback = subscriptionRepository.findById(overdueId).orElseThrow();
        assertEquals(SubscriptionStatus.ACTIVE, afterRollback.getStatus());
        assertEquals("PENDING", paymentRepository.findById(payment.getId()).orElseThrow().getStatus());
    }

    @Test
    @DisplayName("Test D: Future unexpired ACTIVE subscription is extended and never expired during renewal")
    void testD_unexpiredActive_notExpiredDuringSamePlanRenewal() {
        Shop shop = createTestShop(ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime originalExpiry = now.plusDays(10);

        Subscription active = new Subscription();
        active.setShop(shop);
        active.setPlan(monthlyPlan);
        active.setStatus(SubscriptionStatus.ACTIVE);
        active.setAmount(monthlyPlan.getPrice());
        active.setStartDate(now.minusDays(20));
        active.setExpiryDate(originalExpiry);
        active = subscriptionRepository.saveAndFlush(active);

        Payment payment = createPendingPayment(shop, monthlyPlan);

        subscriptionService.processSuccessfulPayment(
                shop.getOwner().getId(),
                monthlyPlan,
                payment.getProviderOrderId(),
                "pay_m423b_ext_" + UUID.randomUUID().toString().substring(0, 6),
                payment
        );

        Subscription reloaded = subscriptionRepository.findById(active.getId()).orElseThrow();
        assertEquals(SubscriptionStatus.ACTIVE, reloaded.getStatus());
        assertTrue(reloaded.getExpiryDate().isAfter(originalExpiry.plusDays(29)));

        Integer activeCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM subscriptions WHERE shop_id = ? AND status = 'ACTIVE'",
                Integer.class, shop.getId());
        assertEquals(1, activeCount);
    }

    @Test
    @DisplayName("Test E: Reactivating a shop with historical EXPIRED and PENDING rows touches only the single latest ACTIVE/latest row")
    void testE_provisioningReactivation_doesNotViolateUniqueIndex() {
        Shop shop = createTestShop(ShopStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Subscription historicalExpired = new Subscription();
        historicalExpired.setShop(shop);
        historicalExpired.setPlan(monthlyPlan);
        historicalExpired.setStatus(SubscriptionStatus.EXPIRED);
        historicalExpired.setAmount(monthlyPlan.getPrice());
        historicalExpired.setStartDate(now.minusDays(60));
        historicalExpired.setExpiryDate(now.minusDays(30));
        subscriptionRepository.saveAndFlush(historicalExpired);

        Subscription currentActive = new Subscription();
        currentActive.setShop(shop);
        currentActive.setPlan(monthlyPlan);
        currentActive.setStatus(SubscriptionStatus.ACTIVE);
        currentActive.setAmount(monthlyPlan.getPrice());
        currentActive.setStartDate(now.minusDays(10));
        currentActive.setExpiryDate(now.plusDays(20));
        currentActive = subscriptionRepository.saveAndFlush(currentActive);

        // Mirrors the hardened AdminUserInitializer single-row SQL update
        int updated = jdbcTemplate.update(
                "UPDATE subscriptions SET status = 'ACTIVE', expiry_date = ? " +
                "WHERE id = (SELECT id FROM subscriptions WHERE shop_id = ? AND status = 'ACTIVE' ORDER BY created_at DESC, id DESC LIMIT 1)",
                now.plusMonths(1), shop.getId());

        assertEquals(1, updated);
        assertEquals(SubscriptionStatus.EXPIRED, subscriptionRepository.findById(historicalExpired.getId()).orElseThrow().getStatus());
        assertEquals(SubscriptionStatus.ACTIVE, subscriptionRepository.findById(currentActive.getId()).orElseThrow().getStatus());
    }
}
