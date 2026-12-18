import { apiClient } from './client';
import { DailyDashboardResponse } from '@/types/dailyDashboard';

export interface DailyDashboardParams {
  fromDate?: string;
  toDate?: string;
}

export const dailyDashboardApi = {
  getDailyDashboard: async (params?: DailyDashboardParams): Promise<DailyDashboardResponse> => {
    const query = new URLSearchParams();
    if (params?.fromDate) query.set('fromDate', params.fromDate);
    if (params?.toDate) query.set('toDate', params.toDate);
    const qs = query.toString();
    return apiClient.get<DailyDashboardResponse>(
      `/api/owner/dashboard/daily${qs ? `?${qs}` : ''}`
    );
  },
};
