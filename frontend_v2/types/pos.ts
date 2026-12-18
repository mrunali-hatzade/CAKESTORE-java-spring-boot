import { PageResponse } from './salesLedger';

export type PosEntryMode = 'QUICK_TOTAL' | 'ITEM_WISE';
export type PosSourceChannel = 'WALK_IN' | 'WHATSAPP' | 'PHONE';
export type PosPaymentMethod = 'CASH' | 'UPI' | 'CARD' | 'OTHER';

export interface PosSaleItemRequest {
  productId: number;
  variantId?: number | null;
  addonIds?: number[];
  quantity: number;
  discountAmount?: number;
}

export interface RecordCollectionRequest {
  paymentMethod: PosPaymentMethod;
  amount: number;
  paymentReference?: string;
  idempotencyKey?: string;
}

export interface CreateManualPosSaleRequest {
  sourceChannel: PosSourceChannel;
  entryMode: PosEntryMode;
  customerName?: string;
  customerPhone?: string;
  grossAmount?: number;
  discountAmount?: number;
  taxAmount?: number | null;
  idempotencyKey?: string;
  items?: PosSaleItemRequest[];
  collections?: RecordCollectionRequest[];
}

export interface VoidPosSaleRequest {
  reason: string;
  idempotencyKey?: string;
}

export interface RefundPosSaleRequest {
  amount: number;
  reason: string;
  idempotencyKey?: string;
}

export interface CorrectPosSaleRequest {
  amountDelta: number;
  reason: string;
  idempotencyKey?: string;
}

export interface PosSaleItemSnapshotDTO {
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

export interface PosCollectionEventDTO {
  id: number;
  paymentMethod: PosPaymentMethod;
  amount: number;
  paymentReference: string | null;
  collectedAt: string;
  idempotencyKey: string | null;
}

export interface PosAdjustmentEventDTO {
  id: number;
  adjustmentType: string;
  amount: number;
  reason: string | null;
  createdAt: string;
}

export interface PosSaleSummaryDTO {
  id: number;
  sourceChannel: string;
  entryMode: string | null;
  customerName: string | null;
  customerPhone: string | null;
  saleDate: string;
  status: string;
  grossAmount: number;
  discountAmount: number;
  taxAmount: number | null;
  refundAmount: number;
  netRevenue: number;
  collectedAmount: number;
  currency: string;
}

export interface PosSaleDetailDTO {
  sale: PosSaleSummaryDTO;
  items: PosSaleItemSnapshotDTO[];
  collections: PosCollectionEventDTO[];
  adjustments: PosAdjustmentEventDTO[];
}

export interface PosVariantOptionDTO {
  id: number;
  name: string;
  price: number;
}

export interface PosAddonOptionDTO {
  id: number;
  name: string;
  price: number;
}

export interface PosProductOptionDTO {
  id: number;
  name: string;
  price: number;
  availability: boolean;
  variants: PosVariantOptionDTO[];
  addons: PosAddonOptionDTO[];
}

export interface PosSalesListParams {
  page?: number;
  size?: number;
  channel?: string;
  status?: string;
  from?: string;
  to?: string;
  search?: string;
}

export type PosSalesPage = PageResponse<PosSaleSummaryDTO>;
