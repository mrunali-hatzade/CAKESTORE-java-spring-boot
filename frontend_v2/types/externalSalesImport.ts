import { ExternalOrderChannel } from './externalOrders';

export type SalesImportType = 'SALES' | 'REFUNDS';

export type SalesImportBatchStatus =
  | 'PREVIEW'
  | 'CONFIRMING'
  | 'COMPLETED'
  | 'PARTIAL_SUCCESS'
  | 'FAILED'
  | 'EXPIRED';

export type SalesImportRowStatus =
  | 'VALID'
  | 'DUPLICATE_IN_FILE'
  | 'DUPLICATE_EXISTING'
  | 'INVALID'
  | 'IMPORTED'
  | 'SKIPPED'
  | 'FAILED';

export interface ParsedSaleRowPayload {
  externalReference: string;
  saleDate: string;
  grossAmount: number;
  discountAmount: number;
  taxAmount: number | null;
  deliveryCharge: number;
  platformFeeAmount: number;
  gatewayFeeAmount: number;
  collectionSource: string;
  paymentMethod: string;
  collectedAmount: number;
}

export interface ParsedRefundRowPayload {
  externalReference: string;
  externalRefundReference: string;
  refundAmount: number;
  refundedAt: string;
  refundPaymentMethod: string;
  reason: string;
}

export interface ImportPreviewRowDTO {
  rowNumber: number;
  externalReference: string | null;
  validationStatus: SalesImportRowStatus;
  errorMessage: string | null;
  parsedPayload: ParsedSaleRowPayload | ParsedRefundRowPayload | Record<string, unknown> | null;
}

export interface ImportPreviewResponse {
  batchId: number;
  sourceChannel: ExternalOrderChannel | string;
  importType: SalesImportType;
  fileName: string;
  status: SalesImportBatchStatus;
  totalRows: number;
  previewValidRows: number;
  previewDuplicateRows: number;
  previewInvalidRows: number;
  expiresAt: string;
  rows: ImportPreviewRowDTO[];
}

export interface ConfirmImportRequest {
  idempotencyKey?: string;
}

export interface ConfirmImportRowDTO {
  rowNumber: number;
  externalReference: string | null;
  validationStatus: SalesImportRowStatus;
  errorMessage: string | null;
  salesEntryId: number | null;
  adjustmentId: number | null;
}

export interface ConfirmImportResponse {
  batchId: number;
  sourceChannel: ExternalOrderChannel | string;
  importType: SalesImportType;
  fileName: string;
  status: SalesImportBatchStatus;
  totalRows: number;
  previewValidRows: number;
  previewDuplicateRows: number;
  previewInvalidRows: number;
  importedRows: number;
  skippedRows: number;
  failedRows: number;
  confirmedAt: string;
  rows: ConfirmImportRowDTO[];
}

export interface ImportBatchSummaryDTO {
  batchId: number;
  importType: SalesImportType;
  sourceChannel: ExternalOrderChannel | string;
  fileName: string;
  status: SalesImportBatchStatus;
  totalRows: number;
  previewValidRows: number;
  previewDuplicateRows: number;
  previewInvalidRows: number;
  importedRows: number;
  skippedRows: number;
  failedRows: number;
  createdAt: string;
  confirmedAt: string | null;
  expiresAt: string | null;
}

export interface ImportBatchRowDetailDTO {
  rowNumber: number;
  externalReference: string | null;
  validationStatus: SalesImportRowStatus;
  errorMessage: string | null;
  salesEntryId: number | null;
  adjustmentId: number | null;
  grossAmount: number | null;
  collectedAmount: number | null;
  refundAmount: number | null;
  externalRefundReference: string | null;
}

export interface ImportBatchDetailResponse {
  batch: ImportBatchSummaryDTO;
  rows: ImportBatchRowDetailDTO[];
}

export interface ImportBatchListParams {
  page?: number;
  size?: number;
  importType?: SalesImportType | '';
  status?: SalesImportBatchStatus | '';
  channel?: ExternalOrderChannel | '';
  from?: string;
  to?: string;
}

