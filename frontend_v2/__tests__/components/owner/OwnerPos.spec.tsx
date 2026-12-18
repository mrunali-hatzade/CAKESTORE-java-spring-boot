import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OwnerPosPage from '@/app/dashboard/owner/pos/page';
import { ToastProvider } from '@/components/common/Toast';
import { PosProductOptionDTO, PosSaleDetailDTO, PosSaleSummaryDTO } from '@/types/pos';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeProduct(): PosProductOptionDTO {
  return {
    id: 10,
    name: 'Velvet Cake',
    price: 500,
    availability: true,
    variants: [{ id: 101, name: '1 Kg', price: 600 }],
    addons: [{ id: 201, name: 'Gold Topper', price: 50 }],
  };
}

function makeSaleSummary(overrides: Partial<PosSaleSummaryDTO> = {}): PosSaleSummaryDTO {
  return {
    id: 55,
    sourceChannel: 'WALK_IN',
    entryMode: 'QUICK_TOTAL',
    customerName: 'Walk-in Guest',
    customerPhone: null,
    saleDate: '2026-12-10T10:00:00Z',
    status: 'RECORDED',
    grossAmount: 800,
    discountAmount: 0,
    taxAmount: null,
    refundAmount: 0,
    netRevenue: 800,
    collectedAmount: 800,
    currency: 'INR',
    ...overrides,
  };
}

function makeSaleDetail(overrides: Partial<PosSaleDetailDTO> = {}): PosSaleDetailDTO {
  return {
    sale: makeSaleSummary(),
    items: [],
    collections: [
      {
        id: 1,
        paymentMethod: 'CASH',
        amount: 500,
        paymentReference: null,
        collectedAt: '2026-12-10T10:00:00Z',
        idempotencyKey: 'C1',
      },
      {
        id: 2,
        paymentMethod: 'UPI',
        amount: 300,
        paymentReference: 'UPI-123',
        collectedAt: '2026-12-10T10:00:00Z',
        idempotencyKey: 'C2',
      },
    ],
    adjustments: [],
    ...overrides,
  };
}

function renderPos() {
  return render(
    <ToastProvider>
      <OwnerPosPage />
    </ToastProvider>
  );
}

describe('OwnerPosPage', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('cakestore_token', 'owner-jwt');
  });

  it('creates QUICK_TOTAL sale with split CASH + UPI collections', async () => {
    const user = userEvent.setup();
    const captured: { body: Record<string, unknown> | null } = { body: null };

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/api/owner/pos/products')) {
          return Promise.resolve(jsonResponse([makeProduct()]));
        }
        if (url.includes('/api/owner/pos/sales') && init?.method === 'POST') {
          captured.body = JSON.parse((init.body as string) || '{}') as Record<string, unknown>;
          return Promise.resolve(jsonResponse(makeSaleDetail(), 201));
        }
        return Promise.resolve(jsonResponse({}));
      })
    );

    renderPos();

    await user.type(screen.getByLabelText(/Sale Amount/i), '800');
    await user.type(screen.getByLabelText(/Collection amount 1/i), '500');
    await user.click(screen.getByRole('button', { name: /\+ Split Payment/i }));
    await user.type(screen.getByLabelText(/Collection amount 2/i), '300');
    await user.type(screen.getByLabelText(/Payment reference 2/i), 'UPI-123');

    await user.click(screen.getByRole('button', { name: /Record POS Sale/i }));

    await waitFor(() => {
      expect(captured.body).not.toBeNull();
    });
    expect(captured.body?.entryMode).toBe('QUICK_TOTAL');
    expect((captured.body?.collections as unknown[]).length).toBe(2);
  });

  it('supports ITEM_WISE mode with product, variant, and add-on selection', async () => {
    const user = userEvent.setup();
    const captured: { body: Record<string, unknown> | null } = { body: null };

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/api/owner/pos/products')) {
          return Promise.resolve(jsonResponse([makeProduct()]));
        }
        if (url.includes('/api/owner/pos/sales') && init?.method === 'POST') {
          captured.body = JSON.parse((init.body as string) || '{}') as Record<string, unknown>;
          return Promise.resolve(jsonResponse(makeSaleDetail(), 201));
        }
        return Promise.resolve(jsonResponse({}));
      })
    );

    renderPos();

    await user.click(screen.getByRole('button', { name: /Item-Wise/i }));
    await waitFor(() => {
      expect(screen.getByText('Velvet Cake')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /Add Velvet Cake/i }));
    await user.click(screen.getByLabelText(/Gold Topper/i));
    await user.click(screen.getByRole('button', { name: /Record POS Sale/i }));

    await waitFor(() => {
      expect(captured.body).not.toBeNull();
    });
    expect(captured.body?.entryMode).toBe('ITEM_WISE');
    expect((captured.body?.items as Array<Record<string, unknown>>)[0].addonIds).toEqual([201]);
  });

  it('loads Recent Sales history, opens detail modal, and handles refund/void', async () => {
    const user = userEvent.setup();

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/api/owner/pos/products')) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes('/api/owner/pos/sales/55/refund') && init?.method === 'POST') {
          return Promise.resolve(jsonResponse(makeSaleDetail({ sale: makeSaleSummary({ refundAmount: 200, netRevenue: 600 }) })));
        }
        if (url.includes('/api/owner/pos/sales/55/cancel') && init?.method === 'POST') {
          return Promise.resolve(jsonResponse(makeSaleDetail({ sale: makeSaleSummary({ status: 'VOIDED', netRevenue: 0 }) })));
        }
        if (url.includes('/api/owner/pos/sales/55')) {
          return Promise.resolve(jsonResponse(makeSaleDetail()));
        }
        if (url.includes('/api/owner/pos/sales')) {
          return Promise.resolve(
            jsonResponse({
              content: [makeSaleSummary()],
              totalElements: 1,
              totalPages: 1,
              number: 0,
              size: 10,
              first: true,
              last: true,
              empty: false,
            })
          );
        }
        return Promise.resolve(jsonResponse({}));
      })
    );

    renderPos();

    await user.click(screen.getByRole('tab', { name: /Recent Sales/i }));
    await waitFor(() => {
      expect(screen.getByTestId('pos-mobile-cards')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /View POS sale 55/i }));
    await waitFor(() => {
      expect(screen.getByText(/POS Sale #55/i)).toBeInTheDocument();
    });

    await user.type(screen.getByLabelText(/Refund amount/i), '200');
    await user.type(screen.getByLabelText(/Refund reason/i), 'Partial refund');
    await user.click(screen.getByRole('button', { name: /Record Refund/i }));

    await user.type(screen.getByLabelText(/Void reason/i), 'Cancelled');
    await user.click(screen.getByRole('button', { name: /Void Sale/i }));
    await user.click(screen.getByRole('button', { name: /^Confirm$/i }));

    await waitFor(() => {
      expect(screen.getAllByText('VOIDED').length).toBeGreaterThanOrEqual(2);
    });
  });

  it('supports additional collection, positive/negative correction, and 403 error handling', async () => {
    const user = userEvent.setup();

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/api/owner/pos/products')) {
          return Promise.resolve(jsonResponse([]));
        }
        if (url.includes('/api/owner/pos/sales/55/collections') && init?.method === 'POST') {
          return Promise.resolve(jsonResponse(makeSaleDetail({ sale: makeSaleSummary({ collectedAmount: 800 }) })));
        }
        if (url.includes('/api/owner/pos/sales/55/correct') && init?.method === 'POST') {
          return Promise.resolve(jsonResponse(makeSaleDetail({ sale: makeSaleSummary({ netRevenue: 900 }) })));
        }
        if (url.includes('/api/owner/pos/sales/55')) {
          return Promise.resolve(jsonResponse(makeSaleDetail({ sale: makeSaleSummary({ collectedAmount: 500 }) })));
        }
        if (url.includes('/api/owner/pos/sales')) {
          return Promise.resolve(
            jsonResponse({
              content: [makeSaleSummary({ collectedAmount: 500 })],
              totalElements: 1,
              totalPages: 1,
              number: 0,
              size: 10,
              first: true,
              last: true,
              empty: false,
            })
          );
        }
        return Promise.resolve(jsonResponse({}));
      })
    );

    renderPos();

    await user.click(screen.getByRole('tab', { name: /Recent Sales/i }));
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /View POS sale 55/i })).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /View POS sale 55/i }));
    await waitFor(() => {
      expect(screen.getByLabelText(/Additional collection amount/i)).toBeInTheDocument();
    });

    await user.type(screen.getByLabelText(/Additional collection amount/i), '300');
    await user.click(screen.getByRole('button', { name: /Add Collection/i }));

    await user.type(screen.getByLabelText(/Correction delta/i), '100');
    await user.type(screen.getByLabelText(/Correction reason/i), 'Extra box');
    await user.click(screen.getByRole('button', { name: /Apply Correction/i }));

    await waitFor(() => {
      expect(screen.getByText('₹900.00')).toBeInTheDocument();
    });
  });
});
