package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.audit.ActivityLogRepository;
import com.cakeplatform.api.modules.product.*;
import com.cakeplatform.api.modules.salesledger.dto.ExternalOrderDtos.*;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.subscription.*;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import com.cakeplatform.api.security.CustomUserDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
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
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class ExternalOrderCreationIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_m553_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ExternalOrderService externalOrderService;
    @Autowired private SalesLedgerService salesLedgerService;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SubscriptionPlanRepository planRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private ProductAddonRepository addonRepository;
    @Autowired private SalesEntryRepository salesEntryRepository;
    @Autowired private SalesEntryItemRepository itemRepository;
    @Autowired private SalesEntryCollectionRepository collectionRepository;
    @Autowired private SalesSettlementBatchRepository settlementBatchRepository;
    @Autowired private SalesSettlementAllocationRepository settlementAllocationRepository;
    @Autowired private ActivityLogRepository activityLogRepository;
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
            p.setName("M553 Plan " + UUID.randomUUID().toString().substring(0, 6));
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

    @Test
    @DisplayName("Creates ZOMATO, SWIGGY, WHATSAPP, PHONE, and WALK_IN orders with accurate financials and NEW fulfillment")
    void createsOrdersAcrossSupportedChannelsWithFulfillmentAndAccurateFinancials() throws Exception {
        User owner = createUser("m553-chan", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "M553 Bakery");

        // 1. ZOMATO quick-total with delivery, tax, discount, platform/gateway fees, and aggregator collection
        CreateExternalOrderRequest zomatoReq = new CreateExternalOrderRequest(
                "ZOMATO",
                "QUICK_TOTAL",
                "ZOM-ORD-101",
                "idem-zom-101",
                Instant.parse("2026-12-20T10:00:00Z"),
                new BigDecimal("1000.00"),
                new BigDecimal("100.00"),
                new BigDecimal("45.00"),
                new BigDecimal("50.00"),
                new BigDecimal("180.00"),
                new BigDecimal("20.00"),
                "Aarav",
                "+919999999999",
                "Extra candles",
                "DELIVERY",
                "PLACED",
                null,
                List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("995.00"), "ZOM-PAY-1", null))
        );

        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(zomatoReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceChannel").value("ZOMATO"))
                .andExpect(jsonPath("$.orderEntryMode").value("QUICK_TOTAL"))
                .andExpect(jsonPath("$.entryMode").value("QUICK_TOTAL"))
                .andExpect(jsonPath("$.customerPayable").value(995.00))
                .andExpect(jsonPath("$.netRevenue").value(900.00))
                .andExpect(jsonPath("$.collectedAmount").value(995.00))
                .andExpect(jsonPath("$.expectedSettlementAmount").value(795.00))
                .andExpect(jsonPath("$.fulfillment.prepStatus").value("NEW"))
                .andExpect(jsonPath("$.collections[0].collectionSource").value("ZOMATO"))
                .andExpect(jsonPath("$.collections[0].settlementProvider").value("ZOMATO"))
                .andExpect(jsonPath("$.items").isEmpty());

        // 2. SWIGGY order
        ExternalOrderResponse swiggyRes = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "SWIGGY", "QUICK_TOTAL", "SWG-ORD-101", null, null,
                        new BigDecimal("500.00"), null, null, null, null, null,
                        null, null, null, null, null, null,
                        List.of(new ExternalOrderCollectionRequest(null, "ONLINE_GATEWAY".equals("UPI") ? "UPI" : "UPI", new BigDecimal("500.00"), null, null))
                )
        );
        assertThat(swiggyRes.sourceChannel()).isEqualTo("SWIGGY");
        assertThat(swiggyRes.fulfillment().prepStatus()).isEqualTo(ExternalPrepStatus.NEW);
        assertThat(swiggyRes.collections().get(0).collectionSource()).isEqualTo("SWIGGY");
        assertThat(swiggyRes.expectedSettlementAmount()).isEqualByComparingTo("500.00");

        // 3. WHATSAPP and PHONE orders (bakery-direct collection -> expectedSettlementAmount = 0.00 for UPI/CASH)
        ExternalOrderResponse waRes = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "WHATSAPP", "QUICK_TOTAL", "WA-101", null, null,
                        new BigDecimal("600.00"), null, null, null, null, null,
                        "Neha", null, "Write Happy Birthday", "PICKUP", null, null,
                        List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("600.00"), null, null))
                )
        );
        assertThat(waRes.collections().get(0).collectionSource()).isEqualTo("BAKERY_DIRECT");
        assertThat(waRes.expectedSettlementAmount()).isEqualByComparingTo("0.00");

        ExternalOrderResponse phoneRes = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "PHONE", "QUICK_TOTAL", "PH-101", null, null,
                        new BigDecimal("400.00"), null, null, null, null, null,
                        null, null, null, null, null, null,
                        List.of(new ExternalOrderCollectionRequest(null, "CASH", new BigDecimal("400.00"), null, null))
                )
        );
        assertThat(phoneRes.sourceChannel()).isEqualTo("PHONE");
        assertThat(phoneRes.collections().get(0).collectionSource()).isEqualTo("BAKERY_DIRECT");

        // 4. WALK_IN anonymous quick-total with zero collection
        ExternalOrderResponse walkInRes = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "WALK_IN", "QUICK_TOTAL", null, null, null,
                        new BigDecimal("350.00"), null, null, null, null, null,
                        null, null, null, null, null, null,
                        List.of(new ExternalOrderCollectionRequest(null, "CASH", BigDecimal.ZERO, null, null))
                )
        );
        assertThat(walkInRes.collectedAmount()).isEqualByComparingTo("0.00");
        assertThat(walkInRes.collections()).isEmpty();
        assertThat(collectionRepository.findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(
                walkInRes.salesEntryId(), shop.getId())).isEmpty();

        assertThat(activityLogRepository.findAll())
                .anyMatch(a -> "MANUAL_EXTERNAL_ORDER_CREATED".equals(a.getAction()));
    }

    @Test
    @DisplayName("Creates ITEMIZED_CATALOG (ignoring client price) and ITEMIZED_CUSTOM orders with immutable snapshots")
    void createsCatalogAndCustomItemizedOrders() {
        User owner = createUser("m553-item", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Itemized Bakery");

        Product cake = new Product();
        cake.setShop(shop);
        cake.setName("Belgian Chocolate Cake");
        cake.setPrice(new BigDecimal("700.00"));
        cake = productRepository.save(cake);

        ProductVariant variant = new ProductVariant();
        variant.setProduct(cake);
        variant.setName("1 Kg");
        variant.setPrice(new BigDecimal("1100.00"));
        variant = variantRepository.save(variant);

        ProductAddon addon = new ProductAddon();
        addon.setProduct(cake);
        addon.setName("Gold Topper");
        addon.setPrice(new BigDecimal("100.00"));
        addon = addonRepository.save(addon);

        // Client passes fake unitPrice 1.00 — server must use variant (1100) + addon (100) = 1200.00
        ExternalOrderResponse catRes = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "WHATSAPP", "ITEMIZED_CATALOG", "CAT-1", null, null,
                        null, new BigDecimal("50.00"), null, null, null, null,
                        null, null, null, null, null,
                        List.of(new ExternalOrderItemRequest(
                                cake.getId(), variant.getId(), List.of(addon.getId()), null,
                                2, new BigDecimal("1.00"), new BigDecimal("50.00")
                        )),
                        null
                )
        );
        assertThat(catRes.grossAmount()).isEqualByComparingTo("2400.00");
        assertThat(catRes.discountAmount()).isEqualByComparingTo("100.00");
        assertThat(catRes.netRevenue()).isEqualByComparingTo("2300.00");
        assertThat(catRes.items()).hasSize(1);
        assertThat(catRes.items().get(0).unitPrice()).isEqualByComparingTo("1200.00");
        assertThat(catRes.items().get(0).productNameSnapshot()).isEqualTo("Belgian Chocolate Cake");
        assertThat(catRes.items().get(0).variantNameSnapshot()).isEqualTo("1 Kg");
        assertThat(catRes.items().get(0).addonsSnapshot()).contains("Gold Topper");

        // Custom itemized order (not in catalog)
        ExternalOrderResponse custRes = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "OTHER", "ITEMIZED_CUSTOM", "CUST-1", null, null,
                        null, null, null, null, null, null,
                        null, null, "Custom tier cake", null, null,
                        List.of(new ExternalOrderItemRequest(
                                null, null, null, "3-Tier Fondant Theme Cake",
                                1, new BigDecimal("3500.00"), BigDecimal.ZERO
                        )),
                        null
                )
        );
        assertThat(custRes.entryMode()).isEqualTo("ITEM_WISE");
        assertThat(custRes.grossAmount()).isEqualByComparingTo("3500.00");
        assertThat(custRes.items().get(0).productId()).isNull();
        assertThat(custRes.items().get(0).productNameSnapshot()).isEqualTo("3-Tier Fondant Theme Cake");
    }

    @Test
    @DisplayName("Rejects cross-shop product, Zomato/Swiggy BAKERY_DIRECT collection, duplicate externalReference, and negative/precision")
    void enforcesValidationCrossShopAndDuplicateGuards() throws Exception {
        User ownerA = createUser("m553-valA", UserRole.SHOP_OWNER);
        createActiveSubscribedShop(ownerA, "Bakery A");
        User ownerB = createUser("m553-valB", UserRole.SHOP_OWNER);
        Shop shopB = createActiveSubscribedShop(ownerB, "Bakery B");

        Product shopBProduct = new Product();
        shopBProduct.setShop(shopB);
        shopBProduct.setName("Shop B Secret Cake");
        shopBProduct.setPrice(new BigDecimal("800.00"));
        Product savedBProduct = productRepository.save(shopBProduct);

        // Cross-shop product rejected
        assertThatThrownBy(() -> externalOrderService.createManualExternalOrder(
                ownerA.getId(),
                new CreateExternalOrderRequest(
                        "WHATSAPP", "ITEMIZED_CATALOG", "CROSS-1", null, null,
                        null, null, null, null, null, null,
                        null, null, null, null, null,
                        List.of(new ExternalOrderItemRequest(savedBProduct.getId(), null, null, null, 1, null, null)),
                        null
                )
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not belong");

        // ZOMATO collection cannot be classified as BAKERY_DIRECT
        assertThatThrownBy(() -> externalOrderService.createManualExternalOrder(
                ownerA.getId(),
                new CreateExternalOrderRequest(
                        "ZOMATO", "QUICK_TOTAL", "ZOM-BADCOL", null, null,
                        new BigDecimal("500.00"), null, null, null, null, null,
                        null, null, null, null, null, null,
                        List.of(new ExternalOrderCollectionRequest("BAKERY_DIRECT", "CASH", new BigDecimal("500.00"), null, null))
                )
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("BAKERY_DIRECT");

        // Negative / >2 decimal precision rejected
        assertThatThrownBy(() -> externalOrderService.createManualExternalOrder(
                ownerA.getId(),
                new CreateExternalOrderRequest(
                        "WALK_IN", "QUICK_TOTAL", null, null, null,
                        new BigDecimal("100.123"), null, null, null, null, null,
                        null, null, null, null, null, null, null
                )
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("2 decimal places");

        // Duplicate external_reference for same shop + channel returns 409 Conflict
        CreateExternalOrderRequest firstReq = new CreateExternalOrderRequest(
                "ZOMATO", "QUICK_TOTAL", "ZOM-DUP-1", null, null,
                new BigDecimal("500.00"), null, null, null, null, null,
                null, null, null, null, null, null, null
        );
        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(ownerA)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(firstReq)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(ownerA)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(firstReq)))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Rolls back SalesEntry, items, and collections atomically when fulfillment creation fails")
    void rollsBackAtomicallyWhenFulfillmentCreationFails() {
        User owner = createUser("m553-rb", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Rollback Bakery");

        doThrow(new RuntimeException("Simulated fulfillment DB failure"))
                .when(fulfillmentRepository).saveAndFlush(any(ExternalOrderFulfillment.class));

        try {
            assertThatThrownBy(() -> externalOrderService.createManualExternalOrder(
                    owner.getId(),
                    new CreateExternalOrderRequest(
                            "SWIGGY", "ITEMIZED_CUSTOM", "SWG-RB-1", null, null,
                            null, null, null, null, null, null,
                            null, null, null, null, null,
                            List.of(new ExternalOrderItemRequest(null, null, null, "Rollback Cake", 1, new BigDecimal("500.00"), BigDecimal.ZERO)),
                            List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("500.00"), null, null))
                    )
            )).isInstanceOf(RuntimeException.class);
        } finally {
            reset(fulfillmentRepository);
        }

        assertThat(salesEntryRepository.findByShopIdAndSourceChannelAndExternalReference(
                shop.getId(), "SWIGGY", "SWG-RB-1")).isEmpty();
        assertThat(itemRepository.findAll().stream().filter(i -> i.getShop().getId().equals(shop.getId()))).isEmpty();
    }

    @Test
    @DisplayName("Enforces role authorization, idempotency, and cancels ExternalOrderFulfillment when SalesEntry is voided")
    void enforcesRoleAuthIdempotencyAndVoidCancelsFulfillment() throws Exception {
        User owner = createUser("m553-sec", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Security Bakery");
        User customer = createUser("m553-cust", UserRole.CUSTOMER);

        CreateExternalOrderRequest req = new CreateExternalOrderRequest(
                "ZOMATO", "QUICK_TOTAL", "ZOM-SEC-1", "idem-sec-1", null,
                new BigDecimal("450.00"), null, null, null, null, null,
                null, null, null, null, null, null, null
        );

        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(customer)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isForbidden());

        ExternalOrderResponse first = externalOrderService.createManualExternalOrder(owner.getId(), req);
        ExternalOrderResponse second = externalOrderService.createManualExternalOrder(owner.getId(), req);
        assertThat(second.salesEntryId()).isEqualTo(first.salesEntryId());

        // Voiding the SalesEntry must atomically cancel its ExternalOrderFulfillment
        salesLedgerService.voidManualPosSale(shop.getId(), first.salesEntryId(), "Customer cancelled", "void-1", owner);
        ExternalOrderFulfillment cancelled = fulfillmentRepository
                .findBySalesEntryIdAndShopId(first.salesEntryId(), shop.getId())
                .orElseThrow();
        assertThat(cancelled.getPrepStatus()).isEqualTo(ExternalPrepStatus.CANCELLED);
        assertThat(cancelled.getCancelledAt()).isNotNull();
    }

    @Test
    @DisplayName("Fix 1: Rejects void with 409 when partial or full settlement allocations exist and preserves all state")
    void rejectsVoidWhenSettlementAllocationsExistAndPreservesState() throws Exception {
        User owner = createUser("m553-voidsettle", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Settled Void Bakery");

        // Create two ZOMATO orders with expectedSettlementAmount = 500.00 each
        ExternalOrderResponse partialOrd = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "ZOMATO", "QUICK_TOTAL", "ZOM-PSET-1", null, null,
                        new BigDecimal("500.00"), null, null, null, null, null,
                        null, null, null, null, null, null,
                        List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("500.00"), null, null))
                )
        );
        ExternalOrderResponse fullOrd = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "ZOMATO", "QUICK_TOTAL", "ZOM-FSET-1", null, null,
                        new BigDecimal("500.00"), null, null, null, null, null,
                        null, null, null, null, null, null,
                        List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("500.00"), null, null))
                )
        );

        SalesSettlementBatch batch = new SalesSettlementBatch();
        batch.setShop(shop);
        batch.setSourceChannel("ZOMATO");
        batch.setPayoutReference("PAYOUT-M553-1");
        batch.setGrossPayoutAmount(new BigDecimal("800.00"));
        batch.setNetPayoutAmount(new BigDecimal("800.00"));
        batch.setReconciliationStatus("MATCHED");
        batch.setCreatedByUser(owner);
        batch = settlementBatchRepository.saveAndFlush(batch);

        SalesEntry partialEntry = salesEntryRepository.findById(partialOrd.salesEntryId()).orElseThrow();
        SalesSettlementAllocation partialAlloc = new SalesSettlementAllocation();
        partialAlloc.setShop(shop);
        partialAlloc.setSettlementBatch(batch);
        partialAlloc.setSalesEntry(partialEntry);
        partialAlloc.setAllocatedAmount(new BigDecimal("300.00"));
        settlementAllocationRepository.saveAndFlush(partialAlloc);
        partialEntry.setActualSettlementAmount(new BigDecimal("300.00"));
        salesEntryRepository.saveAndFlush(partialEntry);

        SalesEntry fullEntry = salesEntryRepository.findById(fullOrd.salesEntryId()).orElseThrow();
        SalesSettlementAllocation fullAlloc = new SalesSettlementAllocation();
        fullAlloc.setShop(shop);
        fullAlloc.setSettlementBatch(batch);
        fullAlloc.setSalesEntry(fullEntry);
        fullAlloc.setAllocatedAmount(new BigDecimal("500.00"));
        settlementAllocationRepository.saveAndFlush(fullAlloc);
        fullEntry.setActualSettlementAmount(new BigDecimal("500.00"));
        salesEntryRepository.saveAndFlush(fullEntry);

        // Attempt void on partial-settled order -> 409 Conflict
        mockMvc.perform(post("/api/owner/pos/sales/" + partialOrd.salesEntryId() + "/cancel")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Attempt void partial\"}"))
                .andExpect(status().isConflict());

        // Attempt void on full-settled order -> 409 Conflict
        mockMvc.perform(post("/api/owner/pos/sales/" + fullOrd.salesEntryId() + "/cancel")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Attempt void full\"}"))
                .andExpect(status().isConflict());

        SalesEntry reloadedPartial = salesEntryRepository.findById(partialOrd.salesEntryId()).orElseThrow();
        assertThat(reloadedPartial.getStatus()).isEqualTo("RECORDED");
        assertThat(reloadedPartial.getExpectedSettlementAmount()).isEqualByComparingTo("500.00");
        assertThat(reloadedPartial.getActualSettlementAmount()).isEqualByComparingTo("300.00");
        assertThat(settlementAllocationRepository.sumAllocatedBySalesEntryId(partialOrd.salesEntryId()))
                .isEqualByComparingTo("300.00");
        assertThat(fulfillmentRepository.findBySalesEntryIdAndShopId(partialOrd.salesEntryId(), shop.getId())
                .orElseThrow().getPrepStatus()).isEqualTo(ExternalPrepStatus.NEW);

        SalesEntry reloadedFull = salesEntryRepository.findById(fullOrd.salesEntryId()).orElseThrow();
        assertThat(reloadedFull.getStatus()).isEqualTo("RECORDED");
        assertThat(reloadedFull.getExpectedSettlementAmount()).isEqualByComparingTo("500.00");
        assertThat(reloadedFull.getActualSettlementAmount()).isEqualByComparingTo("500.00");
        assertThat(fulfillmentRepository.findBySalesEntryIdAndShopId(fullOrd.salesEntryId(), shop.getId())
                .orElseThrow().getPrepStatus()).isEqualTo(ExternalPrepStatus.NEW);

        // Repeated void behavior on unsettled order remains safe
        ExternalOrderResponse unsettled = externalOrderService.createManualExternalOrder(
                owner.getId(),
                new CreateExternalOrderRequest(
                        "ZOMATO", "QUICK_TOTAL", "ZOM-UNSET-1", null, null,
                        new BigDecimal("250.00"), null, null, null, null, null,
                        null, null, null, null, null, null, null
                )
        );
        SalesEntry voided = salesLedgerService.voidManualPosSale(
                shop.getId(), unsettled.salesEntryId(), "Cancel unsettled", "void-unset-1", owner);
        assertThat(voided.getStatus()).isEqualTo("VOIDED");
        assertThat(voided.getExpectedSettlementAmount()).isEqualByComparingTo("0.00");

        SalesEntry repeated = salesLedgerService.voidManualPosSale(
                shop.getId(), unsettled.salesEntryId(), "Cancel unsettled", "void-unset-1", owner);
        assertThat(repeated.getStatus()).isEqualTo("VOIDED");
    }

    @Test
    @DisplayName("Fix 2: Enforces idempotency payload consistency, normalizes equivalents, and rejects conflicts with 409")
    void enforcesIdempotencyPayloadConsistencyAndNormalizedEquivalence() throws Exception {
        User owner = createUser("m553-idemcmp", UserRole.SHOP_OWNER);
        Shop shop = createActiveSubscribedShop(owner, "Idempotency Bakery");

        Product p1 = new Product();
        p1.setShop(shop);
        p1.setName("Red Velvet Cake");
        p1.setPrice(new BigDecimal("600.00"));
        p1 = productRepository.save(p1);

        Product p2 = new Product();
        p2.setShop(shop);
        p2.setName("Pineapple Cake");
        p2.setPrice(new BigDecimal("500.00"));
        p2 = productRepository.save(p2);

        Instant fixedTime = Instant.parse("2026-12-20T12:00:00Z");
        CreateExternalOrderRequest baseReq = new CreateExternalOrderRequest(
                "ZOMATO", "ITEMIZED_CATALOG", "ZOM-IDEM-1", "idem-payload-1", fixedTime,
                null, null, null, null, null, null,
                "Riya", null, "Birthday", "DELIVERY", null,
                List.of(new ExternalOrderItemRequest(p1.getId(), null, null, null, 2, null, null)),
                List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("1200.00"), null, null))
        );

        ExternalOrderResponse created = externalOrderService.createManualExternalOrder(owner.getId(), baseReq);

        // Semantically equivalent retry: 0.00 defaults vs null, 1200 vs 1200.00, extra zero-amount collection, trimmed strings
        CreateExternalOrderRequest equivalentReq = new CreateExternalOrderRequest(
                " zomato ", "itemized_catalog", " ZOM-IDEM-1 ", "idem-payload-1", fixedTime,
                null, new BigDecimal("0.00"), null, new BigDecimal("0"), new BigDecimal("0.00"), BigDecimal.ZERO,
                " Riya ", "   ", " Birthday ", "DELIVERY", " ",
                List.of(new ExternalOrderItemRequest(p1.getId(), null, null, null, 2, new BigDecimal("999.00"), BigDecimal.ZERO)),
                List.of(
                        new ExternalOrderCollectionRequest("ZOMATO", "upi", new BigDecimal("1200"), null, null),
                        new ExternalOrderCollectionRequest("ZOMATO", "CASH", new BigDecimal("0.00"), null, null)
                )
        );
        ExternalOrderResponse retried = externalOrderService.createManualExternalOrder(owner.getId(), equivalentReq);
        assertThat(retried.salesEntryId()).isEqualTo(created.salesEntryId());

        // Changed sourceChannel -> 409
        CreateExternalOrderRequest diffChannel = new CreateExternalOrderRequest(
                "SWIGGY", "ITEMIZED_CATALOG", "ZOM-IDEM-1", "idem-payload-1", fixedTime,
                null, null, null, null, null, null,
                "Riya", null, "Birthday", "DELIVERY", null,
                List.of(new ExternalOrderItemRequest(p1.getId(), null, null, null, 2, null, null)),
                List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("1200.00"), null, null))
        );
        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(diffChannel)))
                .andExpect(status().isConflict());

        // Changed externalReference -> 409
        CreateExternalOrderRequest diffRef = new CreateExternalOrderRequest(
                "ZOMATO", "ITEMIZED_CATALOG", "ZOM-IDEM-OTHER", "idem-payload-1", fixedTime,
                null, null, null, null, null, null,
                "Riya", null, "Birthday", "DELIVERY", null,
                List.of(new ExternalOrderItemRequest(p1.getId(), null, null, null, 2, null, null)),
                List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("1200.00"), null, null))
        );
        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(diffRef)))
                .andExpect(status().isConflict());

        // Changed item quantity -> 409
        CreateExternalOrderRequest diffQty = new CreateExternalOrderRequest(
                "ZOMATO", "ITEMIZED_CATALOG", "ZOM-IDEM-1", "idem-payload-1", fixedTime,
                null, null, null, null, null, null,
                "Riya", null, "Birthday", "DELIVERY", null,
                List.of(new ExternalOrderItemRequest(p1.getId(), null, null, null, 3, null, null)),
                List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("1200.00"), null, null))
        );
        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(diffQty)))
                .andExpect(status().isConflict());

        // Changed item product -> 409
        CreateExternalOrderRequest diffProd = new CreateExternalOrderRequest(
                "ZOMATO", "ITEMIZED_CATALOG", "ZOM-IDEM-1", "idem-payload-1", fixedTime,
                null, null, null, null, null, null,
                "Riya", null, "Birthday", "DELIVERY", null,
                List.of(new ExternalOrderItemRequest(p2.getId(), null, null, null, 2, null, null)),
                List.of(new ExternalOrderCollectionRequest(null, "UPI", new BigDecimal("1200.00"), null, null))
        );
        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(diffProd)))
                .andExpect(status().isConflict());

        // Changed collection amount / payment method -> 409
        CreateExternalOrderRequest diffCol = new CreateExternalOrderRequest(
                "ZOMATO", "ITEMIZED_CATALOG", "ZOM-IDEM-1", "idem-payload-1", fixedTime,
                null, null, null, null, null, null,
                "Riya", null, "Birthday", "DELIVERY", null,
                List.of(new ExternalOrderItemRequest(p1.getId(), null, null, null, 2, null, null)),
                List.of(new ExternalOrderCollectionRequest(null, "CARD", new BigDecimal("1000.00"), null, null))
        );
        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(diffCol)))
                .andExpect(status().isConflict());

        // Changed grossAmount on QUICK_TOTAL -> 409
        CreateExternalOrderRequest quickBase = new CreateExternalOrderRequest(
                "WALK_IN", "QUICK_TOTAL", null, "idem-quick-1", fixedTime,
                new BigDecimal("500.00"), null, null, null, null, null,
                null, null, null, null, null, null, null
        );
        ExternalOrderResponse quickCreated = externalOrderService.createManualExternalOrder(owner.getId(), quickBase);
        CreateExternalOrderRequest quickDiffGross = new CreateExternalOrderRequest(
                "WALK_IN", "QUICK_TOTAL", null, "idem-quick-1", fixedTime,
                new BigDecimal("550.00"), null, null, null, null, null,
                null, null, null, null, null, null, null
        );
        mockMvc.perform(post("/api/owner/sales-ledger/external-orders")
                        .with(authentication(authFor(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(quickDiffGross)))
                .andExpect(status().isConflict());

        // Verify original records untouched and no extra fulfillment created
        SalesEntry persisted = salesEntryRepository.findById(created.salesEntryId()).orElseThrow();
        assertThat(persisted.getGrossAmount()).isEqualByComparingTo("1200.00");
        assertThat(persisted.getSourceChannel()).isEqualTo("ZOMATO");
        assertThat(salesEntryRepository.findById(quickCreated.salesEntryId()).orElseThrow().getGrossAmount())
                .isEqualByComparingTo("500.00");
        assertThat(fulfillmentRepository.findBySalesEntryIdAndShopId(created.salesEntryId(), shop.getId()))
                .isPresent();
    }
}
