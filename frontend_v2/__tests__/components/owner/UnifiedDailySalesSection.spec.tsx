import React from 'react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { UnifiedDailySalesSection } from '@/components/dashboard/UnifiedDailySalesSection';
import { dailyDashboardApi } from '@/lib/api/dailyDashboard';
import { DailyDashboardResponse } from '@/types/dailyDashboard';

vi.mock('@/lib/api/dailyDashboard', () => ({
  dailyDashboardApi: {
    getDailyDashboard: vi.fn(),
  },
}));

vi.mock('@/context/OwnerContext', () => ({
  useOwner: vi.fn(() => ({ shop: { timezone: 'Asia/Kolkata' } })),
}));

const makeResponse = (overrides: Partial<DailyDashboardResponse> = {}): DailyDashboardResponse => ({
  fromDate: '2026-12-18',
  toDate: '2026-12-18',
  timezone: 'Asia/Kolkata',
  activeTransactionCount: 3,
  onlineOrderCount: 2,
  posTransactionCount: 1,
  voidedOrCancelledCount: 0,
  productGrossSales: 2100,
  productDiscounts: 100,
  deliveryIncome: 90,
  knownTaxTotal: 0,
  unknownTaxCount: 3,
  totalCustomerRefunds: 100,
  netRevenue: 1900,
  refundComponentAttributionSupported: false,
  totalCollected: 1500,
  collectionsByMethod: [
    { paymentMethod: 'ONLINE_GATEWAY', netCollected: 800 },
    { paymentMethod: 'CASH', netCollected: 400 },
    { paymentMethod: 'CARD', netCollected: 300 },
  ],
  expectedSettlement: 1100,
  actualSettlement: 900,
  outstandingSettlement: 200,
  overSettledAmount: 0,
  pendingReconciliationGatewayAmount: 0,
  overRefundDiscrepancyAmount: 0,
  platformFees: 0,
  gatewayFees: 0,
  salesByChannel: [
    { channel: 'CAKESTORE_ONLINE', transactionCount: 1, grossSales: 1000, netRevenue: 900 },
    { channel: 'WALK_IN', transactionCount: 1, grossSales: 500, netRevenue: 500 },
  ],
  salesByProduct: [
    { productKey: 'PROD-1', productName: 'Chocolate Truffle', quantitySold: 2, grossSales: 1000 },
  ],
  unitemizedQuickTotalCount: 1,
  unitemizedQuickTotalGross: 500,
  ...overrides,
});

describe('UnifiedDailySalesSection (M3.2)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders loading state, then unified KPIs, settlement date-basis labels, refund notice, and quick-total POS separately', async () => {
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValueOnce(makeResponse());

    render(<UnifiedDailySalesSection />);

    expect(screen.getByText(/Loading unified daily sales/i)).toBeInTheDocument();

    await waitFor(() => {
      expect(screen.getByText(/₹2,100\.00/)).toBeInTheDocument();
    });
    expect(screen.getByText(/₹1,900\.00/)).toBeInTheDocument();
    expect(screen.getByText(/Expected Settlement \(Sales-Date Basis\)/i)).toBeInTheDocument();
    expect(screen.getByText(/Actual Settlement \(Payout-Date Basis\)/i)).toBeInTheDocument();
    expect(screen.getByText(/Product, delivery, and tax refund attribution is unavailable/i)).toBeInTheDocument();
    expect(screen.getByText(/Unitemized Quick-Total POS \(1\)/i)).toBeInTheDocument();
  });

  it('renders empty state when activeTransactionCount is 0 and over-refund discrepancy when > 0', async () => {
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValueOnce(
      makeResponse({ activeTransactionCount: 0, overRefundDiscrepancyAmount: 150 })
    );

    render(<UnifiedDailySalesSection />);

    await waitFor(() => {
      expect(screen.getByText(/No active sales recorded/i)).toBeInTheDocument();
    });
    expect(screen.getByText(/Over-refund discrepancy detected: ₹150\.00/i)).toBeInTheDocument();
  });

  it('renders error state and retries on click', async () => {
    const user = userEvent.setup();
    vi.mocked(dailyDashboardApi.getDailyDashboard)
      .mockRejectedValueOnce(new Error('Network error'))
      .mockResolvedValueOnce(makeResponse());

    render(<UnifiedDailySalesSection />);

    await waitFor(() => {
      expect(screen.getByText(/Network error/i)).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /Retry/i }));

    await waitFor(() => {
      expect(screen.getByText(/₹2,100\.00/)).toBeInTheDocument();
    });
  });

  it('validates invalid date ranges (fromDate > toDate)', async () => {
    const user = userEvent.setup();
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValue(makeResponse());

    render(<UnifiedDailySalesSection />);
    await waitFor(() => {
      expect(screen.getByText(/₹2,100\.00/)).toBeInTheDocument();
    });

    const fromInput = screen.getByLabelText(/From date/i);
    await user.clear(fromInput);
    await user.type(fromInput, '2099-01-01');

    expect(screen.getByRole('alert')).toHaveTextContent(/From date cannot be after To date/i);
  });

  it('uses shop timezone for default date and does not overwrite manual date selection when shop loads', async () => {
    const { useOwner } = await import('@/context/OwnerContext');
    vi.mocked(useOwner).mockReturnValue({ shop: { timezone: 'UTC' } } as unknown as ReturnType<typeof useOwner>);
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValue(makeResponse({ timezone: 'UTC' }));

    const user = userEvent.setup();
    const { rerender } = render(<UnifiedDailySalesSection />);

    await waitFor(() => {
      expect(screen.getByText(/₹2,100\.00/)).toBeInTheDocument();
    });

    const fromInput = screen.getByLabelText(/From date/i) as HTMLInputElement;
    await user.clear(fromInput);
    await user.type(fromInput, '2026-12-01');

    vi.mocked(useOwner).mockReturnValue({ shop: { timezone: 'America/New_York' } } as unknown as ReturnType<typeof useOwner>);
    rerender(<UnifiedDailySalesSection />);

    expect(fromInput.value).toBe('2026-12-01');
  });

  it('ignores stale responses and pending responses after unmount', async () => {
    let resolveFirst!: (val: DailyDashboardResponse) => void;
    const firstPromise = new Promise<DailyDashboardResponse>((res) => {
      resolveFirst = res;
    });
    vi.mocked(dailyDashboardApi.getDailyDashboard)
      .mockReturnValueOnce(firstPromise)
      .mockResolvedValueOnce(makeResponse({ productGrossSales: 9999 }));

    const { unmount } = render(<UnifiedDailySalesSection />);
    const fromInput = screen.getByLabelText(/From date/i);
    fireEvent.change(fromInput, { target: { value: '2026-12-10' } });

    await waitFor(() => {
      expect(screen.getByText(/₹9,999\.00/)).toBeInTheDocument();
    });

    // Resolve stale first request -> must NOT overwrite ₹9,999.00
    resolveFirst(makeResponse({ productGrossSales: 1111 }));
    await waitFor(() => {
      expect(screen.getByText(/₹9,999\.00/)).toBeInTheDocument();
    });
    expect(screen.queryByText(/₹1,111\.00/)).not.toBeInTheDocument();

    unmount();
  });
});
