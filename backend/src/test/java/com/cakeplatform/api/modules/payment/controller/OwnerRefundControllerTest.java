package com.cakeplatform.api.modules.payment.controller;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.RazorpayService;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentLedgerService;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequest;
import com.cakeplatform.api.modules.payment.ledger.OrderRefundRequestRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRepository;
import com.cakeplatform.api.modules.user.UserRole;
import com.cakeplatform.api.modules.user.UserStatus;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.demo-data.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class OwnerRefundControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ShopAccessValidator shopAccessValidator;

    @MockBean
    private OrderRepository orderRepository;

    @MockBean
    private OrderPaymentTransactionRepository transactionRepository;

    @MockBean
    private OrderRefundRequestRepository refundRequestRepository;

    @MockBean
    private OrderPaymentLedgerService ledgerService;

    @MockBean
    private UserRepository userRepository;

    @MockBean
    private RazorpayService razorpayService;

    @Autowired(required = false)
    private RateLimitingFilter rateLimitingFilter;

    private User ownerUser;
    private Shop ownerShop;
    private Order order;
    private OrderPaymentTransaction collectionTx;
    private UsernamePasswordAuthenticationToken ownerAuth;
    private UsernamePasswordAuthenticationToken customerAuth;

    @BeforeEach
    void setUp() {
        if (rateLimitingFilter != null) {
            rateLimitingFilter.resetBucketsForTesting();
        }

        ownerUser = new User();
        ownerUser.setId(11L);
        ownerUser.setEmail("owner@bakery.test");
        ownerUser.setRole(UserRole.SHOP_OWNER);
        ownerUser.setStatus(UserStatus.ACTIVE);
        CustomUserDetails ownerDetails = new CustomUserDetails(ownerUser);
        ownerAuth = new UsernamePasswordAuthenticationToken(ownerDetails, null, ownerDetails.getAuthorities());

        User customerUser = new User();
        customerUser.setId(22L);
        customerUser.setEmail("cust@bakery.test");
        customerUser.setRole(UserRole.CUSTOMER);
        customerUser.setStatus(UserStatus.ACTIVE);
        CustomUserDetails custDetails = new CustomUserDetails(customerUser);
        customerAuth = new UsernamePasswordAuthenticationToken(custDetails, null, custDetails.getAuthorities());

        ownerShop = new Shop();
        ownerShop.setId(101L);
        ownerShop.setOwner(ownerUser);

        order = new Order();
        order.setId(1001L);
        order.setOrderNumber("ORD-RFD-1001");
        order.setShop(ownerShop);
        order.setTotalAmount(new BigDecimal("1000.00"));

        collectionTx = new OrderPaymentTransaction();
        collectionTx.setId(2001L);
        collectionTx.setOrder(order);
        collectionTx.setShop(ownerShop);
        collectionTx.setEntryType("COLLECTION");
        collectionTx.setPaymentMethod("CASH");
        collectionTx.setAmount(new BigDecimal("1000.00"));
        collectionTx.setCurrency("INR");

        when(shopAccessValidator.validateOrderFulfillmentAccess(11L)).thenReturn(ownerShop);
        when(userRepository.findById(11L)).thenReturn(Optional.of(ownerUser));
    }

    private OrderRefundRequest buildRefund(Long id, String status, String method) {
        OrderRefundRequest r = new OrderRefundRequest();
        r.setId(id);
        r.setRefundRef("RFD-TEST-" + id);
        r.setOrder(order);
        r.setShop(ownerShop);
        r.setOriginalCollectionId(2001L);
        r.setRequestedAmount(new BigDecimal("400.00"));
        r.setCurrency("INR");
        r.setRefundMethod(method);
        r.setStatus(status);
        r.setReason("Customer requested partial refund");
        r.setIdempotencyKey("KEY-" + id);
        r.setCreatedAt(Instant.now());
        r.setUpdatedAt(Instant.now());
        return r;
    }

    @Test
    @DisplayName("GET /api/owner/refunds lists all refund requests for authenticated owner shop")
    void listShopRefunds_Returns200() throws Exception {
        OrderRefundRequest r = buildRefund(501L, "REQUESTED", "CASH");
        when(refundRequestRepository.findByShopIdOrderByCreatedAtDescIdDesc(101L)).thenReturn(List.of(r));

        mockMvc.perform(get("/api/owner/refunds").with(authentication(ownerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(501))
                .andExpect(jsonPath("$[0].status").value("REQUESTED"))
                .andExpect(jsonPath("$[0].orderNumber").value("ORD-RFD-1001"));
    }

    @Test
    @DisplayName("GET /api/owner/refunds/orders/{orderId} enforces shop ownership and lists order refunds")
    void listOrderRefunds_EnforcesTenantIsolation() throws Exception {
        OrderRefundRequest r = buildRefund(502L, "APPROVED", "CASH");
        when(orderRepository.findByIdAndShopId(1001L, 101L)).thenReturn(Optional.of(order));
        when(refundRequestRepository.findByOrderIdAndShopIdOrderByCreatedAtAscIdAsc(1001L, 101L)).thenReturn(List.of(r));

        mockMvc.perform(get("/api/owner/refunds/orders/1001").with(authentication(ownerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("APPROVED"));

        when(orderRepository.findByIdAndShopId(9999L, 101L)).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/owner/refunds/orders/9999").with(authentication(ownerAuth)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /api/owner/refunds initiates auto-approved refund request")
    void initiateRefund_ReturnsApproved() throws Exception {
        OrderRefundRequest created = buildRefund(503L, "APPROVED", "CASH");
        when(orderRepository.findByIdAndShopId(1001L, 101L)).thenReturn(Optional.of(order));
        when(transactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(1001L, 101L))
                .thenReturn(List.of(collectionTx));
        when(transactionRepository.findByIdAndOrderIdAndShopId(2001L, 1001L, 101L))
                .thenReturn(Optional.of(collectionTx));
        when(ledgerService.createRefundRequest(
                eq(101L), eq(1001L), eq(2001L), eq(new BigDecimal("400.00")),
                eq("CASH"), eq("Damaged box"), eq("OWNER-KEY-1"), eq(ownerUser), eq(true)
        )).thenReturn(created);

        mockMvc.perform(post("/api/owner/refunds")
                        .with(authentication(ownerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orderId": 1001,
                                  "amount": 400.00,
                                  "reason": "Damaged box",
                                  "idempotencyKey": "OWNER-KEY-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    @DisplayName("POST /api/owner/refunds/{refundId}/approve approves REQUESTED refund")
    void approveRefund_ReturnsApproved() throws Exception {
        OrderRefundRequest req = buildRefund(504L, "REQUESTED", "CASH");
        OrderRefundRequest approved = buildRefund(504L, "APPROVED", "CASH");
        when(refundRequestRepository.findByIdAndShopIdWithLock(504L, 101L)).thenAnswer(inv -> {
            org.junit.jupiter.api.Assertions.assertTrue(
                    TransactionSynchronizationManager.isActualTransactionActive(),
                    "DEF-05: approveRefund must execute inside an active transaction for PESSIMISTIC_WRITE lock"
            );
            return Optional.of(req);
        });
        when(ledgerService.approveRefundRequest(101L, 1001L, 504L, ownerUser)).thenReturn(approved);

        mockMvc.perform(post("/api/owner/refunds/504/approve").with(authentication(ownerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    @DisplayName("POST /api/owner/refunds/{refundId}/reject records rejectionReason")
    void rejectRefund_ReturnsRejected() throws Exception {
        OrderRefundRequest req = buildRefund(505L, "REQUESTED", "CASH");
        OrderRefundRequest rejected = buildRefund(505L, "REJECTED", "CASH");
        rejected.setRejectionReason("Cake already delivered and accepted");
        when(refundRequestRepository.findByIdAndShopIdWithLock(505L, 101L)).thenAnswer(inv -> {
            org.junit.jupiter.api.Assertions.assertTrue(
                    TransactionSynchronizationManager.isActualTransactionActive(),
                    "DEF-05: rejectRefund must execute inside an active transaction for PESSIMISTIC_WRITE lock"
            );
            return Optional.of(req);
        });
        when(ledgerService.rejectRefundRequest(101L, 1001L, 505L, "Cake already delivered and accepted", ownerUser))
                .thenReturn(rejected);

        mockMvc.perform(post("/api/owner/refunds/505/reject")
                        .with(authentication(ownerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rejectionReason\":\"Cake already delivered and accepted\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Cake already delivered and accepted"));
    }

    @Test
    @DisplayName("POST /api/owner/refunds/{refundId}/cancel cancels unexecuted refund")
    void cancelRefund_ReturnsCancelled() throws Exception {
        OrderRefundRequest req = buildRefund(506L, "APPROVED", "CASH");
        OrderRefundRequest cancelled = buildRefund(506L, "CANCELLED", "CASH");
        when(refundRequestRepository.findByIdAndShopIdWithLock(506L, 101L)).thenAnswer(inv -> {
            org.junit.jupiter.api.Assertions.assertTrue(
                    TransactionSynchronizationManager.isActualTransactionActive(),
                    "DEF-05: cancelRefund must execute inside an active transaction for PESSIMISTIC_WRITE lock"
            );
            return Optional.of(req);
        });
        when(ledgerService.cancelRefundRequest(101L, 1001L, 506L)).thenReturn(cancelled);

        mockMvc.perform(post("/api/owner/refunds/506/cancel").with(authentication(ownerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    @DisplayName("POST /api/owner/refunds/{refundId}/dispatch settles offline CASH refund and rejects invalid REQUESTED state")
    void dispatchRefund_OfflineAndInvalidTransition() throws Exception {
        OrderRefundRequest approved = buildRefund(507L, "APPROVED", "CASH");
        OrderRefundRequest settled = buildRefund(507L, "SETTLED", "CASH");
        when(refundRequestRepository.findByIdAndShopIdWithLock(507L, 101L)).thenAnswer(inv -> {
            org.junit.jupiter.api.Assertions.assertTrue(
                    TransactionSynchronizationManager.isActualTransactionActive(),
                    "DEF-05: dispatchRefund must execute inside an active transaction for PESSIMISTIC_WRITE lock"
            );
            return Optional.of(approved);
        });
        when(ledgerService.executeRefund(
                eq(101L), eq(1001L), eq(507L), eq(new BigDecimal("400.00")),
                isNull(), eq("UPI-REF-77"), eq("OFFLINE_REFUND_SETTLE_507"), eq(ownerUser)
        )).thenReturn(new OrderPaymentTransaction());
        when(refundRequestRepository.findById(507L)).thenReturn(Optional.of(settled));

        mockMvc.perform(post("/api/owner/refunds/507/dispatch")
                        .param("externalReference", "UPI-REF-77")
                        .with(authentication(ownerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"));

        OrderRefundRequest requested = buildRefund(508L, "REQUESTED", "CASH");
        when(refundRequestRepository.findByIdAndShopIdWithLock(508L, 101L)).thenReturn(Optional.of(requested));

        mockMvc.perform(post("/api/owner/refunds/508/dispatch").with(authentication(ownerAuth)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("R02-D2: POST /api/owner/refunds/{refundId}/reconcile works without orderId path var and handles idempotency & cross-tenant")
    void reconcileRefund_ValidUnknownNonProcessingAndCrossTenant() throws Exception {
        OrderRefundRequest processing = buildRefund(509L, "PROCESSING", "GATEWAY_REFUND");
        processing.setGatewayRefundId("rfnd_rzp_509");
        OrderRefundRequest settled = buildRefund(509L, "SETTLED", "GATEWAY_REFUND");
        settled.setGatewayRefundId("rfnd_rzp_509");

        when(refundRequestRepository.findByIdAndShopIdWithLock(509L, 101L)).thenReturn(Optional.of(processing));
        when(razorpayService.fetchRefundDetails("rfnd_rzp_509")).thenReturn(Map.of("status", "processed"));
        when(refundRequestRepository.findById(509L)).thenReturn(Optional.of(settled));

        mockMvc.perform(post("/api/owner/refunds/509/reconcile").with(authentication(ownerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"));

        verify(ledgerService).executeRefund(
                eq(101L), eq(1001L), eq(509L), eq(new BigDecimal("400.00")),
                eq("rfnd_rzp_509"), anyString(), eq("GATEWAY_REFUND_SETTLE_rfnd_rzp_509"), isNull()
        );

        // Repeated reconciliation when already SETTLED returns idempotently without calling Razorpay again
        when(refundRequestRepository.findByIdAndShopIdWithLock(509L, 101L)).thenReturn(Optional.of(settled));
        mockMvc.perform(post("/api/owner/refunds/509/reconcile").with(authentication(ownerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"));
        verify(razorpayService, times(1)).fetchRefundDetails("rfnd_rzp_509");
        verifyNoMoreInteractions(razorpayService);

        // Unknown / cross-tenant refund ID returns 400
        when(refundRequestRepository.findByIdAndShopIdWithLock(999L, 101L)).thenReturn(Optional.empty());
        mockMvc.perform(post("/api/owner/refunds/999/reconcile").with(authentication(ownerAuth)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Unauthorized and non-owner calls to /api/owner/refunds are rejected with 401/403")
    void ownerRefunds_UnauthorizedAndForbidden() throws Exception {
        mockMvc.perform(get("/api/owner/refunds"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/owner/refunds/509/reconcile").with(authentication(customerAuth)))
                .andExpect(status().isForbidden());
    }
}
