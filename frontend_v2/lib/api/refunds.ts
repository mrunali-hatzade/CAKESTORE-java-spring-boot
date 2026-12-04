import { apiClient, ApiError } from './client';
import {
  CustomerRefundRequestPayload,
  CustomerRefundStatusResponse,
  InitiateRefundPayload,
  OwnerRefundResponse,
  RejectRefundPayload,
} from '@/types/refund';

export function getRefundErrorMessage(err: unknown, fallback = 'Unable to complete refund action.'): string {
  if (err instanceof ApiError) {
    if (err.status === 401) {
      return 'Your session has expired. Please sign in again.';
    }
    if (err.status === 403) {
      return 'You do not have permission to manage refunds for this bakery.';
    }
    if (err.status === 404) {
      return 'The requested refund record or order was not found.';
    }
    if (err.status >= 500) {
      return 'A server error occurred while processing the refund request. Please try again.';
    }
    if (err.status === 400 || err.status === 409) {
      const data = err.data as Record<string, unknown> | undefined;
      const msg =
        (typeof data?.error === 'string' && data.error) ||
        (typeof data?.message === 'string' && data.message) ||
        err.message;
      if (msg && !msg.includes('Exception') && !msg.includes('java.')) {
        return msg;
      }
      return err.status === 409
        ? 'This refund state has already changed. Please refresh and try again.'
        : 'The refund request could not be validated. Check the amount and status.';
    }
  }
  if (err instanceof Error && err.message) {
    return err.message;
  }
  return fallback;
}

export const refundsApi = {
  getShopRefunds: async (): Promise<OwnerRefundResponse[]> => {
    return apiClient.get<OwnerRefundResponse[]>('/api/owner/refunds');
  },

  getOrderRefunds: async (orderId: number): Promise<OwnerRefundResponse[]> => {
    return apiClient.get<OwnerRefundResponse[]>(`/api/owner/refunds/orders/${orderId}`);
  },

  initiateRefund: async (payload: InitiateRefundPayload): Promise<OwnerRefundResponse> => {
    return apiClient.post<OwnerRefundResponse>('/api/owner/refunds', payload);
  },

  approveRefund: async (refundId: number): Promise<OwnerRefundResponse> => {
    return apiClient.post<OwnerRefundResponse>(`/api/owner/refunds/${refundId}/approve`);
  },

  rejectRefund: async (refundId: number, payload: RejectRefundPayload): Promise<OwnerRefundResponse> => {
    return apiClient.post<OwnerRefundResponse>(`/api/owner/refunds/${refundId}/reject`, payload);
  },

  cancelRefund: async (refundId: number): Promise<OwnerRefundResponse> => {
    return apiClient.post<OwnerRefundResponse>(`/api/owner/refunds/${refundId}/cancel`);
  },

  dispatchRefund: async (refundId: number, externalReference?: string): Promise<OwnerRefundResponse> => {
    return apiClient.post<OwnerRefundResponse>(`/api/owner/refunds/${refundId}/dispatch`, undefined, {
      params: externalReference ? { externalReference } : undefined,
    });
  },

  reconcileRefund: async (refundId: number): Promise<OwnerRefundResponse> => {
    return apiClient.post<OwnerRefundResponse>(`/api/owner/refunds/${refundId}/reconcile`);
  },

  getCustomerRefundStatus: async (orderNumber: string): Promise<CustomerRefundStatusResponse> => {
    return apiClient.get<CustomerRefundStatusResponse>(
      `/api/storefront/orders/${encodeURIComponent(orderNumber)}/refund-status`
    );
  },

  submitCustomerRefundRequest: async (
    orderNumber: string,
    payload: CustomerRefundRequestPayload
  ): Promise<CustomerRefundStatusResponse> => {
    return apiClient.post<CustomerRefundStatusResponse>(
      `/api/storefront/orders/${encodeURIComponent(orderNumber)}/refund-request`,
      payload
    );
  },
};
