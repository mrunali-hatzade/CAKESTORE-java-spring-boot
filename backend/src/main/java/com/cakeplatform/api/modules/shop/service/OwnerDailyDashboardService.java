package com.cakeplatform.api.modules.shop.service;

import com.cakeplatform.api.modules.order.Order;
import com.cakeplatform.api.modules.order.OrderItem;
import com.cakeplatform.api.modules.order.OrderRepository;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransaction;
import com.cakeplatform.api.modules.payment.ledger.OrderPaymentTransactionRepository;
import com.cakeplatform.api.modules.salesledger.SalesEntry;
import com.cakeplatform.api.modules.salesledger.SalesEntryCollection;
import com.cakeplatform.api.modules.salesledger.SalesEntryCollectionRepository;
import com.cakeplatform.api.modules.salesledger.SalesEntryItem;
import com.cakeplatform.api.modules.salesledger.SalesEntryItemRepository;
import com.cakeplatform.api.modules.salesledger.SalesEntryRepository;
import com.cakeplatform.api.modules.salesledger.SalesLedgerService;
import com.cakeplatform.api.modules.salesledger.SalesSettlementAllocation;
import com.cakeplatform.api.modules.salesledger.SalesSettlementAllocationRepository;
import com.cakeplatform.api.modules.security.ShopAccessValidator;
import com.cakeplatform.api.modules.shop.Shop;
import com.cakeplatform.api.modules.shop.dto.DailyDashboardDto.ChannelBreakdownItem;
import com.cakeplatform.api.modules.shop.dto.DailyDashboardDto.CollectionMethodItem;
import com.cakeplatform.api.modules.shop.dto.DailyDashboardDto.DailyDashboardResponse;
import com.cakeplatform.api.modules.shop.dto.DailyDashboardDto.ProductPerformanceItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OwnerDailyDashboardService {

    private static final long MAX_RANGE_DAYS = 366L;

    private final ShopAccessValidator shopAccessValidator;
    private final OperatingHoursService operatingHoursService;
    private final SalesEntryRepository salesEntryRepository;
    private final SalesEntryItemRepository salesEntryItemRepository;
    private final SalesEntryCollectionRepository salesEntryCollectionRepository;
    private final SalesSettlementAllocationRepository settlementAllocationRepository;
    private final OrderRepository orderRepository;
    private final OrderPaymentTransactionRepository paymentTransactionRepository;
    private final SalesLedgerService salesLedgerService;

    @Transactional(readOnly = true)
    public DailyDashboardResponse getDailyDashboard(Long ownerId, LocalDate fromDate, LocalDate toDate) {
        Shop shop = shopAccessValidator.validateDashboardAccess(ownerId);
        ZoneId zone = operatingHoursService.resolveZoneId(shop.getTimezone());

        LocalDate effectiveTo = toDate != null ? toDate : LocalDate.now(zone);
        LocalDate effectiveFrom = fromDate != null ? fromDate : effectiveTo;

        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new IllegalArgumentException("fromDate must not be after toDate");
        }
        long daysInclusive = ChronoUnit.DAYS.between(effectiveFrom, effectiveTo) + 1;
        if (daysInclusive > MAX_RANGE_DAYS) {
            throw new IllegalArgumentException("Date range must not exceed " + MAX_RANGE_DAYS + " days");
        }

        Instant startInstant = effectiveFrom.atStartOfDay(zone).toInstant();
        Instant endInstant = effectiveTo.plusDays(1).atStartOfDay(zone).toInstant();
        // Order.createdAt is stored in canonical UTC (TIMESTAMP WITHOUT TIME ZONE)
        LocalDateTime startUtc = LocalDateTime.ofInstant(startInstant, ZoneOffset.UTC);
        LocalDateTime endUtc = LocalDateTime.ofInstant(endInstant, ZoneOffset.UTC);

        Long shopId = shop.getId();

        // 1. Load SalesEntry rows in [startInstant, endInstant) (sale-date basis)
        List<SalesEntry> windowEntries = salesEntryRepository
                .findByShopIdAndSaleDateWindow(shopId, startInstant, endInstant);

        // Bulk-load SalesEntryItems for active itemized POS/external entries in the window
        List<Long> itemizedEntryIds = windowEntries.stream()
                .filter(e -> !"VOIDED".equalsIgnoreCase(e.getStatus()) && !"CANCELLED".equalsIgnoreCase(e.getStatus()))
                .filter(e -> e.getSourceOrder() == null && !"QUICK_TOTAL".equalsIgnoreCase(e.getEntryMode()))
                .map(SalesEntry::getId)
                .toList();
        Map<Long, List<SalesEntryItem>> itemsByEntryId = itemizedEntryIds.isEmpty()
                ? Map.of()
                : salesEntryItemRepository
                        .findBySalesEntryIdInAndShopIdOrderBySalesEntryIdAscIdAsc(itemizedEntryIds, shopId)
                        .stream()
                        .collect(Collectors.groupingBy(item -> item.getSalesEntry().getId()));

        // 2. Load eligible unreconciled orders in [startUtc, endUtc) (canonical UTC)
        List<Order> unreconciledOrders = orderRepository
                .findUnreconciledOrdersInWindow(shopId, startUtc, endUtc)
                .stream()
                .filter(this::isEligibleOrder)
                .toList();

        List<Long> unreconciledOrderIds = unreconciledOrders.stream()
                .map(Order::getId)
                .toList();
        Map<Long, List<OrderPaymentTransaction>> txsByOrderId = unreconciledOrderIds.isEmpty()
                ? Map.of()
                : paymentTransactionRepository
                        .findByOrderIdInAndShopIdOrderByEffectiveAtAscIdAsc(unreconciledOrderIds, shopId)
                        .stream()
                        .collect(Collectors.groupingBy(tx -> tx.getOrder().getId()));

        // 3. Aggregate Sales, Refunds, Settlement & Channel/Product Breakdowns
        long activeCount = 0;
        long onlineCount = 0;
        long posCount = 0;
        long voidedOrCancelledCount = 0;

        BigDecimal productGross = BigDecimal.ZERO;
        BigDecimal productDiscounts = BigDecimal.ZERO;
        BigDecimal deliveryIncome = BigDecimal.ZERO;
        BigDecimal knownTaxTotal = BigDecimal.ZERO;
        long unknownTaxCount = 0;
        BigDecimal totalRefunds = BigDecimal.ZERO;
        BigDecimal netRevenue = BigDecimal.ZERO;

        BigDecimal expectedSettlement = BigDecimal.ZERO;
        BigDecimal actualSettlement = BigDecimal.ZERO;
        BigDecimal expectedAggregatorSettlement = BigDecimal.ZERO;
        BigDecimal expectedCardAcquirerSettlement = BigDecimal.ZERO;
        BigDecimal actualAggregatorSettlement = BigDecimal.ZERO;
        BigDecimal actualCardAcquirerSettlement = BigDecimal.ZERO;
        BigDecimal pendingReconciliationGatewayAmount = BigDecimal.ZERO;
        BigDecimal overRefundDiscrepancyAmount = BigDecimal.ZERO;
        BigDecimal platformFees = BigDecimal.ZERO;
        BigDecimal gatewayFees = BigDecimal.ZERO;
        long unresolvedLegacyFeeEntryCount = 0;

        long quickTotalCount = 0;
        BigDecimal quickTotalGross = BigDecimal.ZERO;

        Map<String, ChannelAcc> channelMap = new LinkedHashMap<>();
        Map<String, ProductAcc> productMap = new LinkedHashMap<>();
        List<Long> activeWindowEntryIds = new ArrayList<>();

        for (SalesEntry e : windowEntries) {
            if ("VOIDED".equalsIgnoreCase(e.getStatus()) || "CANCELLED".equalsIgnoreCase(e.getStatus())) {
                voidedOrCancelledCount++;
                continue;
            }
            activeCount++;
            if (e.getId() != null) {
                activeWindowEntryIds.add(e.getId());
            }
            if (e.getSourceOrder() != null) {
                onlineCount++;
            } else {
                posCount++;
            }

            BigDecimal gross = nonNull(e.getGrossAmount());
            BigDecimal disc = nonNull(e.getDiscountAmount());
            BigDecimal deliv = nonNull(e.getDeliveryCharge());
            BigDecimal ref = nonNull(e.getRefundAmount());
            BigDecimal net = nonNull(e.getNetRevenue());

            productGross = productGross.add(gross);
            productDiscounts = productDiscounts.add(disc);
            deliveryIncome = deliveryIncome.add(deliv);
            totalRefunds = totalRefunds.add(ref);
            netRevenue = netRevenue.add(net);

            if (e.getTaxAmount() != null) {
                knownTaxTotal = knownTaxTotal.add(e.getTaxAmount());
            } else {
                unknownTaxCount++;
            }

            expectedSettlement = expectedSettlement.add(nonNull(e.getExpectedSettlementAmount()));
            expectedAggregatorSettlement = expectedAggregatorSettlement.add(nonNull(e.getExpectedAggregatorSettlement()));
            expectedCardAcquirerSettlement = expectedCardAcquirerSettlement.add(nonNull(e.getExpectedCardAcquirerSettlement()));
            platformFees = platformFees.add(nonNull(e.getPlatformFeeAmount()));
            gatewayFees = gatewayFees.add(nonNull(e.getGatewayFeeAmount()));

            if (e.getSourceOrder() == null
                    && "UNKNOWN_LEGACY".equalsIgnoreCase(e.getFeeAttributionStatus())
                    && (nonNull(e.getPlatformFeeAmount()).compareTo(BigDecimal.ZERO) > 0
                            || nonNull(e.getGatewayFeeAmount()).compareTo(BigDecimal.ZERO) > 0)) {
                unresolvedLegacyFeeEntryCount++;
            }

            String ch = e.getSourceChannel() != null ? e.getSourceChannel() : "UNKNOWN";
            channelMap.computeIfAbsent(ch, k -> new ChannelAcc()).add(gross, net);

            if (e.getSourceOrder() != null) {
                addOrderItems(productMap, e.getSourceOrder());
            } else if ("QUICK_TOTAL".equalsIgnoreCase(e.getEntryMode())) {
                quickTotalCount++;
                quickTotalGross = quickTotalGross.add(gross);
            } else {
                List<SalesEntryItem> items = itemsByEntryId.getOrDefault(e.getId(), List.of());
                for (SalesEntryItem item : items) {
                    String key = item.getProductId() != null
                            ? "PROD-" + item.getProductId()
                            : "NAME-" + item.getProductNameSnapshot();
                    productMap.computeIfAbsent(key, k -> new ProductAcc(item.getProductNameSnapshot()))
                            .add(item.getQuantity(), nonNull(item.getLineTotal()));
                }
            }
        }

        for (Order o : unreconciledOrders) {
            activeCount++;
            onlineCount++;

            BigDecimal gross = nonNull(o.getSubtotal());
            BigDecimal disc = nonNull(o.getDiscountAmount());
            BigDecimal deliv = nonNull(o.getDeliveryCharge());

            List<OrderPaymentTransaction> orderTxs = txsByOrderId.getOrDefault(o.getId(), List.of());
            BigDecimal orderRefunds = orderTxs.stream()
                    .filter(t -> "REFUND".equalsIgnoreCase(t.getEntryType()))
                    .map(t -> nonNull(t.getAmount()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal rawOrderNet = gross.subtract(disc).subtract(orderRefunds);
            if (rawOrderNet.compareTo(BigDecimal.ZERO) < 0) {
                overRefundDiscrepancyAmount = overRefundDiscrepancyAmount.add(rawOrderNet.abs());
            }
            BigDecimal orderNet = rawOrderNet.max(BigDecimal.ZERO);

            Map<Long, OrderPaymentTransaction> orderColsById = new HashMap<>();
            for (OrderPaymentTransaction tx : orderTxs) {
                if ("COLLECTION".equalsIgnoreCase(tx.getEntryType())) {
                    orderColsById.put(tx.getId(), tx);
                    if (isProviderMethod(tx.getPaymentMethod())) {
                        pendingReconciliationGatewayAmount = pendingReconciliationGatewayAmount.add(nonNull(tx.getAmount()));
                    }
                } else if ("REFUND".equalsIgnoreCase(tx.getEntryType())
                        || "CORRECTION_REVERSAL".equalsIgnoreCase(tx.getEntryType())) {
                    OrderPaymentTransaction orig = tx.getOriginalCollectionId() != null
                            ? orderColsById.get(tx.getOriginalCollectionId())
                            : null;
                    if (orig != null && isProviderMethod(orig.getPaymentMethod())) {
                        pendingReconciliationGatewayAmount = pendingReconciliationGatewayAmount.subtract(nonNull(tx.getAmount()));
                    }
                }
            }

            productGross = productGross.add(gross);
            productDiscounts = productDiscounts.add(disc);
            deliveryIncome = deliveryIncome.add(deliv);
            unknownTaxCount++;
            totalRefunds = totalRefunds.add(orderRefunds);
            netRevenue = netRevenue.add(orderNet);

            String ch = resolveOrderChannel(o);
            channelMap.computeIfAbsent(ch, k -> new ChannelAcc()).add(gross, orderNet);
            addOrderItems(productMap, o);
        }

        // 4. Collections Aggregation (OrderPaymentTransaction COLLECTION - CORRECTION_REVERSAL + SalesEntryCollection)
        Map<String, BigDecimal> collectionByMethod = new LinkedHashMap<>();
        List<OrderPaymentTransaction> orderCollections = paymentTransactionRepository
                .findByShopIdAndEntryTypeInAndEffectiveAtRange(
                        shopId,
                        List.of("COLLECTION", "CORRECTION_REVERSAL"),
                        startInstant,
                        endInstant);

        Map<Long, OrderPaymentTransaction> collectionsById = new HashMap<>();
        for (OrderPaymentTransaction tx : orderCollections) {
            if ("COLLECTION".equalsIgnoreCase(tx.getEntryType())) {
                collectionsById.put(tx.getId(), tx);
            }
        }
        List<Long> missingOriginalCollectionIds = orderCollections.stream()
                .filter(tx -> "CORRECTION_REVERSAL".equalsIgnoreCase(tx.getEntryType()))
                .map(OrderPaymentTransaction::getOriginalCollectionId)
                .filter(origId -> origId != null && !collectionsById.containsKey(origId))
                .distinct()
                .toList();
        if (!missingOriginalCollectionIds.isEmpty()) {
            for (OrderPaymentTransaction orig : paymentTransactionRepository.findByIdInAndShopId(missingOriginalCollectionIds, shopId)) {
                collectionsById.put(orig.getId(), orig);
            }
        }
        for (OrderPaymentTransaction tx : orderCollections) {
            if ("COLLECTION".equalsIgnoreCase(tx.getEntryType())) {
                String method = tx.getPaymentMethod() != null ? tx.getPaymentMethod() : "UNKNOWN";
                collectionByMethod.merge(method, nonNull(tx.getAmount()), BigDecimal::add);
            } else if ("CORRECTION_REVERSAL".equalsIgnoreCase(tx.getEntryType())) {
                OrderPaymentTransaction orig = tx.getOriginalCollectionId() != null
                        ? collectionsById.get(tx.getOriginalCollectionId())
                        : null;
                String method = orig != null && orig.getPaymentMethod() != null ? orig.getPaymentMethod() : "UNKNOWN";
                collectionByMethod.merge(method, nonNull(tx.getAmount()).negate(), BigDecimal::add);
            }
        }

        BigDecimal bakeryDirectCollected = BigDecimal.ZERO;
        BigDecimal aggregatorCollected = BigDecimal.ZERO;
        BigDecimal cardAcquirerCollected = BigDecimal.ZERO;
        BigDecimal unknownLegacyCollected = BigDecimal.ZERO;

        List<SalesEntryCollection> posCollections = salesEntryCollectionRepository
                .findPosAndExternalCollectionsInWindow(shopId, startInstant, endInstant);
        for (SalesEntryCollection col : posCollections) {
            BigDecimal amt = nonNull(col.getAmount());
            String method = col.getPaymentMethod() != null ? col.getPaymentMethod() : "UNKNOWN";
            collectionByMethod.merge(method, amt, BigDecimal::add);

            if (salesLedgerService.isBakeryDirectCollection(col)) {
                bakeryDirectCollected = bakeryDirectCollected.add(amt);
                if (salesLedgerService.isCardAcquirerCollection(col)) {
                    cardAcquirerCollected = cardAcquirerCollected.add(amt);
                }
            } else if (salesLedgerService.isAggregatorCollection(col)) {
                aggregatorCollected = aggregatorCollected.add(amt);
            } else if (col.getCollectionSource() != null
                    && "UNKNOWN_LEGACY".equalsIgnoreCase(col.getCollectionSource().trim())) {
                unknownLegacyCollected = unknownLegacyCollected.add(amt);
            }
        }

        BigDecimal totalCollected = collectionByMethod.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<SalesSettlementAllocation> payoutAllocations = settlementAllocationRepository
                .findAllocationsByPayoutDateWindow(shopId, startInstant, endInstant);
        for (SalesSettlementAllocation alloc : payoutAllocations) {
            BigDecimal amt = nonNull(alloc.getAllocatedAmount());
            actualSettlement = actualSettlement.add(amt);

            String cat = alloc.getSettlementCategory();
            if ("AGGREGATOR".equalsIgnoreCase(cat)) {
                actualAggregatorSettlement = actualAggregatorSettlement.add(amt);
            } else if ("CARD_ACQUIRER".equalsIgnoreCase(cat)) {
                actualCardAcquirerSettlement = actualCardAcquirerSettlement.add(amt);
            }
        }

        // Option B: Unbounded settlement-cohort reconciliation for active sales in the selected sale-date window.
        BigDecimal cohortAllocatedCombined = BigDecimal.ZERO;
        BigDecimal cohortAllocatedAggregator = BigDecimal.ZERO;
        BigDecimal cohortAllocatedCardAcquirer = BigDecimal.ZERO;
        if (!activeWindowEntryIds.isEmpty()) {
            List<Object[]> cohortRows = settlementAllocationRepository
                    .sumAllocatedBySalesEntryIdsGroupedByCategory(shopId, activeWindowEntryIds);
            for (Object[] row : cohortRows) {
                String cat = row[0] != null ? row[0].toString() : null;
                BigDecimal amt = row[1] instanceof BigDecimal bd
                        ? bd
                        : (row[1] != null ? new BigDecimal(row[1].toString()) : BigDecimal.ZERO);
                cohortAllocatedCombined = cohortAllocatedCombined.add(amt);
                if ("AGGREGATOR".equalsIgnoreCase(cat)) {
                    cohortAllocatedAggregator = cohortAllocatedAggregator.add(amt);
                } else if ("CARD_ACQUIRER".equalsIgnoreCase(cat)) {
                    cohortAllocatedCardAcquirer = cohortAllocatedCardAcquirer.add(amt);
                }
            }
        }

        BigDecimal outstandingSettlement = expectedSettlement.subtract(cohortAllocatedCombined).max(BigDecimal.ZERO);
        BigDecimal overSettledAmount = cohortAllocatedCombined.subtract(expectedSettlement).max(BigDecimal.ZERO);
        BigDecimal outstandingAggregatorSettlement = expectedAggregatorSettlement
                .subtract(cohortAllocatedAggregator).max(BigDecimal.ZERO);
        BigDecimal overSettledAggregatorAmount = cohortAllocatedAggregator
                .subtract(expectedAggregatorSettlement).max(BigDecimal.ZERO);
        BigDecimal outstandingCardAcquirerSettlement = expectedCardAcquirerSettlement
                .subtract(cohortAllocatedCardAcquirer).max(BigDecimal.ZERO);
        BigDecimal overSettledCardAcquirerAmount = cohortAllocatedCardAcquirer
                .subtract(expectedCardAcquirerSettlement).max(BigDecimal.ZERO);

        List<CollectionMethodItem> collectionItems = collectionByMethod.entrySet().stream()
                .map(e -> new CollectionMethodItem(e.getKey(), e.getValue()))
                .toList();

        List<ChannelBreakdownItem> channelItems = channelMap.entrySet().stream()
                .map(e -> new ChannelBreakdownItem(e.getKey(), e.getValue().count, e.getValue().gross, e.getValue().net))
                .toList();

        List<ProductPerformanceItem> productItems = productMap.entrySet().stream()
                .map(e -> new ProductPerformanceItem(e.getKey(), e.getValue().name, e.getValue().qty, e.getValue().gross))
                .sorted(Comparator.comparing(ProductPerformanceItem::grossSales).reversed())
                .toList();

        return new DailyDashboardResponse(
                effectiveFrom,
                effectiveTo,
                zone.getId(),
                activeCount,
                onlineCount,
                posCount,
                voidedOrCancelledCount,
                productGross,
                productDiscounts,
                deliveryIncome,
                knownTaxTotal,
                unknownTaxCount,
                totalRefunds,
                netRevenue,
                false,
                totalCollected,
                collectionItems,
                expectedSettlement,
                actualSettlement,
                outstandingSettlement,
                overSettledAmount,
                pendingReconciliationGatewayAmount.max(BigDecimal.ZERO),
                overRefundDiscrepancyAmount,
                platformFees,
                gatewayFees,
                channelItems,
                productItems,
                quickTotalCount,
                quickTotalGross,
                bakeryDirectCollected,
                aggregatorCollected,
                cardAcquirerCollected,
                unknownLegacyCollected,
                expectedAggregatorSettlement,
                expectedCardAcquirerSettlement,
                actualAggregatorSettlement,
                actualCardAcquirerSettlement,
                outstandingAggregatorSettlement,
                outstandingCardAcquirerSettlement,
                overSettledAggregatorAmount,
                overSettledCardAcquirerAmount,
                unresolvedLegacyFeeEntryCount
        );
    }

    private boolean isEligibleOrder(Order o) {
        if ("CANCELLED".equalsIgnoreCase(o.getOrderStatus())) {
            return false;
        }
        boolean isOnlineGateway = "ONLINE_PAYMENT".equalsIgnoreCase(o.getPaymentMethod())
                || "RAZORPAY".equalsIgnoreCase(o.getPaymentMethod());
        if (isOnlineGateway) {
            return "PAID".equalsIgnoreCase(o.getPaymentStatus())
                    || "COMPLETED".equalsIgnoreCase(o.getPaymentStatus());
        }
        return true;
    }

    private String resolveOrderChannel(Order o) {
        String method = o.getPaymentMethod() != null ? o.getPaymentMethod().trim().toUpperCase() : "";
        return ("ONLINE_PAYMENT".equals(method) || "RAZORPAY".equals(method))
                ? "CAKESTORE_ONLINE"
                : "CAKESTORE_COD";
    }

    private void addOrderItems(Map<String, ProductAcc> productMap, Order order) {
        if (order.getItems() == null) {
            return;
        }
        for (OrderItem item : order.getItems()) {
            String key = item.getProduct() != null
                    ? "PROD-" + item.getProduct().getId()
                    : "NAME-" + item.getProductNameSnapshot();
            String name = item.getProductNameSnapshot() != null ? item.getProductNameSnapshot() : "Unknown Product";
            int qty = item.getQuantity() != null ? item.getQuantity() : 0;
            productMap.computeIfAbsent(key, k -> new ProductAcc(name))
                    .add(qty, nonNull(item.getTotalPrice()));
        }
    }

    private boolean isProviderMethod(String method) {
        if (method == null) {
            return false;
        }
        String m = method.trim().toUpperCase();
        return "ONLINE_GATEWAY".equals(m) || "CARD_POS".equals(m) || "CARD".equals(m);
    }

    private BigDecimal nonNull(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private static class ChannelAcc {
        long count = 0;
        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;

        void add(BigDecimal g, BigDecimal n) {
            count++;
            gross = gross.add(g);
            net = net.add(n);
        }
    }

    private static class ProductAcc {
        final String name;
        long qty = 0;
        BigDecimal gross = BigDecimal.ZERO;

        ProductAcc(String name) {
            this.name = name;
        }

        void add(long q, BigDecimal g) {
            qty += q;
            gross = gross.add(g);
        }
    }
}
