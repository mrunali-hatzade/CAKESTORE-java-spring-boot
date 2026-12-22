package com.cakeplatform.api.modules.salesledger.dto;

import com.cakeplatform.api.modules.salesledger.SalesImportBatchStatus;
import com.cakeplatform.api.modules.salesledger.SalesImportRowStatus;
import com.cakeplatform.api.modules.salesledger.SalesImportType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public class ExternalSalesImportDtos {

    public record ParsedSaleRowPayload(
            String externalReference,
            Instant saleDate,
            BigDecimal grossAmount,
            BigDecimal discountAmount,
            BigDecimal taxAmount,
            BigDecimal deliveryCharge,
            BigDecimal platformFeeAmount,
            BigDecimal gatewayFeeAmount,
            String collectionSource,
            String paymentMethod,
            BigDecimal collectedAmount
    ) {}

    public record ParsedRefundRowPayload(
            String externalReference,
            String externalRefundReference,
            BigDecimal refundAmount,
            Instant refundedAt,
            String refundPaymentMethod,
            String reason
    ) {}

    public record ImportPreviewRowDTO(
            int rowNumber,
            String externalReference,
            SalesImportRowStatus validationStatus,
            String errorMessage,
            Object parsedPayload
    ) {}

    public record ImportPreviewResponse(
            Long batchId,
            String sourceChannel,
            SalesImportType importType,
            String fileName,
            SalesImportBatchStatus status,
            int totalRows,
            int previewValidRows,
            int previewDuplicateRows,
            int previewInvalidRows,
            Instant expiresAt,
            List<ImportPreviewRowDTO> rows
    ) {}

    public record ConfirmImportRequest(
            String idempotencyKey
    ) {}

    public record ConfirmImportRowDTO(
            int rowNumber,
            String externalReference,
            SalesImportRowStatus validationStatus,
            String errorMessage,
            Long salesEntryId,
            Long adjustmentId
    ) {}

    public record ConfirmImportResponse(
            Long batchId,
            String sourceChannel,
            SalesImportType importType,
            String fileName,
            SalesImportBatchStatus status,
            int totalRows,
            int previewValidRows,
            int previewDuplicateRows,
            int previewInvalidRows,
            int importedRows,
            int skippedRows,
            int failedRows,
            Instant confirmedAt,
            List<ConfirmImportRowDTO> rows
    ) {}

    public record ImportBatchSummaryDTO(
            Long batchId,
            SalesImportType importType,
            String sourceChannel,
            String fileName,
            SalesImportBatchStatus status,
            int totalRows,
            int previewValidRows,
            int previewDuplicateRows,
            int previewInvalidRows,
            int importedRows,
            int skippedRows,
            int failedRows,
            Instant createdAt,
            Instant confirmedAt,
            Instant expiresAt
    ) {}

    public record ImportBatchRowDetailDTO(
            int rowNumber,
            String externalReference,
            SalesImportRowStatus validationStatus,
            String errorMessage,
            Long salesEntryId,
            Long adjustmentId,
            BigDecimal grossAmount,
            BigDecimal collectedAmount,
            BigDecimal refundAmount,
            String externalRefundReference
    ) {}

    public record ImportBatchDetailResponse(
            ImportBatchSummaryDTO batch,
            List<ImportBatchRowDetailDTO> rows
    ) {}
}
