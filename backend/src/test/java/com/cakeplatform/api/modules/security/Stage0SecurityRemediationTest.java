package com.cakeplatform.api.modules.security;

import com.cakeplatform.api.modules.auth.service.GuestOtpService;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.payment.ledger.OrderFinancialSummary;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequestRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.security.CustomUserDetails;
import com.cakeplatform.api.security.JwtService;
import com.cakeplatform.api.security.RateLimitingFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class Stage0SecurityRemediationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OrderRepository orderRepository;

    @MockBean
    private PaymentRepository paymentRepository;

    @MockBean
    private RazorpayService razorpayService;

    @MockBean
    private OrderPaymentLedgerService ledgerService;

    @MockBean
    private OrderRefundRequestRepository refundRequestRepository;

    @MockBean
    private OrderPaymentTransactionRepository transactionRepository;

    @MockBean
    private UserRepository userRepository;

    @MockBean
    private GuestOtpService guestOtpService;

    @Autowired(required = false)
    private RateLimitingFilter rateLimitingFilter;

    private Shop testShop;
    private Order customerOrder;

    @BeforeEach
    void setUp() {
        if (rateLimitingFilter != null) {
            rateLimitingFilter.resetBucketsForTesting();
        }
        testShop = new Shop();
        testShop.setId(10L);
        testShop.setBusinessName("Sweet Crumb Bakery");

        customerOrder = new Order();
        customerOrder.setId(501L);
        customerOrder.setOrderNumber("ORD-STAGE0-001");
        customerOrder.setShop(testShop);
        customerOrder.setCustomerName("Aarav Sharma");
        customerOrder.setCustomerPhone("9876543210");
        customerOrder.setCustomerEmail("aarav@example.com");
        customerOrder.setDeliveryAddress("12 MG Road, Bengaluru");
        customerOrder.setOrderStatus("CONFIRMED");
        customerOrder.setPaymentStatus("PAID");
        customerOrder.setTotalAmount(new BigDecimal("1200.00"));
        customerOrder.setRazorpayOrderId("order_secret_rzp_123");
        customerOrder.setPaymentNotes("internal-gateway-note");
    }

    private UsernamePasswordAuthenticationToken customerAuth(String phone, String email) {
        User user = new User();
        user.setId(99L);
        user.setMobile(phone);
        user.setEmail(email);
        user.setRole(UserRole.CUSTOMER);
        CustomUserDetails cud = new CustomUserDetails(user);
        return new UsernamePasswordAuthenticationToken(
                cud, null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    }

    // -----------------------------------------------------------------------
    // S0.1: Customer PII & Refund Information Protection
    // -----------------------------------------------------------------------

    @Test
    @DisplayName("S0.1: Unauthenticated refund-status rejected with 401 even when phone/email match")
    void unauthenticatedRefundStatus_WithMatchingPhoneAndEmail_Returns401() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-STAGE0-001")).thenReturn(Optional.of(customerOrder));

        mockMvc.perform(get("/api/storefront/orders/ORD-STAGE0-001/refund-status")
                        .param("customerPhone", "9876543210")
                        .param("customerEmail", "aarav@example.com"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("S0.1: Unauthenticated refund-request rejected with 401 even when phone/email match")
    void unauthenticatedRefundRequest_WithMatchingPhoneAndEmail_Returns401() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-STAGE0-001")).thenReturn(Optional.of(customerOrder));

        mockMvc.perform(post("/api/storefront/orders/ORD-STAGE0-001/refund-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 500.00, \"reason\": \"Damaged\", \"customerPhone\": \"9876543210\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("S0.1: Unauthenticated refund-status on non-existent order returns 401 (prevents enumeration)")
    void unauthenticatedRefundStatus_NonExistentOrder_Returns401() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-DOES-NOT-EXIST")).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/storefront/orders/ORD-DOES-NOT-EXIST/refund-status"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("S0.1: Authenticated customer cannot access another customer's refund-status (403)")
    void authenticatedOtherCustomer_RefundStatus_Returns403() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-STAGE0-001")).thenReturn(Optional.of(customerOrder));

        mockMvc.perform(get("/api/storefront/orders/ORD-STAGE0-001/refund-status")
                        .with(authentication(customerAuth("9111111111", "other@example.com"))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("S0.1: Authenticated customer accessing own refund-status returns 200")
    void authenticatedOwnerCustomer_RefundStatus_Returns200() throws Exception {
        when(orderRepository.findByOrderNumber("ORD-STAGE0-001")).thenReturn(Optional.of(customerOrder));
        var summary = OrderFinancialSummary.builder()
                .financialStatus("SETTLED")
                .settledCollections(new BigDecimal("1200.00"))
                .settledRefunds(BigDecimal.ZERO)
                .pendingRefundExecution(BigDecimal.ZERO)
                .build();
        when(ledgerService.computeSummaryInternal(customerOrder)).thenReturn(summary);
        when(refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(501L, 10L))
                .thenReturn(List.of());

        mockMvc.perform(get("/api/storefront/orders/ORD-STAGE0-001/refund-status")
                        .with(authentication(customerAuth("9876543210", "aarav@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderNumber").value("ORD-STAGE0-001"))
                .andExpect(jsonPath("$.refundableCapacity").value(1200.00));
    }

    @Test
    @DisplayName("S0.1: GuestTrackingController /orders returns sanitized DTO without internal gateway fields")
    void guestTrackingOrders_ReturnsSanitizedDto() throws Exception {
        when(orderRepository.findVisibleOrdersByCustomerPhone(eq("9876543210"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(customerOrder)));

        mockMvc.perform(get("/api/customer/storefront/tracking/orders")
                        .with(authentication(customerAuth("9876543210", "aarav@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].orderNumber").value("ORD-STAGE0-001"))
                .andExpect(content().string(not(containsString("order_secret_rzp_123"))))
                .andExpect(content().string(not(containsString("internal-gateway-note"))));
    }

    // -----------------------------------------------------------------------
    // S0.2: Swagger / OpenAPI Production Exposure
    // -----------------------------------------------------------------------

    @Test
    @DisplayName("S0.2: Swagger UI and OpenAPI endpoints are blocked by default in SecurityConfig")
    void swaggerAndOpenApiEndpoints_AreDeniedByDefault() throws Exception {
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/swagger-ui.html")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("S0.2: Default application.yml and application-prod.yml disable springdoc api-docs and swagger-ui")
    void yamlConfigs_DisableSwaggerAndOpenApi() {
        YamlPropertiesFactoryBean defaultYaml = new YamlPropertiesFactoryBean();
        defaultYaml.setResources(new ClassPathResource("application.yml"));
        Properties defaultProps = defaultYaml.getObject();

        YamlPropertiesFactoryBean prodYaml = new YamlPropertiesFactoryBean();
        prodYaml.setResources(new ClassPathResource("application-prod.yml"));
        Properties prodProps = prodYaml.getObject();

        assertEquals("false", defaultProps.getProperty("springdoc.api-docs.enabled").replace("${SPRINGDOC_API_DOCS_ENABLED:false}", "false"));
        assertEquals("false", defaultProps.getProperty("springdoc.swagger-ui.enabled").replace("${SPRINGDOC_SWAGGER_UI_ENABLED:false}", "false"));
        assertEquals("false", prodProps.getProperty("springdoc.api-docs.enabled"));
        assertEquals("false", prodProps.getProperty("springdoc.swagger-ui.enabled"));
    }

    @Test
    @DisplayName("S0.2: Normal public health endpoint remains accessible when Swagger is disabled")
    void healthEndpoint_RemainsAccessible() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk());
    }
}
