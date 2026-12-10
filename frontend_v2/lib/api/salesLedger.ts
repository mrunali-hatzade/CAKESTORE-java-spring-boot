import { apiClient, ApiError } from './client';
import {
  ChannelOptionDTO,
  PageResponse,
  ReconcileOrdersResponseDTO,
  SalesEntryDetailDTO,
  SalesEntrySummaryDTO,
  SalesLedgerListParams,
  SalesLedgerSummaryDTO,
  SalesLedgerSummaryParams,
  SettlementBatchDetailDTO,
  SettlementBatchSummaryDTO,
} from '@/types/salesLedger';

export function getSalesLedgerErrorMessage(
  err: unknown,
  fallback = 'Unable to load sales ledger data.'
): string {
  if (err instanceof ApiError) {
    if (err.status === 401) {
      return 'Your session has expired. Please sign in again.';
    }
    if (err.status === 403) {
      return 'You do not have permission to view the sales ledger for this bakery.';
    }
    if (err.status === 404) {
      return 'The requested sales ledger or settlement record was not found.';
    }
    if (err.status >= 500) {
      return 'A server error occurred while loading sales ledger data. Please try again.';
    }
    if (err.status === 400) {
      const data = err.data as Record<string, unknown> | undefined;
      const msg =
        (typeof data?.message === 'string' && data.message) ||
        (typeof data?.error === 'string' && data.error) ||
        err.message;
      if (msg && !msg.includes('Exception') && !msg.includes('java.')) {
        return msg;
      }
      return 'Invalid filter or pagination parameters.';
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

export const salesLedgerApi = {
  listEntries: async (params: SalesLedgerListParams = {}): Promise<PageResponse<SalesEntrySummaryDTO>> => {
    return apiClient.get<PageResponse<SalesEntrySummaryDTO>>('/api/owner/sales-ledger', {
      params: cleanParams({
        page: params.page ?? 0,
        size: params.size ?? 20,
        sortBy: params.sortBy ?? 'saleDate',
        sortDir: params.sortDir ?? 'DESC',
        channel: params.channel,
        status: params.status,
        from: params.from,
        to: params.to,
        search: params.search,
      }),
    });
  },

  getEntryDetail: async (id: number): Promise<SalesEntryDetailDTO> => {
    return apiClient.get<SalesEntryDetailDTO>(`/api/owner/sales-ledger/${id}`);
  },

  getSummary: async (params: SalesLedgerSummaryParams = {}): Promise<SalesLedgerSummaryDTO> => {
    return apiClient.get<SalesLedgerSummaryDTO>('/api/owner/sales-ledger/summary', {
      params: cleanParams({
        channel: params.channel,
        from: params.from,
        to: params.to,
      }),
    });
  },

  getChannels: async (): Promise<ChannelOptionDTO[]> => {
    return apiClient.get<ChannelOptionDTO[]>('/api/owner/sales-ledger/channels');
  },

  listSettlements: async (page = 0, size = 20): Promise<PageResponse<SettlementBatchSummaryDTO>> => {
    return apiClient.get<PageResponse<SettlementBatchSummaryDTO>>('/api/owner/sales-ledger/settlements', {
      params: { page, size },
    });
  },

  getSettlementDetail: async (id: number): Promise<SettlementBatchDetailDTO> => {
    return apiClient.get<SettlementBatchDetailDTO>(`/api/owner/sales-ledger/settlements/${id}`);
  },

  reconcileOrders: async (): Promise<ReconcileOrdersResponseDTO> => {
    return apiClient.post<ReconcileOrdersResponseDTO>('/api/owner/sales-ledger/reconcile-orders');
  },
};
