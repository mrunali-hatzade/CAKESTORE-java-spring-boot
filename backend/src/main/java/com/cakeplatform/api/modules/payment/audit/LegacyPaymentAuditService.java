package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.PaymentRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Strictly read-only dry-run audit service for legacy order payment records (Slice 2C-1).
 * Processes shop orders in bounded batches to prevent OOM and never mutates database state.
 */
@Service
@RequiredArgsConstructor
public class LegacyPaymentAuditService {

    static final int BATCH_SIZE = 200;

    private final ShopAccessValidator shopAccessValidator;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final OrderPaymentTransactionRepository ledgerTransactionRepository;
    private final LegacyPaymentClassifier classifier;

    public record ShopAuditIndex(
            Map<String, List<Payment>> byPayId,
            Map<String, List<Payment>> byOrderId,
            Map<String, List<Payment>> byOrderNote,
            Map<String, Integer> txIdCounts,
            Map<String, Integer> rzpOrderIdCounts,
            Map<Long, Integer> paymentMatchCounts) {}

    public ShopAuditIndex buildShopAuditIndex(Long shopId) {
        List<Payment> retailPayments = paymentRepository.findRetailPaymentsByShopId(shopId);
        Map<String, List<Payment>> byPayId = new HashMap<>();
        Map<String, List<Payment>> byOrderId = new HashMap<>();
        Map<String, List<Payment>> byOrderNote = new HashMap<>();

        for (Payment p : retailPayments) {
            if (p.getProviderPaymentId() != null && !p.getProviderPaymentId().isBlank()) {
                byPayId.computeIfAbsent(p.getProviderPaymentId().trim(), k -> new ArrayList<>()).add(p);
            }
            if (p.getProviderOrderId() != null && !p.getProviderOrderId().isBlank()) {
                byOrderId.computeIfAbsent(p.getProviderOrderId().trim(), k -> new ArrayList<>()).add(p);
            }
            if (p.getFailureReason() != null && p.getFailureReason().startsWith("ORDER:")) {
                String ordNum = p.getFailureReason().substring(6).trim();
                byOrderNote.computeIfAbsent(ordNum, k -> new ArrayList<>()).add(p);
            }
        }

        Map<String, Integer> txIdCounts = new HashMap<>();
        Map<String, Integer> rzpOrderIdCounts = new HashMap<>();
        Map<Long, Integer> paymentMatchCounts = new HashMap<>();
        int scanPage = 0;
        Page<Order> batch;
        do {
            batch = orderRepository.findByShopIdOrderByCreatedAtDesc(shopId, PageRequest.of(scanPage, BATCH_SIZE));
            for (Order o : batch.getContent()) {
                if (o.getTransactionId() != null && !o.getTransactionId().isBlank()
                        && !"CASH_COLLECTED".equalsIgnoreCase(o.getTransactionId())
                        && !"REFUND_ISSUED".equalsIgnoreCase(o.getTransactionId())) {
                    txIdCounts.merge(o.getTransactionId().trim(), 1, Integer::sum);
                }
                if (o.getRazorpayOrderId() != null && !o.getRazorpayOrderId().isBlank()) {
                    rzpOrderIdCounts.merge(o.getRazorpayOrderId().trim(), 1, Integer::sum);
                }
                for (Payment matched : matchPaymentsForOrder(o, byPayId, byOrderId, byOrderNote)) {
                    if (matched.getId() != null) {
                        paymentMatchCounts.merge(matched.getId(), 1, Integer::sum);
                    }
                }
            }
            scanPage++;
        } while (batch.hasNext());

        return new ShopAuditIndex(byPayId, byOrderId, byOrderNote, txIdCounts, rzpOrderIdCounts, paymentMatchCounts);
    }

    Map<Long, List<OrderPaymentTransaction>> loadLedgerTransactionsByOrder(Long shopId, List<Order> orders) {
        List<Long> orderIds = orders.stream()
                .map(Order::getId)
                .filter(Objects::nonNull)
                .toList();
        if (orderIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<OrderPaymentTransaction> txs = ledgerTransactionRepository
                .findByOrderIdInAndShopIdOrderByEffectiveAtAscIdAsc(orderIds, shopId);
        if (txs == null || txs.isEmpty()) {
            return Collections.emptyMap();
        }
        return txs.stream()
                .filter(tx -> tx.getOrder() != null && tx.getOrder().getId() != null)
                .collect(Collectors.groupingBy(tx -> tx.getOrder().getId()));
    }

    public boolean hasCollisionOrDuplicate(Order o, List<Payment> matched, ShopAuditIndex idx) {
        boolean dupTx = o.getTransactionId() != null
                && idx.txIdCounts().getOrDefault(o.getTransactionId().trim(), 0) > 1;
        boolean dupRzpOrderId = o.getRazorpayOrderId() != null
                && idx.rzpOrderIdCounts().getOrDefault(o.getRazorpayOrderId().trim(), 0) > 1;
        boolean collidingPayment = matched.stream()
                .anyMatch(p -> p.getId() != null && idx.paymentMatchCounts().getOrDefault(p.getId(), 0) > 1);
        return dupTx || dupRzpOrderId || collidingPayment;
    }

    public List<Payment> matchPaymentsForOrder(Order o, ShopAuditIndex idx) {
        return matchPaymentsForOrder(o, idx.byPayId(), idx.byOrderId(), idx.byOrderNote());
    }

    @Transactional(readOnly = true)
    public LegacyPaymentAuditReport runDryRunAuditForOwner(Long ownerId, int page, int size) {
        Shop shop = shopAccessValidator.validateOrderArchiveAccess(ownerId);
        return runDryRunAuditForShop(shop.getId(), page, size);
    }

    @Transactional(readOnly = true)
    public LegacyPaymentAuditReport runDryRunAuditForShop(Long shopId, int page, int size) {
        int boundedPage = Math.max(page, 0);
        int boundedSize = Math.min(Math.max(size, 1), 100);

        List<Payment> retailPayments = paymentRepository.findRetailPaymentsByShopId(shopId);
        Map<String, List<Payment>> paymentsByProviderPaymentId = new HashMap<>();
        Map<String, List<Payment>> paymentsByProviderOrderId = new HashMap<>();
        Map<String, List<Payment>> paymentsByOrderNote = new HashMap<>();

        for (Payment p : retailPayments) {
            if (p.getProviderPaymentId() != null && !p.getProviderPaymentId().isBlank()) {
                paymentsByProviderPaymentId.computeIfAbsent(p.getProviderPaymentId().trim(), k -> new ArrayList<>()).add(p);
            }
            if (p.getProviderOrderId() != null && !p.getProviderOrderId().isBlank()) {
                paymentsByProviderOrderId.computeIfAbsent(p.getProviderOrderId().trim(), k -> new ArrayList<>()).add(p);
            }
            if (p.getFailureReason() != null && p.getFailureReason().startsWith("ORDER:")) {
                String ordNum = p.getFailureReason().substring(6).trim();
                paymentsByOrderNote.computeIfAbsent(ordNum, k -> new ArrayList<>()).add(p);
            }
        }

        // First bounded scan: detect duplicate transactionIds, razorpayOrderIds, and colliding Payment matches across orders
        Map<String, Integer> txIdCounts = new HashMap<>();
        Map<String, Integer> rzpOrderIdCounts = new HashMap<>();
        Map<Long, Integer> paymentMatchCounts = new HashMap<>();
        int scanPage = 0;
        Page<Order> batch;
        do {
            batch = orderRepository.findByShopIdOrderByCreatedAtDesc(shopId, PageRequest.of(scanPage, BATCH_SIZE));
            for (Order o : batch.getContent()) {
                if (o.getTransactionId() != null && !o.getTransactionId().isBlank()
                        && !"CASH_COLLECTED".equalsIgnoreCase(o.getTransactionId())
                        && !"REFUND_ISSUED".equalsIgnoreCase(o.getTransactionId())) {
                    txIdCounts.merge(o.getTransactionId().trim(), 1, Integer::sum);
                }
                if (o.getRazorpayOrderId() != null && !o.getRazorpayOrderId().isBlank()) {
                    rzpOrderIdCounts.merge(o.getRazorpayOrderId().trim(), 1, Integer::sum);
                }
                for (Payment matched : matchPaymentsForOrder(o, paymentsByProviderPaymentId, paymentsByProviderOrderId, paymentsByOrderNote)) {
                    if (matched.getId() != null) {
                        paymentMatchCounts.merge(matched.getId(), 1, Integer::sum);
                    }
                }
            }
            scanPage++;
        } while (batch.hasNext());

        Map<LegacyPaymentClassification, Long> counts = new EnumMap<>(LegacyPaymentClassification.class);
        for (LegacyPaymentClassification c : LegacyPaymentClassification.values()) {
            counts.put(c, 0L);
        }

        long totalExamined = 0;
        long manualReviewCount = 0;
        long duplicateOrConflictingCount = 0;
        long cancelledWithFinancialCount = 0;
        long insufficientEvidenceCount = 0;
        long alreadyInLedgerCount = 0;

        scanPage = 0;
        do {
            batch = orderRepository.findByShopIdOrderByCreatedAtDesc(shopId, PageRequest.of(scanPage, BATCH_SIZE));
            for (Order o : batch.getContent()) {
                LegacyOrderAuditItem item = classifyOrder(
                        o, shopId, paymentsByProviderPaymentId, paymentsByProviderOrderId, paymentsByOrderNote,
                        txIdCounts, rzpOrderIdCounts, paymentMatchCounts);
                totalExamined++;
                counts.merge(item.getClassification(), 1L, Long::sum);
                if (item.isRequiresManualReview()) manualReviewCount++;
                if (item.getClassification() == LegacyPaymentClassification.DUPLICATE_OR_CONFLICTING_EVIDENCE) duplicateOrConflictingCount++;
                if (item.getClassification() == LegacyPaymentClassification.CANCELLED_WITH_FINANCIAL_ACTIVITY) cancelledWithFinancialCount++;
                if (item.getClassification() == LegacyPaymentClassification.INSUFFICIENT_EVIDENCE) insufficientEvidenceCount++;
                if (item.isAlreadyInLedger()) alreadyInLedgerCount++;
            }
            scanPage++;
        } while (batch.hasNext());

        Map<LegacyPaymentClassification, BigDecimal> percentages = new EnumMap<>(LegacyPaymentClassification.class);
        for (LegacyPaymentClassification c : LegacyPaymentClassification.values()) {
            long cnt = counts.getOrDefault(c, 0L);
            BigDecimal pct = totalExamined > 0
                    ? BigDecimal.valueOf(cnt * 100.0).divide(BigDecimal.valueOf(totalExamined), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            percentages.put(c, pct);
        }

        // Fetch strictly the requested page of items for response payload
        Page<Order> requestedPage = orderRepository.findByShopIdOrderByCreatedAtDesc(
                shopId, PageRequest.of(boundedPage, boundedSize));
        List<LegacyOrderAuditItem> pageItems = requestedPage.getContent().stream()
                .map(o -> classifyOrder(o, shopId, paymentsByProviderPaymentId, paymentsByProviderOrderId,
                        paymentsByOrderNote, txIdCounts, rzpOrderIdCounts, paymentMatchCounts))
                .toList();

        return LegacyPaymentAuditReport.builder()
                .shopId(shopId)
                .generatedAt(Instant.now())
                .dryRun(true)
                .notice("DRY-RUN ONLY: Read-only audit report. No financial records or order statuses were modified.")
                .totalRecordsExamined(totalExamined)
                .manualReviewCount(manualReviewCount)
                .duplicateOrConflictingCount(duplicateOrConflictingCount)
                .cancelledWithFinancialActivityCount(cancelledWithFinancialCount)
                .insufficientEvidenceCount(insufficientEvidenceCount)
                .alreadyInLedgerCount(alreadyInLedgerCount)
                .countsByClassification(counts)
                .percentagesByClassification(percentages)
                .page(requestedPage.getNumber())
                .size(requestedPage.getSize())
                .totalElements(requestedPage.getTotalElements())
                .totalPages(requestedPage.getTotalPages())
                .items(pageItems)
                .build();
    }

    private List<Payment> matchPaymentsForOrder(
            Order o,
            Map<String, List<Payment>> byPayId,
            Map<String, List<Payment>> byOrderId,
            Map<String, List<Payment>> byOrderNote) {
        Map<Long, Payment> matchedById = new LinkedHashMap<>();
        if (o.getTransactionId() != null && !o.getTransactionId().isBlank()) {
            String tx = o.getTransactionId().trim();
            for (Payment p : byPayId.getOrDefault(tx, Collections.emptyList())) matchedById.put(p.getId(), p);
            for (Payment p : byOrderId.getOrDefault(tx, Collections.emptyList())) matchedById.put(p.getId(), p);
        }
        if (o.getRazorpayOrderId() != null && !o.getRazorpayOrderId().isBlank()) {
            for (Payment p : byOrderId.getOrDefault(o.getRazorpayOrderId().trim(), Collections.emptyList())) {
                matchedById.put(p.getId(), p);
            }
        }
        if (o.getOrderNumber() != null && !o.getOrderNumber().isBlank()) {
            for (Payment p : byOrderNote.getOrDefault(o.getOrderNumber().trim(), Collections.emptyList())) {
                matchedById.put(p.getId(), p);
            }
        }
        List<Payment> sorted = new ArrayList<>(matchedById.values());
        sorted.sort(Comparator.comparing(Payment::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        return sorted;
    }

    private LegacyOrderAuditItem classifyOrder(
            Order o,
            Long shopId,
            Map<String, List<Payment>> byPayId,
            Map<String, List<Payment>> byOrderId,
            Map<String, List<Payment>> byOrderNote,
            Map<String, Integer> txIdCounts,
            Map<String, Integer> rzpOrderIdCounts,
            Map<Long, Integer> paymentMatchCounts) {

        List<Payment> matched = matchPaymentsForOrder(o, byPayId, byOrderId, byOrderNote);

        boolean dupTx = o.getTransactionId() != null
                && txIdCounts.getOrDefault(o.getTransactionId().trim(), 0) > 1;
        boolean dupRzpOrderId = o.getRazorpayOrderId() != null
                && rzpOrderIdCounts.getOrDefault(o.getRazorpayOrderId().trim(), 0) > 1;
        boolean collidingPayment = matched.stream()
                .anyMatch(p -> p.getId() != null && paymentMatchCounts.getOrDefault(p.getId(), 0) > 1);

        boolean alreadyInLedger = o.getId() != null &&
                !ledgerTransactionRepository.findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(o.getId(), shopId).isEmpty();

        return classifier.classify(o, matched, dupTx || dupRzpOrderId || collidingPayment, alreadyInLedger);
    }
}
