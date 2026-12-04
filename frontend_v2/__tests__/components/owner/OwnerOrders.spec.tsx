import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OwnerOrdersPage from '@/app/dashboard/owner/orders/page';
import { OrderDetailsModal } from '@/components/owner/OrderDetailsModal';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { OwnerProvider } from '@/context/OwnerContext';
import { ToastProvider } from '@/components/common/Toast';
import { Order } from '@/types/order';

const mockPush = vi.fn();
const mockReplace = vi.fn();

vi.mock('next/navigation', () => ({
  useRouter: () => ({
    push: mockPush,
    replace: mockReplace,
    prefetch: vi.fn(),
  }),
  usePathname: () => '/dashboard/owner/orders',
  useSearchParams: () => new URLSearchParams(),
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeOrder(overrides: Partial<Order> = {}): Order {
  return {
    id: 501,
    orderNumber: 'ORD-101',
    shopId: 10,
    customerName: 'Aarav Sharma',
    customerPhone: '9876543210',
    totalAmount: 1450,
    deliveryCharge: 100,
    status: 'NEW',
    orderStatus: 'NEW',
    paymentStatus: 'PENDING',
    paymentMethod: 'COD',
    fulfillmentMethod: 'HOME_DELIVERY',
    deliveryAddress: '221B Baker Street, Bengaluru',
    deliveryDate: '2026-12-10',
    createdAt: '2026-12-01T10:00:00Z',
    items: [
      {
        id: 1,
        productId: 101,
        productName: 'Belgian Dark Truffle',
        variantName: '1 kg',
        quantity: 1,
        unitPrice: 1350,
        dietaryPreference: 'Eggless',
        cakeMessage: 'Happy Birthday!',
        addonsSummary: 'Gold Topper (+₹150)',
      },
    ],
    ...overrides,
  };
}

function defaultFetchRouter(
  overrides?: (url: string, init?: RequestInit) => Promise<Response> | Response | null
) {
  return vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input.toString();

    if (overrides) {
      const custom = await overrides(url, init);
      if (custom) return custom;
    }

    if (url.includes('/api/shops/my-shop/stats')) {
      return jsonResponse({ totalOrders: 2, totalRevenue: 2450 });
    }
    if (url.includes('/api/shops/my-shop')) {
      return jsonResponse({ id: 10, businessName: 'Velvet Crumb', operational: true });
    }
    if (url.includes('/api/subscriptions/current')) {
      return jsonResponse({ id: 1, status: 'ACTIVE', planName: 'Pro' });
    }
    if (url.includes('/api/notifications/unread-summary')) {
      return jsonResponse({ byType: {} });
    }
    if (url.includes('/api/notifications/mark-type-read')) {
      return jsonResponse({ ok: true });
    }
    if (url.includes('/api/owner/orders') && (!init?.method || init.method === 'GET')) {
      return jsonResponse({
        content: [
          makeOrder(),
          makeOrder({
            id: 502,
            orderNumber: 'ORD-102',
            customerName: 'Meera Iyer',
            customerPhone: '9123456789',
            totalAmount: 900,
            status: 'CONFIRMED',
            orderStatus: 'CONFIRMED',
            paymentStatus: 'PAID',
            paymentMethod: 'ONLINE',
          }),
        ],
        totalPages: 1,
        totalElements: 2,
        number: 0,
      });
    }

    return jsonResponse({});
  });
}

function renderOrdersPage() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <OwnerProvider>
          <OwnerOrdersPage />
        </OwnerProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

const DEFAULT_ALLOWED_TRANSITIONS: Record<string, string[]> = {
  NEW: ['CONFIRMED', 'PREPARING', 'READY', 'DELIVERED', 'COMPLETED', 'CANCELLED'],
  CONFIRMED: ['NEW', 'PREPARING', 'READY', 'DELIVERED', 'COMPLETED', 'CANCELLED'],
  PREPARING: ['CONFIRMED', 'READY', 'DELIVERED', 'COMPLETED', 'CANCELLED'],
  READY: ['PREPARING', 'DELIVERED', 'COMPLETED', 'CANCELLED'],
  DELIVERED: ['READY', 'COMPLETED', 'CANCELLED'],
  COMPLETED: [],
  CANCELLED: [],
};

const DEFAULT_STATUS_LABELS: Record<string, string> = {
  NEW: 'New Order',
  CONFIRMED: 'Confirmed',
  PREPARING: 'Baking / Preparing',
  READY: 'Ready for Dispatch',
  DELIVERED: 'Out / Delivered',
  COMPLETED: 'Completed',
  CANCELLED: 'Cancelled',
};

function renderOrderDetailsModal(props: Partial<React.ComponentProps<typeof OrderDetailsModal>> = {}) {
  const onClose = vi.fn();
  const onUpdateStatus = vi.fn().mockResolvedValue(undefined);
  const onUpdatePaymentStatus = vi.fn().mockResolvedValue(undefined);
  const onInitiateRefund = vi.fn();
  const onPrintKOT = vi.fn();
  const onDownloadInvoice = vi.fn();

  const utils = render(
    <ToastProvider>
      <OrderDetailsModal
        order={makeOrder()}
        isOpen={true}
        onClose={onClose}
        onUpdateStatus={onUpdateStatus}
        onUpdatePaymentStatus={onUpdatePaymentStatus}
        onInitiateRefund={onInitiateRefund}
        onPrintKOT={onPrintKOT}
        onDownloadInvoice={onDownloadInvoice}
        updatingId={null}
        updatingPaymentId={null}
        downloadingId={null}
        ALL_STATUS_TABS={[
          { key: 'ALL', label: 'All Orders' },
          { key: 'NEW', label: 'New Orders' },
          { key: 'CONFIRMED', label: 'Confirmed' },
          { key: 'PREPARING', label: 'Preparing' },
          { key: 'READY', label: 'Ready' },
          { key: 'DELIVERED', label: 'Delivered' },
          { key: 'COMPLETED', label: 'Completed' },
          { key: 'CANCELLED', label: 'Cancelled' },
        ]}
        ALLOWED_TRANSITIONS={DEFAULT_ALLOWED_TRANSITIONS}
        STATUS_LABELS={DEFAULT_STATUS_LABELS}
        {...props}
      />
    </ToastProvider>
  );

  return { ...utils, onClose, onUpdateStatus, onUpdatePaymentStatus, onInitiateRefund };
}

describe('Owner Orders Page & OrderDetailsModal (R-03.3.3)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    localStorage.setItem('cakestore_token', 'owner-jwt-token');
    localStorage.setItem(
      'user',
      JSON.stringify({ id: 7, email: 'owner@velvetcrumb.test', role: 'OWNER', shopId: 10 })
    );
  });

  it('shows loading state initially and renders order rows with customer and financial details', async () => {
    const fetchMock = defaultFetchRouter();
    vi.stubGlobal('fetch', fetchMock);

    renderOrdersPage();

    expect(screen.getByText(/Loading bakery order sheets/i)).toBeInTheDocument();
    expect(await screen.findByText('#ORD-101')).toBeInTheDocument();
    expect(screen.getByText('Aarav Sharma')).toBeInTheDocument();
    expect(screen.getByText('#ORD-102')).toBeInTheDocument();
    expect(screen.getByText('Meera Iyer')).toBeInTheDocument();
  });

  it('renders empty state when no orders match', async () => {
    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/orders') && (!init?.method || init.method === 'GET')) {
        return jsonResponse({ content: [], totalPages: 0, totalElements: 0, number: 0 });
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderOrdersPage();

    expect(await screen.findByText('No Orders Received')).toBeInTheDocument();
  });

  it('filters orders by status tab, search input, and pagination', async () => {
    const user = userEvent.setup();
    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/orders') && (!init?.method || init.method === 'GET')) {
        return jsonResponse({
          content: [makeOrder()],
          totalPages: 2,
          totalElements: 25,
          number: url.includes('page=1') ? 1 : 0,
        });
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderOrdersPage();
    await screen.findByText('#ORD-101');

    await user.click(screen.getByRole('button', { name: 'Confirmed' }));
    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([u]) => String(u).includes('status=CONFIRMED'))).toBe(true);
    });

    const searchInput = await screen.findByPlaceholderText(/Search by order #, customer, phone/i);
    fireEvent.change(searchInput, { target: { value: 'ORD-101' } });
    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([u]) => String(u).includes('search=ORD-101'))).toBe(true);
    });

    expect(screen.getByText(/Page 1 of 2/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([u]) => String(u).includes('page=1'))).toBe(true);
    });
  });

  it('requires cancellation confirmation via ConfirmDialog before calling PATCH status CANCELLED', async () => {
    const user = userEvent.setup();
    const statusPatchCalls: Array<{ url: string; body: unknown }> = [];

    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/orders/501/status') && init?.method === 'PATCH') {
        const body = JSON.parse(String(init.body));
        statusPatchCalls.push({ url, body });
        return jsonResponse(makeOrder({ status: 'CANCELLED', orderStatus: 'CANCELLED' }));
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderOrdersPage();
    await screen.findByText('#ORD-101');

    const row = screen.getByText('#ORD-101').closest('tr')!;
    const selects = within(row).getAllByRole('combobox');
    const statusSelect = selects[selects.length - 1];

    await user.selectOptions(statusSelect, 'CANCELLED');
    expect(await screen.findByText('Cancel Order')).toBeInTheDocument();
    expect(statusPatchCalls).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByText('Cancel Order')).not.toBeInTheDocument();
    expect(statusPatchCalls).toHaveLength(0);

    await user.selectOptions(statusSelect, 'CANCELLED');
    await user.click(screen.getByRole('button', { name: 'Confirm Cancellation' }));

    await waitFor(() => {
      expect(statusPatchCalls).toHaveLength(1);
    });
    expect(statusPatchCalls[0].body).toEqual({ status: 'CANCELLED' });
  });

  it('shows error toast when status update fails without crashing UI', async () => {
    const user = userEvent.setup();
    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/orders/501/status') && init?.method === 'PATCH') {
        return jsonResponse({ message: 'Invalid transition' }, 400);
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderOrdersPage();
    await screen.findByText('#ORD-101');

    const row = screen.getByText('#ORD-101').closest('tr')!;
    const selects = within(row).getAllByRole('combobox');
    await user.selectOptions(selects[selects.length - 1], 'CONFIRMED');

    expect(await screen.findByText(/Invalid transition/i)).toBeInTheDocument();
  });

  it('renders OrderDetailsModal with items, variants, add-ons, and terminal-status lock', async () => {
    const user = userEvent.setup();

    const { rerender, onUpdateStatus } = renderOrderDetailsModal();

    expect(screen.getByText('Order #ORD-101')).toBeInTheDocument();
    expect(screen.getByText('Belgian Dark Truffle')).toBeInTheDocument();
    expect(screen.getByText(/Variant: 1 kg/i)).toBeInTheDocument();
    expect(screen.getByText(/Gold Topper/i)).toBeInTheDocument();

    // Trigger valid transition NEW -> CONFIRMED
    await user.click(screen.getByRole('button', { name: 'Confirmed' }));
    expect(onUpdateStatus).toHaveBeenCalledWith(501, 'CONFIRMED');

    // Terminal COMPLETED status hides/disables transitions
    rerender(
      <ToastProvider>
        <OrderDetailsModal
          order={makeOrder({ status: 'COMPLETED', orderStatus: 'COMPLETED' })}
          isOpen={true}
          onClose={vi.fn()}
          onUpdateStatus={onUpdateStatus}
          onUpdatePaymentStatus={vi.fn().mockResolvedValue(undefined)}
          onInitiateRefund={vi.fn()}
          onPrintKOT={vi.fn()}
          onDownloadInvoice={vi.fn()}
          updatingId={null}
          updatingPaymentId={null}
          downloadingId={null}
          ALL_STATUS_TABS={[]}
          ALLOWED_TRANSITIONS={DEFAULT_ALLOWED_TRANSITIONS}
          STATUS_LABELS={DEFAULT_STATUS_LABELS}
        />
      </ToastProvider>
    );

    expect(screen.queryByRole('button', { name: 'Confirmed' })).not.toBeInTheDocument();
  });

  it('displays Refund Review Required banner for CANCELLED + PAID order and triggers Initiate Refund', async () => {
    const user = userEvent.setup();
    const { onInitiateRefund } = renderOrderDetailsModal({
      order: makeOrder({
        orderNumber: 'ORD-103',
        status: 'CANCELLED',
        orderStatus: 'CANCELLED',
        paymentStatus: 'PAID',
        paymentMethod: 'ONLINE',
      }),
    });

    expect(screen.getByText(/Refund Review Required/i)).toBeInTheDocument();
    const refundLink = screen.getByRole('link', { name: /Open Refund Management/i });
    expect(refundLink).toHaveAttribute('href', '/dashboard/owner/refunds?search=ORD-103');

    await user.click(screen.getByRole('button', { name: /Initiate Refund/i }));
    expect(onInitiateRefund).toHaveBeenCalledTimes(1);
  });

  it('displays Manual Refund Recorded banner for REFUNDED order and keeps payment status free of deprecated refund actions', () => {
    renderOrderDetailsModal({
      order: makeOrder({
        status: 'CANCELLED',
        orderStatus: 'CANCELLED',
        paymentStatus: 'REFUNDED',
        paymentMethod: 'COD',
      }),
    });

    expect(screen.getByText(/Manual Refund Recorded/i)).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: /Refunded/i })).not.toBeInTheDocument();
  });

  it('handles 403 forbidden response on owner orders fetch without leaking order data', async () => {
    const fetchMock = defaultFetchRouter((url, init) => {
      if (url.includes('/api/owner/orders') && (!init?.method || init.method === 'GET')) {
        return jsonResponse({ message: 'Forbidden' }, 403);
      }
      return null;
    });
    vi.stubGlobal('fetch', fetchMock);

    renderOrdersPage();

    expect(await screen.findByText('No Orders Received')).toBeInTheDocument();
    expect(screen.queryByText('#ORD-101')).not.toBeInTheDocument();
  });
});
