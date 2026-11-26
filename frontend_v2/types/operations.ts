export interface DailyOperationsSummary {
  selectedDate: string;
  shopTimezone: string;
  bookedOrdersCount: number;
  bookedOrdersGrossValue: number;
  scheduledFulfillmentCount: number;
  scheduledDeliveriesCount: number;
  scheduledPickupsCount: number;
  pendingFulfillmentCount: number;
  completedFulfillmentCount: number;
  fulfilledOrdersValue: number;
  paymentsCollected: number | null;
  paymentsCollectedSupported: boolean;
  paymentCollectionNote?: string;
  outstandingBalance: number | null;
  outstandingBalanceSupported: boolean;
  balanceCalculationNote?: string;
  unpaidOrdersCount: number;
}

export interface DailyFulfillmentItem {
  id: number;
  orderNumber: string;
  customerName: string;
  customerPhone?: string;
  customerEmail?: string;
  isDelivery: boolean;
  fulfillmentMethod: string;
  deliveryAddress?: string;
  deliveryTimeSlot: string;
  deliveryDate: string;
  orderStatus: string;
  paymentStatus: string;
  paymentMethod?: string;
  orderSource: string;
  totalAmount: number;
  itemCount: number;
  summaryText: string;
  cakeMessage?: string;
  createdAt: string;
}
