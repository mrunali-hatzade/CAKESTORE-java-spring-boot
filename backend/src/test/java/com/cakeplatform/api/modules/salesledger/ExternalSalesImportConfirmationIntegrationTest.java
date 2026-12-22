package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.exception.DuplicateResourceException;
import com.cakeplatform.api.modules.audit.ActivityLogRepository;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ConfirmImportResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportPreviewResponse;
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
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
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
import java.nio.charset.StandardCharsets;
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
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class ExternalSalesImportConfirmationIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_m552_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ExternalSalesImportService importService;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SubscriptionPlanRepository planRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private SalesEntryRepository salesEntryRepository;
    @Autowired private SalesEntryCollectionRepository collectionRepository;
    @Autowired private SalesLedgerAdjustmentRepository adjustmentRepository;
    @Autowired private SalesImportBatchRepository batchRepository;
    @Autowired private SalesImportRowRepository rowRepository;
    @Autowired private ActivityLogRepository activityLogRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @SpyBean private SalesLedgerService salesLedgerService;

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
            p.setName("M552 Test Plan " + UUID.randomUUID().toString().substring(0, 6));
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

    private MockMultipartFile csvFile(String csv) {
        return new MockMultipartFile("file", "import.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Confirms SALES imports for ZOMATO, SWIGGY, WALK_IN, and zero-collection rows")
    void confirmsSalesImportsAcrossChannelsAndZeroCollection() throws Exception {
        User owner = createUser("m552-sales", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "M552 Bakery");

        String zomatoCsv = """
                external_reference,sale_date,gross_amount,discount_amount,tax_amount,delivery_charge,platform_fee_amount,gateway_fee_amount,collected_amount
                ZOM-C-1,2026-12-15T14:30:00,1000.00,50.00,47.50,40.00,0.00,0.00,1037.50
                ZOM-C-ZERO,2026-12-15T15:00:00,500.00,0.00,,0.00,0.00,0.00,0.00
                """;
        ImportPreviewResponse zomatoPreview = importService.previewImport(
                owner.getId(), csvFile(zomatoCsv), "ZOMATO", "SALES");

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + zomatoPreview.batchId() + "/confirm")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"confirm-zom-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.importedRows").value(2))
                .andExpect(jsonPath("$.skippedRows").value(0))
                .andExpect(jsonPath("$.failedRows").value(0));

        SalesEntry zomPaid = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-C-1")
                .orElseThrow();
        assertThat(zomPaid.getImportBatchId()).isEqualTo(zomatoPreview.batchId());
        assertThat(zomPaid.getImportedAt()).isNotNull();
        assertThat(zomPaid.getExpectedSettlementAmount()).isEqualByComparingTo("1037.50");
        List<SalesEntryCollection> paidCols = collectionRepository
                .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(zomPaid.getId(), shop.getId());
        assertThat(paidCols).hasSize(1);
        assertThat(paidCols.get(0).getCollectionSource()).isEqualTo("ZOMATO");
        assertThat(paidCols.get(0).getSettlementProvider()).isEqualTo("ZOMATO");

        SalesEntry zomZero = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-C-ZERO")
                .orElseThrow();
        assertThat(zomZero.getCollectedAmount()).isEqualByComparingTo("0.00");
        assertThat(zomZero.getTaxAmount()).isNull();
        assertThat(collectionRepository.findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(zomZero.getId(), shop.getId()))
                .isEmpty();

        List<SalesImportRow> rows = rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(zomatoPreview.batchId(), shop.getId());
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.getValidationStatus()).isEqualTo(SalesImportRowStatus.IMPORTED);
            assertThat(r.getSalesEntry()).isNotNull();
            assertThat(r.getParsedPayloadJson()).isNull();
        });

        String walkInCsv = """
                external_reference,sale_date,gross_amount,collected_amount,payment_method
                WLK-C-1,2026-12-16T11:00:00,400.00,400.00,CASH
                """;
        ImportPreviewResponse walkInPreview = importService.previewImport(
                owner.getId(), csvFile(walkInCsv), "WALK_IN", "SALES");
        ConfirmImportResponse walkInRes = importService.confirmImport(owner.getId(), walkInPreview.batchId(), null);
        assertThat(walkInRes.status()).isEqualTo(SalesImportBatchStatus.COMPLETED);

        SalesEntry walkInEntry = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "WALK_IN", "WLK-C-1")
                .orElseThrow();
        assertThat(walkInEntry.getExpectedSettlementAmount()).isEqualByComparingTo("0.00");
        List<SalesEntryCollection> walkInCols = collectionRepository
                .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(walkInEntry.getId(), shop.getId());
        assertThat(walkInCols).hasSize(1);
        assertThat(walkInCols.get(0).getCollectionSource()).isEqualTo("BAKERY_DIRECT");
        assertThat(walkInCols.get(0).getPaymentMethod()).isEqualTo("CASH");

        assertThat(activityLogRepository.findAll())
                .anyMatch(a -> "EXTERNAL_SALES_IMPORT_CONFIRMED".equals(a.getAction())
                        && zomatoPreview.batchId().equals(a.getEntityId()));
    }

    @Test
    @DisplayName("Marks PARTIAL_SUCCESS when batch has VALID, DUPLICATE_IN_FILE, and INVALID rows")
    void confirmsPartialSuccessBatch() {
        User owner = createUser("m552-partial", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(owner, "Partial Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collected_amount
                SWG-1,2026-12-15T12:00:00,600.00,600.00
                SWG-1,2026-12-15T12:00:00,600.00,600.00
                SWG-BAD,bad-date,100.00,100.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "SWIGGY", "SALES");
        ConfirmImportResponse res = importService.confirmImport(owner.getId(), preview.batchId(), null);

        assertThat(res.status()).isEqualTo(SalesImportBatchStatus.PARTIAL_SUCCESS);
        assertThat(res.totalRows()).isEqualTo(3);
        assertThat(res.importedRows()).isEqualTo(1);
        assertThat(res.skippedRows()).isEqualTo(1);
        assertThat(res.failedRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("Confirms REFUNDS with BAKERY_DIRECT/OWNER metadata and preserves aggregator expectedSettlementAmount")
    void confirmsRefundImportAndPreservesAggregatorSettlement() {
        User owner = createUser("m552-ref", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Refund Bakery");

        String salesCsv = """
                external_reference,sale_date,gross_amount,collected_amount
                ZOM-R-1,2026-12-15T12:00:00,1000.00,1000.00
                """;
        ImportPreviewResponse salePrev = importService.previewImport(owner.getId(), csvFile(salesCsv), "ZOMATO", "SALES");
        importService.confirmImport(owner.getId(), salePrev.batchId(), null);

        String refundCsv = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-R-1,RFND-Z-1,250.00,2026-12-16T10:00:00,UPI,Damaged frosting
                """;
        ImportPreviewResponse refPrev = importService.previewImport(owner.getId(), csvFile(refundCsv), "ZOMATO", "REFUNDS");
        ConfirmImportResponse refRes = importService.confirmImport(owner.getId(), refPrev.batchId(), null);

        assertThat(refRes.status()).isEqualTo(SalesImportBatchStatus.COMPLETED);
        assertThat(refRes.importedRows()).isEqualTo(1);

        SalesEntry entry = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-R-1")
                .orElseThrow();
        assertThat(entry.getRefundAmount()).isEqualByComparingTo("250.00");
        assertThat(entry.getNetRevenue()).isEqualByComparingTo("750.00");
        assertThat(entry.getExpectedSettlementAmount()).isEqualByComparingTo("1000.00");

        List<SalesLedgerAdjustment> adjs = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), shop.getId());
        assertThat(adjs).hasSize(1);
        SalesLedgerAdjustment adj = adjs.get(0);
        assertThat(adj.getRefundResponsibility()).isEqualTo("BAKERY_DIRECT");
        assertThat(adj.getIssuedBy()).isEqualTo("OWNER");
        assertThat(adj.getRefundPaymentMethod()).isEqualTo("UPI");
        assertThat(adj.getIsGoodwillOverride()).isFalse();
        assertThat(adj.getExternalRefundReference()).isEqualTo("RFND-Z-1");
    }

    @Test
    @DisplayName("Rejects refunds exceeding netEligibleCollections, cumulative partial refunds, duplicate refs, and missing/cancelled sales")
    void enforcesRefundEligibilityAndDuplicateGuards() {
        User owner = createUser("m552-refguard", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Refund Guard Bakery");

        String salesCsv = """
                external_reference,sale_date,gross_amount,collected_amount
                ZOM-PARTIAL,2026-12-15T12:00:00,1000.00,600.00
                ZOM-CANC,2026-12-15T12:30:00,500.00,500.00
                """;
        ImportPreviewResponse salePrev = importService.previewImport(owner.getId(), csvFile(salesCsv), "ZOMATO", "SALES");
        importService.confirmImport(owner.getId(), salePrev.batchId(), null);

        SalesEntry cancelled = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-CANC")
                .orElseThrow();
        cancelled.setStatus("CANCELLED");
        salesEntryRepository.save(cancelled);

        String refundCsv1 = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-PARTIAL,RFND-OK-1,400.00,2026-12-16T10:00:00,UPI,Partial refund 1
                ZOM-PARTIAL,RFND-OVER-1,300.00,2026-12-16T11:00:00,UPI,Exceeds remaining 200
                ZOM-MISSING,RFND-MISS-1,50.00,2026-12-16T11:00:00,CASH,Missing sale
                ZOM-CANC,RFND-CANC-1,50.00,2026-12-16T11:00:00,CASH,Cancelled sale
                """;
        ImportPreviewResponse refPrev1 = importService.previewImport(owner.getId(), csvFile(refundCsv1), "ZOMATO", "REFUNDS");
        ConfirmImportResponse res1 = importService.confirmImport(owner.getId(), refPrev1.batchId(), null);

        assertThat(res1.status()).isEqualTo(SalesImportBatchStatus.PARTIAL_SUCCESS);
        assertThat(res1.importedRows()).isEqualTo(1);
        assertThat(res1.failedRows()).isEqualTo(3);

        String dupRefCsv = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-PARTIAL,RFND-OK-1,50.00,2026-12-16T12:00:00,UPI,Duplicate ref
                """;
        ImportPreviewResponse dupPrev = importService.previewImport(owner.getId(), csvFile(dupRefCsv), "ZOMATO", "REFUNDS");
        assertThat(dupPrev.previewDuplicateRows()).isEqualTo(1);
        ConfirmImportResponse dupRes = importService.confirmImport(owner.getId(), dupPrev.batchId(), null);
        assertThat(dupRes.skippedRows()).isEqualTo(1);
        assertThat(dupRes.importedRows()).isEqualTo(0);
    }

    @Test
    @DisplayName("Supports idempotent retry with same key and returns 409 for active lease or unkeyed re-confirm")
    void enforcesIdempotencyAndActiveLeaseConflict() throws Exception {
        User owner = createUser("m552-idem", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Idem Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collected_amount
                WLK-IDEM-1,2026-12-15T12:00:00,300.00,300.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "WALK_IN", "SALES");

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"key-abc\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedRows").value(1));

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idempotencyKey\":\"key-abc\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedRows").value(1));

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict());

        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(
                shop.getId(), "WALK_IN", "WLK-IDEM-1")).isPresent();

        ImportPreviewResponse activeLeasePrev = importService.previewImport(
                owner.getId(),
                csvFile("external_reference,sale_date,gross_amount\nWLK-LEASE-1,2026-12-15T12:00:00,200.00\n"),
                "WALK_IN",
                "SALES");
        SalesImportBatch batch = batchRepository.findById(activeLeasePrev.batchId()).orElseThrow();
        batch.setStatus(SalesImportBatchStatus.CONFIRMING);
        batch.setProcessingToken("other-worker-token");
        batch.setLeaseExpiresAt(Instant.now().plusSeconds(60));
        batchRepository.saveAndFlush(batch);

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + activeLeasePrev.batchId() + "/confirm")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Recovers stale CONFIRMING lease without duplicating IMPORTED rows and enforces VALID == 0 finalization guard")
    void recoversStaleLeaseAndEnforcesValidZeroGuard() {
        User owner = createUser("m552-rec", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Recovery Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collected_amount
                ZOM-REC-1,2026-12-15T12:00:00,500.00,500.00
                ZOM-REC-2,2026-12-15T12:30:00,700.00,700.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "ZOMATO", "SALES");

        String oldToken = "crashed-worker";
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status ->
                importService.claimBatchForConfirmation(owner.getId(), preview.batchId(), null, oldToken)
        );
        List<SalesImportRow> rows = rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(preview.batchId(), shop.getId());
        txTemplate.executeWithoutResult(status ->
                importService.processSingleRow(shop.getId(), preview.batchId(), owner.getId(), rows.get(0).getId(), oldToken)
        );

        // Finalizing while row 2 is still VALID must fail
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status ->
                importService.finalizeConfirmedBatch(shop.getId(), preview.batchId(), owner.getId(), oldToken)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unresolved VALID rows");

        // Simulate lease expiration
        SalesImportBatch crashedBatch = batchRepository.findById(preview.batchId()).orElseThrow();
        crashedBatch.setLeaseExpiresAt(Instant.now().minusSeconds(10));
        batchRepository.saveAndFlush(crashedBatch);

        ConfirmImportResponse recovered = importService.confirmImport(owner.getId(), preview.batchId(), null);
        assertThat(recovered.status()).isEqualTo(SalesImportBatchStatus.COMPLETED);
        assertThat(recovered.importedRows()).isEqualTo(2);
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-REC-1")).isPresent();
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-REC-2")).isPresent();
    }

    @Test
    @DisplayName("Concurrent confirmImport calls allow only one winner and reject the second with 409")
    void concurrentConfirmationsAllowSingleWinner() throws Exception {
        User owner = createUser("m552-conc", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Concurrent Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collected_amount
                SWG-CONC-1,2026-12-15T12:00:00,450.00,450.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "SWIGGY", "SALES");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> tasks = List.of(
                () -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                                    .with(authentication(authFor(owner))))
                            .andReturn().getResponse().getStatus();
                },
                () -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                                    .with(authentication(authFor(owner))))
                            .andReturn().getResponse().getStatus();
                }
        );

        List<Future<Integer>> futures = new ArrayList<>();
        for (Callable<Integer> t : tasks) {
            futures.add(pool.submit(t));
        }
        ready.await();
        start.countDown();

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get());
        }
        pool.shutdown();

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(
                shop.getId(), "SWIGGY", "SWG-CONC-1")).isPresent();
    }

    @Test
    @DisplayName("Enforces tenant isolation, owner role, and expired preview rejection")
    void enforcesTenantIsolationRoleAndExpiredPreview() throws Exception {
        User ownerA = createUser("m552-ownA", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(ownerA, "Owner A Bakery");
        User ownerB = createUser("m552-ownB", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(ownerB, "Owner B Bakery");
        User customer = createUser("m552-cust", UserRole.CUSTOMER);

        String csv = """
                external_reference,sale_date,gross_amount
                WLK-ISO-1,2026-12-15T12:00:00,250.00
                """;
        ImportPreviewResponse preview = importService.previewImport(ownerA.getId(), csvFile(csv), "WALK_IN", "SALES");

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                        .with(authentication(authFor(ownerB))))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                        .with(authentication(authFor(customer))))
                .andExpect(status().isForbidden());

        SalesImportBatch batch = batchRepository.findById(preview.batchId()).orElseThrow();
        batch.setExpiresAt(Instant.now().minusSeconds(60));
        batchRepository.saveAndFlush(batch);

        mockMvc.perform(post("/api/owner/sales-ledger/imports/" + preview.batchId() + "/confirm")
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Transient infrastructure failure rolls back row cleanly, preserves VALID + payload, and recovers on stale lease")
    void transientInfrastructureFailurePreservesValidRowAndRecoversViaStaleLease() {
        User owner = createUser("m552-trans", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Transient Recovery Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collected_amount
                ZOM-TR-1,2026-12-15T12:00:00,500.00,500.00
                ZOM-TR-2,2026-12-15T12:30:00,700.00,700.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "ZOMATO", "SALES");

        doCallRealMethod()
                .doThrow(new CannotAcquireLockException("Simulated transient DB lock timeout"))
                .doCallRealMethod()
                .when(salesLedgerService).recomputeProjections(any(SalesEntry.class));

        try {
            assertThatThrownBy(() -> importService.confirmImport(owner.getId(), preview.batchId(), null))
                    .isInstanceOf(CannotAcquireLockException.class);
        } finally {
            reset(salesLedgerService);
        }

        // Row 1 committed; Row 2 rolled back cleanly and stayed VALID with payload intact
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(
                shop.getId(), "ZOMATO", "ZOM-TR-1")).isPresent();
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(
                shop.getId(), "ZOMATO", "ZOM-TR-2")).isEmpty();

        List<SalesImportRow> midRows = rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(preview.batchId(), shop.getId());
        assertThat(midRows.get(0).getValidationStatus()).isEqualTo(SalesImportRowStatus.IMPORTED);
        assertThat(midRows.get(1).getValidationStatus()).isEqualTo(SalesImportRowStatus.VALID);
        assertThat(midRows.get(1).getParsedPayloadJson()).isNotBlank();

        SalesImportBatch midBatch = batchRepository.findById(preview.batchId()).orElseThrow();
        assertThat(midBatch.getStatus()).isEqualTo(SalesImportBatchStatus.CONFIRMING);
        assertThat(midBatch.getFailedRows()).isZero();

        // Simulate lease expiry and recover
        midBatch.setLeaseExpiresAt(Instant.now().minusSeconds(10));
        batchRepository.saveAndFlush(midBatch);

        ConfirmImportResponse recovered = importService.confirmImport(owner.getId(), preview.batchId(), null);
        assertThat(recovered.status()).isEqualTo(SalesImportBatchStatus.COMPLETED);
        assertThat(recovered.importedRows()).isEqualTo(2);
        assertThat(recovered.failedRows()).isZero();
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(
                shop.getId(), "ZOMATO", "ZOM-TR-2")).isPresent();
    }

    @Test
    @DisplayName("Evicted worker with old processingToken cannot mutate rows or finalize after stale-lease takeover")
    void oldWorkerCannotMutateOrFinalizeAfterLeaseTakeover() {
        User owner = createUser("m552-fence", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Token Fence Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collected_amount
                ZOM-FNC-1,2026-12-15T12:00:00,400.00,400.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "ZOMATO", "SALES");

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        String oldToken = "evicted-worker-token";
        String newToken = "new-owner-token";

        txTemplate.executeWithoutResult(status ->
                importService.claimBatchForConfirmation(owner.getId(), preview.batchId(), null, oldToken)
        );
        SalesImportBatch batch = batchRepository.findById(preview.batchId()).orElseThrow();
        batch.setLeaseExpiresAt(Instant.now().minusSeconds(10));
        batchRepository.saveAndFlush(batch);

        txTemplate.executeWithoutResult(status ->
                importService.claimBatchForConfirmation(owner.getId(), preview.batchId(), null, newToken)
        );

        Long rowId = rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(preview.batchId(), shop.getId())
                .get(0).getId();

        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status ->
                importService.processSingleRow(shop.getId(), preview.batchId(), owner.getId(), rowId, oldToken)))
                .isInstanceOf(DuplicateResourceException.class);

        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status ->
                importService.markRowFailed(shop.getId(), preview.batchId(), rowId, oldToken, "stale error")))
                .isInstanceOf(DuplicateResourceException.class);

        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status ->
                importService.finalizeConfirmedBatch(shop.getId(), preview.batchId(), owner.getId(), oldToken)))
                .isInstanceOf(DuplicateResourceException.class);

        // New worker can still process and finalize cleanly
        txTemplate.executeWithoutResult(status ->
                importService.processSingleRow(shop.getId(), preview.batchId(), owner.getId(), rowId, newToken));
        ConfirmImportResponse finalized = txTemplate.execute(status ->
                importService.finalizeConfirmedBatch(shop.getId(), preview.batchId(), owner.getId(), newToken));
        assertThat(finalized.status()).isEqualTo(SalesImportBatchStatus.COMPLETED);
        assertThat(finalized.importedRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("Concurrent refund batches against same sale serialize on lock and never exceed remaining refundable balance")
    void concurrentRefundBatchesAgainstSameSaleEnforceRemainingRefundable() throws Exception {
        User owner = createUser("m552-concref", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Concurrent Refund Bakery");

        String saleCsv = """
                external_reference,sale_date,gross_amount,collected_amount
                ZOM-CR-1,2026-12-15T12:00:00,1000.00,1000.00
                """;
        ImportPreviewResponse salePrev = importService.previewImport(owner.getId(), csvFile(saleCsv), "ZOMATO", "SALES");
        importService.confirmImport(owner.getId(), salePrev.batchId(), null);

        String refCsv1 = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-CR-1,RFND-CR-1,600.00,2026-12-16T10:00:00,UPI,Concurrent refund 1
                """;
        String refCsv2 = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-CR-1,RFND-CR-2,600.00,2026-12-16T10:05:00,UPI,Concurrent refund 2
                """;
        ImportPreviewResponse prev1 = importService.previewImport(owner.getId(), csvFile(refCsv1), "ZOMATO", "REFUNDS");
        ImportPreviewResponse prev2 = importService.previewImport(owner.getId(), csvFile(refCsv2), "ZOMATO", "REFUNDS");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<ConfirmImportResponse>> tasks = List.of(
                () -> { ready.countDown(); start.await(); return importService.confirmImport(owner.getId(), prev1.batchId(), null); },
                () -> { ready.countDown(); start.await(); return importService.confirmImport(owner.getId(), prev2.batchId(), null); }
        );
        List<Future<ConfirmImportResponse>> futures = new ArrayList<>();
        for (Callable<ConfirmImportResponse> t : tasks) futures.add(pool.submit(t));
        ready.await();
        start.countDown();

        List<ConfirmImportResponse> results = new ArrayList<>();
        for (Future<ConfirmImportResponse> f : futures) results.add(f.get());
        pool.shutdown();

        int totalImported = results.stream().mapToInt(ConfirmImportResponse::importedRows).sum();
        int totalFailed = results.stream().mapToInt(ConfirmImportResponse::failedRows).sum();
        assertThat(totalImported).isEqualTo(1);
        assertThat(totalFailed).isEqualTo(1);

        SalesEntry entry = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-CR-1")
                .orElseThrow();
        assertThat(entry.getRefundAmount()).isEqualByComparingTo("600.00");
        assertThat(entry.getNetRevenue()).isEqualByComparingTo("400.00");
        assertThat(adjustmentRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), shop.getId()))
                .hasSize(1);
    }

    @Test
    @DisplayName("Concurrent duplicate external_refund_reference across different sales is blocked by DB constraint")
    void concurrentDuplicateExternalRefundReferenceAcrossDifferentSalesProtectedByDbConstraint() throws Exception {
        User owner = createUser("m552-dupref", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Dup Refund Ref Bakery");

        String saleCsv = """
                external_reference,sale_date,gross_amount,collected_amount
                ZOM-S1,2026-12-15T12:00:00,800.00,800.00
                ZOM-S2,2026-12-15T12:30:00,800.00,800.00
                """;
        ImportPreviewResponse salePrev = importService.previewImport(owner.getId(), csvFile(saleCsv), "ZOMATO", "SALES");
        importService.confirmImport(owner.getId(), salePrev.batchId(), null);

        String refCsv1 = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-S1,RFND-SHARED-1,200.00,2026-12-16T10:00:00,UPI,Shared ref 1
                """;
        String refCsv2 = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-S2,RFND-SHARED-1,200.00,2026-12-16T10:00:00,UPI,Shared ref 2
                """;
        ImportPreviewResponse prev1 = importService.previewImport(owner.getId(), csvFile(refCsv1), "ZOMATO", "REFUNDS");
        ImportPreviewResponse prev2 = importService.previewImport(owner.getId(), csvFile(refCsv2), "ZOMATO", "REFUNDS");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<ConfirmImportResponse>> tasks = List.of(
                () -> { ready.countDown(); start.await(); return importService.confirmImport(owner.getId(), prev1.batchId(), null); },
                () -> { ready.countDown(); start.await(); return importService.confirmImport(owner.getId(), prev2.batchId(), null); }
        );
        List<Future<ConfirmImportResponse>> futures = new ArrayList<>();
        for (Callable<ConfirmImportResponse> t : tasks) futures.add(pool.submit(t));
        ready.await();
        start.countDown();

        List<ConfirmImportResponse> results = new ArrayList<>();
        for (Future<ConfirmImportResponse> f : futures) results.add(f.get());
        pool.shutdown();

        assertThat(results.stream().mapToInt(ConfirmImportResponse::importedRows).sum()).isEqualTo(1);
        assertThat(results.stream().mapToInt(ConfirmImportResponse::failedRows).sum()).isEqualTo(1);
    }

    @Test
    @DisplayName("recomputeProjections classifies OTHER_AGGREGATOR, AGGREGATOR, ONLINE_GATEWAY, UNKNOWN_LEGACY, and BAKERY_DIRECT accurately")
    void recomputeProjectionsClassifiesAllCollectionSourcesAccurately() {
        User owner = createUser("m552-colsrc", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "CollectionSource Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collection_source,payment_method,collected_amount
                OTH-1,2026-12-15T10:00:00,500.00,OTHER_AGGREGATOR,OTHER,500.00
                OTH-2,2026-12-15T10:10:00,500.00,AGGREGATOR,UPI,500.00
                OTH-3,2026-12-15T10:20:00,500.00,ONLINE_GATEWAY,UPI,500.00
                OTH-4,2026-12-15T10:30:00,500.00,BAKERY_DIRECT,CARD,500.00
                OTH-5,2026-12-15T10:40:00,500.00,BAKERY_DIRECT,CASH,500.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "OTHER", "SALES");
        ConfirmImportResponse res = importService.confirmImport(owner.getId(), preview.batchId(), null);
        assertThat(res.status()).isEqualTo(SalesImportBatchStatus.COMPLETED);

        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "OTH-1")
                .orElseThrow().getExpectedSettlementAmount()).isEqualByComparingTo("500.00");
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "OTH-2")
                .orElseThrow().getExpectedSettlementAmount()).isEqualByComparingTo("500.00");
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "OTH-3")
                .orElseThrow().getExpectedSettlementAmount()).isEqualByComparingTo("500.00");
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "OTH-4")
                .orElseThrow().getExpectedSettlementAmount()).isEqualByComparingTo("500.00");
        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "OTH-5")
                .orElseThrow().getExpectedSettlementAmount()).isEqualByComparingTo("0.00");

        // Verify UNKNOWN_LEGACY stays excluded even when paymentMethod is CARD
        SalesEntry legacyEntry = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "OTH-4")
                .orElseThrow();
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            SalesEntry managed = salesEntryRepository.findById(legacyEntry.getId()).orElseThrow();
            List<SalesEntryCollection> cols = collectionRepository
                    .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(managed.getId(), shop.getId());
            cols.get(0).setCollectionSource("UNKNOWN_LEGACY");
            collectionRepository.saveAndFlush(cols.get(0));
            salesLedgerService.recomputeProjections(managed);
            salesEntryRepository.saveAndFlush(managed);
        });
        assertThat(salesEntryRepository.findById(legacyEntry.getId()).orElseThrow().getExpectedSettlementAmount())
                .isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("Rejects VOIDED sale refunds, caps refundable at customerPayable when lower than collections, and records refundedAt")
    void rejectsVoidedSaleRefundAndCapsAtCustomerPayableWhenLowerThanCollections() {
        User owner = createUser("m554-voidcap", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Void and Cap Bakery");

        String salesCsv = """
                external_reference,sale_date,gross_amount,discount_amount,collected_amount
                ZOM-VOIDED,2026-12-15T12:00:00,500.00,0.00,500.00
                ZOM-CAP,2026-12-15T12:30:00,1000.00,400.00,800.00
                """;
        ImportPreviewResponse salePrev = importService.previewImport(owner.getId(), csvFile(salesCsv), "ZOMATO", "SALES");
        importService.confirmImport(owner.getId(), salePrev.batchId(), null);

        SalesEntry voided = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-VOIDED")
                .orElseThrow();
        voided.setStatus("VOIDED");
        salesEntryRepository.save(voided);

        String refundCsv = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-VOIDED,RFND-VOID-1,50.00,2026-12-16T09:00:00,CASH,Voided sale
                ZOM-CAP,RFND-CAP-OVER,650.00,2026-12-16T09:10:00,UPI,Exceeds customerPayable 600
                ZOM-CAP,RFND-CAP-OK,600.00,2026-12-16T09:20:00,UPI,Exact customerPayable cap
                """;
        ImportPreviewResponse refPrev = importService.previewImport(owner.getId(), csvFile(refundCsv), "ZOMATO", "REFUNDS");
        ConfirmImportResponse res = importService.confirmImport(owner.getId(), refPrev.batchId(), null);

        assertThat(res.status()).isEqualTo(SalesImportBatchStatus.PARTIAL_SUCCESS);
        assertThat(res.importedRows()).isEqualTo(1);
        assertThat(res.failedRows()).isEqualTo(2);

        SalesEntry cappedEntry = salesEntryRepository
                .findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "ZOMATO", "ZOM-CAP")
                .orElseThrow();
        List<SalesLedgerAdjustment> adjs = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(cappedEntry.getId(), shop.getId());
        assertThat(adjs).hasSize(1);
        SalesLedgerAdjustment adj = adjs.get(0);
        assertThat(adj.getRefundResponsibility()).isEqualTo("BAKERY_DIRECT");
        assertThat(adj.getIssuedBy()).isEqualTo("OWNER");
        assertThat(adj.getRefundPaymentMethod()).isEqualTo("UPI");
        assertThat(adj.getRefundedAt()).isNotNull();
        assertThat(adj.getAmount()).isEqualByComparingTo("600.00");
    }

    @Test
    @DisplayName("Category-split projections isolate BAKERY_DIRECT (CASH/UPI/CARD) from aggregator receivables")
    void verifiesBakeryDirectUpiAndCategorySplitProjections() {
        User owner = createUser("m554-catsplit", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Category Split Bakery");

        String csv = """
                external_reference,sale_date,gross_amount,collection_source,payment_method,collected_amount
                CAT-UPI,2026-12-15T10:00:00,400.00,BAKERY_DIRECT,UPI,400.00
                CAT-CARD,2026-12-15T10:10:00,500.00,BAKERY_DIRECT,CARD,500.00
                CAT-CASH,2026-12-15T10:20:00,300.00,BAKERY_DIRECT,CASH,300.00
                CAT-AGG,2026-12-15T10:30:00,700.00,OTHER_AGGREGATOR,OTHER,700.00
                """;
        ImportPreviewResponse preview = importService.previewImport(owner.getId(), csvFile(csv), "OTHER", "SALES");
        ConfirmImportResponse res = importService.confirmImport(owner.getId(), preview.batchId(), null);
        assertThat(res.status()).isEqualTo(SalesImportBatchStatus.COMPLETED);

        SalesEntry upiEntry = salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "CAT-UPI").orElseThrow();
        assertThat(upiEntry.getBakeryDirectCollected()).isEqualByComparingTo("400.00");
        assertThat(upiEntry.getAggregatorCollected()).isEqualByComparingTo("0.00");
        assertThat(upiEntry.getCardAcquirerCollected()).isEqualByComparingTo("0.00");
        assertThat(upiEntry.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");
        assertThat(upiEntry.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("0.00");
        assertThat(upiEntry.getExpectedSettlementAmount()).isEqualByComparingTo("0.00");

        SalesEntry cardEntry = salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "CAT-CARD").orElseThrow();
        assertThat(cardEntry.getBakeryDirectCollected()).isEqualByComparingTo("500.00");
        assertThat(cardEntry.getAggregatorCollected()).isEqualByComparingTo("0.00");
        assertThat(cardEntry.getCardAcquirerCollected()).isEqualByComparingTo("500.00");
        assertThat(cardEntry.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");
        assertThat(cardEntry.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("500.00");

        SalesEntry cashEntry = salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "CAT-CASH").orElseThrow();
        assertThat(cashEntry.getBakeryDirectCollected()).isEqualByComparingTo("300.00");
        assertThat(cashEntry.getAggregatorCollected()).isEqualByComparingTo("0.00");
        assertThat(cashEntry.getExpectedAggregatorSettlement()).isEqualByComparingTo("0.00");

        SalesEntry aggEntry = salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(shop.getId(), "OTHER", "CAT-AGG").orElseThrow();
        assertThat(aggEntry.getBakeryDirectCollected()).isEqualByComparingTo("0.00");
        assertThat(aggEntry.getAggregatorCollected()).isEqualByComparingTo("700.00");
        assertThat(aggEntry.getExpectedAggregatorSettlement()).isEqualByComparingTo("700.00");
        assertThat(aggEntry.getExpectedCardAcquirerSettlement()).isEqualByComparingTo("0.00");
    }
}
