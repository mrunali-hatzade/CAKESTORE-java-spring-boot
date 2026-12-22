import { apiClient, ApiError } from './client';
import {
  CreateExternalOrderRequest,
  ExternalOrderListParams,
  ExternalOrderPage,
  ExternalOrderResponse,
  UpdateExternalPrepStatusRequest,
} from '@/types/externalOrders';

export function getExternalOrderErrorMessage(
  err: unknown,
  fallback = 'Unable to complete external order action.'
): string {
  if (err instanceof ApiError) {
    if (err.status === 401) {
      return 'Your session has expired. Please sign in again.';
    }
    if (err.status === 403) {
      return 'You do not have permission to manage external orders for this bakery.';
    }
    if (err.status === 404) {
      return 'The requested external order was not found.';
    }
    if (err.status >= 500) {
      return 'A server error occurred while processing the external order. Please try again.';
    }
    const data = err.data as Record<string, unknown> | undefined;
    const msg =
      (typeof data?.message === 'string' && data.message) ||
      (typeof data?.error === 'string' && data.error) ||
      err.message;
    if (msg && !msg.includes('Exception') && !msg.includes('java.')) {
      return msg;
    }
  }
  if (err instanceof Error && err.message) {
    return err.message;
  }
  return fallback;
}

function cleanParams(params: Record<string, string | number | undefined>): Record<string, string | number> {
  const cleaned: Record<string, string | number> = {};
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== '') {
      cleaned[k] = v;
    }
  }
  return cleaned;
}

export const externalOrdersApi = {
  createExternalOrder: async (payload: CreateExternalOrderRequest): Promise<ExternalOrderResponse> => {
    return apiClient.post<ExternalOrderResponse>('/api/owner/sales-ledger/external-orders', payload);
  },

  listExternalOrders: async (params: ExternalOrderListParams = {}): Promise<ExternalOrderPage> => {
    return apiClient.get<ExternalOrderPage>('/api/owner/sales-ledger/external-orders', {
      params: cleanParams({
        page: params.page ?? 0,
        size: params.size ?? 20,
        prepStatus: params.prepStatus,
        channel: params.channel,
        from: params.from,
        to: params.to,
      }),
    });
  },

  getExternalOrder: async (salesEntryId: number): Promise<ExternalOrderResponse> => {
    return apiClient.get<ExternalOrderResponse>(`/api/owner/sales-ledger/external-orders/${salesEntryId}`);
  },

  updatePreparationStatus: async (
    salesEntryId: number,
    payload: UpdateExternalPrepStatusRequest
  ): Promise<ExternalOrderResponse> => {
    return apiClient.patch<ExternalOrderResponse>(
      `/api/owner/sales-ledger/external-orders/${salesEntryId}/preparation-status`,
      payload
    );
  },
};
