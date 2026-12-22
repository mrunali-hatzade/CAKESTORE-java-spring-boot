export interface CollectionMethodItem {
  paymentMethod: string;
  netCollected: number;
}

export interface ChannelBreakdownItem {
  channel: string;
  transactionCount: number;
  grossSales: number;
  netRevenue: number;
}

export interface ProductPerformanceItem {
  productKey: string;
  productName: string;
  quantitySold: number;
  grossSales: number;
}

export interface DailyDashboardResponse {
  fromDate: string;
  toDate: string;
  timezone: string;
  activeTransactionCount: number;
  onlineOrderCount: number;
  posTransactionCount: number;
  voidedOrCancelledCount: number;
  productGrossSales: number;
  productDiscounts: number;
  deliveryIncome: number;
  knownTaxTotal: number;
  unknownTaxCount: number;
  totalCustomerRefunds: number;
  netRevenue: number;
  refundComponentAttributionSupported: boolean;
  totalCollected: number;
  collectionsByMethod: CollectionMethodItem[];
  expectedSettlement: number;
  actualSettlement: number;
  outstandingSettlement: number;
  overSettledAmount: number;
  pendingReconciliationGatewayAmount: number;
  overRefundDiscrepancyAmount: number;
  platformFees: number;
  gatewayFees: number;
  salesByChannel: ChannelBreakdownItem[];
  salesByProduct: ProductPerformanceItem[];
  unitemizedQuickTotalCount: number;
  unitemizedQuickTotalGross: number;
  // Stage 2.2 Category-Split Collections (Collection-Date Basis)
  bakeryDirectCollected?: number;
  aggregatorCollected?: number;
  cardAcquirerCollected?: number;
  unknownLegacyCollected?: number;
  // Stage 2.2 Category-Split Expected Settlements (Sale-Date Basis)
  expectedAggregatorSettlement?: number;
  expectedCardAcquirerSettlement?: number;
  // Stage 2.2 Category-Split Actual Settlements (Payout-Date Basis)
  actualAggregatorSettlement?: number;
  actualCardAcquirerSettlement?: number;
  // Stage 2.2 Category-Split Reconciliation
  outstandingAggregatorSettlement?: number;
  outstandingCardAcquirerSettlement?: number;
  overSettledAggregatorAmount?: number;
  overSettledCardAcquirerAmount?: number;
  // Stage 2.2 Legacy Fee Visibility
  unresolvedLegacyFeeEntryCount?: number;
}
