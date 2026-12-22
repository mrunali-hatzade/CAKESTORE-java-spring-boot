import { apiClient, ApiError, getStoredToken } from './client';
import { ExternalOrderChannel } from '@/types/externalOrders';
import {
  ConfirmImportResponse,
  ImportBatchDetailResponse,
  ImportBatchListParams,
  ImportBatchSummaryDTO,
  ImportPreviewResponse,
  SalesImportType,
} from '@/types/externalSalesImport';
import { PageResponse } from '@/types/salesLedger';

const API_BASE_URL = process.env.NEXT_PUBLIC_API_URL || 'http://localhost:8080';

export const MAX_CSV_FILE_SIZE_BYTES = 5 * 1024 * 1024; // 5 MB

export function getImportErrorMessage(
  err: unknown,
  fallback = 'Unable to process CSV import.'
): string {
  if (err instanceof ApiError) {
    if (err.status === 401) {
      return 'Your session has expired. Please sign in again.';
    }
    if (err.status === 403) {
      return 'You do not have permission to import external sales for this bakery.';
    }
    if (err.status === 404) {
      return 'The requested import batch was not found.';
    }
    if (err.status === 409) {
      const data = err.data as Record<string, unknown> | undefined;
      const msg = typeof data?.message === 'string' ? data.message : '';
      return msg || 'Another confirmation is already in progress or this batch cannot be confirmed.';
    }
    if (err.status >= 500) {
      return 'A temporary server error occurred. Your valid rows are preserved — you can retry confirmation.';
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

export const externalSalesImportApi = {
  downloadTemplate: async (type: SalesImportType): Promise<void> => {
    const token = getStoredToken();
    const res = await fetch(
      `${API_BASE_URL}/api/owner/sales-ledger/imports/template?type=${encodeURIComponent(type)}`,
      {
        method: 'GET',
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      }
    );

    if (!res.ok) {
      throw new ApiError(res.status, `Failed to download ${type.toLowerCase()} CSV template.`);
    }

    const blob = await res.blob();
    const filename =
      type === 'REFUNDS'
        ? 'cakestore-external-refunds-template.csv'
        : 'cakestore-external-sales-template.csv';
    const url = window.URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.setAttribute('download', filename);
    document.body.appendChild(link);
    link.click();
    link.parentNode?.removeChild(link);
    window.URL.revokeObjectURL(url);
  },

  previewImport: async (
    file: File,
    sourceChannel: ExternalOrderChannel,
    importType: SalesImportType
  ): Promise<ImportPreviewResponse> => {
    const formData = new FormData();
    formData.append('file', file);
    formData.append('sourceChannel', sourceChannel);
    formData.append('importType', importType);

    return apiClient.post<ImportPreviewResponse>('/api/owner/sales-ledger/imports/preview', formData);
  },

  confirmImport: async (
    batchId: number,
    idempotencyKey?: string
  ): Promise<ConfirmImportResponse> => {
    return apiClient.post<ConfirmImportResponse>(
      `/api/owner/sales-ledger/imports/${batchId}/confirm`,
      idempotencyKey ? { idempotencyKey } : {}
    );
  },

  listImportBatches: async (
    params: ImportBatchListParams = {}
  ): Promise<PageResponse<ImportBatchSummaryDTO>> => {
    const cleaned: Record<string, string | number> = {
      page: params.page ?? 0,
      size: params.size ?? 10,
    };
    if (params.importType) cleaned.importType = params.importType;
    if (params.status) cleaned.status = params.status;
    if (params.channel) cleaned.channel = params.channel;
    if (params.from) cleaned.from = params.from;
    if (params.to) cleaned.to = params.to;

    return apiClient.get<PageResponse<ImportBatchSummaryDTO>>('/api/owner/sales-ledger/imports', {
      params: cleaned,
    });
  },

  getImportBatchDetail: async (batchId: number): Promise<ImportBatchDetailResponse> => {
    return apiClient.get<ImportBatchDetailResponse>(`/api/owner/sales-ledger/imports/${batchId}`);
  },
};
