package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.shop.ShopStatus;
import com.cakeplatform.api.modules.shop.VerificationStatus;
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
import org.springframework.http.MediaType;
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
class OwnerPosControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private ShopRepository shopRepository;
    @Autowired private SubscriptionRepository subscriptionRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private SalesLedgerService salesLedgerService;

    private UsernamePasswordAuthenticationToken ownerAAuth;
    private UsernamePasswordAuthenticationToken customerAuth;
    private UsernamePasswordAuthenticationToken adminAuth;
    private Product productA;
    private SalesEntry saleB;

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
        s.setVerificationStatus(VerificationStatus.VERIFIED);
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
        User ownerA = createUser(UserRole.SHOP_OWNER, "m23ownera");
        User ownerB = createUser(UserRole.SHOP_OWNER, "m23ownerb");
        User customer = createUser(UserRole.CUSTOMER, "m23cust");
        User admin = createUser(UserRole.ADMIN, "m23adm");

        Shop shopA = createActiveShop(ownerA, "M2.3 Bakery A");
        Shop shopB = createActiveShop(ownerB, "M2.3 Bakery B");

        ownerAAuth = new UsernamePasswordAuthenticationToken(new CustomUserDetails(ownerA), null, new CustomUserDetails(ownerA).getAuthorities());
        customerAuth = new UsernamePasswordAuthenticationToken(new CustomUserDetails(customer), null, new CustomUserDetails(customer).getAuthorities());
        adminAuth = new UsernamePasswordAuthenticationToken(new CustomUserDetails(admin), null, new CustomUserDetails(admin).getAuthorities());

        productA = new Product();
        productA.setShop(shopA);
        productA.setName("Velvet Cake");
        productA.setPrice(new BigDecimal("500.00"));
        productA.setAvailability(true);
        productA = productRepository.save(productA);

        saleB = salesLedgerService.createManualPosSale(shopB.getId(),
                new com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.CreateManualPosSaleCommand(
                        "WALK_IN", "QUICK_TOTAL", null, null,
                        new BigDecimal("300.00"), BigDecimal.ZERO, null, "M23-B1",
                        java.util.List.of(), java.util.List.of()),
                ownerB);
    }

    @Test
    @DisplayName("M2.3: Enforces 401/403 RBAC and cross-tenant 4xx isolation")
    void enforcesRbacAndCrossTenantIsolation() throws Exception {
        mockMvc.perform(get("/api/owner/pos/sales")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/owner/pos/sales").with(authentication(customerAuth))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/owner/pos/sales").with(authentication(adminAuth))).andExpect(status().isForbidden());

        mockMvc.perform(get("/api/owner/pos/sales/" + saleB.getId()).with(authentication(ownerAAuth)))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("M2.3: Creates QUICK_TOTAL and ITEM_WISE sales, records split collections, lists products, and handles adjustments")
    void fullPosApiWorkflow() throws Exception {
        // 1. List shop products
        mockMvc.perform(get("/api/owner/pos/products").with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Velvet Cake"));

        // 2. Create QUICK_TOTAL sale with split CASH + UPI
        String quickBody = """
                {
                  "sourceChannel": "WALK_IN",
                  "entryMode": "QUICK_TOTAL",
                  "customerName": "Walk-in Guest",
                  "grossAmount": 800.00,
                  "discountAmount": 0.00,
                  "idempotencyKey": "API-Q-1",
                  "collections": [
                    { "paymentMethod": "CASH", "amount": 500.00, "idempotencyKey": "API-C-1" },
                    { "paymentMethod": "UPI", "amount": 300.00, "paymentReference": "UPI-999", "idempotencyKey": "API-C-2" }
                  ]
                }
                """;
        String createdJson = mockMvc.perform(post("/api/owner/pos/sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(quickBody)
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sale.entryMode").value("QUICK_TOTAL"))
                .andExpect(jsonPath("$.sale.collectedAmount").value(800.00))
                .andExpect(jsonPath("$.collections.length()").value(2))
                .andReturn().getResponse().getContentAsString();

        // 3. Create ITEM_WISE sale
        String itemBody = String.format("""
                {
                  "sourceChannel": "PHONE",
                  "entryMode": "ITEM_WISE",
                  "idempotencyKey": "API-I-1",
                  "items": [
                    { "productId": %d, "quantity": 2, "discountAmount": 50.00 }
                  ]
                }
                """, productA.getId());
        mockMvc.perform(post("/api/owner/pos/sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemBody)
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sale.netRevenue").value(950.00))
                .andExpect(jsonPath("$.items[0].productNameSnapshot").value("Velvet Cake"));

        // 4. List POS sales with pagination & filter
        mockMvc.perform(get("/api/owner/pos/sales")
                        .param("channel", "WALK_IN")
                        .param("page", "0")
                        .param("size", "10")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].sourceChannel").value("WALK_IN"));

        // 5. Extract ID from createdJson and test refund + void
        Long saleId = com.fasterxml.jackson.databind.json.JsonMapper.builder().build()
                .readTree(createdJson).get("sale").get("id").asLong();

        mockMvc.perform(post("/api/owner/pos/sales/" + saleId + "/refund")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 200.00, \"reason\": \"Partial refund\", \"idempotencyKey\": \"API-REF-1\"}")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sale.refundAmount").value(200.00));

        mockMvc.perform(post("/api/owner/pos/sales/" + saleId + "/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Customer cancelled\", \"idempotencyKey\": \"API-VOID-1\"}")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sale.status").value("VOIDED"));
    }

    @Test
    @DisplayName("M2.5: Excludes non-POS orders from POS history and tests standalone collection & correction endpoints")
    void excludesNonPosFromHistoryAndTestsCollectionAndCorrection() throws Exception {
        // Create partial-collection POS sale (800 total, 300 collected)
        String body = """
                {
                  "sourceChannel": "WALK_IN",
                  "entryMode": "QUICK_TOTAL",
                  "grossAmount": 800.00,
                  "discountAmount": 0.00,
                  "idempotencyKey": "M25-Q-1",
                  "collections": [
                    { "paymentMethod": "CASH", "amount": 300.00, "idempotencyKey": "M25-C-1" }
                  ]
                }
                """;
        String createdJson = mockMvc.perform(post("/api/owner/pos/sales")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        Long saleId = com.fasterxml.jackson.databind.json.JsonMapper.builder().build()
                .readTree(createdJson).get("sale").get("id").asLong();

        // Standalone collection endpoint (+500 UPI)
        mockMvc.perform(post("/api/owner/pos/sales/" + saleId + "/collections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\": \"UPI\", \"amount\": 500.00, \"paymentReference\": \"U-2\", \"idempotencyKey\": \"M25-C-2\"}")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sale.collectedAmount").value(800.00));

        // Correction endpoint (+200)
        mockMvc.perform(post("/api/owner/pos/sales/" + saleId + "/correct")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountDelta\": 200.00, \"reason\": \"Extra tier\", \"idempotencyKey\": \"M25-CORR-1\"}")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sale.netRevenue").value(1000.00));

        // Explicit non-POS channel filter returns empty
        mockMvc.perform(get("/api/owner/pos/sales")
                        .param("channel", "CAKESTORE_ONLINE")
                        .with(authentication(ownerAAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
    }
}
