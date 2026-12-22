import { PageResponse } from './salesLedger';

export type ExternalOrderChannel =
  | 'ZOMATO'
  | 'SWIGGY'
  | 'WHATSAPP'
  | 'PHONE'
  | 'WALK_IN'
  | 'OTHER';

export type ExternalOrderEntryMode =
  | 'ITEMIZED_CATALOG'
  | 'ITEMIZED_CUSTOM'
  | 'QUICK_TOTAL';

export type ExternalPaymentMethod = 'CASH' | 'UPI' | 'CARD' | 'OTHER';

export type ExternalCollectionSource =
  | 'BAKERY_DIRECT'
  | 'ZOMATO'
  | 'SWIGGY'
  | 'ONLINE_GATEWAY'
  | 'AGGREGATOR'
  | 'OTHER_AGGREGATOR';

export type ExternalPrepStatus =
  | 'NEW'
  | 'ACCEPTED'
  | 'PREPARING'
  | 'READY'
  | 'COMPLETED'
  | 'CANCELLED';

export interface ExternalOrderItemRequest {
  productId?: number | null;
  variantId?: number | null;
  addonIds?: number[];
  customItemName?: string;
  quantity: number;
  unitPrice?: number;
  discountAmount?: number;
}

export interface ExternalOrderCollectionRequest {
  collectionSource?: ExternalCollectionSource;
  paymentMethod: ExternalPaymentMethod;
  amount: number;
  paymentReference?: string;
  idempotencyKey?: string;
}

export interface CreateExternalOrderRequest {
  sourceChannel: ExternalOrderChannel;
  orderEntryMode: ExternalOrderEntryMode;
  externalReference?: string;
  idempotencyKey?: string;
  saleDate?: string;
  grossAmount?: number;
  discountAmount?: number;
  taxAmount?: number | null;
  deliveryCharge?: number;
  platformFeeAmount?: number;
  gatewayFeeAmount?: number;
  customerName?: string;
  customerPhone?: string;
  notes?: string;
  fulfillmentType?: string;
  externalPlatformStatus?: string;
  items?: ExternalOrderItemRequest[];
  collections?: ExternalOrderCollectionRequest[];
}

export interface UpdateExternalPrepStatusRequest {
  prepStatus: ExternalPrepStatus;
  reason?: string;
}

export interface ExternalOrderItemDTO {
  id: number;
  productId: number | null;
  variantId: number | null;
  productNameSnapshot: string;
  variantNameSnapshot: string | null;
  addonsSnapshot: string | null;
  quantity: number;
  unitPrice: number;
  discountAmount: number;
  lineTotal: number;
}

export interface ExternalOrderCollectionDTO {
  id: number;
  collectionSource: ExternalCollectionSource | string;
  settlementProvider: string | null;
  paymentMethod: ExternalPaymentMethod | string;
  amount: number;
  paymentReference: string | null;
  collectedAt: string;
  idempotencyKey: string | null;
}

export interface ExternalOrderFulfillmentDTO {
  id: number;
  prepStatus: ExternalPrepStatus;
  fulfillmentType: string | null;
  externalPlatformStatus: string | null;
  notes: string | null;
  acceptedAt: string | null;
  preparingAt: string | null;
  readyAt: string | null;
  completedAt: string | null;
  cancelledAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface ExternalOrderResponse {
  salesEntryId: number;
  sourceChannel: ExternalOrderChannel | string;
  orderEntryMode: ExternalOrderEntryMode | string;
  entryMode: string;
  externalReference: string | null;
  saleDate: string;
  status: string;
  customerName: string | null;
  customerPhone: string | null;
  grossAmount: number;
  discountAmount: number;
  taxAmount: number | null;
  deliveryCharge: number;
  customerPayable: number;
  platformFeeAmount: number;
  gatewayFeeAmount: number;
  netRevenue: number;
  collectedAmount: number;
  expectedSettlementAmount: number;
  bakeryDirectCollected: number;
  aggregatorCollected: number;
  cardAcquirerCollected: number;
  expectedAggregatorSettlement: number;
  expectedCardAcquirerSettlement: number;
  currency: string;
  fulfillment: ExternalOrderFulfillmentDTO | null;
  items: ExternalOrderItemDTO[];
  collections: ExternalOrderCollectionDTO[];
}

export interface ExternalOrderListParams {
  page?: number;
  size?: number;
  prepStatus?: ExternalPrepStatus | '';
  channel?: ExternalOrderChannel | '';
  from?: string;
  to?: string;
}

export type ExternalOrderPage = PageResponse<ExternalOrderResponse>;
