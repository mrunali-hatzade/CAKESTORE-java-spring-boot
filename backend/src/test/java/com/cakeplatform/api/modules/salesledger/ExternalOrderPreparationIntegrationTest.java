package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.audit.ActivityLog;
import com.cakeplatform.api.modules.audit.ActivityLogRepository;
import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.CreateExternalOrderRequest;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.ExternalOrderCollectionRequest;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.ExternalOrderResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.UpdateExternalPrepStatusRequest;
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
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class ExternalOrderPreparationIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_m554_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ExternalOrderService externalOrderService;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SubscriptionPlanRepository planRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private SalesEntryRepository salesEntryRepository;
    @Autowired private SalesLedgerAdjustmentRepository adjustmentRepository;
    @Autowired private ActivityLoggerService activityLoggerService;
    @SpyBean private ActivityLogRepository activityLogRepository;
    @SpyBean private ExternalOrderFulfillmentRepository fulfillmentRepository;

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
            p.setName("M554 Plan " + UUID.randomUUID().toString().substring(0, 6));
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

    private ExternalOrderResponse createZomatoOrder(User owner, String ref, Instant saleDate) {
        return externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "ZOMATO", "QUICK_TOTAL", ref, null, saleDate,
                        new BigDecimal("1000.00"), new BigDecimal("100.00"), null, null,
                        new BigDecimal("150.00"), null,
                        "Secret Customer Name", "+919876543210", null, "DELIVERY", null, null,
                        List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("900.00"), null, null))
                )
        );
    }

    @Test
    @DisplayName("Executes full lifecycle NEW -> ACCEPTED -> PREPARING -> READY -> COMPLETED without mutating financials and writes audit logs")
    void executesFullPreparationLifecyclePreservingFinancialsAndLoggingAudit() throws Exception {
        User owner = createUser("m554-life", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Lifecycle Bakery");
        ExternalOrderResponse order = createZomatoOrder(owner, "ZOM-L-1", Instant.parse("2026-12-20T10:00:00Z"));
        Long entryId = order.salesEntryId();

        // NEW -> READY (invalid skip) -> 409
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"READY\"}"))
                .andExpect(status().isConflict());

        // NEW -> ACCEPTED
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.fulfillment.acceptedAt").isNotEmpty());

        // Repeated ACCEPTED -> 200 OK idempotently (no extra audit log)
        long logsBeforeRepeat = activityLogRepository.findAll().stream()
                .filter(a -> "EXTERNAL_ORDER_PREP_STATUS_UPDATED".equals(a.getAction()) && entryId.equals(a.getEntityId()))
                .count();
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("ACCEPTED"));
        long logsAfterRepeat = activityLogRepository.findAll().stream()
                .filter(a -> "EXTERNAL_ORDER_PREP_STATUS_UPDATED".equals(a.getAction()) && entryId.equals(a.getEntityId()))
                .count();
        assertThat(logsAfterRepeat).isEqualTo(logsBeforeRepeat);

        // ACCEPTED -> PREPARING -> READY -> COMPLETED
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"PREPARING\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("PREPARING"))
                .andExpect(jsonPath("$.fulfillment.preparingAt").isNotEmpty());

        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"READY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("READY"))
                .andExpect(jsonPath("$.fulfillment.readyAt").isNotEmpty());

        // READY -> PREPARING (backward invalid) -> 409
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"PREPARING\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"COMPLETED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.fulfillment.completedAt").isNotEmpty());

        // Terminal COMPLETED cannot reopen or cancel -> 409
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + entryId + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"CANCELLED\"}"))
                .andExpect(status().isConflict());

        // Financials completely unchanged
        SalesEntry persisted = salesEntryRepository.findByIdAndShopId(entryId, shop.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo("RECORDED");
        assertThat(persisted.getNetRevenue()).isEqualByComparingTo("900.00");
        assertThat(persisted.getExpectedSettlementAmount()).isEqualByComparingTo("750.00");
        assertThat(persisted.getActualSettlementAmount()).isEqualByComparingTo("0.00");
        assertThat(persisted.getCollectedAmount()).isEqualByComparingTo("900.00");

        // Audit logs recorded without customer PII
        List<ActivityLog> logs = activityLogRepository.findAll().stream()
                .filter(a -> "EXTERNAL_ORDER_PREP_STATUS_UPDATED".equals(a.getAction()) && entryId.equals(a.getEntityId()))
                .toList();
        assertThat(logs).hasSize(4);
        assertThat(logs).allSatisfy(log -> {
            assertThat(log.getMetadata()).doesNotContain("Secret Customer Name");
            assertThat(log.getMetadata()).doesNotContain("9876543210");
        });
    }

    @Test
    @DisplayName("Allows cancellation from NEW/ACCEPTED/PREPARING/READY without voiding sale or creating refunds, and blocks reopening")
    void allowsPreparationCancellationWithoutFinancialVoidOrRefund() throws Exception {
        User owner = createUser("m554-canc", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Cancel Prep Bakery");

        ExternalOrderResponse o1 = createZomatoOrder(owner, "ZOM-C-1", Instant.now());
        ExternalOrderResponse o2 = createZomatoOrder(owner, "ZOM-C-2", Instant.now());

        // Cancel from NEW with reason
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + o1.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"CANCELLED\",\"reason\":\"Out of mango puree\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.fulfillment.cancelledAt").isNotEmpty());

        // Reopen CANCELLED -> ACCEPTED -> 409
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + o1.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}"))
                .andExpect(status().isConflict());

        // Financial sale remains RECORDED with zero refunds/voids
        SalesEntry entry = salesEntryRepository.findByIdAndShopId(o1.salesEntryId(), shop.getId()).orElseThrow();
        assertThat(entry.getStatus()).isEqualTo("RECORDED");
        assertThat(entry.getRefundAmount()).isEqualByComparingTo("0.00");
        assertThat(entry.getNetRevenue()).isEqualByComparingTo("900.00");
        assertThat(adjustmentRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(o1.salesEntryId(), shop.getId()))
                .isEmpty();

        assertThat(activityLogRepository.findAll())
                .anyMatch(a -> "EXTERNAL_ORDER_PREP_STATUS_UPDATED".equals(a.getAction())
                        && o1.salesEntryId().equals(a.getEntityId())
                        && a.getMetadata().contains("reason=Out of mango puree"));

        // Cancel from READY
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + o2.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}")).andExpect(status().isOk());
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + o2.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"PREPARING\"}")).andExpect(status().isOk());
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + o2.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"READY\"}")).andExpect(status().isOk());
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + o2.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"CANCELLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("CANCELLED"));
    }

    @Test
    @DisplayName("Concurrent conflicting transitions allow only one winner and return 409 for the loser")
    void concurrentConflictingTransitionsSerializeWithLock() throws Exception {
        User owner = createUser("m554-conc", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(owner, "Concurrent Prep Bakery");
        ExternalOrderResponse order = createZomatoOrder(owner, "ZOM-CONC-1", Instant.now());

        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + order.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + order.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"PREPARING\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + order.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"READY\"}"))
                .andExpect(status().isOk());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> tasks = List.of(
                () -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + order.salesEntryId() + "/preparation-status")
                                    .with(authentication(authFor(owner)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"prepStatus\":\"COMPLETED\"}"))
                            .andReturn().getResponse().getStatus();
                },
                () -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + order.salesEntryId() + "/preparation-status")
                                    .with(authentication(authFor(owner)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"prepStatus\":\"CANCELLED\"}"))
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

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
    }

    @Test
    @DisplayName("Supports pagination, filtering by prepStatus/channel/date range, and enforces tenant/role security")
    void supportsPaginationFiltersAndEnforcesTenantRoleSecurity() throws Exception {
        User ownerA = createUser("m554-ownA", UserRole.SHOP_OWNER);
        Shop shopA = createActiveSubscribedShop(ownerA, "Prep Bakery A");
        User ownerB = createUser("m554-ownB", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(ownerB, "Prep Bakery B");
        User customer = createUser("m554-cust", UserRole.CUSTOMER);

        ExternalOrderResponse z1 = createZomatoOrder(ownerA, "ZOM-FLT-1", Instant.parse("2026-12-18T10:00:00Z"));
        ExternalOrderResponse z2 = createZomatoOrder(ownerA, "ZOM-FLT-2", Instant.parse("2026-12-20T10:00:00Z"));
        externalOrderService.createManualExternalOrder(
                ownerA.getId(),
                new CreateExternalOrderRequest(
                        "SWIGGY", "QUICK_TOTAL", "SWG-FLT-1", null, Instant.parse("2026-12-19T10:00:00Z"),
                        new BigDecimal("400.00"), null, null, null, null, null,
                        null, null, null, null, null, null, null
                )
        );
        // SalesEntry without ExternalOrderFulfillment must not appear or be accessible via external-orders
        SalesEntry plainPos = new SalesEntry();
        plainPos.setShop(shopA);
        plainPos.setSourceChannel("WALK_IN");
        plainPos.setEntryMode("QUICK_TOTAL");
        plainPos.setGrossAmount(new BigDecimal("100.00"));
        plainPos.setNetRevenue(new BigDecimal("100.00"));
        plainPos = salesEntryRepository.saveAndFlush(plainPos);

        // Move z2 to ACCEPTED
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + z2.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(ownerA)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());

        // Filter by channel=ZOMATO & prepStatus=ACCEPTED
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("channel", "ZOMATO")
                        .param("prepStatus", "ACCEPTED")
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].salesEntryId").value(z2.salesEntryId()));

        // Filter by date range [2026-12-18..2026-12-19] -> z1 + swiggy (2)
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("from", "2026-12-18T00:00:00Z")
                        .param("to", "2026-12-19T23:59:59Z")
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        // Pagination size=1 page=0
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("page", "0")
                        .param("size", "1")
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content.length()").value(1));

        // Pagination limit > 100 rejected
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("size", "101")
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isBadRequest());

        // Get detail
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders/" + z1.salesEntryId())
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.salesEntryId").value(z1.salesEntryId()));

        // SalesEntry without fulfillment -> 404
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders/" + plainPos.getId())
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isNotFound());

        // Cross-tenant GET & PATCH -> 404
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders/" + z1.salesEntryId())
                        .with(authentication(authFor(ownerB))))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + z1.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(ownerB)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}"))
                .andExpect(status().isNotFound());

        // Unauthorized role -> 403
        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(customer))))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/owner/sales-ledger/external-orders/" + z1.salesEntryId() + "/preparation-status")
                        .with(authentication(authFor(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prepStatus\":\"ACCEPTED\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Audit persistence failure rolls back fulfillment update and fulfillment failure leaves no audit record")
    void auditAndFulfillmentRollbackAtomicallyAndPreserveAsyncLogger() throws Exception {
        User owner = createUser("m554-rollback", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Atomic Audit Bakery");
        ExternalOrderResponse order = createZomatoOrder(owner, "ZOM-RB-1", Instant.now());
        Long entryId = order.salesEntryId();

        // 1. Audit persistence failure rolls back fulfillment status update
        doThrow(new DataIntegrityViolationException("Simulated audit DB failure"))
                .when(activityLogRepository).saveAndFlush(any(ActivityLog.class));
        try {
            assertThatThrownBy(() -> externalOrderService.updatePreparationStatus(
                    owner.getId(), entryId, new UpdateExternalPrepStatusRequest("ACCEPTED", null)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            reset(activityLogRepository);
        }

        ExternalOrderFulfillment afterAuditFail = fulfillmentRepository
                .findBySalesEntryIdAndShopId(entryId, shop.getId()).orElseThrow();
        assertThat(afterAuditFail.getPrepStatus()).isEqualTo(ExternalPrepStatus.NEW);
        assertThat(afterAuditFail.getAcceptedAt()).isNull();
        assertThat(activityLogRepository.findAll().stream()
                .filter(a -> "EXTERNAL_ORDER_PREP_STATUS_UPDATED".equals(a.getAction()) && entryId.equals(a.getEntityId())))
                .isEmpty();

        // 2. Fulfillment persistence failure does not leave an audit record
        doThrow(new RuntimeException("Simulated fulfillment save failure"))
                .when(fulfillmentRepository).saveAndFlush(any(ExternalOrderFulfillment.class));
        try {
            assertThatThrownBy(() -> externalOrderService.updatePreparationStatus(
                    owner.getId(), entryId, new UpdateExternalPrepStatusRequest("ACCEPTED", null)))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            reset(fulfillmentRepository);
        }

        ExternalOrderFulfillment afterFulfillFail = fulfillmentRepository
                .findBySalesEntryIdAndShopId(entryId, shop.getId()).orElseThrow();
        assertThat(afterFulfillFail.getPrepStatus()).isEqualTo(ExternalPrepStatus.NEW);
        assertThat(activityLogRepository.findAll().stream()
                .filter(a -> "EXTERNAL_ORDER_PREP_STATUS_UPDATED".equals(a.getAction()) && entryId.equals(a.getEntityId())))
                .isEmpty();

        // 3. Synchronous logger enforces Propagation.MANDATORY when called outside an active transaction
        assertThatThrownBy(() -> activityLoggerService.logActivitySync(
                owner.getId(), shop.getId(), "NO_TX_TEST", "SHOP", shop.getId(), "test"))
                .isInstanceOf(IllegalTransactionStateException.class);

        // 4. Existing @Async logActivity() still persists asynchronously
        String asyncAction = "M554_ASYNC_PRESERVED_" + UUID.randomUUID().toString().substring(0, 6);
        activityLoggerService.logActivity(owner.getId(), shop.getId(), asyncAction, "SHOP", shop.getId(), "async=true");
        boolean found = false;
        for (int i = 0; i < 30; i++) {
            if (activityLogRepository.findAll().stream().anyMatch(a -> asyncAction.equals(a.getAction()))) {
                found = true;
                break;
            }
            Thread.sleep(100);
        }
        assertThat(found).isTrue();
    }

    @Test
    @DisplayName("Rejects invalid date ranges, pagination bounds, and invalid prepStatus/channel filters")
    void rejectsInvalidPaginationDateRangeAndFilterParameters() throws Exception {
        User owner = createUser("m554-edge", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(owner, "Filter Edge Bakery");

        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("from", "2026-12-20T00:00:00Z")
                        .param("to", "2026-12-19T00:00:00Z")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("page", "-1")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("size", "0")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("size", "101")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("prepStatus", "INVALID_STATUS")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/owner/sales-ledger/external-orders")
                        .param("channel", "INVALID_CHANNEL")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isBadRequest());
    }
}
