package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.subscription.Subscription;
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
class BackfillPreviewTest {

    @Mock private ShopAccessValidator shopAccessValidator;
    @Mock private OrderRepository orderRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderPaymentTransactionRepository ledgerTransactionRepository;

    private LegacyPaymentClassifier classifier;
    private BackfillEligibilityEvaluator evaluator;
    private LegacyPaymentAuditService auditService;
    private BackfillPreviewService previewService;
    private Shop shop;

    @BeforeEach
    void setUp() {
        classifier = new LegacyPaymentClassifier();
        evaluator = new BackfillEligibilityEvaluator();
        auditService = new LegacyPaymentAuditService(
                shopAccessValidator, orderRepository, paymentRepository, ledgerTransactionRepository, classifier);
        previewService = new BackfillPreviewService(
                shopAccessValidator, orderRepository, auditService, classifier, evaluator);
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

    private Payment completedGatewayPayment(Long id, String provOrderId, String provPayId, BigDecimal amount) {
        Payment p = new Payment();
        p.setId(id);
        p.setShop(shop);
        p.setProvider("RAZORPAY");
        p.setProviderOrderId(provOrderId);
        p.setProviderPaymentId(provPayId);
        p.setAmount(amount);
        p.setCurrency("INR");
        p.setStatus("COMPLETED");
        return p;
    }

    @Test
    @DisplayName("Verified gateway payment with direct linkage is ELIGIBLE_FOR_PREVIEW with deterministic mapping")
    void evaluate_verifiedGatewayEligibleAndDeterministic() {
        Order o = baseOrder(1L, "ORD-1", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));
        o.setTransactionId("pay_rzp_1");
        o.setRazorpayOrderId("order_rzp_1");
        Payment p = completedGatewayPayment(50L, "order_rzp_1", "pay_rzp_1", new BigDecimal("1000.00"));

        LegacyOrderAuditItem audit = classifier.classify(o, List.of(p), false, false);
        BackfillPreviewItem item1 = evaluator.evaluate(10L, o, audit, List.of(p), List.of());
        BackfillPreviewItem item2 = evaluator.evaluate(10L, o, audit, List.of(p), List.of());

        assertEquals(BackfillEligibilityOutcome.ELIGIBLE_FOR_PREVIEW, item1.getEligibilityOutcome());
        assertEquals("VERIFIED_DIRECT_GATEWAY", item1.getEligibilityReasonCode());
        assertEquals("VERIFIED_HISTORICAL", item1.getEvidenceStatus());
        assertFalse(item1.isRequiresManualReview());
        assertTrue(item1.isRequiresOwnerApproval());
        assertNotNull(item1.getProposedMapping());
        assertEquals("COLLECTION", item1.getProposedMapping().getProposedEntryType());
        assertEquals("ONLINE_GATEWAY", item1.getProposedMapping().getProposedPaymentMethod());
        assertEquals("LEGACY_VERIFIED_GATEWAY", item1.getProposedMapping().getProposedProvenance());
        assertEquals("SETTLED", item1.getProposedMapping().getProjectedFinancialStatus());
        assertEquals(new BigDecimal("1000.00"), item1.getProposedMapping().getProposedTransactionAmount());
        assertEquals(item1.getProposedMapping().getPreviewFingerprint(), item2.getProposedMapping().getPreviewFingerprint());
        assertTrue(item1.getProposedMapping().getPreviewFingerprint().startsWith("PRV-"));
    }

    @Test
    @DisplayName("Verified payment already in ledger returns ALREADY_IN_LEDGER with null proposedMapping")
    void evaluate_alreadyInLedger() {
        Order o = baseOrder(2L, "ORD-2", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));
        o.setTransactionId("pay_rzp_2");
        Payment p = completedGatewayPayment(51L, "order_rzp_2", "pay_rzp_2", new BigDecimal("1000.00"));

        OrderPaymentTransaction existingTx = new OrderPaymentTransaction();
        existingTx.setTransactionRef("TXN-EXISTING-1");
        existingTx.setOrder(o);

        LegacyOrderAuditItem audit = classifier.classify(o, List.of(p), false, true);
        BackfillPreviewItem item = evaluator.evaluate(10L, o, audit, List.of(p), List.of(existingTx));

        assertEquals(BackfillEligibilityOutcome.ALREADY_IN_LEDGER, item.getEligibilityOutcome());
        assertEquals("TXN-EXISTING-1", item.getExistingLedgerTransactionRef());
        assertNull(item.getProposedMapping());
        assertFalse(item.isRequiresOwnerApproval());
    }

    @Test
    @DisplayName("Amount mismatch, duplicate gateway ID, and conflicting payment evidence map to CONFLICTING_EVIDENCE")
    void evaluate_conflictsAndDuplicates() {
        Order amtMismatch = baseOrder(3L, "ORD-3", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));
        amtMismatch.setTransactionId("pay_rzp_3");
        Payment pBadAmt = completedGatewayPayment(52L, "order_rzp_3", "pay_rzp_3", new BigDecimal("950.00"));

        BackfillPreviewItem mismatchItem = evaluator.evaluate(10L, amtMismatch,
                classifier.classify(amtMismatch, List.of(pBadAmt), false, false), List.of(pBadAmt), List.of());
        assertEquals(BackfillEligibilityOutcome.CONFLICTING_EVIDENCE, mismatchItem.getEligibilityOutcome());
        assertNull(mismatchItem.getProposedMapping());

        Order dupOrder = baseOrder(4L, "ORD-4", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));
        dupOrder.setTransactionId("pay_dup");
        Payment pDup = completedGatewayPayment(53L, "order_dup", "pay_dup", new BigDecimal("1000.00"));
        BackfillPreviewItem dupItem = evaluator.evaluate(10L, dupOrder,
                classifier.classify(dupOrder, List.of(pDup), true, false), List.of(pDup), List.of());
        assertEquals(BackfillEligibilityOutcome.CONFLICTING_EVIDENCE, dupItem.getEligibilityOutcome());
        assertNull(dupItem.getProposedMapping());

        Order mixedRefund = baseOrder(5L, "ORD-5", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));
        mixedRefund.setTransactionId("pay_mix");
        Payment pComp = completedGatewayPayment(54L, "order_mix", "pay_mix", new BigDecimal("1000.00"));
        Payment pRef = completedGatewayPayment(55L, "order_mix", "pay_mix_r", new BigDecimal("1000.00"));
        pRef.setStatus("REFUNDED");
        BackfillPreviewItem mixedItem = evaluator.evaluate(10L, mixedRefund,
                classifier.classify(mixedRefund, List.of(pComp, pRef), false, false), List.of(pComp, pRef), List.of());
        assertEquals(BackfillEligibilityOutcome.CONFLICTING_EVIDENCE, mixedItem.getEligibilityOutcome());
    }

    @Test
    @DisplayName("COD with markers, manual, partial advance, cancelled, refund ambiguity, cross-shop & subscription all require review or are excluded")
    void evaluate_manualReviewAndExclusions() {
        Order cod = baseOrder(6L, "ORD-6", "DELIVERED", "PAID", "COD", new BigDecimal("500.00"));
        cod.setPaidAt(LocalDateTime.now());
        cod.setTransactionId("CASH_COLLECTED");
        cod.setPaymentNotes("Cash collected at door");
        BackfillPreviewItem codItem = evaluator.evaluate(10L, cod,
                classifier.classify(cod, List.of(), false, false), List.of(), List.of());
        assertEquals(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW, codItem.getEligibilityOutcome());
        assertEquals("COD_REQUIRES_VERIFICATION", codItem.getEligibilityReasonCode());
        assertNull(codItem.getProposedMapping());

        Order manual = baseOrder(7L, "ORD-7", "COMPLETED", "PAID", "MANUAL_UPI", new BigDecimal("400.00"));
        BackfillPreviewItem manualItem = evaluator.evaluate(10L, manual,
                classifier.classify(manual, List.of(), false, false), List.of(), List.of());
        assertEquals(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW, manualItem.getEligibilityOutcome());
        assertEquals("MANUAL_PAYMENT_UNVERIFIED", manualItem.getEligibilityReasonCode());

        Order adv = baseOrder(8L, "ORD-8", "CONFIRMED", "PAID", "ADVANCE_PAID", new BigDecimal("2000.00"));
        Payment pAdv = completedGatewayPayment(56L, "order_adv", "pay_adv", new BigDecimal("500.00"));
        BackfillPreviewItem advItem = evaluator.evaluate(10L, adv,
                classifier.classify(adv, List.of(pAdv), false, false), List.of(pAdv), List.of());
        assertEquals(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW, advItem.getEligibilityOutcome());
        assertEquals("ADVANCE_AMOUNT_AMBIGUOUS", advItem.getEligibilityReasonCode());

        Order cancelled = baseOrder(9L, "ORD-9", "CANCELLED", "PAID", "RAZORPAY", new BigDecimal("800.00"));
        BackfillPreviewItem cancelItem = evaluator.evaluate(10L, cancelled,
                classifier.classify(cancelled, List.of(), false, false), List.of(), List.of());
        assertEquals(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW, cancelItem.getEligibilityOutcome());
        assertEquals("CANCELLED_ORDER_HOLD", cancelItem.getEligibilityReasonCode());

        Order refundedStatusOnly = baseOrder(10L, "ORD-10", "CONFIRMED", "REFUNDED", "RAZORPAY", new BigDecimal("800.00"));
        BackfillPreviewItem refundItem = evaluator.evaluate(10L, refundedStatusOnly,
                classifier.classify(refundedStatusOnly, List.of(), false, false), List.of(), List.of());
        assertEquals(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW, refundItem.getEligibilityOutcome());
        assertEquals("PAID_STATUS_UNVERIFIED", refundItem.getEligibilityReasonCode());

        // Cross-shop and subscription payments are excluded defensively
        Shop otherShop = new Shop();
        otherShop.setId(99L);
        Payment crossShopPay = completedGatewayPayment(57L, "order_x", "pay_x", new BigDecimal("800.00"));
        crossShopPay.setShop(otherShop);
        Payment subPay = completedGatewayPayment(58L, "order_s", "pay_s", new BigDecimal("800.00"));
        subPay.setSubscription(new Subscription());
        Order onlinePaid = baseOrder(11L, "ORD-11", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("800.00"));
        BackfillPreviewItem excludedItem = evaluator.evaluate(10L, onlinePaid,
                classifier.classify(onlinePaid, List.of(crossShopPay, subPay), false, false),
                List.of(crossShopPay, subPay), List.of());
        assertEquals(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW, excludedItem.getEligibilityOutcome());
        assertNull(excludedItem.getMatchedPaymentId());
    }

    @Test
    @DisplayName("BackfillPreviewService enforces tenant isolation, pagination, accurate counts, and zero writes")
    void runPreview_tenantIsolationPaginationAndZeroWrites() {
        when(shopAccessValidator.validateOrderArchiveAccess(1L)).thenReturn(shop);
        Payment p1 = completedGatewayPayment(60L, "order_1", "pay_1", new BigDecimal("1000.00"));
        when(paymentRepository.findRetailPaymentsByShopId(10L)).thenReturn(List.of(p1));

        Order oEligible = baseOrder(1L, "ORD-1", "CONFIRMED", "PAID", "RAZORPAY", new BigDecimal("1000.00"));
        oEligible.setTransactionId("pay_1");
        Order oUnpaid = baseOrder(2L, "ORD-2", "NEW", "PENDING", "COD", new BigDecimal("300.00"));

        when(orderRepository.findByShopIdOrderByCreatedAtDesc(eq(10L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(oEligible, oUnpaid), PageRequest.of(0, 10), 2));
        when(ledgerTransactionRepository.findByOrderIdInAndShopIdOrderByEffectiveAtAscIdAsc(anyList(), eq(10L)))
                .thenReturn(List.of());

        BackfillPreviewReport report = previewService.runPreviewForOwner(1L, 0, 10);

        assertTrue(report.isDryRun());
        assertTrue(report.isReadOnly());
        assertEquals(10L, report.getShopId());
        assertEquals(2L, report.getTotalOrdersExamined());
        assertEquals(1L, report.getEligibleForPreviewCount());
        assertEquals(1L, report.getIneligibleCount());
        assertEquals(2, report.getItems().size());

        verify(orderRepository, never()).save(any());
        verify(paymentRepository, never()).save(any());
        verify(ledgerTransactionRepository, never()).save(any());
        verify(ledgerTransactionRepository, never()).saveAndFlush(any());
    }
}
