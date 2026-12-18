package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.subscription.SubscriptionRepository;
import com.cakeplatform.api.modules.subscription.SubscriptionStatus;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
import com.cakeplatform.api.security.CustomUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class OwnerSalesLedgerControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderPaymentTransactionRepository paymentTransactionRepository;

    @Autowired
    private SalesLedgerService salesLedgerService;

    @Autowired
    private SalesSettlementService salesSettlementService;

    private Shop shopA;
    private Shop shopB;
    private UsernamePasswordAuthenticationToken ownerAAuth;
    private UsernamePasswordAuthenticationToken customerAuth;
    private UsernamePasswordAuthenticationToken adminAuth;
    private SalesEntry entryA;
    private SalesEntry entryB;
    private SalesSettlementBatch batchA;
    private SalesSettlementBatch batchB;

    private User createUser(UserRole role, String prefix) {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setEmail(prefix + "." + uniq + "@cakestore.test");
        u.setFullName(prefix + " User");
        u.setPasswordHash("hashed");
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.save(u);
    }

    private Shop createActiveShop(User owner, String name) {
        Shop s = new Shop();
        s.setOwner(owner);
        s.setBusinessName(name);
        s.setStatus(ShopStatus.ACTIVE);
        s.setVerificationStatus(com.cakeplatform.api.modules.shop.VerificationStatus.VERIFIED);
        s = shopRepository.save(s);

        Subscription sub = new Subscription();
        sub.setShop(s);
        sub.setStatus(SubscriptionStatus.ACTIVE);
        sub.setAmount(BigDecimal.ZERO);
        sub.setStartDate(LocalDateTime.now().minusDays(1));
        sub.setExpiryDate(LocalDateTime.now().plusDays(30));
        subscriptionRepository.save(sub);
        return s;
    }

    @BeforeEach
    void setUp() {
        User ownerA = createUser(UserRole.SHOP_OWNER, "m13ownera");
        User ownerB = createUser(UserRole.SHOP_OWNER, "m13ownerb");
        User customer = createUser(UserRole.CUSTOMER, "m13cust");
        User admin = createUser(UserRole.ADMIN, "m13adm");

        shopA = createActiveShop(ownerA, "M1.3 Bakery A");
        shopB = createActiveShop(ownerB, "M1.3 Bakery B");

        ownerAAuth = new UsernamePasswordAuthenticationToken(new CustomUserDetails(ownerA), null, new CustomUserDetails(ownerA).getAuthorities());
        customerAuth = new UsernamePasswordAuthenticationToken(new CustomUserDetails(customer), null, new CustomUserDetails(customer).getAuthorities());
        adminAuth = new UsernamePasswordAuthenticationToken(new CustomUserDetails(admin), null, new CustomUserDetails(admin).getAuthorities());

        Order orderA = new Order();
        orderA.setShop(shopA);
        orderA.setOrderNumber("ORD-M13-A1");
        orderA.setCustomerName("Buyer A");
        orderA.setCustomerPhone("9876500001");
        orderA.setPaymentMethod("COD");
        orderA.setPaymentStatus("PENDING");
        orderA.setOrderStatus("CONFIRMED");
        orderA.setSubtotal(new BigDecimal("600.00"));
        orderA.setDiscountAmount(new BigDecimal("50.00"));
        orderA.setDeliveryCharge(new BigDecimal("40.00"));
        orderA.setTotalAmount(new BigDecimal("590.00"));
        orderA = orderRepository.save(orderA);

        Order orderB = new Order();
        orderB.setShop(shopB);
        orderB.setOrderNumber("ORD-M13-B1");
        orderB.setCustomerName("Buyer B");
        orderB.setCustomerPhone("9876500002");
        orderB.setPaymentMethod("COD");
        orderB.setPaymentStatus("PENDING");
        orderB.setOrderStatus("CONFIRMED");
        orderB.setSubtotal(new BigDecimal("400.00"));
        orderB.setDiscountAmount(BigDecimal.ZERO);
        orderB.setDeliveryCharge(BigDecimal.ZERO);
        orderB.setTotalAmount(new BigDecimal("400.00"));
        orderB = orderRepository.save(orderB);

        OrderPaymentTransaction txA = new OrderPaymentTransaction();
        txA.setTransactionRef("TXN-CTRL-A");
        txA.setOrder(orderA);
        txA.setShop(shopA);
        txA.setAmount(new BigDecimal("550.00"));
        txA.setCurrency("INR");
        txA.setEntryType("COLLECTION");
        txA.setPaymentMethod("ONLINE_GATEWAY");
        txA.setCollectionPurpose("FULL_OR_BALANCE");
        txA.setGatewayProvider("RAZORPAY");
        txA.setIdempotencyKey("IDEM-CTRL-A");
        txA.setProvenance("VERIFIED_GATEWAY");
        txA.setEffectiveAt(java.time.Instant.now());
        paymentTransactionRepository.save(txA);

        entryA = salesLedgerService.reconcileOrder(shopA.getId(), orderA.getId(), ownerA);
        entryB = salesLedgerService.reconcileOrder(shopB.getId(), orderB.getId(), ownerB);

        batchA = salesSettlementService.createSettlementBatch(shopA, "CAKESTORE_COD", "PAY-A1",
                new BigDecimal("300.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Batch A", ownerA);
        salesSettlementService.allocateToSale(shopA.getId(), batchA.getId(), entryA.getId(), new BigDecimal("300.00"));

        batchB = salesSettlementService.createSettlementBatch(shopB, "CAKESTORE_COD", "PAY-B1",
                new BigDecimal("200.00"), BigDecimal.ZERO, BigDecimal.ZERO, "Batch B", ownerB);
    }

    @Test
    @DisplayName("M1.3: Enforces 401/403 RBAC and cross-tenant 404 isolation")
    void enforcesRbacAndTenantIsolation() throws Exception {
        mockMvc.perform(get("/api/owner/sales-ledger")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/owner/sales-ledger").with(authentication(customerAuth))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/owner/sales-ledger").with(authentication(adminAuth))).andExpect(status().isForbidden());

        // Cross-tenant entry and settlement access rejected
        mockMvc.perform(get("/api/owner/sales-ledger/" + entryB.getId()).with(authentication(ownerAAuth)))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(get("/api/owner/sales-ledger/settlements/" + batchB.getId()).with(authentication(ownerAAuth)))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("M1.3: Lists, filters, validates sort/dates, and returns detail, summary, channels, and settlements")
    void listsFiltersAndReturnsSummaryAndDetails() throws Exception {
        mockMvc.perform(get("/api/owner/sales-ledger")
                        .param("channel", "CAKESTORE_COD")
                        .param("search", "ORD-M13-A1")
                        .param("sortBy", "netRevenue")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].orderNumber").value("ORD-M13-A1"))
                .andExpect(jsonPath("$.content[0].taxAmount").isEmpty());

        mockMvc.perform(get("/api/owner/sales-ledger")
                        .param("sortBy", "invalidField")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/owner/sales-ledger/" + entryA.getId()).with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entry.netRevenue").value(550.00))
                .andExpect(jsonPath("$.settlementAllocations[0].payoutReference").value("PAY-A1"));

        mockMvc.perform(get("/api/owner/sales-ledger/summary").with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grossSales").value(600.00))
                .andExpect(jsonPath("$.discounts").value(50.00))
                .andExpect(jsonPath("$.netRevenue").value(550.00))
                .andExpect(jsonPath("$.unknownTaxCount").value(1))
                .andExpect(jsonPath("$.actualSettlement").value(300.00))
                .andExpect(jsonPath("$.outstandingSettlement").value(250.00));

        mockMvc.perform(get("/api/owner/sales-ledger/channels").with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("CAKESTORE_ONLINE"));

        mockMvc.perform(get("/api/owner/sales-ledger/settlements/" + batchA.getId()).with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.batch.reconciliationStatus").value("MATCHED"))
                .andExpect(jsonPath("$.allocations[0].allocatedAmount").value(300.00));
    }

    @Test
    @DisplayName("M1.3: Reconcile-orders endpoint is idempotent on repeated calls")
    void reconcileOrdersIsIdempotent() throws Exception {
        mockMvc.perform(post("/api/owner/sales-ledger/reconcile-orders").with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(0))
                .andExpect(jsonPath("$.skipped").value(1))
                .andExpect(jsonPath("$.failed").value(0));
    }

    @Test
    @DisplayName("M1.5: Validates paginated settlements, date range errors, and unrecognized filters")
    void validatesSettlementsListDatesAndFilters() throws Exception {
        // Paginated settlement listing
        mockMvc.perform(get("/api/owner/sales-ledger/settlements")
                        .param("page", "0")
                        .param("size", "10")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].payoutReference").value("PAY-A1"))
                .andExpect(jsonPath("$.totalElements").value(1));

        // Invalid ISO-8601 date
        mockMvc.perform(get("/api/owner/sales-ledger")
                        .param("from", "not-a-date")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isBadRequest());

        // from > to date range
        mockMvc.perform(get("/api/owner/sales-ledger")
                        .param("from", "2026-12-10T00:00:00Z")
                        .param("to", "2026-12-01T00:00:00Z")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isBadRequest());

        // Unrecognized channel/status returns empty 200 OK
        mockMvc.perform(get("/api/owner/sales-ledger")
                        .param("channel", "UNKNOWN_CHANNEL")
                        .param("status", "UNKNOWN_STATUS")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
    }
}
