package com.cakeplatform.api.modules.salesledger;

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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class ExternalSalesImportPreviewIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_m551_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SubscriptionPlanRepository planRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private SalesEntryRepository salesEntryRepository;
    @Autowired private SalesLedgerAdjustmentRepository adjustmentRepository;
    @Autowired private SalesImportBatchRepository batchRepository;
    @Autowired private SalesImportRowRepository rowRepository;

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

        SubscriptionPlan plan = new SubscriptionPlan();
        plan.setName("M551 Plan " + UUID.randomUUID().toString().substring(0, 6));
        plan.setPrice(new BigDecimal("999.00"));
        plan.setDurationDays(30);
        plan.setBillingCycle("monthly");
        plan.setCurrency("INR");
        plan.setIsActive(true);
        plan = planRepository.save(plan);

        Subscription sub = new Subscription();
        sub.setShop(s);
        sub.setPlan(plan);
        sub.setStatus(SubscriptionStatus.ACTIVE);
        sub.setAmount(plan.getPrice());
        sub.setStartDate(LocalDateTime.now().minusDays(1));
        sub.setExpiryDate(LocalDateTime.now().plusDays(29));
        subscriptionRepository.save(sub);

        return s;
    }

    private Authentication authFor(User user) {
        CustomUserDetails details = new CustomUserDetails(user);
        return new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());
    }

    @Test
    @DisplayName("M5.5.1: Downloads SALES and REFUNDS CSV templates")
    void downloadsCsvTemplates() throws Exception {
        User owner = createUser("m551tpl", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(owner, "Template Bakery");

        mockMvc.perform(get("/api/owner/sales-ledger/imports/template")
                        .param("type", "SALES")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/csv")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("external_reference,sale_date,gross_amount")));

        mockMvc.perform(get("/api/owner/sales-ledger/imports/template")
                        .param("type", "REFUNDS")
                        .with(authentication(authFor(owner))))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason")));
    }

    @Test
    @DisplayName("M5.5.1: Persists PREVIEW batch, detects intra-file and DB duplicates, and creates zero financial rows")
    void previewsSalesAndRefundsWithDuplicateDetectionAndZeroFinancialWrites() throws Exception {
        User ownerA = createUser("m551a", UserRole.SHOP_OWNER);
        Shop shopA = createActiveSubscribedShop(ownerA, "Bakery A");
        User ownerB = createUser("m551b", UserRole.SHOP_OWNER);
        Shop shopB = createActiveSubscribedShop(ownerB, "Bakery B");

        // Existing SalesEntry on Shop A and same external_reference on Shop B (must NOT collide across tenants)
        SalesEntry existingA = new SalesEntry();
        existingA.setShop(shopA);
        existingA.setSourceChannel("ZOMATO");
        existingA.setExternalReference("ZOM-EXIST-1");
        existingA.setGrossAmount(new BigDecimal("500.00"));
        existingA.setNetRevenue(new BigDecimal("500.00"));
        existingA = salesEntryRepository.saveAndFlush(existingA);

        SalesEntry existingB = new SalesEntry();
        existingB.setShop(shopB);
        existingB.setSourceChannel("ZOMATO");
        existingB.setExternalReference("ZOM-NEW-1");
        existingB.setGrossAmount(new BigDecimal("400.00"));
        existingB.setNetRevenue(new BigDecimal("400.00"));
        salesEntryRepository.saveAndFlush(existingB);

        long salesCountBefore = salesEntryRepository.count();
        long adjCountBefore = adjustmentRepository.count();

        String salesCsv = """
                external_reference,sale_date,gross_amount,discount_amount,tax_amount
                ZOM-NEW-1,2026-12-15T14:30:00,1000.00,50.00,
                ZOM-NEW-1,2026-12-15T14:30:00,1000.00,50.00,
                ZOM-EXIST-1,2026-12-15T15:00:00,500.00,0.00,25.00
                ZOM-BAD,-2026,100.00,0.00,
                """;
        MockMultipartFile salesFile = new MockMultipartFile(
                "file", "zomato.csv", "text/csv", salesCsv.getBytes(StandardCharsets.UTF_8));

        // Even if client attempts to pass shopId, tenant resolution stays Shop A
        mockMvc.perform(multipart("/api/owner/sales-ledger/imports/preview")
                        .file(salesFile)
                        .param("sourceChannel", "ZOMATO")
                        .param("importType", "SALES")
                        .param("shopId", String.valueOf(shopB.getId()))
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PREVIEW"))
                .andExpect(jsonPath("$.totalRows").value(4))
                .andExpect(jsonPath("$.previewValidRows").value(1))
                .andExpect(jsonPath("$.previewDuplicateRows").value(2))
                .andExpect(jsonPath("$.previewInvalidRows").value(1))
                .andExpect(jsonPath("$.rows[0].validationStatus").value("VALID"))
                .andExpect(jsonPath("$.rows[1].validationStatus").value("DUPLICATE_IN_FILE"))
                .andExpect(jsonPath("$.rows[2].validationStatus").value("DUPLICATE_EXISTING"))
                .andExpect(jsonPath("$.rows[3].validationStatus").value("INVALID"));

        // Zero SalesEntry or SalesLedgerAdjustment rows created by preview
        assertThat(salesEntryRepository.count()).isEqualTo(salesCountBefore);
        assertThat(adjustmentRepository.count()).isEqualTo(adjCountBefore);

        List<SalesImportBatch> batchesA = batchRepository.findByShopIdOrderByCreatedAtDescIdDesc(
                shopA.getId(), org.springframework.data.domain.Pageable.unpaged()).getContent();
        assertThat(batchesA).hasSize(1);
        SalesImportBatch savedBatch = batchesA.get(0);
        assertThat(savedBatch.getExpiresAt()).isAfter(Instant.now().plusSeconds(29 * 86400L));
        assertThat(batchRepository.findByIdAndShopId(savedBatch.getId(), shopB.getId())).isEmpty();

        List<SalesImportRow> savedRows = rowRepository.findByBatchIdAndShopIdOrderByRowNumberAsc(savedBatch.getId(), shopA.getId());
        assertThat(savedRows).hasSize(4);
        assertThat(savedRows.get(0).getParsedPayloadJson()).contains("ZOM-NEW-1").doesNotContain("customerPhone");

        // Existing refund duplicate & unknown original sale check
        SalesLedgerAdjustment existingRefund = new SalesLedgerAdjustment();
        existingRefund.setShop(shopA);
        existingRefund.setSalesEntry(existingA);
        existingRefund.setAdjustmentType("REFUND");
        existingRefund.setAmount(new BigDecimal("50.00"));
        existingRefund.setReason("Prior refund");
        existingRefund.setRefundResponsibility("BAKERY_DIRECT");
        existingRefund.setIssuedBy("OWNER");
        existingRefund.setRefundPaymentMethod("UPI");
        existingRefund.setRefundedAt(Instant.now().minusSeconds(3600));
        existingRefund.setExternalRefundReference("RFND-EXIST-1");
        adjustmentRepository.saveAndFlush(existingRefund);

        String refundsCsv = """
                external_reference,external_refund_reference,refund_amount,refunded_at,refund_payment_method,reason
                ZOM-EXIST-1,RFND-NEW-1,100.00,2026-12-16T12:00:00,UPI,Partial refund
                ZOM-EXIST-1,RFND-EXIST-1,50.00,2026-12-16T12:00:00,CASH,Duplicate refund
                ZOM-UNKNOWN,RFND-NEW-2,50.00,2026-12-16T12:00:00,CASH,Missing sale
                """;
        MockMultipartFile refundsFile = new MockMultipartFile(
                "file", "refunds.csv", "text/csv", refundsCsv.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/owner/sales-ledger/imports/preview")
                        .file(refundsFile)
                        .param("sourceChannel", "ZOMATO")
                        .param("importType", "REFUNDS")
                        .with(authentication(authFor(ownerA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previewValidRows").value(1))
                .andExpect(jsonPath("$.previewDuplicateRows").value(1))
                .andExpect(jsonPath("$.previewInvalidRows").value(1))
                .andExpect(jsonPath("$.rows[0].validationStatus").value("VALID"))
                .andExpect(jsonPath("$.rows[1].validationStatus").value("DUPLICATE_EXISTING"))
                .andExpect(jsonPath("$.rows[2].validationStatus").value("INVALID"));
    }

    @Test
    @DisplayName("M5.5.1 Security: Rejects unauthenticated and non-owner access")
    void enforcesOwnerAuthorization() throws Exception {
        User customer = createUser("m551cust", UserRole.CUSTOMER);

        MockMultipartFile file = new MockMultipartFile(
                "file", "sales.csv", "text/csv",
                "external_reference,sale_date,gross_amount\nR1,2026-12-15,100\n".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(get("/api/owner/sales-ledger/imports/template"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(multipart("/api/owner/sales-ledger/imports/preview")
                        .file(file)
                        .param("sourceChannel", "ZOMATO"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/owner/sales-ledger/imports/template")
                        .with(authentication(authFor(customer))))
                .andExpect(status().isForbidden());

        mockMvc.perform(multipart("/api/owner/sales-ledger/imports/preview")
                        .file(file)
                        .param("sourceChannel", "ZOMATO")
                        .with(authentication(authFor(customer))))
                .andExpect(status().isForbidden());
    }
}
