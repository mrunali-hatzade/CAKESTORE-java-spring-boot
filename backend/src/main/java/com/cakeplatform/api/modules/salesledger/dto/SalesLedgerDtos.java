package com.cakeplatform.api.modules.salesledger.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class SalesLedgerDtos {

    private SalesLedgerDtos() {}

    public record SettlementAdjustmentRequest(
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotBlank String settlementCategory,
            @NotBlank @Size(max = 32) String settlementProvider,
            @NotBlank @Size(max = 500) String reason,
            @Size(max = 128) String idempotencyKey
    ) {}

    public record ChannelOptionDTO(String code, String label) {}

    public record SalesEntrySummaryDTO(
            Long id,
            String sourceChannel,
            Long sourceOrderId,
            String orderNumber,
            String externalReference,
            Instant saleDate,
            String status,
            BigDecimal grossAmount,
            BigDecimal discountAmount,
            BigDecimal taxAmount,
            BigDecimal deliveryCharge,
            BigDecimal refundAmount,
            BigDecimal netRevenue,
            BigDecimal collectedAmount,
            BigDecimal expectedSettlementAmount,
            BigDecimal actualSettlementAmount,
            BigDecimal outstandingSettlementAmount,
            BigDecimal bakeryDirectCollected,
            BigDecimal aggregatorCollected,
            BigDecimal cardAcquirerCollected,
            BigDecimal expectedAggregatorSettlement,
            BigDecimal expectedCardAcquirerSettlement,
            String currency
    ) {}

    public record CollectionEventDTO(
            Long transactionId,
            String transactionRef,
            String paymentMethod,
            BigDecimal amount,
            Instant effectiveAt,
            String provenance
    ) {}

    public record AdjustmentEventDTO(
            Long id,
            String adjustmentType,
            BigDecimal amount,
            Long sourceTransactionId,
            String reason,
            Instant createdAt
    ) {}

    public record SettlementAllocationItemDTO(
            Long allocationId,
            Long settlementBatchId,
            String payoutReference,
            Instant payoutDate,
            BigDecimal allocatedAmount,
            String reconciliationStatus
    ) {}

    public record SalesEntryDetailDTO(
            SalesEntrySummaryDTO entry,
            BigDecimal platformFeeAmount,
            BigDecimal gatewayFeeAmount,
            List<CollectionEventDTO> collections,
            List<AdjustmentEventDTO> adjustments,
            List<SettlementAllocationItemDTO> settlementAllocations
    ) {}

    public record SalesLedgerSummaryDTO(
            long entryCount,
            BigDecimal grossSales,
            BigDecimal discounts,
            BigDecimal refunds,
            BigDecimal netRevenue,
            BigDecimal knownTaxTotal,
            long unknownTaxCount,
            BigDecimal deliveryCharges,
            BigDecimal platformFees,
            BigDecimal gatewayFees,
            BigDecimal customerCollections,
            BigDecimal expectedSettlement,
            BigDecimal actualSettlement,
            BigDecimal outstandingSettlement,
            BigDecimal overSettledAmount
    ) {}

    public record SettlementBatchSummaryDTO(
            Long id,
            String sourceChannel,
            String payoutReference,
            Instant payoutDate,
            BigDecimal grossPayoutAmount,
            BigDecimal platformFeeDeducted,
            BigDecimal gatewayFeeDeducted,
            BigDecimal netPayoutAmount,
            BigDecimal discrepancyAmount,
            String reconciliationStatus,
            String notes
    ) {}

    public record BatchAllocationDetailDTO(
            Long allocationId,
            Long salesEntryId,
            Long sourceOrderId,
            String externalReference,
            BigDecimal allocatedAmount
    ) {}

    public record SettlementBatchDetailDTO(
            SettlementBatchSummaryDTO batch,
            List<BatchAllocationDetailDTO> allocations
    ) {}

    public record ReconcileOrdersResponseDTO(
            int processed,
            int skipped,
            int failed,
            List<String> errors
    ) {}
}
