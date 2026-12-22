package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.exception.ResourceNotFoundException;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportBatchDetailResponse;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportBatchSummaryDTO;
import com.cakeplatform.api.modules.salesledger.dto.ExternalSalesImportDtos.ImportPreviewResponse;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.VerificationStatus;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.subscription.SubscriptionPlan;
import com.cakeplatform.api.modules.subscription.SubscriptionPlanRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ExternalSalesImportHistoryIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_m58_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private ExternalSalesImportService importService;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SubscriptionPlanRepository planRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;

    private User createUser(String prefix) {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User user = new User();
        user.setEmail(prefix + "-" + uniq + "@cakestore.test");
        user.setPasswordHash("hashed-password");
        user.setFullName(prefix + " User");
        user.setMobile("9" + String.format("%09d", Math.abs(uniq.hashCode()) % 1_000_000_000));
        user.setRole(UserRole.SHOP_OWNER);
        user.setStatus(UserStatus.ACTIVE);
        return userRepository.save(user);
    }

    private Shop createActiveShop(User owner, String name) {
        Shop shop = new Shop();
        shop.setOwner(owner);
        shop.setBusinessName(name);
        shop.setEmail(owner.getEmail());
        shop.setPhone(owner.getMobile());
        shop.setAddress("100 Test St");
        shop.setCity("Bengaluru");
        shop.setState("Karnataka");
        shop.setPincode("560001");
        shop.setStatus(ShopStatus.ACTIVE);
        shop.setVerificationStatus(VerificationStatus.VERIFIED);
        shop.setTimezone("Asia/Kolkata");
        Shop saved = shopRepository.save(shop);

        SubscriptionPlan plan = new SubscriptionPlan();
        plan.setName("M5.8 Plan " + UUID.randomUUID().toString().substring(0, 6));
        plan.setPrice(new BigDecimal("350.00"));
        plan.setCurrency("INR");
        plan.setBillingCycle("monthly");
        plan.setDurationDays(30);
        plan.setIsActive(true);
        plan = planRepository.save(plan);

        Subscription sub = new Subscription();
        sub.setShop(saved);
        sub.setPlan(plan);
        sub.setStatus(SubscriptionStatus.ACTIVE);
        sub.setAmount(plan.getPrice());
        sub.setStartDate(LocalDateTime.now(ZoneOffset.UTC).minusDays(1));
        sub.setExpiryDate(LocalDateTime.now(ZoneOffset.UTC).plusDays(29));
        subscriptionRepository.save(sub);

        return saved;
    }

    private MockMultipartFile csvFile(String content) {
        return new MockMultipartFile("file", "history.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Lists owner import batches with pagination, filters, and batch detail retrieval")
    void listsBatchesWithFiltersAndRetrievesDetails() {
        User owner = createUser("m58-owner");
        createActiveShop(owner, "History Bakery");

        String salesCsv = """
                external_reference,sale_date,gross_amount,collected_amount
                HIST-1,2026-12-15T10:00:00,500.00,500.00
                """;
        ImportPreviewResponse prev1 = importService.previewImport(owner.getId(), csvFile(salesCsv), "ZOMATO", "SALES");
        importService.confirmImport(owner.getId(), prev1.batchId(), null);

        String swiggyCsv = """
                external_reference,sale_date,gross_amount,collected_amount
                HIST-2,2026-12-15T11:00:00,300.00,300.00
                """;
        ImportPreviewResponse prev2 = importService.previewImport(owner.getId(), csvFile(swiggyCsv), "SWIGGY", "SALES");

        Page<ImportBatchSummaryDTO> allPage = importService.listImportBatches(
                owner.getId(), 0, 10, null, null, null, null, null);
        assertThat(allPage.getTotalElements()).isEqualTo(2);
        assertThat(allPage.getContent().get(0).batchId()).isEqualTo(prev2.batchId());
        assertThat(allPage.getContent().get(1).batchId()).isEqualTo(prev1.batchId());

        // Filter by channel & status
        Page<ImportBatchSummaryDTO> filtered = importService.listImportBatches(
                owner.getId(), 0, 10, "SALES", "COMPLETED", "ZOMATO",
                Instant.now().minus(1, ChronoUnit.HOURS), Instant.now().plus(1, ChronoUnit.HOURS));
        assertThat(filtered.getTotalElements()).isEqualTo(1);
        assertThat(filtered.getContent().get(0).batchId()).isEqualTo(prev1.batchId());

        // Detail retrieval
        ImportBatchDetailResponse detail = importService.getImportBatchDetail(owner.getId(), prev1.batchId());
        assertThat(detail.batch().batchId()).isEqualTo(prev1.batchId());
        assertThat(detail.batch().status()).isEqualTo(SalesImportBatchStatus.COMPLETED);
        assertThat(detail.rows()).hasSize(1);
        assertThat(detail.rows().get(0).externalReference()).isEqualTo("HIST-1");
        assertThat(detail.rows().get(0).validationStatus()).isEqualTo(SalesImportRowStatus.IMPORTED);
        assertThat(detail.rows().get(0).salesEntryId()).isNotNull();
        assertThat(detail.rows().get(0).grossAmount()).isEqualByComparingTo("500.00");
    }

    @Test
    @DisplayName("Enforces tenant isolation on history list, batch detail, missing batch 404, and empty history")
    void enforcesTenantIsolationAndEmptyHistory() {
        User owner1 = createUser("m58-o1");
        User owner2 = createUser("m58-o2");
        createActiveShop(owner1, "Bakery One");
        createActiveShop(owner2, "Bakery Two");

        String salesCsv = """
                external_reference,sale_date,gross_amount,collected_amount
                ISO-1,2026-12-15T10:00:00,400.00,400.00
                """;
        ImportPreviewResponse prev1 = importService.previewImport(owner1.getId(), csvFile(salesCsv), "ZOMATO", "SALES");

        // Owner 2 sees empty history
        Page<ImportBatchSummaryDTO> owner2Page = importService.listImportBatches(
                owner2.getId(), 0, 20, null, null, null, null, null);
        assertThat(owner2Page.getTotalElements()).isZero();
        assertThat(owner2Page.getContent()).isEmpty();

        // Owner 2 cannot access Owner 1's batch
        assertThatThrownBy(() -> importService.getImportBatchDetail(owner2.getId(), prev1.batchId()))
                .isInstanceOf(ResourceNotFoundException.class);

        // Missing batch throws ResourceNotFoundException
        assertThatThrownBy(() -> importService.getImportBatchDetail(owner1.getId(), 999999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
