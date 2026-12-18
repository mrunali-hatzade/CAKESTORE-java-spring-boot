package com.cakeplatform.api.modules.salesledger.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class ManualPosDtos {

    private ManualPosDtos() {}

    public record PosSaleItemRequest(
            @NotNull Long productId,
            Long variantId,
            List<Long> addonIds,
            @Min(1) int quantity,
            @DecimalMin("0.00") BigDecimal discountAmount
    ) {}

    public record RecordCollectionRequest(
            @NotBlank String paymentMethod,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            String paymentReference,
            String idempotencyKey
    ) {}

    public record CreateManualPosSaleRequest(
            @NotBlank String sourceChannel,
            @NotBlank String entryMode,
            String customerName,
            String customerPhone,
            BigDecimal grossAmount,
            @DecimalMin("0.00") BigDecimal discountAmount,
            BigDecimal taxAmount,
            String idempotencyKey,
            @Valid List<PosSaleItemRequest> items,
            @Valid List<RecordCollectionRequest> collections
    ) {}

    public record VoidPosSaleRequest(
            @NotBlank String reason,
            String idempotencyKey
    ) {}

    public record RefundPosSaleRequest(
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotBlank String reason,
            String idempotencyKey
    ) {}

    public record CorrectPosSaleRequest(
            @NotNull BigDecimal amountDelta,
            @NotBlank String reason,
            String idempotencyKey
    ) {}

    public record PosSaleItemSnapshotDTO(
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

    public record PosCollectionEventDTO(
            Long id,
            String paymentMethod,
            BigDecimal amount,
            String paymentReference,
            Instant collectedAt,
            String idempotencyKey
    ) {}

    public record PosAdjustmentEventDTO(
            Long id,
            String adjustmentType,
            BigDecimal amount,
            String reason,
            Instant createdAt
    ) {}

    public record PosSaleSummaryDTO(
            Long id,
            String sourceChannel,
            String entryMode,
            String customerName,
            String customerPhone,
            Instant saleDate,
            String status,
            BigDecimal grossAmount,
            BigDecimal discountAmount,
            BigDecimal taxAmount,
            BigDecimal refundAmount,
            BigDecimal netRevenue,
            BigDecimal collectedAmount,
            String currency
    ) {}

    public record PosSaleDetailDTO(
            PosSaleSummaryDTO sale,
            List<PosSaleItemSnapshotDTO> items,
            List<PosCollectionEventDTO> collections,
            List<PosAdjustmentEventDTO> adjustments
    ) {}

    public record PosVariantOptionDTO(
            Long id,
            String name,
            BigDecimal price
    ) {}

    public record PosAddonOptionDTO(
            Long id,
            String name,
            BigDecimal price
    ) {}

    public record PosProductOptionDTO(
            Long id,
            String name,
            BigDecimal price,
            boolean availability,
            List<PosVariantOptionDTO> variants,
            List<PosAddonOptionDTO> addons
    ) {}
}
