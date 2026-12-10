package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class SalesLedgerService {

    private final SalesEntryRepository salesEntryRepository;
    private final SalesLedgerAdjustmentRepository adjustmentRepository;
    private final SalesSettlementAllocationRepository allocationRepository;
    private final OrderRepository orderRepository;
    private final OrderPaymentTransactionRepository paymentTransactionRepository;
    private final ShopRepository shopRepository;

    @Transactional
    public SalesEntry reconcileOrder(Long shopId, Long orderId, User actor) {
        Order order = orderRepository.findByIdAndShopId(orderId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found for shop: " + orderId));

        Optional<SalesEntry> existingOpt = salesEntryRepository.findByShopIdAndSourceOrderId(shopId, orderId);
        SalesEntry entry = existingOpt.orElseGet(() -> {
            SalesEntry created = new SalesEntry();
            created.setShop(order.getShop());
            created.setSourceOrder(order);
            created.setSourceChannel(resolveChannel(order));
            created.setSaleDate(order.getCreatedAt() != null
                    ? order.getCreatedAt().toInstant(ZoneOffset.UTC)
                    : java.time.Instant.now());
            created.setTaxAmount(null); // Safeguard 3: unknown historical tax remains NULL
            created.setCreatedByUser(actor);
            return created;
        });

        BigDecimal gross = nonNull(order.getSubtotal());
        BigDecimal discount = nonNull(order.getDiscountAmount());
        BigDecimal delivery = nonNull(order.getDeliveryCharge());

        entry.setGrossAmount(gross);
        entry.setDiscountAmount(discount);
        entry.setDeliveryCharge(delivery);

        if ("CANCELLED".equalsIgnoreCase(order.getOrderStatus())) {
            entry.setStatus("CANCELLED");
        } else if (!"VOIDED".equalsIgnoreCase(entry.getStatus())) {
            entry.setStatus("RECORDED");
        }

        entry = salesEntryRepository.saveAndFlush(entry);

        // Sync existing payment/refund transactions idempotently without duplicating events
        List<OrderPaymentTransaction> txs = paymentTransactionRepository
                .findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(orderId, shopId);

        BigDecimal collected = BigDecimal.ZERO;
        for (OrderPaymentTransaction tx : txs) {
            if ("COLLECTION".equalsIgnoreCase(tx.getEntryType())) {
                collected = collected.add(nonNull(tx.getAmount()));
            } else if ("REFUND".equalsIgnoreCase(tx.getEntryType())) {
                String txKey = "TXN_REFUND_" + tx.getId();
                if (adjustmentRepository.findByShopIdAndIdempotencyKey(shopId, txKey).isEmpty()) {
                    SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
                    adj.setShop(order.getShop());
                    adj.setSalesEntry(entry);
                    adj.setAdjustmentType("REFUND");
                    adj.setAmount(nonNull(tx.getAmount()));
                    adj.setSourceTransaction(tx);
                    adj.setReason("Reconciled from payment transaction " + tx.getTransactionRef());
                    adj.setIdempotencyKey(txKey);
                    adj.setRecordedByUser(actor);
                    adjustmentRepository.save(adj);
                }
            }
        }

        entry.setCollectedAmount(collected);
        recomputeProjections(entry);
        return salesEntryRepository.save(entry);
    }

    @Transactional
    public int reconcileShopOrders(Long shopId, User actor) {
        Shop shop = shopRepository.findById(shopId)
                .orElseThrow(() -> new IllegalArgumentException("Shop not found: " + shopId));
        List<Order> orders = orderRepository.findByShopIdOrderByCreatedAtDesc(shop.getId());
        for (Order order : orders) {
            reconcileOrder(shopId, order.getId(), actor);
        }
        return orders.size();
    }

    @Transactional
    public SalesLedgerAdjustment recordRefundAdjustment(
            Long shopId,
            Long salesEntryId,
            BigDecimal amount,
            OrderPaymentTransaction sourceTx,
            String reason,
            String idempotencyKey,
            User actor
    ) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Refund adjustment amount must be positive");
        }
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<SalesLedgerAdjustment> existing = adjustmentRepository.findByShopIdAndIdempotencyKey(shopId, idempotencyKey);
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("SalesEntry not found for shop: " + salesEntryId));

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(entry.getShop());
        adj.setSalesEntry(entry);
        adj.setAdjustmentType("REFUND");
        adj.setAmount(amount);
        adj.setSourceTransaction(sourceTx);
        adj.setReason(reason);
        adj.setIdempotencyKey(idempotencyKey);
        adj.setRecordedByUser(actor);
        adj = adjustmentRepository.save(adj);

        recomputeProjections(entry);
        salesEntryRepository.save(entry);
        return adj;
    }

    @Transactional
    public SalesLedgerAdjustment recordCorrectionAdjustment(
            Long shopId,
            Long salesEntryId,
            String adjustmentType,
            BigDecimal amount,
            String reason,
            String idempotencyKey,
            User actor
    ) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Adjustment amount must be non-negative");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Audit reason is required for adjustment");
        }
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<SalesLedgerAdjustment> existing = adjustmentRepository.findByShopIdAndIdempotencyKey(shopId, idempotencyKey);
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("SalesEntry not found for shop: " + salesEntryId));

        if ("VOID".equalsIgnoreCase(adjustmentType) || "CANCELLED".equalsIgnoreCase(adjustmentType)) {
            entry.setStatus("VOID".equalsIgnoreCase(adjustmentType) ? "VOIDED" : "CANCELLED");
        }

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(entry.getShop());
        adj.setSalesEntry(entry);
        adj.setAdjustmentType(adjustmentType.toUpperCase());
        adj.setAmount(amount);
        adj.setReason(reason);
        adj.setIdempotencyKey(idempotencyKey);
        adj.setRecordedByUser(actor);
        adj = adjustmentRepository.save(adj);

        recomputeProjections(entry);
        salesEntryRepository.save(entry);
        return adj;
    }

    @Transactional(readOnly = true)
    public Page<SalesEntry> listSalesEntries(Long shopId, Pageable pageable) {
        return salesEntryRepository.findByShopIdOrderBySaleDateDescIdDesc(shopId, pageable);
    }

    @Transactional(readOnly = true)
    public SalesEntry getSalesEntry(Long shopId, Long salesEntryId) {
        return salesEntryRepository.findByIdAndShopId(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("SalesEntry not found for shop: " + salesEntryId));
    }

    @Transactional(readOnly = true)
    public List<SalesLedgerAdjustment> getAdjustments(Long shopId, Long salesEntryId) {
        return adjustmentRepository.findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(salesEntryId, shopId);
    }

    public void recomputeProjections(SalesEntry entry) {
        List<SalesLedgerAdjustment> adjustments = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), entry.getShop().getId());

        BigDecimal totalRefunds = adjustments.stream()
                .filter(a -> "REFUND".equalsIgnoreCase(a.getAdjustmentType()))
                .map(SalesLedgerAdjustment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        entry.setRefundAmount(totalRefunds);

        if ("CANCELLED".equalsIgnoreCase(entry.getStatus()) || "VOIDED".equalsIgnoreCase(entry.getStatus())) {
            entry.setNetRevenue(BigDecimal.ZERO);
            entry.setExpectedSettlementAmount(BigDecimal.ZERO);
        } else {
            BigDecimal net = nonNull(entry.getGrossAmount())
                    .subtract(nonNull(entry.getDiscountAmount()))
                    .subtract(totalRefunds);
            entry.setNetRevenue(net.max(BigDecimal.ZERO));

            BigDecimal expected = nonNull(entry.getGrossAmount())
                    .subtract(nonNull(entry.getDiscountAmount()))
                    .subtract(nonNull(entry.getPlatformFeeAmount()))
                    .subtract(nonNull(entry.getGatewayFeeAmount()));
            entry.setExpectedSettlementAmount(expected.max(BigDecimal.ZERO));
        }

        BigDecimal actualSettled = allocationRepository.sumAllocatedBySalesEntryId(entry.getId());
        entry.setActualSettlementAmount(actualSettled != null ? actualSettled : BigDecimal.ZERO);
    }

    private String resolveChannel(Order order) {
        if ("COD".equalsIgnoreCase(order.getPaymentMethod())) {
            return "CAKESTORE_COD";
        }
        return "CAKESTORE_ONLINE";
    }

    private BigDecimal nonNull(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
