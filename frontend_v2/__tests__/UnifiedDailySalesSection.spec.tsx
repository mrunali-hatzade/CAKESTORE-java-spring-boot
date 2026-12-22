import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { UnifiedDailySalesSection } from '@/components/dashboard/UnifiedDailySalesSection';
import { dailyDashboardApi } from '@/lib/api/dailyDashboard';
import { DailyDashboardResponse } from '@/types/dailyDashboard';

vi.mock('@/lib/api/dailyDashboard', () => ({
  dailyDashboardApi: {
    getDailyDashboard: vi.fn(),
  },
}));

vi.mock('@/context/OwnerContext', () => ({
  useOwner: () => ({
    shop: { id: 1, timezone: 'Asia/Kolkata' },
  }),
}));

const baseResponse: DailyDashboardResponse = {
  fromDate: '2026-12-21',
  toDate: '2026-12-21',
  timezone: 'Asia/Kolkata',
  activeTransactionCount: 5,
  onlineOrderCount: 2,
  posTransactionCount: 3,
  voidedOrCancelledCount: 0,
  productGrossSales: 2000,
  productDiscounts: 100,
  deliveryIncome: 50,
  knownTaxTotal: 90,
  unknownTaxCount: 0,
  totalCustomerRefunds: 0,
  netRevenue: 1900,
  refundComponentAttributionSupported: true,
  totalCollected: 1700,
  collectionsByMethod: [
    { paymentMethod: 'CASH', netCollected: 500 },
    { paymentMethod: 'CARD', netCollected: 700 },
    { paymentMethod: 'OTHER', netCollected: 500 },
  ],
  expectedSettlement: 1060,
  actualSettlement: 1400,
  outstandingSettlement: 0,
  overSettledAmount: 340,
  pendingReconciliationGatewayAmount: 0,
  overRefundDiscrepancyAmount: 0,
  platformFees: 120,
  gatewayFees: 30,
  salesByChannel: [{ channel: 'WALK_IN', transactionCount: 3, grossSales: 1200, netRevenue: 1100 }],
  salesByProduct: [{ productKey: 'PROD-1', productName: 'Truffle Cake', quantitySold: 2, grossSales: 1000 }],
  unitemizedQuickTotalCount: 0,
  unitemizedQuickTotalGross: 0,
  bakeryDirectCollected: 1000,
  aggregatorCollected: 700,
  cardAcquirerCollected: 700,
  unknownLegacyCollected: 0,
  expectedAggregatorSettlement: 820,
  expectedCardAcquirerSettlement: 240,
  actualAggregatorSettlement: 900,
  actualCardAcquirerSettlement: 140,
  outstandingAggregatorSettlement: 0,
  outstandingCardAcquirerSettlement: 100,
  overSettledAggregatorAmount: 80,
  overSettledCardAcquirerAmount: 0,
  unresolvedLegacyFeeEntryCount: 0,
};

describe('UnifiedDailySalesSection Stage 2.3', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders category-split collections with card-acquirer nested under bakery-direct and hides zero unknown legacy', async () => {
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValue(baseResponse);

    render(<UnifiedDailySalesSection />);

    await waitFor(() => {
      expect(screen.getByText('Collection by Source')).toBeInTheDocument();
    });

    expect(screen.getByText('Bakery-Direct Collected')).toBeInTheDocument();
    expect(screen.getByText('Includes Card-Acquirer (subset)')).toBeInTheDocument();
    expect(screen.getByText('Aggregator Collected')).toBeInTheDocument();
    expect(screen.queryByText('Unknown Legacy Collected')).not.toBeInTheDocument();

    // Subset row is nested inside Bakery-Direct block with border-l-2 indentation
    const subsetRow = screen.getByText('Includes Card-Acquirer (subset)').closest('div');
    expect(subsetRow?.className).toContain('border-l-2');

    // Existing combined totals remain visible
    expect(screen.getByText('Expected Settlement (Sales-Date Basis)')).toBeInTheDocument();
    expect(screen.getByText('Actual Settlement (Payout-Date Basis)')).toBeInTheDocument();
    expect(screen.getByText('Outstanding Settlement')).toBeInTheDocument();
    expect(screen.getByText('Over-Settled Amount')).toBeInTheDocument();

    // Category-split settlement sections
    expect(screen.getByText('Aggregator Settlement')).toBeInTheDocument();
    expect(screen.getByText('Card-Acquirer Settlement')).toBeInTheDocument();
    expect(screen.getByText('₹820.00')).toBeInTheDocument();
    expect(screen.getByText('₹900.00')).toBeInTheDocument();
    expect(screen.getByText('₹240.00')).toBeInTheDocument();
    expect(screen.getByText('₹140.00')).toBeInTheDocument();
    expect(screen.getByText('₹100.00')).toBeInTheDocument();

    // Aggregator over-settled (80) is shown; Card-Acquirer over-settled (0) is hidden
    expect(screen.getByText('₹80.00')).toBeInTheDocument();
    expect(screen.getAllByText('Over-settled')).toHaveLength(1);

    // Legacy warning hidden when count is 0
    expect(screen.queryByText(/unresolved fee attribution/i)).not.toBeInTheDocument();
  });

  it('shows Unknown Legacy Collected and legacy fee warning when positive', async () => {
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValue({
      ...baseResponse,
      unknownLegacyCollected: 75,
      overSettledAggregatorAmount: 0,
      overSettledCardAcquirerAmount: 25,
      unresolvedLegacyFeeEntryCount: 3,
    });

    render(<UnifiedDailySalesSection />);

    await waitFor(() => {
      expect(screen.getByText('Unknown Legacy Collected')).toBeInTheDocument();
    });

    expect(screen.getByText('₹75.00')).toBeInTheDocument();
    expect(screen.getByText('₹25.00')).toBeInTheDocument();
    expect(
      screen.getByText(/3 historical sales entries have unresolved fee attribution/i)
    ).toBeInTheDocument();
  });

  it('handles missing/null Stage 2.2 fields safely as zero', async () => {
    const partialPayload = {
      ...baseResponse,
      bakeryDirectCollected: undefined,
      aggregatorCollected: undefined,
      cardAcquirerCollected: undefined,
      unknownLegacyCollected: undefined,
      expectedAggregatorSettlement: undefined,
      expectedCardAcquirerSettlement: undefined,
      actualAggregatorSettlement: undefined,
      actualCardAcquirerSettlement: undefined,
      outstandingAggregatorSettlement: undefined,
      outstandingCardAcquirerSettlement: undefined,
      overSettledAggregatorAmount: undefined,
      overSettledCardAcquirerAmount: undefined,
      unresolvedLegacyFeeEntryCount: undefined,
    } as unknown as DailyDashboardResponse;

    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValue(partialPayload);

    render(<UnifiedDailySalesSection />);

    await waitFor(() => {
      expect(screen.getByText('Collection by Source')).toBeInTheDocument();
    });

    expect(screen.queryByText('Unknown Legacy Collected')).not.toBeInTheDocument();
    expect(screen.queryByText(/unresolved fee attribution/i)).not.toBeInTheDocument();
    expect(screen.getAllByText('₹0.00').length).toBeGreaterThanOrEqual(8);
  });

  it('renders loading, error, and empty states properly', async () => {
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockRejectedValueOnce(new Error('Network failure'));

    render(<UnifiedDailySalesSection />);

    expect(screen.getByText('Loading unified daily sales...')).toBeInTheDocument();

    await waitFor(() => {
      expect(screen.getByText('Network failure')).toBeInTheDocument();
    });
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('renders empty state when activeTransactionCount is zero', async () => {
    vi.mocked(dailyDashboardApi.getDailyDashboard).mockResolvedValue({
      ...baseResponse,
      activeTransactionCount: 0,
    });

    render(<UnifiedDailySalesSection />);

    await waitFor(() => {
      expect(screen.getByText(/No active sales recorded for 2026-12-21 to 2026-12-21/i)).toBeInTheDocument();
    });
  });
});
