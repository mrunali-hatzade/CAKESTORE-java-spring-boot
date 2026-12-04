package com.cakeplatform.api.modules.payment.controller;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.payment.ledger.OrderFinancialSummary;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequest;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequestRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.security.CustomUserDetails;
import com.cakeplatform.api.security.RateLimitingFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class CustomerRefundControllerTest {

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

    @Autowired(required = false)
    private RateLimitingFilter rateLimitingFilter;

    private Shop shop;
    private Order order;
    private UsernamePasswordAuthenticationToken customerAuth;
    private UsernamePasswordAuthenticationToken otherCustomerAuth;

    @BeforeEach
    void setUp() {
        if (rateLimitingFilter != null) {
            rateLimitingFilter.resetBucketsForTesting();
        }

        shop = new Shop();
        shop.setId(10L);

        order = new Order();
        order.setId(501L);
        order.setOrderNumber("ORD-CUST-501");
        order.setShop(shop);
        order.setCustomerPhone("9876543210");
        order.setCustomerEmail("buyer@example.com");
        order.setOrderStatus("CANCELLED");
        order.setTotalAmount(new BigDecimal("1000.00"));
        order.setFinancialStatus("SETTLED");

        User customer = new User();
        customer.setId(301L);
        customer.setMobile("9876543210");
        customer.setEmail("buyer@example.com");
        customer.setRole(UserRole.CUSTOMER);
        CustomUserDetails details = new CustomUserDetails(customer);
        customerAuth = new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());

        User other = new User();
        other.setId(302L);
        other.setMobile("9111111111");
        other.setEmail("other@example.com");
        other.setRole(UserRole.CUSTOMER);
        CustomUserDetails otherDetails = new CustomUserDetails(other);
        otherCustomerAuth = new UsernamePasswordAuthenticationToken(otherDetails, null, otherDetails.getAuthorities());

        when(orderRepository.findByOrderNumber("ORD-CUST-501")).thenReturn(Optional.of(order));
        when(ledgerService.computeSummaryInternal(order)).thenReturn(OrderFinancialSummary.builder()
                .orderId(501L)
                .shopId(10L)
                .authorizedPayable(new BigDecimal("1000.00"))
                .settledCollections(new BigDecimal("1000.00"))
                .settledRefunds(BigDecimal.ZERO)
                .pendingRefundExecution(BigDecimal.ZERO)
                .financialStatus("SETTLED")
                .build());
    }

    private OrderPaymentTransaction collection(Long id, BigDecimal amount) {
        OrderPaymentTransaction tx = new OrderPaymentTransaction();
        tx.setId(id);
        tx.setOrder(order);
        tx.setShop(shop);
        tx.setEntryType("COLLECTION");
        tx.setPaymentMethod("CASH");
        tx.setAmount(amount);
        tx.setCurrency("INR");
        return tx;
    }

    @Test
    @DisplayName("Valid customer refund request creates REQUESTED refund and preserves status")
    void requestRefund_Valid_ReturnsRequestedStatus() throws Exception {
        OrderPaymentTransaction c1 = collection(801L, new BigDecimal("1000.00"));
        OrderRefundRequest created = new OrderRefundRequest();
        created.setRefundRef("RFD-CUST-1");
        created.setRequestedAmount(new BigDecimal("400.00"));
        created.setStatus("REQUESTED");
        created.setReason("Damaged item");
        created.setRefundMethod("CASH");
        created.setCreatedAt(Instant.now());
        created.setUpdatedAt(Instant.now());

        when(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(501L, 10L)).thenReturn(List.of(c1));
        when(ledgerService.computeAvailableCollectionCapacity(c1)).thenReturn(new BigDecimal("1000.00"));
        when(refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(501L, 10L))
                .thenReturn(List.of(created));

        mockMvc.perform(post("/api/storefront/orders/ORD-CUST-501/refund-request")
                        .with(authentication(customerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":400.00,\"reason\":\"Damaged item\",\"idempotencyKey\":\"CUST-KEY-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundRequests[0].status").value("REQUESTED"))
                .andExpect(jsonPath("$.refundRequests[0].requestedAmount").value(400.00));

        verify(ledgerService).createRefundRequest(
                eq(10L), eq(501L), eq(801L), eq(new BigDecimal("400.00")),
                eq("CASH"), eq("Damaged item"), eq("CUST-KEY-1"), isNull(), eq(false)
        );
    }

    @Test
    @DisplayName("Customer refund request rejects zero/negative and over-capacity amounts")
    void requestRefund_RejectsInvalidAndExcessiveAmounts() throws Exception {
        mockMvc.perform(post("/api/storefront/orders/ORD-CUST-501/refund-request")
                        .with(authentication(customerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":0,\"reason\":\"Zero amount\"}"))
                .andExpect(status().isBadRequest());

        OrderPaymentTransaction c1 = collection(801L, new BigDecimal("1000.00"));
        when(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(501L, 10L)).thenReturn(List.of(c1));
        when(ledgerService.computeAvailableCollectionCapacity(c1)).thenReturn(new BigDecimal("300.00"));

        mockMvc.perform(post("/api/storefront/orders/ORD-CUST-501/refund-request")
                        .with(authentication(customerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500.00,\"reason\":\"Too much\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("exceeds available refundable capacity")));
    }

    @Test
    @DisplayName("Multi-collection order selects non-exhausted earlier collection instead of blindly failing on last collection")
    void requestRefund_MultiCollection_SelectsEligibleCollectionAndRejectsAmbiguous() throws Exception {
        OrderPaymentTransaction c1 = collection(801L, new BigDecimal("600.00"));
        OrderPaymentTransaction c2 = collection(802L, new BigDecimal("400.00"));

        when(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(501L, 10L)).thenReturn(List.of(c1, c2));
        when(ledgerService.computeAvailableCollectionCapacity(c1)).thenReturn(new BigDecimal("600.00"));
        when(ledgerService.computeAvailableCollectionCapacity(c2)).thenReturn(BigDecimal.ZERO);
        when(refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(501L, 10L)).thenReturn(List.of());

        mockMvc.perform(post("/api/storefront/orders/ORD-CUST-501/refund-request")
                        .with(authentication(customerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500.00,\"reason\":\"Select non-exhausted collection\"}"))
                .andExpect(status().isOk());

        verify(ledgerService).createRefundRequest(
                eq(10L), eq(501L), eq(801L), eq(new BigDecimal("500.00")),
                eq("CASH"), eq("Select non-exhausted collection"), anyString(), isNull(), eq(false)
        );

        // Ambiguous split across two partially-available collections is rejected cleanly
        when(ledgerService.computeAvailableCollectionCapacity(c1)).thenReturn(new BigDecimal("300.00"));
        when(ledgerService.computeAvailableCollectionCapacity(c2)).thenReturn(new BigDecimal("300.00"));

        mockMvc.perform(post("/api/storefront/orders/ORD-CUST-501/refund-request")
                        .with(authentication(customerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500.00,\"reason\":\"Spans both\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("multiple payment collections")));
    }

    @Test
    @DisplayName("R02-D4: GET refund-status exposes rejectionReason for REJECTED requests and omits internal failureMessage")
    void getRefundStatus_ExposesRejectionReasonOnlyWhenRejected() throws Exception {
        OrderRefundRequest rejected = new OrderRefundRequest();
        rejected.setRefundRef("RFD-REJ-1");
        rejected.setRequestedAmount(new BigDecimal("400.00"));
        rejected.setStatus("REJECTED");
        rejected.setReason("Changed mind");
        rejected.setRejectionReason("Custom cake already baked");
        rejected.setFailureMessage("INTERNAL_GATEWAY_STACK_SECRET");
        rejected.setRefundMethod("CASH");
        rejected.setCreatedAt(Instant.now());
        rejected.setUpdatedAt(Instant.now());

        OrderRefundRequest failed = new OrderRefundRequest();
        failed.setRefundRef("RFD-FAIL-1");
        failed.setRequestedAmount(new BigDecimal("200.00"));
        failed.setStatus("FAILED");
        failed.setReason("Retry");
        failed.setRejectionReason("should not leak");
        failed.setFailureMessage("INTERNAL_RAZORPAY_ERROR");
        failed.setRefundMethod("CASH");
        failed.setCreatedAt(Instant.now());
        failed.setUpdatedAt(Instant.now());

        when(refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(501L, 10L))
                .thenReturn(List.of(rejected, failed));

        mockMvc.perform(get("/api/storefront/orders/ORD-CUST-501/refund-status").with(authentication(customerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundRequests[0].rejectionReason").value("Custom cake already baked"))
                .andExpect(jsonPath("$.refundRequests[1].rejectionReason").value(nullValue()))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("INTERNAL_"))));
    }

    @Test
    @DisplayName("Unauthorized and cross-customer refund requests are rejected with 401 and 403")
    void requestRefund_UnauthorizedAndCrossCustomer() throws Exception {
        mockMvc.perform(post("/api/storefront/orders/ORD-CUST-501/refund-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"reason\":\"No auth\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/storefront/orders/ORD-CUST-501/refund-request")
                        .with(authentication(otherCustomerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"reason\":\"Wrong customer\"}"))
                .andExpect(status().isForbidden());
    }
}
