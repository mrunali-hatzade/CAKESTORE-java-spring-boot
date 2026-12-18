package com.cakeplatform.api.modules.shop.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class DailyDashboardDto {

    private DailyDashboardDto() {}

    public record DailyDashboardResponse(
            LocalDate fromDate,
            LocalDate toDate,
            String timezone,
            // Sales Overview
            long activeTransactionCount,
            long onlineOrderCount,
            long posTransactionCount,
            long voidedOrCancelledCount,
            BigDecimal productGrossSales,
            BigDecimal productDiscounts,
            BigDecimal deliveryIncome,
            BigDecimal knownTaxTotal,
            long unknownTaxCount,
            BigDecimal totalCustomerRefunds,
            BigDecimal netRevenue,
            boolean refundComponentAttributionSupported,
            // Collections Overview
            BigDecimal totalCollected,
            List<CollectionMethodItem> collectionsByMethod,
            // Settlement Overview
            BigDecimal expectedSettlement,
            BigDecimal actualSettlement,
            BigDecimal outstandingSettlement,
            BigDecimal overSettledAmount,
            BigDecimal pendingReconciliationGatewayAmount,
            BigDecimal overRefundDiscrepancyAmount,
            BigDecimal platformFees,
            BigDecimal gatewayFees,
            // Breakdowns
            List<ChannelBreakdownItem> salesByChannel,
            List<ProductPerformanceItem> salesByProduct,
            long unitemizedQuickTotalCount,
            BigDecimal unitemizedQuickTotalGross
    ) {}

    public record CollectionMethodItem(
            String paymentMethod,
            BigDecimal netCollected
    ) {}

    public record ChannelBreakdownItem(
            String channel,
            long transactionCount,
            BigDecimal grossSales,
            BigDecimal netRevenue
    ) {}

    public record ProductPerformanceItem(
            String productKey,
            String productName,
            long quantitySold,
            BigDecimal grossSales
    ) {}
}
