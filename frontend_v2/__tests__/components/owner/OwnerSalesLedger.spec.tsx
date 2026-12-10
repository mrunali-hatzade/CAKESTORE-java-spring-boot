import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OwnerSalesLedgerPage from '@/app/dashboard/owner/sales-ledger/page';
import { ToastProvider } from '@/components/common/Toast';
import {
  SalesEntryDetailDTO,
  SalesEntrySummaryDTO,
  SalesLedgerSummaryDTO,
  SettlementBatchDetailDTO,
  SettlementBatchSummaryDTO,
} from '@/types/salesLedger';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeSummary(overrides: Partial<SalesLedgerSummaryDTO> = {}): SalesLedgerSummaryDTO {
  return {
    entryCount: 2,
    grossSales: 1500,
    discounts: 100,
    refunds: 200,
    netRevenue: 1200,
    knownTaxTotal: 0,
    unknownTaxCount: 1,
    deliveryCharges: 80,
    platformFees: 50,
    gatewayFees: 20,
    customerCollections: 1400,
    expectedSettlement: 1130,
    actualSettlement: 800,
    outstandingSettlement: 330,
    ...overrides,
  };
}

function makeEntry(overrides: Partial<SalesEntrySummaryDTO> = {}): SalesEntrySummaryDTO {
  return {
    id: 101,
    sourceChannel: 'CAKESTORE_COD',
    sourceOrderId: 501,
    orderNumber: 'ORD-501',
    externalReference: null,
    saleDate: '2026-12-01T10:00:00Z',
    status: 'COMPLETED',
    grossAmount: 600,
    discountAmount: 50,
    taxAmount: null,
    deliveryCharge: 40,
    refundAmount: 0,
    netRevenue: 550,
    collectedAmount: 590,
    expectedSettlementAmount: 550,
    actualSettlementAmount: 300,
    outstandingSettlementAmount: 250,
    currency: 'INR',
    ...overrides,
  };
}

function makeEntryDetail(): SalesEntryDetailDTO {
  return {
    entry: makeEntry(),
    platformFeeAmount: 0,
    gatewayFeeAmount: 0,
    collections: [
      {
        transactionId: 1,
        transactionRef: 'COD-501',
        paymentMethod: 'COD',
        amount: 590,
        effectiveAt: '2026-12-01T10:05:00Z',
        provenance: 'ORDER_DELIVERY',
      },
    ],
    adjustments: [],
    settlementAllocations: [
      {
        allocationId: 11,
        settlementBatchId: 21,
        payoutReference: 'PAY-A1',
        payoutDate: '2026-12-02T10:00:00Z',
        allocatedAmount: 300,
        reconciliationStatus: 'MATCHED',
      },
    ],
  };
}

function makeBatch(overrides: Partial<SettlementBatchSummaryDTO> = {}): SettlementBatchSummaryDTO {
  return {
    id: 21,
    sourceChannel: 'CAKESTORE_COD',
    payoutReference: 'PAY-A1',
    payoutDate: '2026-12-02T10:00:00Z',
    grossPayoutAmount: 300,
    platformFeeDeducted: 0,
    gatewayFeeDeducted: 0,
    netPayoutAmount: 300,
    discrepancyAmount: 0,
    reconciliationStatus: 'MATCHED',
    notes: null,
    ...overrides,
  };
}

function makeBatchDetail(): SettlementBatchDetailDTO {
  return {
    batch: makeBatch(),
    allocations: [
      {
        allocationId: 11,
        salesEntryId: 101,
        sourceOrderId: 501,
        externalReference: 'ORD-501',
        allocatedAmount: 300,
      },
    ],
  };
}

function renderPage() {
  return render(
    <ToastProvider>
      <OwnerSalesLedgerPage />
    </ToastProvider>
  );
}

describe('OwnerSalesLedgerPage', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('cakestore_token', 'owner-jwt');
  });

  it('renders summary KPIs, unknown tax distinctly, ledger table, and mobile cards', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/api/owner/sales-ledger/channels')) {
          return Promise.resolve(jsonResponse([{ code: 'CAKESTORE_COD', label: 'CakeStore Cash on Delivery' }]));
        }
        if (url.includes('/api/owner/sales-ledger/summary')) {
          return Promise.resolve(jsonResponse(makeSummary()));
        }
        if (url.includes('/api/owner/sales-ledger')) {
          return Promise.resolve(
            jsonResponse({
              content: [makeEntry()],
              totalElements: 1,
              totalPages: 1,
              number: 0,
              size: 20,
              first: true,
              last: true,
              empty: false,
            })
          );
        }
        return Promise.resolve(jsonResponse({}));
      })
    );

    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Net Revenue (Primary)')).toBeInTheDocument();
    });

    expect(screen.getByText('₹1,200.00')).toBeInTheDocument();
    expect(screen.getByText('Unknown')).toBeInTheDocument();
    expect(screen.getByText('1 entry with unknown tax')).toBeInTheDocument();
    expect(screen.getAllByText('ORD-501').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByTestId('ledger-mobile-cards')).toBeInTheDocument();
  });

  it('supports search, filters, pagination, and opens sale detail modal', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn().mockImplementation((url: string) => {
      if (url.includes('/api/owner/sales-ledger/channels')) {
        return Promise.resolve(jsonResponse([{ code: 'CAKESTORE_COD', label: 'CakeStore Cash on Delivery' }]));
      }
      if (url.includes('/api/owner/sales-ledger/summary')) {
        return Promise.resolve(jsonResponse(makeSummary()));
      }
      if (url.includes('/api/owner/sales-ledger/101')) {
        return Promise.resolve(jsonResponse(makeEntryDetail()));
      }
      if (url.includes('/api/owner/sales-ledger')) {
        return Promise.resolve(
          jsonResponse({
            content: [makeEntry()],
            totalElements: 25,
            totalPages: 2,
            number: url.includes('page=1') ? 1 : 0,
            size: 20,
            first: !url.includes('page=1'),
            last: url.includes('page=1'),
            empty: false,
          })
        );
      }
      return Promise.resolve(jsonResponse({}));
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    await waitFor(() => {
      expect(screen.getAllByText('ORD-501').length).toBeGreaterThanOrEqual(1);
    });

    // Search
    await user.type(screen.getByLabelText(/Search reference or order number/i), 'ORD-501');
    await user.click(screen.getByRole('button', { name: /^Search$/i }));
    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining('search=ORD-501'), expect.anything());
    });

    // Pagination Next
    await user.click(screen.getByRole('button', { name: /Next/i }));
    await waitFor(() => {
      expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining('page=1'), expect.anything());
    });

    // Open Sale Detail
    await user.click(screen.getByRole('button', { name: /View sale ORD-501/i }));
    await waitFor(() => {
      expect(screen.getByText(/Unknown \(not recorded\)/i)).toBeInTheDocument();
      expect(screen.getByText(/Payout PAY-A1/i)).toBeInTheDocument();
    });
  });

  it('loads settlements tab and opens settlement batch detail modal', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/api/owner/sales-ledger/channels')) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes('/api/owner/sales-ledger/summary')) {
          return Promise.resolve(jsonResponse(makeSummary()));
        }
        if (url.includes('/api/owner/sales-ledger/settlements/21')) {
          return Promise.resolve(jsonResponse(makeBatchDetail()));
        }
        if (url.includes('/api/owner/sales-ledger/settlements')) {
          return Promise.resolve(
            jsonResponse({
              content: [makeBatch()],
              totalElements: 1,
              totalPages: 1,
              number: 0,
              size: 20,
              first: true,
              last: true,
              empty: false,
            })
          );
        }
        return Promise.resolve(
          jsonResponse({
            content: [],
            totalElements: 0,
            totalPages: 0,
            number: 0,
            size: 20,
            first: true,
            last: true,
            empty: true,
          })
        );
      })
    );

    renderPage();

    await user.click(screen.getByRole('tab', { name: /Settlements/i }));
    await waitFor(() => {
      expect(screen.getAllByText('PAY-A1').length).toBeGreaterThanOrEqual(1);
    });

    await user.click(screen.getByRole('button', { name: /View settlement PAY-A1/i }));
    await waitFor(() => {
      expect(screen.getByText(/Settlement Batch · PAY-A1/i)).toBeInTheDocument();
      expect(screen.getByText(/Allocated Sales \(1\)/i)).toBeInTheDocument();
    });
  });

  it('requires confirmation before reconciling orders and displays result counts', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/api/owner/sales-ledger/reconcile-orders') && init?.method === 'POST') {
          return Promise.resolve(jsonResponse({ processed: 2, skipped: 1, failed: 0, errors: [] }));
        }
        if (url.includes('/api/owner/sales-ledger/summary')) {
          return Promise.resolve(jsonResponse(makeSummary()));
        }
        if (url.includes('/api/owner/sales-ledger/channels')) {
          return Promise.resolve(jsonResponse([]));
        }
        return Promise.resolve(
          jsonResponse({
            content: [],
            totalElements: 0,
            totalPages: 0,
            number: 0,
            size: 20,
            first: true,
            last: true,
            empty: true,
          })
        );
      })
    );

    renderPage();

    await user.click(screen.getByRole('button', { name: /Reconcile Orders/i }));
    expect(screen.getByText(/Reconcile Bakery Orders/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /^Confirm$/i }));
    await waitFor(() => {
      expect(screen.getByText(/Order Reconciliation Result: 2 processed · 1 skipped · 0 failed/i)).toBeInTheDocument();
    });
  });

  it('handles unauthorized 401/403 API responses cleanly', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ message: 'Forbidden' }, 403)))
    );

    renderPage();

    await waitFor(() => {
      expect(
        screen.getAllByText(/You do not have permission to view the sales ledger for this bakery./i).length
      ).toBeGreaterThanOrEqual(1);
    });
  });
});
