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
}
