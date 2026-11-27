package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.subscription.Subscription;
import com.cakeplatform.api.modules.user.User;
import com.cakeplatform.api.modules.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LegacyPaymentAuditTest {

    @Mock private ShopAccessValidator shopAccessValidator;
    @Mock private OrderRepository orderRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderPaymentTransactionRepository ledgerTransactionRepository;

    private LegacyPaymentClassifier classifier;
    private LegacyPaymentAuditService auditService;
    private Shop shop;

    @BeforeEach
    void setUp() {
        classifier = new LegacyPaymentClassifier();
        auditService = new LegacyPaymentAuditService(
                shopAccessValidator, orderRepository, paymentRepository, ledgerTransactionRepository, classifier);
        shop = new Shop();
        shop.setId(10L);
    }

    private Order baseOrder(Long id, String num, String orderStatus, String paymentStatus, String method, BigDecimal total) {
        Order o = new Order();
        o.setId(id);
        o.setShop(shop);
        o.setOrderNumber(num);
        o.setOrderStatus(orderStatus);
        o.setPaymentStatus(paymentStatus);
        o.setPaymentMethod(method);
        o.setTotalAmount(total);
        return o;
    }

    @Test
    @DisplayName("Classifies VERIFIED_GATEWAY_PAYMENT only when matching COMPLETED Payment with providerPaymentId and matching amount exists")
    void classify_verifiedGatewayPayment() {
        Order o = baseOrder(1L, "ORD-1", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));
        o.setTransactionId("pay_rzp_111");

        Payment p = new Payment();
        p.setId(50L);
        p.setProvider("RAZORPAY");
        p.setProviderPaymentId("pay_rzp_111");
        p.setAmount(new BigDecimal("1000.00"));
        p.setStatus("COMPLETED");

        LegacyOrderAuditItem item = classifier.classify(o, List.of(p), false, false);
        assertEquals(LegacyPaymentClassification.VERIFIED_GATEWAY_PAYMENT, item.getClassification());
        assertEquals("HIGH", item.getConfidenceLevel());
        assertFalse(item.isRequiresManualReview());
    }

    @Test
    @DisplayName("Classifies status-only PAID without Payment record as PAID_STATUS_UNVERIFIED")
    void classify_statusOnlyPaidUnverified() {
        Order o = baseOrder(2L, "ORD-2", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("800.00"));
        LegacyOrderAuditItem item = classifier.classify(o, List.of(), false, false);
        assertEquals(LegacyPaymentClassification.PAID_STATUS_UNVERIFIED, item.getClassification());
        assertTrue(item.isRequiresManualReview());
    }

    @Test
    @DisplayName("Classifies ADVANCE_PAID custom orders as LEGACY_ADVANCE_AMBIGUOUS even if paymentStatus is PAID")
    void classify_advancePaidAmbiguous() {
        Order o = baseOrder(3L, "ORD-3", "CONFIRMED", "PAID", "ADVANCE_PAID", new BigDecimal("2500.00"));
        LegacyOrderAuditItem item = classifier.classify(o, List.of(), false, false);
        assertEquals(LegacyPaymentClassification.LEGACY_ADVANCE_AMBIGUOUS, item.getClassification());
        assertTrue(item.isRequiresManualReview());
    }

    @Test
    @DisplayName("Classifies COD PENDING as UNPAID and COD PAID without evidence as LEGACY_COD requiring manual review")
    void classify_codVariants() {
        Order unpaidCod = baseOrder(4L, "ORD-4", "NEW", "PENDING", "COD", new BigDecimal("500.00"));
        LegacyOrderAuditItem unpaidItem = classifier.classify(unpaidCod, List.of(), false, false);
        assertEquals(LegacyPaymentClassification.UNPAID, unpaidItem.getClassification());
        assertFalse(unpaidItem.isRequiresManualReview());

        Order paidCodNoEvidence = baseOrder(5L, "ORD-5", "DELIVERED", "PAID", "COD", new BigDecimal("500.00"));
        LegacyOrderAuditItem codNoEv = classifier.classify(paidCodNoEvidence, List.of(), false, false);
        assertEquals(LegacyPaymentClassification.LEGACY_COD, codNoEv.getClassification());
        assertEquals("LOW", codNoEv.getConfidenceLevel());
        assertTrue(codNoEv.isRequiresManualReview());

        Order paidCodWithEvidence = baseOrder(6L, "ORD-6", "DELIVERED", "PAID", "COD", new BigDecimal("500.00"));
        paidCodWithEvidence.setPaidAt(LocalDateTime.now());
        paidCodWithEvidence.setTransactionId("CASH_COLLECTED");
        LegacyOrderAuditItem codEv = classifier.classify(paidCodWithEvidence, List.of(), false, false);
        assertEquals(LegacyPaymentClassification.LEGACY_COD, codEv.getClassification());
        assertEquals("MEDIUM", codEv.getConfidenceLevel());
        assertTrue(codEv.isRequiresManualReview(), "COD with legacy markers must still require manual review");
    }

    @Test
    @DisplayName("Classifies ADVANCE_PAID with partial gateway Payment as LEGACY_ADVANCE_AMBIGUOUS, and null Payment amount as INSUFFICIENT_EVIDENCE")
    void classify_partialAdvanceAndNullAmount() {
        Order advanceWithPartialPay = baseOrder(12L, "ORD-12", "CONFIRMED", "PAID", "ADVANCE_PAID", new BigDecimal("2000.00"));
        Payment partialPay = new Payment();
        partialPay.setId(101L);
        partialPay.setStatus("COMPLETED");
        partialPay.setProviderPaymentId("pay_adv_101");
        partialPay.setAmount(new BigDecimal("500.00"));

        LegacyOrderAuditItem advItem = classifier.classify(advanceWithPartialPay, List.of(partialPay), false, false);
        assertEquals(LegacyPaymentClassification.LEGACY_ADVANCE_AMBIGUOUS, advItem.getClassification());
        assertTrue(advItem.isRequiresManualReview());

        Order nullAmtOrder = baseOrder(13L, "ORD-13", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("900.00"));
        Payment nullAmtPay = new Payment();
        nullAmtPay.setId(102L);
        nullAmtPay.setStatus("COMPLETED");
        nullAmtPay.setAmount(null);

        LegacyOrderAuditItem nullAmtItem = classifier.classify(nullAmtOrder, List.of(nullAmtPay), false, false);
        assertEquals(LegacyPaymentClassification.INSUFFICIENT_EVIDENCE, nullAmtItem.getClassification());
        assertTrue(nullAmtItem.isRequiresManualReview());
    }

    @Test
    @DisplayName("Excludes cross-shop and subscription payments defensively and requires review for indirect ORDER-note-only linkage")
    void classify_crossShopSubscriptionAndIndirectLinkage() {
        Order o = baseOrder(14L, "ORD-14", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));

        Shop otherShop = new Shop();
        otherShop.setId(99L);
        Payment crossShopPay = new Payment();
        crossShopPay.setId(201L);
        crossShopPay.setShop(otherShop);
        crossShopPay.setStatus("COMPLETED");
        crossShopPay.setProviderPaymentId("pay_other_201");
        crossShopPay.setAmount(new BigDecimal("1000.00"));

        Payment subPay = new Payment();
        subPay.setId(202L);
        subPay.setShop(shop);
        subPay.setSubscription(new Subscription());
        subPay.setStatus("COMPLETED");
        subPay.setProviderPaymentId("pay_sub_202");
        subPay.setAmount(new BigDecimal("1000.00"));

        // Both ignored -> falls back to PAID_STATUS_UNVERIFIED
        LegacyOrderAuditItem filtered = classifier.classify(o, List.of(crossShopPay, subPay), false, false);
        assertEquals(LegacyPaymentClassification.PAID_STATUS_UNVERIFIED, filtered.getClassification());
        assertTrue(filtered.isRequiresManualReview());

        // Indirect linkage only (no Order.transactionId or Order.razorpayOrderId)
        Payment indirectPay = new Payment();
        indirectPay.setId(203L);
        indirectPay.setShop(shop);
        indirectPay.setStatus("COMPLETED");
        indirectPay.setProviderPaymentId("pay_indirect_203");
        indirectPay.setAmount(new BigDecimal("1000.00"));
        indirectPay.setFailureReason("ORDER:ORD-14");

        LegacyOrderAuditItem indirectItem = classifier.classify(o, List.of(indirectPay), false, false);
        assertEquals(LegacyPaymentClassification.VERIFIED_GATEWAY_PAYMENT, indirectItem.getClassification());
        assertEquals("MEDIUM", indirectItem.getConfidenceLevel());
        assertTrue(indirectItem.isRequiresManualReview());
    }

    @Test
    @DisplayName("Service detects Payment collision across orders and ignores CASH_COLLECTED sentinel duplicates")
    void runDryRunAudit_collisionAndSentinelHandling() {
        when(shopAccessValidator.validateOrderArchiveAccess(1L)).thenReturn(shop);

        Payment sharedPay = new Payment();
        sharedPay.setId(301L);
        sharedPay.setShop(shop);
        sharedPay.setStatus("COMPLETED");
        sharedPay.setProvider("RAZORPAY");
        sharedPay.setProviderOrderId("order_shared_301");
        sharedPay.setProviderPaymentId("pay_shared_301");
        sharedPay.setAmount(new BigDecimal("500.00"));
        when(paymentRepository.findRetailPaymentsByShopId(10L)).thenReturn(List.of(sharedPay));

        Order o1 = baseOrder(21L, "ORD-21", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("500.00"));
        o1.setRazorpayOrderId("order_shared_301");
        Order o2 = baseOrder(22L, "ORD-22", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("500.00"));
        o2.setRazorpayOrderId("order_shared_301");

        // Two COD orders sharing CASH_COLLECTED sentinel must NOT trigger duplicate conflict
        Order cod1 = baseOrder(23L, "ORD-23", "DELIVERED", "PAID", "COD", new BigDecimal("300.00"));
        cod1.setTransactionId("CASH_COLLECTED");
        Order cod2 = baseOrder(24L, "ORD-24", "DELIVERED", "PAID", "COD", new BigDecimal("400.00"));
        cod2.setTransactionId("CASH_COLLECTED");

        when(orderRepository.findByShopIdOrderByCreatedAtDesc(eq(10L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(o1, o2, cod1, cod2), PageRequest.of(0, 50), 4));
        when(ledgerTransactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(anyLong(), eq(10L)))
                .thenReturn(List.of());

        LegacyPaymentAuditReport report = auditService.runDryRunAuditForOwner(1L, 0, 50);
        assertEquals(2L, report.getDuplicateOrConflictingCount());
        assertEquals(2L, report.getCountsByClassification().get(LegacyPaymentClassification.LEGACY_COD));
        assertEquals(4L, report.getManualReviewCount());
    }

    @Test
    @DisplayName("Classifies manual payment methods, cancelled with financial activity, duplicate/conflicting, and insufficient evidence")
    void classify_remainingCategories() {
        Order manual = baseOrder(7L, "ORD-7", "COMPLETED", "PAID", "MANUAL_UPI", new BigDecimal("400.00"));
        manual.setTransactionId("UTR999");
        assertEquals(LegacyPaymentClassification.LEGACY_MANUAL_PAYMENT,
                classifier.classify(manual, List.of(), false, false).getClassification());

        Order cancelledPaid = baseOrder(8L, "ORD-8", "CANCELLED", "PAID", "RAZORPAY", new BigDecimal("900.00"));
        assertEquals(LegacyPaymentClassification.CANCELLED_WITH_FINANCIAL_ACTIVITY,
                classifier.classify(cancelledPaid, List.of(), false, false).getClassification());

        Order dup = baseOrder(9L, "ORD-9", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("900.00"));
        assertEquals(LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE,
                classifier.classify(dup, List.of(), true, false).getClassification());

        Order mismatch = baseOrder(10L, "ORD-10", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("900.00"));
        Payment badAmt = new Payment();
        badAmt.setId(99L);
        badAmt.setStatus("COMPLETED");
        badAmt.setAmount(new BigDecimal("850.00"));
        assertEquals(LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE,
                classifier.classify(mismatch, List.of(badAmt), false, false).getClassification());

        Order insufficient = baseOrder(11L, "ORD-11", "NEW", null, null, new BigDecimal("300.00"));
        assertEquals(LegacyPaymentClassification.INSUFFICIENT_EVIDENCE,
                classifier.classify(insufficient, List.of(), false, false).getClassification());
    }

    @Test
    @DisplayName("Dry-run audit enforces tenant isolation, computes accurate counts, and performs zero writes")
    void runDryRunAudit_zeroWritesAndAccurateStats() {
        when(shopAccessValidator.validateOrderArchiveAccess(1L)).thenReturn(shop);
        when(paymentRepository.findRetailPaymentsByShopId(10L)).thenReturn(List.of());

        Order o1 = baseOrder(1L, "ORD-1", "NEW", "PENDING", "COD", new BigDecimal("500.00"));
        Order o2 = baseOrder(2L, "ORD-2", "CONFIRMED", "PAID", "ADVANCE_PAID", new BigDecimal("1500.00"));
        Order o3 = baseOrder(3L, "ORD-3", "CANCELLED", "PAID", "COD", new BigDecimal("700.00"));

        when(orderRepository.findByShopIdOrderByCreatedAtDesc(eq(10L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(o1, o2, o3), PageRequest.of(0, 50), 3));
        when(ledgerTransactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(anyLong(), eq(10L)))
                .thenReturn(List.of());

        LegacyPaymentAuditReport report = auditService.runDryRunAuditForOwner(1L, 0, 50);

        assertTrue(report.isDryRun());
        assertEquals(10L, report.getShopId());
        assertEquals(3L, report.getTotalRecordsExamined());
        assertEquals(2L, report.getManualReviewCount()); // ADVANCE_PAID + CANCELLED_WITH_FINANCIAL_ACTIVITY
        assertEquals(1L, report.getCancelledWithFinancialActivityCount());
        assertEquals(1L, report.getCountsByClassification().get(LegacyPaymentClassification.UNPAID));
        assertEquals(1L, report.getCountsByClassification().get(LegacyPaymentClassification.LEGACY_ADVANCE_AMBIGUOUS));
        assertEquals(1L, report.getCountsByClassification().get(LegacyPaymentClassification.CANCELLED_WITH_FINANCIAL_ACTIVITY));

        // Verify strictly read-only: zero saves or deletes
        verify(orderRepository, never()).save(any());
        verify(orderRepository, never()).delete(any());
        verify(paymentRepository, never()).save(any());
        verify(ledgerTransactionRepository, never()).save(any());
        verify(ledgerTransactionRepository, never()).saveAndFlush(any());
    }
}
