export type RefundStatus =
  | 'REQUESTED'
  | 'APPROVED'
  | 'PROCESSING'
  | 'PARTIALLY_SETTLED'
  | 'SETTLED'
  | 'FAILED'
  | 'CANCELLED'
  | 'REJECTED';

export type RefundMethod = 'CASH' | 'MANUAL_UPI' | 'GATEWAY_REFUND';

export type OfflineRefundMethod = 'CASH' | 'MANUAL_UPI';

export interface OwnerRefundResponse {
  id: number;
  refundRef: string;
  orderId: number | null;
  orderNumber: string | null;
  originalCollectionId: number;
  requestedAmount: number;
  currency: string;
  refundMethod: RefundMethod | string;
  status: RefundStatus | string;
  reason: string;
  rejectionReason?: string | null;
  failureMessage?: string | null;
  gatewayRefundId?: string | null;
  idempotencyKey: string;
  approvedByUserId?: number | null;
  rejectedByUserId?: number | null;
  createdAt: string;
  updatedAt: string;
}

export interface InitiateRefundPayload {
  orderId: number;
  originalCollectionId?: number;
  amount: number;
  refundMethod: OfflineRefundMethod;
  reason: string;
  idempotencyKey?: string;
  externalReference?: string;
}

export interface RejectRefundPayload {
  rejectionReason: string;
}

export interface CustomerRefundItem {
  refundRef: string;
  requestedAmount: number;
  status: RefundStatus | string;
  reason: string;
  rejectionReason?: string | null;
  refundMethod: RefundMethod | string;
  createdAt: string;
  updatedAt: string;
}

export interface CustomerRefundStatusResponse {
  orderNumber: string;
  orderStatus: string;
  financialStatus: string;
  totalOrderAmount: number;
  settledCollections: number;
  settledRefunds: number;
  refundableCapacity: number;
  refundRequests: CustomerRefundItem[];
}

export interface CustomerRefundRequestPayload {
  amount: number;
  reason: string;
  idempotencyKey?: string;
}

