import { apiClient, ApiError } from './client';
import {
  CorrectPosSaleRequest,
  CreateManualPosSaleRequest,
  PosProductOptionDTO,
  PosSaleDetailDTO,
  PosSalesListParams,
  PosSalesPage,
  RecordCollectionRequest,
  RefundPosSaleRequest,
  VoidPosSaleRequest,
} from '@/types/pos';

export function getPosErrorMessage(err: unknown, fallback = 'Unable to complete POS action.'): string {
  if (err instanceof ApiError) {
    if (err.status === 401) return 'Your session has expired. Please sign in again.';
    if (err.status === 403) return 'You do not have permission to access POS for this bakery.';
    if (err.status === 404) return 'The requested POS sale was not found.';
    if (err.status >= 500) return 'A server error occurred while processing the POS request. Please try again.';
    const data = err.data as Record<string, unknown> | undefined;
    const msg =
      (typeof data?.message === 'string' && data.message) ||
      (typeof data?.error === 'string' && data.error) ||
      err.message;
    if (msg && !msg.includes('Exception') && !msg.includes('java.')) {
      return msg;
    }
  }
  if (err instanceof Error && err.message) return err.message;
  return fallback;
}

function cleanParams(params: Record<string, string | number | undefined>): Record<string, string | number> {
  const cleaned: Record<string, string | number> = {};
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== '') cleaned[k] = v;
  }
  return cleaned;
}

export const posApi = {
  listProducts: async (): Promise<PosProductOptionDTO[]> => {
    return apiClient.get<PosProductOptionDTO[]>('/api/owner/pos/products');
  },

  createSale: async (payload: CreateManualPosSaleRequest): Promise<PosSaleDetailDTO> => {
    return apiClient.post<PosSaleDetailDTO>('/api/owner/pos/sales', payload);
  },

  recordCollection: async (saleId: number, payload: RecordCollectionRequest): Promise<PosSaleDetailDTO> => {
    return apiClient.post<PosSaleDetailDTO>(`/api/owner/pos/sales/${saleId}/collections`, payload);
  },

  cancelSale: async (saleId: number, payload: VoidPosSaleRequest): Promise<PosSaleDetailDTO> => {
    return apiClient.post<PosSaleDetailDTO>(`/api/owner/pos/sales/${saleId}/cancel`, payload);
  },

  refundSale: async (saleId: number, payload: RefundPosSaleRequest): Promise<PosSaleDetailDTO> => {
    return apiClient.post<PosSaleDetailDTO>(`/api/owner/pos/sales/${saleId}/refund`, payload);
  },

  correctSale: async (saleId: number, payload: CorrectPosSaleRequest): Promise<PosSaleDetailDTO> => {
    return apiClient.post<PosSaleDetailDTO>(`/api/owner/pos/sales/${saleId}/correct`, payload);
  },

  listSales: async (params: PosSalesListParams = {}): Promise<PosSalesPage> => {
    return apiClient.get<PosSalesPage>('/api/owner/pos/sales', {
      params: cleanParams({
        page: params.page ?? 0,
        size: params.size ?? 10,
        channel: params.channel,
        status: params.status,
        from: params.from,
        to: params.to,
        search: params.search,
      }),
    });
  },

  getSaleDetail: async (saleId: number): Promise<PosSaleDetailDTO> => {
    return apiClient.get<PosSaleDetailDTO>(`/api/owner/pos/sales/${saleId}`);
  },
};
