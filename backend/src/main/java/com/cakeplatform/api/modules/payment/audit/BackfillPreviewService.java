package com.cakeplatform.api.modules.payment.audit;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.Payment;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Strictly read-only Slice 2C-2 Backfill Eligibility & Preview Service.
 * Reuses Slice 2C-1 bounded matching/classification and never mutates database state.
 */
@Service
@RequiredArgsConstructor
public class BackfillPreviewService {

    private final ShopAccessValidator shopAccessValidator;
    private final OrderRepository orderRepository;
    private final LegacyPaymentAuditService auditService;
    private final LegacyPaymentClassifier classifier;
    private final BackfillEligibilityEvaluator evaluator;

    @Transactional(readOnly = true)
    public BackfillPreviewReport runPreviewForOwner(Long ownerId, int page, int size) {
        Shop shop = shopAccessValidator.validateOrderArchiveAccess(ownerId);
        return runPreviewForShop(shop.getId(), page, size);
    }

    @Transactional(readOnly = true)
    public BackfillPreviewReport runPreviewForShop(Long shopId, int page, int size) {
        int boundedPage = Math.max(page, 0);
        int boundedSize = Math.min(Math.max(size, 1), 100);

        LegacyPaymentAuditService.ShopAuditIndex idx = auditService.buildShopAuditIndex(shopId);

        Map<BackfillEligibilityOutcome, Long> counts = new EnumMap<>(BackfillEligibilityOutcome.class);
        for (BackfillEligibilityOutcome outcome : BackfillEligibilityOutcome.values()) {
            counts.put(outcome, 0L);
        }

        long totalExamined = 0;
        int scanPage = 0;
        Page<Order> batch;
        do {
            batch = orderRepository.findByShopIdOrderByCreatedAtDesc(
                    shopId, PageRequest.of(scanPage, LegacyPaymentAuditService.BATCH_SIZE));
            Map<Long, List<OrderPaymentTransaction>> ledgerByOrder =
                    auditService.loadLedgerTransactionsByOrder(shopId, batch.getContent());

            for (Order o : batch.getContent()) {
                BackfillPreviewItem item = evaluateOrder(o, shopId, idx, ledgerByOrder);
                totalExamined++;
                counts.merge(item.getEligibilityOutcome(), 1L, Long::sum);
            }
            scanPage++;
        } while (batch.hasNext());

        Page<Order> requestedPage = orderRepository.findByShopIdOrderByCreatedAtDesc(
                shopId, PageRequest.of(boundedPage, boundedSize));
        Map<Long, List<OrderPaymentTransaction>> pageLedgerByOrder =
                auditService.loadLedgerTransactionsByOrder(shopId, requestedPage.getContent());

        List<BackfillPreviewItem> pageItems = requestedPage.getContent().stream()
                .map(o -> evaluateOrder(o, shopId, idx, pageLedgerByOrder))
                .toList();

        return BackfillPreviewReport.builder()
                .shopId(shopId)
                .generatedAt(Instant.now())
                .dryRun(true)
                .readOnly(true)
                .notice("DRY-RUN PREVIEW ONLY: Read-only backfill eligibility evaluation. No ledger transactions or order records were created or modified.")
                .invalidationConditions("Preview is invalidated if any order total/status/payment fields, retail payments rows, order_payment_transactions, or order_price_adjustments change after generation.")
                .totalOrdersExamined(totalExamined)
                .eligibleForPreviewCount(counts.get(BackfillEligibilityOutcome.ELIGIBLE_FOR_PREVIEW))
                .alreadyInLedgerCount(counts.get(BackfillEligibilityOutcome.ALREADY_IN_LEDGER))
                .requiresManualReviewCount(counts.get(BackfillEligibilityOutcome.REQUIRES_MANUAL_REVIEW))
                .ineligibleCount(counts.get(BackfillEligibilityOutcome.INELIGIBLE))
                .conflictingEvidenceCount(counts.get(BackfillEligibilityOutcome.CONFLICTING_EVIDENCE))
                .countsByOutcome(counts)
                .page(requestedPage.getNumber())
                .size(requestedPage.getSize())
                .totalElements(requestedPage.getTotalElements())
                .totalPages(requestedPage.getTotalPages())
                .items(pageItems)
                .build();
    }

    private BackfillPreviewItem evaluateOrder(
            Order o,
            Long shopId,
            LegacyPaymentAuditService.ShopAuditIndex idx,
            Map<Long, List<OrderPaymentTransaction>> ledgerByOrder) {
        List<Payment> matched = auditService.matchPaymentsForOrder(o, idx);
        boolean collisionOrDup = auditService.hasCollisionOrDuplicate(o, matched, idx);
        List<OrderPaymentTransaction> existingLedgerTxs = o.getId() != null
                ? ledgerByOrder.getOrDefault(o.getId(), Collections.emptyList())
                : Collections.emptyList();
        boolean alreadyInLedger = !existingLedgerTxs.isEmpty();

        LegacyOrderAuditItem auditItem = classifier.classify(o, matched, collisionOrDup, alreadyInLedger);
        return evaluator.evaluate(shopId, o, auditItem, matched, existingLedgerTxs);
    }
}
