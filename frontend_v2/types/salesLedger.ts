export interface PageResponse<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
  first: boolean;
  last: boolean;
  empty: boolean;
}

export interface ChannelOptionDTO {
  code: string;
  label: string;
}

export interface SalesEntrySummaryDTO {
  id: number;
  sourceChannel: string;
  sourceOrderId: number | null;
  orderNumber: string | null;
  externalReference: string | null;
  saleDate: string;
  status: string;
  grossAmount: number;
  discountAmount: number;
  taxAmount: number | null;
  deliveryCharge: number;
  refundAmount: number;
  netRevenue: number;
  collectedAmount: number;
  expectedSettlementAmount: number;
  actualSettlementAmount: number;
  outstandingSettlementAmount: number;
  currency: string;
}

export interface CollectionEventDTO {
  transactionId: number;
  transactionRef: string;
  paymentMethod: string;
  amount: number;
  effectiveAt: string;
  provenance: string;
}

export interface AdjustmentEventDTO {
  id: number;
  adjustmentType: string;
  amount: number;
  sourceTransactionId: number | null;
  reason: string | null;
  createdAt: string;
}

export interface SettlementAllocationItemDTO {
  allocationId: number;
  settlementBatchId: number;
  payoutReference: string;
  payoutDate: string;
  allocatedAmount: number;
  reconciliationStatus: string;
}

export interface SalesEntryDetailDTO {
  entry: SalesEntrySummaryDTO;
  platformFeeAmount: number;
  gatewayFeeAmount: number;
  collections: CollectionEventDTO[];
  adjustments: AdjustmentEventDTO[];
  settlementAllocations: SettlementAllocationItemDTO[];
}

export interface SalesLedgerSummaryDTO {
  entryCount: number;
  grossSales: number;
  discounts: number;
  refunds: number;
  netRevenue: number;
  knownTaxTotal: number;
  unknownTaxCount: number;
  deliveryCharges: number;
  platformFees: number;
  gatewayFees: number;
  customerCollections: number;
  expectedSettlement: number;
  actualSettlement: number;
  outstandingSettlement: number;
}

export interface SettlementBatchSummaryDTO {
  id: number;
  sourceChannel: string;
  payoutReference: string;
  payoutDate: string;
  grossPayoutAmount: number;
  platformFeeDeducted: number;
  gatewayFeeDeducted: number;
  netPayoutAmount: number;
  discrepancyAmount: number;
  reconciliationStatus: string;
  notes: string | null;
}

export interface BatchAllocationDetailDTO {
  allocationId: number;
  salesEntryId: number;
  sourceOrderId: number | null;
  externalReference: string | null;
  allocatedAmount: number;
}

export interface SettlementBatchDetailDTO {
  batch: SettlementBatchSummaryDTO;
  allocations: BatchAllocationDetailDTO[];
}

export interface ReconcileOrdersResponseDTO {
  processed: number;
  skipped: number;
  failed: number;
  errors: string[];
}

export interface SalesLedgerListParams {
  page?: number;
  size?: number;
  sortBy?: 'saleDate' | 'grossAmount' | 'netRevenue' | 'id';
  sortDir?: 'ASC' | 'DESC';
  channel?: string;
  status?: string;
  from?: string;
  to?: string;
  search?: string;
}

export interface SalesLedgerSummaryParams {
  channel?: string;
  from?: string;
  to?: string;
}
