package com.cakeplatform.api.modules.salesledger;

import com.cakeplatform.api.exception.DuplicateResourceException;
import com.cakeplatform.api.modules.audit.ActivityLoggerService;
import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.product.Product;
import com.cakeplatform.api.modules.product.ProductAddon;
import com.cakeplatform.api.modules.product.ProductAddonRepository;
import com.cakeplatform.api.modules.product.ProductRepository;
import com.cakeplatform.api.modules.product.ProductVariant;
import com.cakeplatform.api.modules.product.ProductVariantRepository;
import com.cakeplatform.api.modules.salesledger.dto.ManualPosCommands.*;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.ShopRepository;
import com.cakeplatform.api.modules.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import java.time.Instant;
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
    private final SalesEntryItemRepository salesEntryItemRepository;
    private final SalesEntryCollectionRepository salesEntryCollectionRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;
    private final ProductAddonRepository productAddonRepository;
    private final ExternalOrderFulfillmentRepository fulfillmentRepository;
    private final ActivityLoggerService activityLoggerService;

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

        // Sync existing payment/refund/reversal transactions idempotently without duplicating events
        List<OrderPaymentTransaction> txs = paymentTransactionRepository
                .findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(orderId, shopId);

        java.util.Map<Long, OrderPaymentTransaction> collectionsById = new java.util.HashMap<>();
        BigDecimal collected = BigDecimal.ZERO;
        for (OrderPaymentTransaction tx : txs) {
            if ("COLLECTION".equalsIgnoreCase(tx.getEntryType())) {
                collectionsById.put(tx.getId(), tx);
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
                    adj.setRefundResponsibility("BAKERY_DIRECT");
                    adj.setIssuedBy("OWNER");
                    adj.setRefundPaymentMethod(mapToRefundPaymentMethod(tx.getPaymentMethod()));
                    adj.setRefundedAt(tx.getEffectiveAt() != null ? tx.getEffectiveAt() : Instant.now());
                    adj.setIdempotencyKey(txKey);
                    adj.setRecordedByUser(actor);
                    adjustmentRepository.save(adj);
                }
            } else if ("CORRECTION_REVERSAL".equalsIgnoreCase(tx.getEntryType())) {
                Long origId = tx.getOriginalCollectionId();
                if (origId == null || !collectionsById.containsKey(origId)) {
                    throw new IllegalStateException("Invalid or cross-order original collection linkage for reversal " + tx.getId());
                }
                collected = collected.subtract(nonNull(tx.getAmount()));
                if (collected.compareTo(BigDecimal.ZERO) < 0) {
                    throw new IllegalStateException("Cumulative correction reversals exceed collected amount for order " + orderId);
                }
                String txKey = "TXN_REVERSAL_" + tx.getId();
                if (adjustmentRepository.findByShopIdAndIdempotencyKey(shopId, txKey).isEmpty()) {
                    SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
                    adj.setShop(order.getShop());
                    adj.setSalesEntry(entry);
                    adj.setAdjustmentType("CORRECTION");
                    adj.setAmount(nonNull(tx.getAmount()));
                    adj.setSourceTransaction(tx);
                    adj.setReason("Reconciled correction reversal " + tx.getTransactionRef());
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
        adj.setRefundResponsibility("BAKERY_DIRECT");
        adj.setIssuedBy("OWNER");
        adj.setRefundPaymentMethod(mapToRefundPaymentMethod(sourceTx != null ? sourceTx.getPaymentMethod() : null));
        adj.setRefundedAt(sourceTx != null && sourceTx.getEffectiveAt() != null ? sourceTx.getEffectiveAt() : Instant.now());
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

    private boolean isProviderMethod(String paymentMethod) {
        if (paymentMethod == null) {
            return false;
        }
        String normalized = paymentMethod.trim().toUpperCase(java.util.Locale.ROOT);
        return "ONLINE_GATEWAY".equals(normalized)
                || "CARD_POS".equals(normalized)
                || "CARD".equals(normalized);
    }

    public boolean isBakeryDirectCollection(SalesEntryCollection col) {
        if (col == null || col.getCollectionSource() == null) {
            return false;
        }
        return "BAKERY_DIRECT".equalsIgnoreCase(col.getCollectionSource().trim());
    }

    public boolean isAggregatorCollection(SalesEntryCollection col) {
        if (col == null || col.getCollectionSource() == null) {
            return false;
        }
        String source = col.getCollectionSource().trim().toUpperCase(java.util.Locale.ROOT);
        return "ZOMATO".equals(source)
                || "SWIGGY".equals(source)
                || "AGGREGATOR".equals(source)
                || "OTHER_AGGREGATOR".equals(source)
                || "ONLINE_GATEWAY".equals(source);
    }

    public boolean isCardAcquirerCollection(SalesEntryCollection col) {
        return isBakeryDirectCollection(col) && isProviderMethod(col.getPaymentMethod());
    }

    public BigDecimal calculateBakeryDirectCollected(List<SalesEntryCollection> collections) {
        if (collections == null) return BigDecimal.ZERO;
        return collections.stream()
                .filter(this::isBakeryDirectCollection)
                .map(c -> nonNull(c.getAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal calculateAggregatorCollected(List<SalesEntryCollection> collections) {
        if (collections == null) return BigDecimal.ZERO;
        return collections.stream()
                .filter(this::isAggregatorCollection)
                .map(c -> nonNull(c.getAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal calculateCardAcquirerCollected(List<SalesEntryCollection> collections) {
        if (collections == null) return BigDecimal.ZERO;
        return collections.stream()
                .filter(this::isCardAcquirerCollection)
                .map(c -> nonNull(c.getAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public void recomputeProjections(SalesEntry entry) {
        List<SalesLedgerAdjustment> adjustments = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), entry.getShop().getId());

        BigDecimal totalRefunds = adjustments.stream()
                .filter(a -> "REFUND".equalsIgnoreCase(a.getAdjustmentType()))
                .map(SalesLedgerAdjustment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        entry.setRefundAmount(totalRefunds);

        boolean isVoidedOrCancelled = "CANCELLED".equalsIgnoreCase(entry.getStatus())
                || "VOIDED".equalsIgnoreCase(entry.getStatus());

        if (entry.getSourceOrder() != null) {
            entry.setBakeryDirectCollected(BigDecimal.ZERO);
            entry.setAggregatorCollected(BigDecimal.ZERO);
            entry.setCardAcquirerCollected(BigDecimal.ZERO);
            entry.setExpectedAggregatorSettlement(BigDecimal.ZERO);
            entry.setExpectedCardAcquirerSettlement(BigDecimal.ZERO);

            if (isVoidedOrCancelled) {
                entry.setNetRevenue(BigDecimal.ZERO);
                entry.setExpectedSettlementAmount(BigDecimal.ZERO);
            } else {
                BigDecimal net = nonNull(entry.getGrossAmount())
                        .subtract(nonNull(entry.getDiscountAmount()))
                        .subtract(totalRefunds);
                entry.setNetRevenue(net.max(BigDecimal.ZERO));

                BigDecimal providerNet = BigDecimal.ZERO;
                List<OrderPaymentTransaction> txs = paymentTransactionRepository
                        .findByOrderIdAndShopIdOrderByEffectiveAtAscIdAsc(
                                entry.getSourceOrder().getId(), entry.getShop().getId());
                java.util.Map<Long, OrderPaymentTransaction> collectionsById = new java.util.HashMap<>();
                for (OrderPaymentTransaction tx : txs) {
                    if ("COLLECTION".equalsIgnoreCase(tx.getEntryType())) {
                        collectionsById.put(tx.getId(), tx);
                        if (isProviderMethod(tx.getPaymentMethod())) {
                            providerNet = providerNet.add(nonNull(tx.getAmount()));
                        }
                    } else if ("REFUND".equalsIgnoreCase(tx.getEntryType())
                            || "CORRECTION_REVERSAL".equalsIgnoreCase(tx.getEntryType())) {
                        OrderPaymentTransaction orig = tx.getOriginalCollectionId() != null
                                ? collectionsById.get(tx.getOriginalCollectionId())
                                : null;
                        if (orig != null && isProviderMethod(orig.getPaymentMethod())) {
                            providerNet = providerNet.subtract(nonNull(tx.getAmount()));
                        }
                    }
                }

                BigDecimal expected = providerNet
                        .subtract(nonNull(entry.getPlatformFeeAmount()))
                        .subtract(nonNull(entry.getGatewayFeeAmount()));
                entry.setExpectedSettlementAmount(expected.max(BigDecimal.ZERO));
            }
        } else {
            List<SalesEntryCollection> posCollections = salesEntryCollectionRepository
                    .findBySalesEntryIdAndShopIdOrderByCollectedAtAscIdAsc(entry.getId(), entry.getShop().getId());

            BigDecimal bakeryDirect = calculateBakeryDirectCollected(posCollections);
            BigDecimal aggregator = calculateAggregatorCollected(posCollections);
            BigDecimal cardAcquirer = calculateCardAcquirerCollected(posCollections);

            entry.setBakeryDirectCollected(bakeryDirect);
            entry.setAggregatorCollected(aggregator);
            entry.setCardAcquirerCollected(cardAcquirer);

            if (isVoidedOrCancelled) {
                entry.setNetRevenue(BigDecimal.ZERO);
                entry.setExpectedAggregatorSettlement(BigDecimal.ZERO);
                entry.setExpectedCardAcquirerSettlement(BigDecimal.ZERO);
                entry.setExpectedSettlementAmount(BigDecimal.ZERO);
            } else {
                BigDecimal net = nonNull(entry.getGrossAmount())
                        .subtract(nonNull(entry.getDiscountAmount()))
                        .subtract(totalRefunds);
                entry.setNetRevenue(net.max(BigDecimal.ZERO));

                BigDecimal aggDeductions = sumSettlementAdjustments(adjustments, "SETTLEMENT_DEDUCTION", "AGGREGATOR");
                BigDecimal aggRecoveries = sumSettlementAdjustments(adjustments, "SETTLEMENT_RECOVERY", "AGGREGATOR");
                BigDecimal cardDeductions = sumSettlementAdjustments(adjustments, "SETTLEMENT_DEDUCTION", "CARD_ACQUIRER");
                BigDecimal cardRecoveries = sumSettlementAdjustments(adjustments, "SETTLEMENT_RECOVERY", "CARD_ACQUIRER");

                boolean explicitFees = "EXPLICIT".equalsIgnoreCase(entry.getFeeAttributionStatus());
                BigDecimal aggPlatformFee = explicitFees ? nonNull(entry.getAggregatorPlatformFeeAmount()) : BigDecimal.ZERO;
                BigDecimal aggGatewayFee = explicitFees ? nonNull(entry.getAggregatorGatewayFeeAmount()) : BigDecimal.ZERO;
                BigDecimal cardFee = explicitFees ? nonNull(entry.getCardAcquirerFeeAmount()) : BigDecimal.ZERO;

                boolean hasAggregatorBase = aggregator.compareTo(BigDecimal.ZERO) > 0
                        || aggDeductions.compareTo(BigDecimal.ZERO) > 0;
                boolean hasCardBase = cardAcquirer.compareTo(BigDecimal.ZERO) > 0
                        || cardDeductions.compareTo(BigDecimal.ZERO) > 0;

                BigDecimal expectedAgg = BigDecimal.ZERO;
                if (hasAggregatorBase) {
                    expectedAgg = aggregator
                            .subtract(aggDeductions)
                            .add(aggRecoveries)
                            .subtract(aggPlatformFee)
                            .subtract(aggGatewayFee)
                            .max(BigDecimal.ZERO);
                }

                BigDecimal expectedCard = BigDecimal.ZERO;
                if (hasCardBase) {
                    expectedCard = cardAcquirer
                            .subtract(cardDeductions)
                            .add(cardRecoveries)
                            .subtract(cardFee)
                            .max(BigDecimal.ZERO);
                }

                entry.setExpectedAggregatorSettlement(expectedAgg);
                entry.setExpectedCardAcquirerSettlement(expectedCard);
                entry.setExpectedSettlementAmount(expectedAgg.add(expectedCard));
            }
        }

        BigDecimal actualSettled = allocationRepository.sumAllocatedBySalesEntryId(entry.getId());
        entry.setActualSettlementAmount(actualSettled != null ? actualSettled : BigDecimal.ZERO);
    }

    private BigDecimal sumSettlementAdjustments(
            List<SalesLedgerAdjustment> adjustments,
            String adjustmentType,
            String settlementCategory
    ) {
        return adjustments.stream()
                .filter(a -> adjustmentType.equalsIgnoreCase(a.getAdjustmentType())
                        && settlementCategory.equalsIgnoreCase(a.getSettlementCategory()))
                .map(a -> nonNull(a.getAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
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

    // ==================== M2.2 Manual POS Service Operations ====================

    @Transactional
    public SalesEntry createManualPosSale(Long shopId, CreateManualPosSaleCommand cmd, User actor) {
        if (cmd.idempotencyKey() != null && !cmd.idempotencyKey().isBlank()) {
            Optional<SalesEntry> existing = salesEntryRepository.findByShopIdAndIdempotencyKey(shopId, cmd.idempotencyKey().trim());
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        Shop shop = shopRepository.findById(shopId)
                .orElseThrow(() -> new IllegalArgumentException("Shop not found: " + shopId));

        String channel = cmd.sourceChannel() != null ? cmd.sourceChannel().trim().toUpperCase() : "WALK_IN";
        if (!java.util.Set.of("WALK_IN", "WHATSAPP", "PHONE").contains(channel)) {
            throw new IllegalArgumentException("Unsupported manual POS channel: " + channel);
        }

        String mode = cmd.entryMode() != null ? cmd.entryMode().trim().toUpperCase() : "";
        if (!"QUICK_TOTAL".equals(mode) && !"ITEM_WISE".equals(mode)) {
            throw new IllegalArgumentException("entryMode must be QUICK_TOTAL or ITEM_WISE");
        }

        List<PosSaleItemCommand> items = cmd.items() != null ? cmd.items() : List.of();
        if ("QUICK_TOTAL".equals(mode) && !items.isEmpty()) {
            throw new IllegalArgumentException("QUICK_TOTAL sale must not contain item rows");
        }
        if ("ITEM_WISE".equals(mode) && items.isEmpty()) {
            throw new IllegalArgumentException("ITEM_WISE sale requires at least one item");
        }

        SalesEntry entry = new SalesEntry();
        entry.setShop(shop);
        entry.setSourceChannel(channel);
        entry.setEntryMode(mode);
        entry.setCustomerName(cmd.customerName() != null && !cmd.customerName().isBlank() ? cmd.customerName().trim() : null);
        entry.setCustomerPhone(cmd.customerPhone() != null && !cmd.customerPhone().isBlank() ? cmd.customerPhone().trim() : null);
        entry.setIdempotencyKey(cmd.idempotencyKey() != null && !cmd.idempotencyKey().isBlank() ? cmd.idempotencyKey().trim() : null);
        if (cmd.taxAmount() != null && cmd.taxAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Tax amount must not be negative");
        }
        entry.setTaxAmount(cmd.taxAmount()); // Remains NULL if unknown
        entry.setStatus("RECORDED");
        entry.setExpectedSettlementAmount(BigDecimal.ZERO);
        entry.setActualSettlementAmount(BigDecimal.ZERO);
        entry.setCreatedByUser(actor);

        BigDecimal gross;
        BigDecimal discount = nonNull(cmd.discountAmount());
        if (discount.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Discount amount must not be negative");
        }

        if ("QUICK_TOTAL".equals(mode)) {
            gross = nonNull(cmd.grossAmount());
            if (gross.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("Gross amount must be greater than zero");
            }
            if (discount.compareTo(gross) > 0) {
                throw new IllegalArgumentException("Discount cannot exceed gross amount");
            }
            entry.setGrossAmount(gross);
            entry.setDiscountAmount(discount);
            entry.setNetRevenue(gross.subtract(discount));
            entry = salesEntryRepository.saveAndFlush(entry);
        } else {
            entry.setGrossAmount(BigDecimal.ZERO);
            entry.setDiscountAmount(BigDecimal.ZERO);
            entry.setNetRevenue(BigDecimal.ZERO);
            entry = salesEntryRepository.saveAndFlush(entry);

            BigDecimal totalGross = BigDecimal.ZERO;
            BigDecimal totalItemDiscount = BigDecimal.ZERO;

            for (PosSaleItemCommand itemCmd : items) {
                if (itemCmd.quantity() <= 0) {
                    throw new IllegalArgumentException("Item quantity must be greater than zero");
                }
                BigDecimal itemDiscount = nonNull(itemCmd.discountAmount());
                if (itemDiscount.compareTo(BigDecimal.ZERO) < 0) {
                    throw new IllegalArgumentException("Item discount must not be negative");
                }

                Product product = productRepository.findById(itemCmd.productId())
                        .orElseThrow(() -> new IllegalArgumentException("Product not found: " + itemCmd.productId()));
                if (!product.getShop().getId().equals(shopId)) {
                    throw new IllegalArgumentException("Product does not belong to shop: " + itemCmd.productId());
                }

                BigDecimal baseUnitPrice = nonNull(product.getPrice());
                String variantName = null;
                if (itemCmd.variantId() != null) {
                    ProductVariant variant = productVariantRepository.findById(itemCmd.variantId())
                            .orElseThrow(() -> new IllegalArgumentException("Variant not found: " + itemCmd.variantId()));
                    if (!variant.getProduct().getId().equals(product.getId())) {
                        throw new IllegalArgumentException("Variant does not belong to product: " + itemCmd.variantId());
                    }
                    baseUnitPrice = nonNull(variant.getPrice());
                    variantName = variant.getName();
                }

                BigDecimal addonsUnitTotal = BigDecimal.ZERO;
                StringBuilder addonsJson = new StringBuilder("[");
                if (itemCmd.addonIds() != null && !itemCmd.addonIds().isEmpty()) {
                    for (int i = 0; i < itemCmd.addonIds().size(); i++) {
                        Long addonId = itemCmd.addonIds().get(i);
                        ProductAddon addon = productAddonRepository.findById(addonId)
                                .orElseThrow(() -> new IllegalArgumentException("Add-on not found: " + addonId));
                        if (!addon.getProduct().getId().equals(product.getId())) {
                            throw new IllegalArgumentException("Add-on does not belong to product: " + addonId);
                        }
                        BigDecimal addonPrice = nonNull(addon.getPrice());
                        addonsUnitTotal = addonsUnitTotal.add(addonPrice);
                        if (i > 0) addonsJson.append(",");
                        addonsJson.append("{\"name\":\"").append(addon.getName().replace("\"", "\\\""))
                                .append("\",\"price\":").append(addonPrice).append("}");
                    }
                }
                addonsJson.append("]");

                BigDecimal unitPrice = baseUnitPrice.add(addonsUnitTotal);
                BigDecimal lineGross = unitPrice.multiply(BigDecimal.valueOf(itemCmd.quantity()));
                if (itemDiscount.compareTo(lineGross) > 0) {
                    throw new IllegalArgumentException("Item discount cannot exceed line gross");
                }
                BigDecimal lineTotal = lineGross.subtract(itemDiscount);

                SalesEntryItem snapshot = new SalesEntryItem();
                snapshot.setSalesEntry(entry);
                snapshot.setShop(shop);
                snapshot.setProductId(product.getId());
                snapshot.setVariantId(itemCmd.variantId());
                snapshot.setProductNameSnapshot(product.getName());
                snapshot.setVariantNameSnapshot(variantName);
                snapshot.setAddonsSnapshot(addonsJson.toString());
                snapshot.setQuantity(itemCmd.quantity());
                snapshot.setUnitPrice(unitPrice);
                snapshot.setDiscountAmount(itemDiscount);
                snapshot.setLineTotal(lineTotal);
                salesEntryItemRepository.save(snapshot);

                totalGross = totalGross.add(lineGross);
                totalItemDiscount = totalItemDiscount.add(itemDiscount);
            }

            BigDecimal combinedDiscount = totalItemDiscount.add(discount);
            if (combinedDiscount.compareTo(totalGross) > 0) {
                throw new IllegalArgumentException("Total discount cannot exceed gross amount");
            }
            entry.setGrossAmount(totalGross);
            entry.setDiscountAmount(combinedDiscount);
            entry.setNetRevenue(totalGross.subtract(combinedDiscount));
            entry = salesEntryRepository.saveAndFlush(entry);
        }

        if (cmd.collections() != null) {
            for (RecordCollectionCommand colCmd : cmd.collections()) {
                recordManualCollectionInternal(entry, colCmd, actor);
            }
        }

        recomputeProjections(entry);
        return salesEntryRepository.save(entry);
    }

    @Transactional
    public SalesEntryCollection recordManualCollection(Long shopId, Long salesEntryId, RecordCollectionCommand cmd, User actor) {
        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Sales entry not found for shop: " + salesEntryId));
        SalesEntryCollection saved = recordManualCollectionInternal(entry, cmd, actor);
        salesEntryRepository.save(entry);
        return saved;
    }

    private SalesEntryCollection recordManualCollectionInternal(SalesEntry entry, RecordCollectionCommand cmd, User actor) {
        if (entry.getSourceOrder() != null) {
            throw new IllegalStateException("Manual collections are only supported for manual POS sales");
        }
        if ("VOIDED".equalsIgnoreCase(entry.getStatus()) || "CANCELLED".equalsIgnoreCase(entry.getStatus())) {
            throw new IllegalStateException("Cannot record collection for a voided or cancelled sale");
        }
        if (cmd.idempotencyKey() != null && !cmd.idempotencyKey().isBlank()) {
            Optional<SalesEntryCollection> existing = salesEntryCollectionRepository
                    .findByShopIdAndIdempotencyKey(entry.getShop().getId(), cmd.idempotencyKey().trim());
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        String method = cmd.paymentMethod() != null ? cmd.paymentMethod().trim().toUpperCase() : "";
        if (!java.util.Set.of("CASH", "UPI", "CARD", "OTHER").contains(method)) {
            throw new IllegalArgumentException("Unsupported payment method: " + method);
        }

        BigDecimal amount = nonNull(cmd.amount());
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Collection amount must be greater than zero");
        }

        BigDecimal currentCollected = nonNull(entry.getCollectedAmount());
        BigDecimal maxCollectable = nonNull(entry.getNetRevenue());
        if (currentCollected.add(amount).compareTo(maxCollectable) > 0) {
            throw new IllegalArgumentException("Collection amount exceeds remaining sale balance");
        }

        SalesEntryCollection col = new SalesEntryCollection();
        col.setShop(entry.getShop());
        col.setSalesEntry(entry);
        col.setPaymentMethod(method);
        col.setCollectionSource("BAKERY_DIRECT");
        col.setAmount(amount);
        col.setPaymentReference(cmd.paymentReference());
        col.setIdempotencyKey(cmd.idempotencyKey() != null && !cmd.idempotencyKey().isBlank() ? cmd.idempotencyKey().trim() : null);
        col.setRecordedByUser(actor);
        col = salesEntryCollectionRepository.saveAndFlush(col);

        entry.setCollectedAmount(currentCollected.add(amount));
        recomputeProjections(entry);
        return col;
    }

    private boolean isIdempotentRetryForEntry(Long shopId, Long salesEntryId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return false;
        }
        var existing = adjustmentRepository.findByShopIdAndIdempotencyKey(shopId, idempotencyKey.trim());
        if (existing.isEmpty()) {
            return false;
        }
        if (!existing.get().getSalesEntry().getId().equals(salesEntryId)) {
            throw new IllegalArgumentException("Idempotency key already used for a different sales entry");
        }
        return true;
    }

    @Transactional
    public SalesEntry voidManualPosSale(Long shopId, Long salesEntryId, String reason, String idempotencyKey, User actor) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Void reason is required");
        }
        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Sales entry not found for shop: " + salesEntryId));
        if (entry.getSourceOrder() != null) {
            throw new IllegalStateException("Cannot void an order-linked sales entry via manual POS");
        }
        if (isIdempotentRetryForEntry(shopId, salesEntryId, idempotencyKey)) {
            return entry;
        }
        if ("VOIDED".equalsIgnoreCase(entry.getStatus()) || "CANCELLED".equalsIgnoreCase(entry.getStatus())) {
            throw new IllegalStateException("Sale is already voided or cancelled");
        }

        BigDecimal actualSettled = nonNull(entry.getActualSettlementAmount());
        BigDecimal allocatedSum = nonNull(allocationRepository.sumAllocatedBySalesEntryId(entry.getId()));
        if (actualSettled.compareTo(BigDecimal.ZERO) > 0 || allocatedSum.compareTo(BigDecimal.ZERO) > 0) {
            throw new DuplicateResourceException(
                    "Cannot void sales entry with existing settlement allocations: " + actualSettled.max(allocatedSum));
        }

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(entry.getShop());
        adj.setSalesEntry(entry);
        adj.setAdjustmentType("VOID");
        adj.setAmount(nonNull(entry.getCollectedAmount()));
        String suffix = nonNull(entry.getCollectedAmount()).compareTo(BigDecimal.ZERO) > 0
                ? " [Collected amount requires refund]"
                : "";
        adj.setReason(reason.trim() + suffix);
        adj.setIdempotencyKey(idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : null);
        adj.setRecordedByUser(actor);
        adjustmentRepository.save(adj);

        entry.setStatus("VOIDED");
        entry.setNetRevenue(BigDecimal.ZERO);
        entry.setExpectedAggregatorSettlement(BigDecimal.ZERO);
        entry.setExpectedCardAcquirerSettlement(BigDecimal.ZERO);
        entry.setExpectedSettlementAmount(BigDecimal.ZERO);

        fulfillmentRepository.findBySalesEntryIdAndShopIdWithLock(entry.getId(), shopId)
                .ifPresent(f -> {
                    if (f.getPrepStatus() != ExternalPrepStatus.CANCELLED) {
                        f.setPrepStatus(ExternalPrepStatus.CANCELLED);
                        f.setCancelledAt(Instant.now());
                        f.setUpdatedByUser(actor);
                        fulfillmentRepository.save(f);
                    }
                });

        return salesEntryRepository.save(entry);
    }

    @Transactional
    public SalesEntry recordManualRefund(Long shopId, Long salesEntryId, BigDecimal amount, String reason, String idempotencyKey, User actor) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Refund reason is required");
        }
        BigDecimal refundAmt = nonNull(amount);
        if (refundAmt.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Refund amount must be greater than zero");
        }
        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Sales entry not found for shop: " + salesEntryId));
        if (entry.getSourceOrder() != null) {
            throw new IllegalStateException("Cannot record manual POS refund on an order-linked sales entry");
        }
        if (isIdempotentRetryForEntry(shopId, salesEntryId, idempotencyKey)) {
            return entry;
        }
        if ("VOIDED".equalsIgnoreCase(entry.getStatus()) || "CANCELLED".equalsIgnoreCase(entry.getStatus())) {
            throw new IllegalStateException("Cannot refund a voided or cancelled sales entry");
        }

        BigDecimal alreadyRefunded = nonNull(entry.getRefundAmount());
        BigDecimal collected = nonNull(entry.getCollectedAmount());
        if (alreadyRefunded.add(refundAmt).compareTo(collected) > 0) {
            throw new IllegalArgumentException("Refund amount exceeds collected amount");
        }

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(entry.getShop());
        adj.setSalesEntry(entry);
        adj.setAdjustmentType("REFUND");
        adj.setAmount(refundAmt);
        adj.setReason(reason.trim());
        adj.setRefundResponsibility("BAKERY_DIRECT");
        adj.setIssuedBy("OWNER");
        adj.setRefundPaymentMethod("OTHER");
        adj.setRefundedAt(Instant.now());
        adj.setIdempotencyKey(idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : null);
        adj.setRecordedByUser(actor);
        adjustmentRepository.save(adj);

        entry.setRefundAmount(alreadyRefunded.add(refundAmt));
        BigDecimal net = nonNull(entry.getGrossAmount())
                .subtract(nonNull(entry.getDiscountAmount()))
                .subtract(entry.getRefundAmount());
        entry.setNetRevenue(net.max(BigDecimal.ZERO));
        return salesEntryRepository.save(entry);
    }

    @Transactional
    public SalesEntry correctManualPosSale(Long shopId, Long salesEntryId, BigDecimal amountDelta, String reason, String idempotencyKey, User actor) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Correction reason is required");
        }
        BigDecimal delta = nonNull(amountDelta);
        if (delta.compareTo(BigDecimal.ZERO) == 0) {
            throw new IllegalArgumentException("Correction delta must be non-zero");
        }

        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Sales entry not found for shop: " + salesEntryId));
        if (entry.getSourceOrder() != null) {
            throw new IllegalStateException("Cannot correct an order-linked sales entry via manual POS");
        }
        if (isIdempotentRetryForEntry(shopId, salesEntryId, idempotencyKey)) {
            return entry;
        }
        if ("VOIDED".equalsIgnoreCase(entry.getStatus()) || "CANCELLED".equalsIgnoreCase(entry.getStatus())) {
            throw new IllegalStateException("Cannot correct a voided or cancelled sales entry");
        }

        BigDecimal newGross = nonNull(entry.getGrossAmount()).add(delta);
        BigDecimal newNet = newGross.subtract(nonNull(entry.getDiscountAmount())).subtract(nonNull(entry.getRefundAmount()));
        if (newGross.compareTo(BigDecimal.ZERO) < 0 || newNet.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Correction would result in negative gross or net revenue");
        }
        if (newGross.compareTo(nonNull(entry.getCollectedAmount())) < 0) {
            throw new IllegalArgumentException("Correction cannot reduce gross amount below collected amount");
        }

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(entry.getShop());
        adj.setSalesEntry(entry);
        adj.setAdjustmentType("CORRECTION");
        adj.setAmount(delta.abs());
        String directionPrefix = delta.signum() >= 0 ? "[+" : "[-";
        adj.setReason(directionPrefix + delta.abs() + "] " + reason.trim());
        adj.setIdempotencyKey(idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : null);
        adj.setRecordedByUser(actor);
        adjustmentRepository.save(adj);

        entry.setGrossAmount(newGross);
        entry.setNetRevenue(newNet);
        return salesEntryRepository.save(entry);
    }

    @Transactional
    public SalesEntry recordSettlementDeduction(
            Long shopId,
            Long salesEntryId,
            BigDecimal amount,
            String rawSettlementCategory,
            String rawSettlementProvider,
            String reason,
            String idempotencyKey,
            User actor
    ) {
        return recordSettlementAdjustment(
                shopId, salesEntryId, "SETTLEMENT_DEDUCTION",
                amount, rawSettlementCategory, rawSettlementProvider, reason, idempotencyKey, actor
        );
    }

    @Transactional
    public SalesEntry recordSettlementRecovery(
            Long shopId,
            Long salesEntryId,
            BigDecimal amount,
            String rawSettlementCategory,
            String rawSettlementProvider,
            String reason,
            String idempotencyKey,
            User actor
    ) {
        return recordSettlementAdjustment(
                shopId, salesEntryId, "SETTLEMENT_RECOVERY",
                amount, rawSettlementCategory, rawSettlementProvider, reason, idempotencyKey, actor
        );
    }

    private SalesEntry recordSettlementAdjustment(
            Long shopId,
            Long salesEntryId,
            String adjustmentType,
            BigDecimal amount,
            String rawSettlementCategory,
            String rawSettlementProvider,
            String reason,
            String idempotencyKey,
            User actor
    ) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Adjustment reason is required");
        }
        if (amount == null || amount.scale() > 2 || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Adjustment amount must be positive with at most 2 decimal places");
        }

        String category = rawSettlementCategory != null
                ? rawSettlementCategory.trim().toUpperCase(java.util.Locale.ROOT)
                : "AGGREGATOR";
        if (!"AGGREGATOR".equals(category) && !"CARD_ACQUIRER".equals(category)) {
            throw new IllegalArgumentException("Unsupported settlementCategory: " + category);
        }

        String provider = rawSettlementProvider != null ? rawSettlementProvider.trim().toUpperCase(java.util.Locale.ROOT) : "";
        if (provider.isEmpty() || provider.length() > 32) {
            throw new IllegalArgumentException("settlementProvider is required (max 32 chars)");
        }
        if ("AGGREGATOR".equals(category) && !java.util.Set.of(
                "ZOMATO", "SWIGGY", "AGGREGATOR", "OTHER_AGGREGATOR", "ONLINE_GATEWAY").contains(provider)) {
            throw new IllegalArgumentException("Unsupported aggregator settlementProvider: " + provider);
        }
        if ("CARD_ACQUIRER".equals(category) && !java.util.Set.of(
                "CARD_ACQUIRER", "CARD", "CARD_POS", "ONLINE_GATEWAY").contains(provider)) {
            throw new IllegalArgumentException("Unsupported card-acquirer settlementProvider: " + provider);
        }

        SalesEntry entry = salesEntryRepository.findByIdAndShopIdWithLock(salesEntryId, shopId)
                .orElseThrow(() -> new IllegalArgumentException("Sales entry not found for shop: " + salesEntryId));
        if (entry.getSourceOrder() != null) {
            throw new IllegalStateException("Settlement adjustments via this workflow are only supported for external/POS sales entries");
        }
        if (isIdempotentRetryForEntry(shopId, salesEntryId, idempotencyKey)) {
            return entry;
        }
        if ("VOIDED".equalsIgnoreCase(entry.getStatus()) || "CANCELLED".equalsIgnoreCase(entry.getStatus())) {
            throw new IllegalStateException("Cannot record settlement adjustment for voided or cancelled sales entry");
        }

        List<SalesLedgerAdjustment> existingAdjustments = adjustmentRepository
                .findBySalesEntryIdAndShopIdOrderByCreatedAtAscIdAsc(entry.getId(), shopId);

        if ("SETTLEMENT_RECOVERY".equals(adjustmentType)) {
            BigDecimal cumulativeDeductions = sumSettlementAdjustments(existingAdjustments, "SETTLEMENT_DEDUCTION", category);
            BigDecimal cumulativeRecoveries = sumSettlementAdjustments(existingAdjustments, "SETTLEMENT_RECOVERY", category);
            if (cumulativeRecoveries.add(amount).compareTo(cumulativeDeductions) > 0) {
                throw new IllegalArgumentException(
                        "Settlement recovery exceeds cumulative deductions for " + category
                                + " (deducted=" + cumulativeDeductions + ", alreadyRecovered=" + cumulativeRecoveries + ")");
            }
        }

        SalesLedgerAdjustment adj = new SalesLedgerAdjustment();
        adj.setShop(entry.getShop());
        adj.setSalesEntry(entry);
        adj.setAdjustmentType(adjustmentType);
        adj.setAmount(amount);
        adj.setSettlementCategory(category);
        adj.setSettlementProvider(provider);
        adj.setReason(reason.trim());
        adj.setIdempotencyKey(idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : null);
        adj.setRecordedByUser(actor);
        adjustmentRepository.saveAndFlush(adj);

        recomputeProjections(entry);
        SalesEntry saved = salesEntryRepository.saveAndFlush(entry);

        activityLoggerService.logActivitySync(
                actor != null ? actor.getId() : null,
                shopId,
                adjustmentType + "_RECORDED",
                "SALES_ENTRY",
                salesEntryId,
                "category=" + category + ",provider=" + provider + ",amount=" + amount
        );

        return saved;
    }

    private String mapToRefundPaymentMethod(String rawMethod) {
        if (rawMethod == null) {
            return "OTHER";
        }
        String normalized = rawMethod.trim().toUpperCase();
        return switch (normalized) {
            case "CASH" -> "CASH";
            case "UPI", "MANUAL_UPI" -> "UPI";
            case "CARD", "CARD_POS" -> "CARD";
            default -> "OTHER";
        };
    }
}
