package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.exception.DuplicateResourceException;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.CreateExternalOrderRequest;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.ExternalOrderCollectionRequest;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.subscription.SubscriptionPlan;
import com.cakeplatform.api.modules.subscription.SubscriptionPlanRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import com.cakeplatform.api.security.CustomUserDetails;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class FinancialReconciliationStage1IntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_stage1_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private SalesLedgerService salesLedgerService;
    @Autowired private SalesEntryRepository salesEntryRepository;
    @Autowired private SalesEntryCollectionRepository collectionRepository;
    @Autowired private SalesLedgerAdjustmentRepository adjustmentRepository;
    @Autowired private SalesSettlementService salesSettlementService;
    @Autowired private SalesSettlementBatchRepository settlementBatchRepository;
    @Autowired private SalesSettlementAllocationRepository settlementAllocationRepository;
    @Autowired private ExternalOrderService externalOrderService;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderPaymentTransactionRepository paymentTransactionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SubscriptionPlanRepository planRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbcTemplate;

    private User createUser(String prefix, UserRole role) {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setEmail(prefix + "." + uniq + "@cakestore.test");
        u.setFullName(prefix + " User");
        u.setPasswordHash("hashed");
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.save(u);
    }

    private Shop createActiveSubscribedShop(User owner, String name) {
        Shop s = new Shop();
        s.setOwner(owner);
        s.setBusinessName(name);
        s.setStatus(ShopStatus.ACTIVE);
        s.setTimezone("Asia/Kolkata");
        s = shopRepository.save(s);

        SubscriptionPlan plan = planRepository.findAll().stream().findFirst().orElseGet(() -> {
            SubscriptionPlan p = new SubscriptionPlan();
            p.setName("S1 Plan " + UUID.randomUUID().toString().substring(0, 6));
            p.setPrice(new BigDecimal("999.00"));
            p.setDurationDays(30);
            p.setBillingCycle("monthly");
            p.setCurrency("INR");
            p.setIsActive(true);
            return planRepository.save(p);
        });

        Subscription sub = new Subscription();
        sub.setShop(s);
        sub.setPlan(plan);
        sub.setStatus(SubscriptionStatus.ACTIVE);
        sub.setAmount(plan.getPrice());
        sub.setStartDate(LocalDateTime.now().minusDays(1));
        sub.setExpiryDate(LocalDateTime.now().plusDays(30));
        subscriptionRepository.save(sub);
        return s;
    }

    private Authentication authFor(User user) {
        CustomUserDetails details = new CustomUserDetails(user);
        return new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());
    }

    private SalesEntry createEntryWithCollection(
            Shop shop,
            User actor,
            String channel,
            String collectionSource,
            String paymentMethod,
            BigDecimal amount,
            BigDecimal platformFee,
            BigDecimal gatewayFee
    ) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return tx.execute(status -> {
            SalesEntry entry = new SalesEntry();
            entry.setShop(shop);
            entry.setSourceChannel(channel);
            entry.setExternalReference("S1-" + UUID.randomUUID().toString().substring(0, 8));
            entry.setGrossAmount(amount);
            entry.setDiscountAmount(BigDecimal.ZERO);
            entry.setPlatformFeeAmount(platformFee);
            entry.setGatewayFeeAmount(gatewayFee);
            if (List.of("ZOMATO", "SWIGGY", "AGGREGATOR", "OTHER_AGGREGATOR", "ONLINE_GATEWAY").contains(collectionSource)) {
                entry.setAggregatorPlatformFeeAmount(platformFee);
                entry.setAggregatorGatewayFeeAmount(gatewayFee);
                entry.setFeeAttributionStatus("EXPLICIT");
            } else if ("BAKERY_DIRECT".equals(collectionSource)
                    && List.of("CARD", "CARD_POS", "ONLINE_GATEWAY").contains(paymentMethod)) {
                entry.setCardAcquirerFeeAmount(platformFee.add(gatewayFee));
                entry.setFeeAttributionStatus("EXPLICIT");
            } else if (platformFee.compareTo(BigDecimal.ZERO) == 0 && gatewayFee.compareTo(BigDecimal.ZERO) == 0) {
                entry.setFeeAttributionStatus("EXPLICIT");
            } else {
                entry.setFeeAttributionStatus("UNKNOWN_LEGACY");
            }
            entry.setCollectedAmount(amount);
            entry.setStatus("RECORDED");
            entry.setCreatedByUser(actor);
            entry = salesEntryRepository.saveAndFlush(entry);

            // Insert collection via JDBC when testing legacy/order paymentMethod values outside V65 POS check
            jdbcTemplate.update(
                    "INSERT INTO sales_entry_collections (shop_id, sales_entry_id, payment_method, collection_source, amount, collected_at, created_at) " +
                            "VALUES (?, ?, ?, ?, ?, NOW(), NOW())",
                    shop.getId(), entry.getId(), paymentMethod, collectionSource, amount
            );

            salesLedgerService.recomputeProjections(entry);
            return salesEntryRepository.saveAndFlush(entry);
        });
    }

    @Test
    @DisplayName("Separates BAKERY_DIRECT (all methods + card-acquirer), AGGREGATOR, and UNKNOWN_LEGACY projections")
    void separatesDirectAggregatorCardAcquirerAndUnknownLegacyCollections() {
        User owner = createUser("s1-cls", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Classification Bakery");

        // Direct bakery collections persisted in sales_entry_collections (V65 CHECK: CASH, UPI, CARD, OTHER)
        SalesEntry cash = createEntryWithCollection(shop, owner, "WALK_IN", "BAKERY_DIRECT", "CASH", new BigDecimal("200.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        SalesEntry upi = createEntryWithCollection(shop, owner, "WHATSAPP", "BAKERY_DIRECT", "UPI", new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        SalesEntry card = createEntryWithCollection(shop, owner, "WALK_IN", "BAKERY_DIRECT", "CARD", new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("10.00"));
        SalesEntry otherDirect = createEntryWithCollection(shop, owner, "OTHER", "BAKERY_DIRECT", "OTHER", new BigDecimal("150.00"), BigDecimal.ZERO, BigDecimal.ZERO);

        assertThat(cash.getBakeryDirectCollected()).isEqualByComparingTo("200.00");
        assertThat(cash.getAggregatorCollected()).isEqualByComparingTo("0.00");
        assertThat(cash.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");
        assertThat(cash.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("0.00");

        assertThat(upi.getBakeryDirectCollected()).isEqualByComparingTo("300.00");
        assertThat(upi.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");

        assertThat(otherDirect.getBakeryDirectCollected()).isEqualByComparingTo("150.00");
        assertThat(otherDirect.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");

        assertThat(card.getBakeryDirectCollected()).isEqualByComparingTo("500.00");
        assertThat(card.getAggregatorCollected()).isEqualByComparingTo("0.00");
        assertThat(card.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");
        assertThat(card.getCardAcquirerCollected()).isEqualByComparingTo("500.00");
        assertThat(card.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("490.00");
        assertThat(card.getExpectedSettlementAmount()).isEqualByComparingTo("490.00");

        // Verify classification methods for CARD_POS and direct ONLINE_GATEWAY (excluded from aggregator)
        SalesEntryCollection cardPosCol = new SalesEntryCollection();
        cardPosCol.setCollectionSource("BAKERY_DIRECT");
        cardPosCol.setPaymentMethod("CARD_POS");
        cardPosCol.setAmount(new BigDecimal("400.00"));
        assertThat(salesLedgerService.isBakeryDirectCollection(cardPosCol)).isTrue();
        assertThat(salesLedgerService.isAggregatorCollection(cardPosCol)).isFalse();
        assertThat(salesLedgerService.isCardAcquirerCollection(cardPosCol)).isTrue();

        SalesEntryCollection directGwCol = new SalesEntryCollection();
        directGwCol.setCollectionSource("BAKERY_DIRECT");
        directGwCol.setPaymentMethod("ONLINE_GATEWAY");
        directGwCol.setAmount(new BigDecimal("600.00"));
        assertThat(salesLedgerService.isBakeryDirectCollection(directGwCol)).isTrue();
        assertThat(salesLedgerService.isAggregatorCollection(directGwCol)).isFalse();
        assertThat(salesLedgerService.isCardAcquirerCollection(directGwCol)).isTrue();

        // Aggregator collections: ZOMATO, SWIGGY, AGGREGATOR, OTHER_AGGREGATOR, ONLINE_GATEWAY
        for (String aggSource : List.of("ZOMATO", "SWIGGY", "AGGREGATOR", "OTHER_AGGREGATOR", "ONLINE_GATEWAY")) {
            SalesEntry agg = createEntryWithCollection(
                    shop, owner, "ZOMATO", aggSource, "UPI",
                    new BigDecimal("1000.00"), new BigDecimal("150.00"), new BigDecimal("20.00")
            );
            assertThat(agg.getBakeryDirectCollected()).isEqualByComparingTo("0.00");
            assertThat(agg.getAggregatorCollected()).isEqualByComparingTo("1000.00");
            assertThat(agg.getExpectedAggregatorSettlement()).isEqualByComparingTo("830.00");
            assertThat(agg.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("0.00");
            assertThat(agg.getExpectedSettlementAmount()).isEqualByComparingTo("830.00");
        }

        // UNKNOWN_LEGACY: CASH, CARD, OTHER -> excluded from all classified settlement calculations
        for (String method : List.of("CASH", "CARD", "OTHER")) {
            SalesEntry leg = createEntryWithCollection(
                    shop, owner, "OTHER", "UNKNOWN_LEGACY", method,
                    new BigDecimal("700.00"), BigDecimal.ZERO, BigDecimal.ZERO
            );
            assertThat(leg.getBakeryDirectCollected()).isEqualByComparingTo("0.00");
            assertThat(leg.getAggregatorCollected()).isEqualByComparingTo("0.00");
            assertThat(leg.getCardAcquirerCollected()).isEqualByComparingTo("0.00");
            assertThat(leg.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");
            assertThat(leg.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("0.00");
            assertThat(leg.getExpectedSettlementAmount()).isEqualByComparingTo("0.00");
        }
    }

    @Test
    @DisplayName("Supports aggregator settlement deductions and recoveries with cap, idempotency, concurrency, and refund isolation")
    void enforcesSettlementDeductionRecoveryCapIdempotencyAndConcurrency() throws Exception {
        User owner = createUser("s1-adj", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Settlement Adj Bakery");
        User otherOwner = createUser("s1-other", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(otherOwner, "Other Bakery");
        User customer = createUser("s1-cust", UserRole.CUSTOMER);

        SalesEntry zom = createEntryWithCollection(
                shop, owner, "ZOMATO", "ZOMATO", "UPI",
                new BigDecimal("1000.00"), new BigDecimal("100.00"), new BigDecimal("20.00")
        );
        // Expected aggregator settlement initially = 1000 - 100 - 20 = 880.00

        // Customer refund must NOT reduce expectedAggregatorSettlement
        salesLedgerService.recordManualRefund(shop.getId(), zom.getId(), new BigDecimal("200.00"), "Customer refund", "s1-rfnd-1", owner);
        SalesEntry afterRefund = salesEntryRepository.findById(zom.getId()).orElseThrow();
        assertThat(afterRefund.getNetRevenue()).isEqualByComparingTo("800.00");
        assertThat(afterRefund.getExpectedAggregatorSettlement()).isEqualByComparingTo("880.00");

        // Aggregator deduction of 150.00 -> expectedAggregatorSettlement = 730.00
        mockMvc.perform(post("/api/owner/sales-ledger/" + zom.getId() + "/settlement-deduction")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":150.00,\"settlementCategory\":\"AGGREGATOR\",\"settlementProvider\":\"ZOMATO\",\"reason\":\"Penalty dispute\",\"idempotencyKey\":\"ded-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expectedAggregatorSettlement").value(730.00))
                .andExpect(jsonPath("$.expectedSettlementAmount").value(730.00));

        // Duplicate idempotencyKey does not create duplicate deduction
        mockMvc.perform(post("/api/owner/sales-ledger/" + zom.getId() + "/settlement-deduction")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":150.00,\"settlementCategory\":\"AGGREGATOR\",\"settlementProvider\":\"ZOMATO\",\"reason\":\"Penalty dispute\",\"idempotencyKey\":\"ded-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expectedAggregatorSettlement").value(730.00));

        // Cross-tenant & role guards
        mockMvc.perform(post("/api/owner/sales-ledger/" + zom.getId() + "/settlement-deduction")
                        .with(authentication(authFor(otherOwner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00,\"settlementCategory\":\"AGGREGATOR\",\"settlementProvider\":\"ZOMATO\",\"reason\":\"Cross tenant\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/owner/sales-ledger/" + zom.getId() + "/settlement-deduction")
                        .with(authentication(authFor(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00,\"settlementCategory\":\"AGGREGATOR\",\"settlementProvider\":\"ZOMATO\",\"reason\":\"Customer\"}"))
                .andExpect(status().isForbidden());

        // Recovery exceeding cumulative deductions (200 > 150) is rejected
        mockMvc.perform(post("/api/owner/sales-ledger/" + zom.getId() + "/settlement-recovery")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":200.00,\"settlementCategory\":\"AGGREGATOR\",\"settlementProvider\":\"ZOMATO\",\"reason\":\"Over recovery\"}"))
                .andExpect(status().isBadRequest());

        // Concurrent recoveries of 100.00 each against 150.00 deduction -> exactly 1 succeeds (200), 1 fails (400)
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> tasks = List.of(
                () -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/api/owner/sales-ledger/" + zom.getId() + "/settlement-recovery")
                                    .with(authentication(authFor(owner)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"amount\":100.00,\"settlementCategory\":\"AGGREGATOR\",\"settlementProvider\":\"ZOMATO\",\"reason\":\"Recovery 1\",\"idempotencyKey\":\"rec-c-1\"}"))
                            .andReturn().getResponse().getStatus();
                },
                () -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/api/owner/sales-ledger/" + zom.getId() + "/settlement-recovery")
                                    .with(authentication(authFor(owner)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"amount\":100.00,\"settlementCategory\":\"AGGREGATOR\",\"settlementProvider\":\"ZOMATO\",\"reason\":\"Recovery 2\",\"idempotencyKey\":\"rec-c-2\"}"))
                            .andReturn().getResponse().getStatus();
                }
        );
        List<Future<Integer>> futures = new ArrayList<>();
        for (Callable<Integer> t : tasks) futures.add(pool.submit(t));
        ready.await();
        start.countDown();

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) statuses.add(f.get());
        pool.shutdown();

        assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        SalesEntry finalEntry = salesEntryRepository.findById(zom.getId()).orElseThrow();
        assertThat(finalEntry.getExpectedAggregatorSettlement()).isEqualByComparingTo("830.00");
        assertThat(adjustmentRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(zom.getId(), shop.getId())
                .stream().filter(a -> "SETTLEMENT_RECOVERY".equals(a.getAdjustmentType()))).hasSize(1);
    }

    @Test
    @DisplayName("Stage 1.1: Enforces category-isolated settlement allocations, idempotency, concurrency, and historical compatibility")
    void enforcesCategoryIsolatedAllocationsConcurrencyIdempotencyAndLegacyCompatibility() throws Exception {
        User owner = createUser("s11-alloc", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Stage 1.1 Allocation Bakery");

        // 1. Aggregator sale (0 card) vs Card-acquirer sale (0 aggregator)
        SalesEntry aggOnly = createEntryWithCollection(
                shop, owner, "ZOMATO", "ZOMATO", "UPI",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO
        );
        SalesEntry cardOnly = createEntryWithCollection(
                shop, owner, "WALK_IN", "BAKERY_DIRECT", "CARD",
                new BigDecimal("400.00"), BigDecimal.ZERO, BigDecimal.ZERO
        );

        SalesSettlementBatch zomBatch = salesSettlementService.createSettlementBatch(
                shop, "ZOMATO", "ZOM-PAY-1", new BigDecimal("2000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Zomato payout", "AGGREGATOR", owner);
        SalesSettlementBatch cardBatch = salesSettlementService.createSettlementBatch(
                shop, "CARD_ACQUIRER", "CARD-PAY-1", new BigDecimal("2000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Card payout", "CARD_ACQUIRER", owner);

        // Aggregator batch cannot consume card-acquirer receivable; card batch cannot consume aggregator receivable
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), zomBatch.getId(), cardOnly.getId(), new BigDecimal("100.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AGGREGATOR");
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), cardBatch.getId(), aggOnly.getId(), new BigDecimal("100.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CARD_ACQUIRER");

        // Provider/category mismatch rejected
        assertThatThrownBy(() -> salesSettlementService.createSettlementBatch(
                shop, "ZOMATO", "BAD-1", new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Mismatch", "CARD_ACQUIRER", owner))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> salesSettlementService.createSettlementBatch(
                shop, "WALK_IN", "BAD-2", new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Mismatch", "AGGREGATOR", owner))
                .isInstanceOf(IllegalArgumentException.class);

        // Idempotent allocation retry & conflicting key rejection
        SalesSettlementAllocation firstAlloc = salesSettlementService.allocateToSale(
                shop.getId(), zomBatch.getId(), aggOnly.getId(), new BigDecimal("300.00"), "alloc-idem-1");
        SalesSettlementAllocation retryAlloc = salesSettlementService.allocateToSale(
                shop.getId(), zomBatch.getId(), aggOnly.getId(), new BigDecimal("300.00"), "alloc-idem-1");
        assertThat(retryAlloc.getId()).isEqualTo(firstAlloc.getId());
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(
                shop.getId(), zomBatch.getId(), aggOnly.getId(), new BigDecimal("200.00"), "alloc-idem-1"))
                .isInstanceOf(DuplicateResourceException.class);

        // Exceeding category receivable rejected (remaining AGGREGATOR = 200.00)
        SalesSettlementBatch zomBatch2 = salesSettlementService.createSettlementBatch(
                shop, "ZOMATO", "ZOM-PAY-2", new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Zomato payout 2", "AGGREGATOR", owner);
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(
                shop.getId(), zomBatch2.getId(), aggOnly.getId(), new BigDecimal("250.00")))
                .isInstanceOf(IllegalArgumentException.class);

        // 2. Mixed-category sale (ZOMATO 700 + BAKERY_DIRECT CARD 300) with concurrent cross-category allocations
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        SalesEntry mixed = tx.execute(status -> {
            SalesEntry e = new SalesEntry();
            e.setShop(shop);
            e.setSourceChannel("ZOMATO");
            e.setExternalReference("MIX-1");
            e.setGrossAmount(new BigDecimal("1000.00"));
            e.setDiscountAmount(BigDecimal.ZERO);
            e.setAggregatorPlatformFeeAmount(new BigDecimal("70.00"));
            e.setCardAcquirerFeeAmount(new BigDecimal("10.00"));
            e.setFeeAttributionStatus("EXPLICIT");
            e.setCollectedAmount(new BigDecimal("1000.00"));
            e.setStatus("RECORDED");
            e.setCreatedByUser(owner);
            e = salesEntryRepository.saveAndFlush(e);

            jdbcTemplate.update(
                    "INSERT INTO sales_entry_collections (shop_id, sales_entry_id, payment_method, collection_source, amount, collected_at, created_at) VALUES (?, ?, 'UPI', 'ZOMATO', 700.00, NOW(), NOW())",
                    shop.getId(), e.getId());
            jdbcTemplate.update(
                    "INSERT INTO sales_entry_collections (shop_id, sales_entry_id, payment_method, collection_source, amount, collected_at, created_at) VALUES (?, ?, 'CARD', 'BAKERY_DIRECT', 300.00, NOW(), NOW())",
                    shop.getId(), e.getId());
            salesLedgerService.recomputeProjections(e);
            return salesEntryRepository.saveAndFlush(e);
        });
        assertThat(mixed.getExpectedAggregatorSettlement()).isEqualByComparingTo("630.00");
        assertThat(mixed.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("290.00");
        assertThat(mixed.getExpectedSettlementAmount()).isEqualByComparingTo("920.00");

        // Concurrent allocations across DIFFERENT categories on same mixed sale -> BOTH succeed
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Boolean> aggTask = () -> {
            ready.countDown();
            start.await();
            salesSettlementService.allocateToSale(shop.getId(), zomBatch.getId(), mixed.getId(), new BigDecimal("630.00"));
            return true;
        };
        Callable<Boolean> cardTask = () -> {
            ready.countDown();
            start.await();
            salesSettlementService.allocateToSale(shop.getId(), cardBatch.getId(), mixed.getId(), new BigDecimal("290.00"));
            return true;
        };
        Future<Boolean> f1 = pool.submit(aggTask);
        Future<Boolean> f2 = pool.submit(cardTask);
        ready.await();
        start.countDown();
        assertThat(f1.get()).isTrue();
        assertThat(f2.get()).isTrue();
        pool.shutdown();

        assertThat(salesEntryRepository.findById(mixed.getId()).orElseThrow().getActualSettlementAmount())
                .isEqualByComparingTo("920.00");

        // 3. Concurrent allocations for SAME category -> only 1 succeeds
        SalesEntry concSame = createEntryWithCollection(
                shop, owner, "ZOMATO", "ZOMATO", "UPI",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO
        );
        ExecutorService samePool = Executors.newFixedThreadPool(2);
        CountDownLatch sameReady = new CountDownLatch(2);
        CountDownLatch sameStart = new CountDownLatch(1);
        List<Callable<Boolean>> sameTasks = List.of(
                () -> {
                    sameReady.countDown();
                    sameStart.await();
                    try {
                        salesSettlementService.allocateToSale(shop.getId(), zomBatch.getId(), concSame.getId(), new BigDecimal("400.00"));
                        return true;
                    } catch (Exception ex) {
                        return false;
                    }
                },
                () -> {
                    sameReady.countDown();
                    sameStart.await();
                    try {
                        salesSettlementService.allocateToSale(shop.getId(), zomBatch2.getId(), concSame.getId(), new BigDecimal("400.00"));
                        return true;
                    } catch (Exception ex) {
                        return false;
                    }
                }
        );
        Future<Boolean> sf1 = samePool.submit(sameTasks.get(0));
        Future<Boolean> sf2 = samePool.submit(sameTasks.get(1));
        sameReady.await();
        sameStart.countDown();
        assertThat(List.of(sf1.get(), sf2.get())).containsExactlyInAnyOrder(true, false);
        samePool.shutdown();

        // 4. Historical pre-V68 NULL-category allocation compatibility
        SalesEntry histEntry = createEntryWithCollection(
                shop, owner, "ZOMATO", "ZOMATO", "UPI",
                new BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO
        );
        SalesSettlementBatch legacyBatch = new SalesSettlementBatch();
        legacyBatch.setShop(shop);
        legacyBatch.setSourceChannel("OTHER");
        legacyBatch.setSettlementCategory(null);
        legacyBatch.setPayoutReference("LEGACY-PAY-1");
        legacyBatch.setGrossPayoutAmount(new BigDecimal("200.00"));
        legacyBatch.setNetPayoutAmount(new BigDecimal("200.00"));
        legacyBatch.setCreatedByUser(owner);
        legacyBatch = settlementBatchRepository.saveAndFlush(legacyBatch);

        jdbcTemplate.update(
                "INSERT INTO sales_settlement_allocations (shop_id, settlement_batch_id, sales_entry_id, allocated_amount, settlement_category, created_at) VALUES (?, ?, ?, 200.00, NULL, NOW())",
                shop.getId(), legacyBatch.getId(), histEntry.getId()
        );
        assertThat(salesSettlementService.getRemainingSaleSettlementByCategory(shop.getId(), histEntry.getId(), "AGGREGATOR"))
                .isEqualByComparingTo("300.00");
        assertThat(settlementAllocationRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(histEntry.getId(), shop.getId()))
                .hasSize(1);
    }

    @Test
    @DisplayName("Stage 1.1: Rejects ambiguous mixed-category fees and preserves UNKNOWN_LEGACY fee non-attribution")
    void enforcesExplicitFeeAttributionAndUnknownLegacyPreservation() {
        User owner = createUser("s11-fees", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Fee Attribution Bakery");

        // Mixed-category external order with unattributed platformFeeAmount -> rejected
        assertThatThrownBy(() -> externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "OTHER", "QUICK_TOTAL", "MIX-FEE-1", null, null,
                        new BigDecimal("1000.00"), null, null, null, new BigDecimal("50.00"), null,
                        null, null, null, null, null, null,
                        List.of(
                                new ExternalOrderCollectionRequest("ZOMATO", "UPI", new BigDecimal("700.00"), null, null),
                                new ExternalOrderCollectionRequest("BAKERY_DIRECT", "CARD", new BigDecimal("300.00"), null, null)
                        )
                )
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Ambiguous fee attribution");

        // Unknown historical fee attribution (UNKNOWN_LEGACY) -> not deducted from either category
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        SalesEntry legacyFees = tx.execute(status -> {
            SalesEntry e = new SalesEntry();
            e.setShop(shop);
            e.setSourceChannel("ZOMATO");
            e.setExternalReference("LEG-FEE-1");
            e.setGrossAmount(new BigDecimal("1000.00"));
            e.setPlatformFeeAmount(new BigDecimal("100.00"));
            e.setGatewayFeeAmount(new BigDecimal("20.00"));
            e.setFeeAttributionStatus("UNKNOWN_LEGACY");
            e.setCollectedAmount(new BigDecimal("1000.00"));
            e.setStatus("RECORDED");
            e.setCreatedByUser(owner);
            e = salesEntryRepository.saveAndFlush(e);
            jdbcTemplate.update(
                    "INSERT INTO sales_entry_collections (shop_id, sales_entry_id, payment_method, collection_source, amount, collected_at, created_at) VALUES (?, ?, 'UPI', 'ZOMATO', 1000.00, NOW(), NOW())",
                    shop.getId(), e.getId());
            salesLedgerService.recomputeProjections(e);
            return salesEntryRepository.saveAndFlush(e);
        });
        assertThat(legacyFees.getExpectedAggregatorSettlement()).isEqualByComparingTo("1000.00");
        assertThat(legacyFees.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("Stage 1.2: Blocks allocations on UNKNOWN_LEGACY non-zero fees, allows zero-fee UNKNOWN_LEGACY, and resists concurrency/NULL-category bypass")
    void enforcesUnknownLegacyAllocationGuardAcrossCategoriesAndConcurrency() throws Exception {
        User owner = createUser("s12-guard", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Stage 1.2 Guard Bakery");

        SalesSettlementBatch zomBatch = salesSettlementService.createSettlementBatch(
                shop, "ZOMATO", "S12-ZOM-1", new BigDecimal("5000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Zomato batch", "AGGREGATOR", owner);
        SalesSettlementBatch cardBatch = salesSettlementService.createSettlementBatch(
                shop, "CARD_ACQUIRER", "S12-CARD-1", new BigDecimal("5000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Card batch", "CARD_ACQUIRER", owner);

        // 1. UNKNOWN_LEGACY with unresolved aggregator fees -> blocks AGGREGATOR allocation with DuplicateResourceException (409)
        SalesEntry legAgg = createEntryWithCollection(
                shop, owner, "ZOMATO", "ZOMATO", "UPI",
                new BigDecimal("1000.00"), new BigDecimal("100.00"), BigDecimal.ZERO
        );
        assertThat(legAgg.getFeeAttributionStatus()).isEqualTo("EXPLICIT");
        // Force UNKNOWN_LEGACY state as in pre-V68 unattributed historical row
        jdbcTemplate.update("UPDATE sales_entries SET fee_attribution_status = 'UNKNOWN_LEGACY' WHERE id = ?", legAgg.getId());
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), zomBatch.getId(), legAgg.getId(), new BigDecimal("500.00")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("AGGREGATOR")
                .hasMessageContaining("UNKNOWN_LEGACY");

        // 2. UNKNOWN_LEGACY with unresolved card-acquirer fees -> blocks CARD_ACQUIRER allocation
        SalesEntry legCard = createEntryWithCollection(
                shop, owner, "WALK_IN", "BAKERY_DIRECT", "CARD",
                new BigDecimal("600.00"), BigDecimal.ZERO, new BigDecimal("12.00")
        );
        jdbcTemplate.update("UPDATE sales_entries SET fee_attribution_status = 'UNKNOWN_LEGACY' WHERE id = ?", legCard.getId());
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), cardBatch.getId(), legCard.getId(), new BigDecimal("300.00")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("CARD_ACQUIRER")
                .hasMessageContaining("UNKNOWN_LEGACY");

        // 3. UNKNOWN_LEGACY mixed-category entry with non-zero fees -> blocks BOTH AGGREGATOR and CARD_ACQUIRER
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        SalesEntry legMixed = tx.execute(status -> {
            SalesEntry e = new SalesEntry();
            e.setShop(shop);
            e.setSourceChannel("ZOMATO");
            e.setExternalReference("S12-MIX-LEG-1");
            e.setGrossAmount(new BigDecimal("1000.00"));
            e.setPlatformFeeAmount(new BigDecimal("50.00"));
            e.setFeeAttributionStatus("UNKNOWN_LEGACY");
            e.setCollectedAmount(new BigDecimal("1000.00"));
            e.setStatus("RECORDED");
            e.setCreatedByUser(owner);
            e = salesEntryRepository.saveAndFlush(e);
            jdbcTemplate.update(
                    "INSERT INTO sales_entry_collections (shop_id, sales_entry_id, payment_method, collection_source, amount, collected_at, created_at) VALUES (?, ?, 'UPI', 'ZOMATO', 700.00, NOW(), NOW())",
                    shop.getId(), e.getId());
            jdbcTemplate.update(
                    "INSERT INTO sales_entry_collections (shop_id, sales_entry_id, payment_method, collection_source, amount, collected_at, created_at) VALUES (?, ?, 'CARD', 'BAKERY_DIRECT', 300.00, NOW(), NOW())",
                    shop.getId(), e.getId());
            salesLedgerService.recomputeProjections(e);
            return salesEntryRepository.saveAndFlush(e);
        });
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), zomBatch.getId(), legMixed.getId(), new BigDecimal("200.00")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("AGGREGATOR");
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), cardBatch.getId(), legMixed.getId(), new BigDecimal("100.00")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("CARD_ACQUIRER");

        // 4. UNKNOWN_LEGACY with ZERO historical fees -> safe to allocate per V68 semantics
        SalesEntry legZeroFee = createEntryWithCollection(
                shop, owner, "ZOMATO", "ZOMATO", "UPI",
                new BigDecimal("400.00"), BigDecimal.ZERO, BigDecimal.ZERO
        );
        jdbcTemplate.update("UPDATE sales_entries SET fee_attribution_status = 'UNKNOWN_LEGACY' WHERE id = ?", legZeroFee.getId());
        SalesSettlementAllocation zeroFeeAlloc = salesSettlementService.allocateToSale(
                shop.getId(), zomBatch.getId(), legZeroFee.getId(), new BigDecimal("400.00"));
        assertThat(zeroFeeAlloc.getAllocatedAmount()).isEqualByComparingTo("400.00");

        // 5. Legacy NULL-category batch cannot bypass the guard
        SalesSettlementBatch nullCatZomBatch = new SalesSettlementBatch();
        nullCatZomBatch.setShop(shop);
        nullCatZomBatch.setSourceChannel("ZOMATO");
        nullCatZomBatch.setSettlementCategory(null);
        nullCatZomBatch.setPayoutReference("S12-NULLCAT-1");
        nullCatZomBatch.setGrossPayoutAmount(new BigDecimal("500.00"));
        nullCatZomBatch.setNetPayoutAmount(new BigDecimal("500.00"));
        nullCatZomBatch.setCreatedByUser(owner);
        SalesSettlementBatch savedNullBatch = settlementBatchRepository.saveAndFlush(nullCatZomBatch);

        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), savedNullBatch.getId(), legAgg.getId(), new BigDecimal("100.00")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("UNKNOWN_LEGACY");

        // 6. Concurrent allocation attempts cannot bypass the guard
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        SalesSettlementBatch zomBatchB = salesSettlementService.createSettlementBatch(
                shop, "ZOMATO", "S12-ZOM-2", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Zomato 2", "AGGREGATOR", owner);
        List<Callable<Boolean>> tasks = List.of(
                () -> {
                    ready.countDown();
                    start.await();
                    try {
                        salesSettlementService.allocateToSale(shop.getId(), zomBatch.getId(), legAgg.getId(), new BigDecimal("100.00"));
                        return false;
                    } catch (DuplicateResourceException ex) {
                        return true;
                    }
                },
                () -> {
                    ready.countDown();
                    start.await();
                    try {
                        salesSettlementService.allocateToSale(shop.getId(), zomBatchB.getId(), legAgg.getId(), new BigDecimal("100.00"));
                        return false;
                    } catch (DuplicateResourceException ex) {
                        return true;
                    }
                }
        );
        Future<Boolean> f1 = pool.submit(tasks.get(0));
        Future<Boolean> f2 = pool.submit(tasks.get(1));
        ready.await();
        start.countDown();
        assertThat(f1.get()).isTrue();
        assertThat(f2.get()).isTrue();
        pool.shutdown();

        assertThat(settlementAllocationRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(legAgg.getId(), shop.getId()))
                .isEmpty();
    }

    @Test
    @DisplayName("Stage 1.3 (Test A): Enforces NATIVE_GATEWAY vs AGGREGATOR/CARD_ACQUIRER compatibility and rollback")
    void enforcesNativeVsExternalSettlementCategoryCompatibility() {
        User owner = createUser("s13-compat", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Stage 1.3 Compat Bakery");

        // External ZOMATO and POS CARD entries
        SalesEntry extZom = createEntryWithCollection(
                shop, owner, "ZOMATO", "ZOMATO", "UPI",
                new BigDecimal("400.00"), BigDecimal.ZERO, BigDecimal.ZERO
        );
        SalesEntry posCard = createEntryWithCollection(
                shop, owner, "WALK_IN", "BAKERY_DIRECT", "CARD",
                new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO
        );

        // Native CakeStore ONLINE order with ONLINE_GATEWAY collection
        Order nativeOrder = new Order();
        nativeOrder.setShop(shop);
        nativeOrder.setOrderNumber("ORD-S13-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        nativeOrder.setCustomerName("Native Buyer");
        nativeOrder.setCustomerPhone("9988776655");
        nativeOrder.setPaymentMethod("ONLINE");
        nativeOrder.setPaymentStatus("PAID");
        nativeOrder.setOrderStatus("DELIVERED");
        nativeOrder.setSubtotal(new BigDecimal("500.00"));
        nativeOrder.setDiscountAmount(BigDecimal.ZERO);
        nativeOrder.setDeliveryCharge(BigDecimal.ZERO);
        nativeOrder.setTotalAmount(new BigDecimal("500.00"));
        nativeOrder = orderRepository.save(nativeOrder);

        OrderPaymentTransaction gwTx = new OrderPaymentTransaction();
        gwTx.setShop(shop);
        gwTx.setOrder(nativeOrder);
        gwTx.setEntryType("COLLECTION");
        gwTx.setPaymentMethod("ONLINE_GATEWAY");
        gwTx.setGatewayProvider("RAZORPAY");
        gwTx.setAmount(new BigDecimal("500.00"));
        gwTx.setTransactionRef("TX-S13-" + UUID.randomUUID().toString().substring(0, 8));
        gwTx.setIdempotencyKey("IDEM-S13-" + UUID.randomUUID().toString().substring(0, 8));
        gwTx.setEffectiveAt(Instant.now());
        paymentTransactionRepository.save(gwTx);

        SalesEntry nativeEntry = salesLedgerService.reconcileOrder(shop.getId(), nativeOrder.getId(), owner);
        assertThat(nativeEntry.getExpectedSettlementAmount()).isEqualByComparingTo("500.00");

        SalesSettlementBatch nativeBatch = salesSettlementService.createSettlementBatch(
                shop, "CAKESTORE_ONLINE", "NAT-PAY-1", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Gateway payout", "NATIVE_GATEWAY", owner);
        SalesSettlementBatch aggBatch = salesSettlementService.createSettlementBatch(
                shop, "ZOMATO", "AGG-PAY-1", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Zomato payout", "AGGREGATOR", owner);
        SalesSettlementBatch cardBatch = salesSettlementService.createSettlementBatch(
                shop, "CARD_ACQUIRER", "CRD-PAY-1", new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Card payout", "CARD_ACQUIRER", owner);

        // 1. External/POS SalesEntry rejects NATIVE_GATEWAY allocation
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), nativeBatch.getId(), extZom.getId(), new BigDecimal("100.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NATIVE_GATEWAY");
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), nativeBatch.getId(), posCard.getId(), new BigDecimal("100.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NATIVE_GATEWAY");

        // 2. Native CakeStore Order rejects AGGREGATOR allocation
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), aggBatch.getId(), nativeEntry.getId(), new BigDecimal("100.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NATIVE_GATEWAY");

        // 3. Native CakeStore Order rejects CARD_ACQUIRER allocation
        assertThatThrownBy(() -> salesSettlementService.allocateToSale(shop.getId(), cardBatch.getId(), nativeEntry.getId(), new BigDecimal("100.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NATIVE_GATEWAY");

        // Verify zero allocations persisted after rejections
        assertThat(settlementAllocationRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(nativeEntry.getId(), shop.getId())).isEmpty();
        assertThat(settlementAllocationRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(extZom.getId(), shop.getId())).isEmpty();
        assertThat(settlementAllocationRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(posCard.getId(), shop.getId())).isEmpty();

        // 4. Valid NATIVE_GATEWAY allocation on native order works
        SalesSettlementAllocation nativeAlloc = salesSettlementService.allocateToSale(
                shop.getId(), nativeBatch.getId(), nativeEntry.getId(), new BigDecimal("500.00"));
        assertThat(nativeAlloc.getSettlementCategory()).isEqualTo("NATIVE_GATEWAY");
        assertThat(salesEntryRepository.findById(nativeEntry.getId()).orElseThrow().getActualSettlementAmount())
                .isEqualByComparingTo("500.00");

        // 5. Existing external AGGREGATOR and CARD_ACQUIRER allocations work
        SalesSettlementAllocation aggAlloc = salesSettlementService.allocateToSale(
                shop.getId(), aggBatch.getId(), extZom.getId(), new BigDecimal("400.00"));
        SalesSettlementAllocation cardAlloc = salesSettlementService.allocateToSale(
                shop.getId(), cardBatch.getId(), posCard.getId(), new BigDecimal("300.00"));
        assertThat(aggAlloc.getSettlementCategory()).isEqualTo("AGGREGATOR");
        assertThat(cardAlloc.getSettlementCategory()).isEqualTo("CARD_ACQUIRER");
    }
}
