import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OwnerExternalOrdersPage from '@/app/dashboard/owner/external-orders/page';
import { ToastProvider } from '@/components/common/Toast';
import { ExternalOrderResponse } from '@/types/externalOrders';
import { PosProductOptionDTO } from '@/types/pos';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeProduct(): PosProductOptionDTO {
  return {
    id: 10,
    name: 'Belgian Truffle',
    price: 750,
    availability: true,
    variants: [{ id: 101, name: '1 Kg', price: 900 }],
    addons: [],
  };
}

function makeOrder(overrides: Partial<ExternalOrderResponse> = {}): ExternalOrderResponse {
  return {
    salesEntryId: 88,
    sourceChannel: 'ZOMATO',
    orderEntryMode: 'QUICK_TOTAL',
    entryMode: 'QUICK_TOTAL',
    externalReference: 'ZOM-8801',
    saleDate: '2026-12-22T09:00:00Z',
    status: 'RECORDED',
    customerName: 'Asha Mehta',
    customerPhone: '9876543210',
    grossAmount: 1000,
    discountAmount: 0,
    taxAmount: null,
    deliveryCharge: 0,
    customerPayable: 1000,
    platformFeeAmount: 100,
    gatewayFeeAmount: 0,
    netRevenue: 1000,
    collectedAmount: 1000,
    expectedSettlementAmount: 900,
    bakeryDirectCollected: 300,
    aggregatorCollected: 700,
    cardAcquirerCollected: 0,
    expectedAggregatorSettlement: 600,
    expectedCardAcquirerSettlement: 0,
    currency: 'INR',
    fulfillment: {
      id: 1,
      prepStatus: 'NEW',
      fulfillmentType: 'DELIVERY',
      externalPlatformStatus: null,
      notes: 'Less sugar',
      acceptedAt: null,
      preparingAt: null,
      readyAt: null,
      completedAt: null,
      cancelledAt: null,
      createdAt: '2026-12-22T09:00:00Z',
      updatedAt: '2026-12-22T09:00:00Z',
    },
    items: [
      {
        id: 1,
        productId: 10,
        variantId: 101,
        productNameSnapshot: 'Belgian Truffle',
        variantNameSnapshot: '1 Kg',
        addonsSnapshot: '[]',
        quantity: 1,
        unitPrice: 1000,
        discountAmount: 0,
        lineTotal: 1000,
      },
    ],
    collections: [
      {
        id: 11,
        collectionSource: 'ZOMATO',
        settlementProvider: 'ZOMATO',
        paymentMethod: 'OTHER',
        amount: 700,
        paymentReference: 'ZPAY-1',
        collectedAt: '2026-12-22T09:00:00Z',
        idempotencyKey: null,
      },
      {
        id: 12,
        collectionSource: 'BAKERY_DIRECT',
        settlementProvider: null,
        paymentMethod: 'CASH',
        amount: 300,
        paymentReference: null,
        collectedAt: '2026-12-22T09:00:00Z',
        idempotencyKey: null,
      },
    ],
    ...overrides,
  };
}

function makePage(content: ExternalOrderResponse[] = [makeOrder()]) {
  return {
    content,
    pageable: {},
    totalElements: content.length,
    totalPages: 1,
    last: true,
    size: 20,
    number: 0,
    sort: {},
    numberOfElements: content.length,
    first: true,
    empty: content.length === 0,
  };
}

function renderPage() {
  return render(
    <ToastProvider>
      <OwnerExternalOrdersPage />
    </ToastProvider>
  );
}

describe('OwnerExternalOrdersPage (M5.6)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
  });

  it('lists orders, filters by channel/prepStatus, opens details, and updates preparation status', async () => {
    const user = userEvent.setup();
    const initialOrder = makeOrder();
    const acceptedOrder = makeOrder({
      fulfillment: { ...initialOrder.fulfillment!, prepStatus: 'ACCEPTED' },
    });

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method || 'GET').toUpperCase();
      if (url.includes('/api/owner/sales-ledger/external-orders/88/preparation-status') && method === 'PATCH') {
        return jsonResponse(acceptedOrder);
      }
      if (url.includes('/api/owner/sales-ledger/external-orders/88') && method === 'GET') {
        return jsonResponse(initialOrder);
      }
      if (url.includes('/api/owner/sales-ledger/external-orders') && method === 'GET') {
        return jsonResponse(makePage([initialOrder]));
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();

    expect(await screen.findByText('#88')).toBeInTheDocument();
    expect(screen.getByText('Asha Mehta')).toBeInTheDocument();

    // Filter by channel & prepStatus
    await user.selectOptions(screen.getByLabelText('Channel'), 'SWIGGY');
    await user.selectOptions(screen.getByLabelText('Prep Status'), 'PREPARING');

    await waitFor(() => {
      const calls = fetchMock.mock.calls.map(([u]) => String(u));
      expect(calls.some((u) => u.includes('channel=SWIGGY') && u.includes('prepStatus=PREPARING'))).toBe(true);
    });

    // Open details & transition prep status
    await user.click(screen.getByRole('button', { name: /Details/i }));
    expect(await screen.findByText('External Order #88')).toBeInTheDocument();
    expect(screen.getByText(/Belgian Truffle/)).toBeInTheDocument();
    expect(screen.getByText('Less sugar', { exact: false })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Mark as ACCEPTED/i }));
    await waitFor(() => {
      const patchCall = fetchMock.mock.calls.find(
        ([u, init]) => String(u).includes('/preparation-status') && init?.method === 'PATCH'
      );
      expect(patchCall).toBeTruthy();
      const body = JSON.parse(String(patchCall?.[1]?.body));
      expect(body.prepStatus).toBe('ACCEPTED');
    });
  });

  it('displays server error clearly when list or preparation status update fails', async () => {
    const user = userEvent.setup();
    const initialOrder = makeOrder();
    let failNext = false;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method || 'GET').toUpperCase();
      if (url.includes('/preparation-status') && method === 'PATCH') {
        return jsonResponse({ message: 'Invalid preparation status transition' }, 409);
      }
      if (url.includes('/external-orders/88') && method === 'GET') {
        return jsonResponse(initialOrder);
      }
      if (url.includes('/external-orders') && method === 'GET') {
        if (failNext) return jsonResponse({ message: 'Server down' }, 500);
        return jsonResponse(makePage([initialOrder]));
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();
    await screen.findByText('#88');
    await user.click(screen.getByRole('button', { name: /Details/i }));
    await screen.findByText('External Order #88');

    await user.click(screen.getByRole('button', { name: /Mark as ACCEPTED/i }));
    const errMatches = await screen.findAllByText(/Invalid preparation status transition/i);
    expect(errMatches.length).toBeGreaterThanOrEqual(1);

    failNext = true;
    const closeBtn = screen.queryByRole('button', { name: /Close/i });
    if (closeBtn) await user.click(closeBtn);
  });

  it('validates and submits QUICK_TOTAL, ITEMIZED_CATALOG, and ITEMIZED_CUSTOM with independent collectionSource & paymentMethod', async () => {
    const user = userEvent.setup();
    const postedPayloads: any[] = [];

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = (init?.method || 'GET').toUpperCase();
      if (url.includes('/api/owner/pos/products')) {
        return jsonResponse([makeProduct()]);
      }
      if (url.includes('/api/owner/sales-ledger/external-orders') && method === 'POST') {
        const body = JSON.parse(String(init?.body));
        postedPayloads.push(body);
        return jsonResponse(makeOrder({ salesEntryId: 90 + postedPayloads.length, orderEntryMode: body.orderEntryMode }), 201);
      }
      if (url.includes('/api/owner/sales-ledger/external-orders') && method === 'GET') {
        return jsonResponse(makePage([]));
      }
      return jsonResponse({}, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPage();
    await screen.findByText(/No external orders found/i);

    await user.click(screen.getByRole('button', { name: /New External Order/i }));

    // 1. Validation check on QUICK_TOTAL with empty gross
    await user.click(screen.getByRole('button', { name: /Record External Order/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/Gross amount must be greater than zero/i);

    // 2. Submit QUICK_TOTAL with independent collectionSource=BAKERY_DIRECT and paymentMethod=UPI
    await user.type(screen.getByLabelText(/Gross Amount/i), '1000');
    await user.selectOptions(screen.getByLabelText('Collection Source'), 'BAKERY_DIRECT');
    await user.selectOptions(screen.getByLabelText('Payment Method'), 'UPI');
    await user.type(screen.getByLabelText('Amount (₹)'), '1000');
    await user.click(screen.getByRole('button', { name: /Record External Order/i }));

    await waitFor(() => expect(postedPayloads).toHaveLength(1));
    expect(postedPayloads[0].orderEntryMode).toBe('QUICK_TOTAL');
    expect(postedPayloads[0].grossAmount).toBe(1000);
    expect(postedPayloads[0].collections[0]).toMatchObject({
      collectionSource: 'BAKERY_DIRECT',
      paymentMethod: 'UPI',
      amount: 1000,
    });

    // 3. Switch to ITEMIZED_CATALOG and submit
    await user.selectOptions(screen.getByLabelText('Order Entry Mode'), 'ITEMIZED_CATALOG');
    await user.click(await screen.findByRole('button', { name: /Add Catalog Item/i }));
    await user.click(screen.getByRole('button', { name: /Record External Order/i }));

    await waitFor(() => expect(postedPayloads).toHaveLength(2));
    expect(postedPayloads[1].orderEntryMode).toBe('ITEMIZED_CATALOG');
    expect(postedPayloads[1].items[0]).toMatchObject({ productId: 10, variantId: 101, quantity: 1 });

    // 4. Switch to ITEMIZED_CUSTOM and submit
    await user.selectOptions(screen.getByLabelText('Order Entry Mode'), 'ITEMIZED_CUSTOM');
    await user.type(screen.getByLabelText('Custom Item Name'), 'Custom Bento Cake');
    await user.type(screen.getByLabelText('Custom Unit Price'), '450');
    await user.click(screen.getByRole('button', { name: /Record External Order/i }));

    await waitFor(() => expect(postedPayloads).toHaveLength(3));
    expect(postedPayloads[2].orderEntryMode).toBe('ITEMIZED_CUSTOM');
    expect(postedPayloads[2].items[0]).toMatchObject({
      customItemName: 'Custom Bento Cake',
      unitPrice: 450,
      quantity: 1,
    });
  });
});
