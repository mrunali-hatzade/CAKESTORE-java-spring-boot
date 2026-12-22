package com.cakeplatform.api.modules.salesledger.dto;

import com.cakeplatform.api.modules.salesledger.ExternalPrepStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class ExternalOrderDtos {

    private ExternalOrderDtos() {}

    public record ExternalOrderItemRequest(
            Long productId,
            Long variantId,
            List<Long> addonIds,
            @Size(max = 255) String customItemName,
            @Min(1) int quantity,
            BigDecimal unitPrice,
            @DecimalMin("0.00") BigDecimal discountAmount
    ) {}

    public record ExternalOrderCollectionRequest(
            String collectionSource,
            @NotBlank String paymentMethod,
            @NotNull @DecimalMin("0.00") BigDecimal amount,
            @Size(max = 128) String paymentReference,
            @Size(max = 128) String idempotencyKey
    ) {}

    public record CreateExternalOrderRequest(
            @NotBlank String sourceChannel,
            @NotBlank String orderEntryMode,
            @Size(max = 128) String externalReference,
            @Size(max = 128) String idempotencyKey,
            Instant saleDate,
            BigDecimal grossAmount,
            @DecimalMin("0.00") BigDecimal discountAmount,
            @DecimalMin("0.00") BigDecimal taxAmount,
            @DecimalMin("0.00") BigDecimal deliveryCharge,
            @DecimalMin("0.00") BigDecimal platformFeeAmount,
            @DecimalMin("0.00") BigDecimal gatewayFeeAmount,
            @Size(max = 120) String customerName,
            @Size(max = 32) String customerPhone,
            @Size(max = 500) String notes,
            @Size(max = 32) String fulfillmentType,
            @Size(max = 64) String externalPlatformStatus,
            @Valid List<ExternalOrderItemRequest> items,
            @Valid List<ExternalOrderCollectionRequest> collections
    ) {}

    public record ExternalOrderItemDTO(
            Long id,
            Long productId,
            Long variantId,
            String productNameSnapshot,
            String variantNameSnapshot,
            String addonsSnapshot,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal discountAmount,
            BigDecimal lineTotal
    ) {}

    public record ExternalOrderCollectionDTO(
            Long id,
            String collectionSource,
            String settlementProvider,
            String paymentMethod,
            BigDecimal amount,
            String paymentReference,
            Instant collectedAt,
            String idempotencyKey
    ) {}

    public record UpdateExternalPrepStatusRequest(
            @NotBlank String prepStatus,
            @Size(max = 500) String reason
    ) {}

    public record ExternalOrderFulfillmentDTO(
            Long id,
            ExternalPrepStatus prepStatus,
            String fulfillmentType,
            String externalPlatformStatus,
            String notes,
            Instant acceptedAt,
            Instant preparingAt,
            Instant readyAt,
            Instant completedAt,
            Instant cancelledAt,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record ExternalOrderResponse(
            Long salesEntryId,
            String sourceChannel,
            String orderEntryMode,
            String entryMode,
            String externalReference,
            Instant saleDate,
            String status,
            String customerName,
            String customerPhone,
            BigDecimal grossAmount,
            BigDecimal discountAmount,
            BigDecimal taxAmount,
            BigDecimal deliveryCharge,
            BigDecimal customerPayable,
            BigDecimal platformFeeAmount,
            BigDecimal gatewayFeeAmount,
            BigDecimal netRevenue,
            BigDecimal collectedAmount,
            BigDecimal expectedSettlementAmount,
            BigDecimal bakeryDirectCollected,
            BigDecimal aggregatorCollected,
            BigDecimal cardAcquirerCollected,
            BigDecimal expectedAggregatorSettlement,
            BigDecimal expectedCardAcquirerSettlement,
            String currency,
            ExternalOrderFulfillmentDTO fulfillment,
            List<ExternalOrderItemDTO> items,
            List<ExternalOrderCollectionDTO> collections
    ) {}
}
