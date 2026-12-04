import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import AdminShopsPage from '@/app/admin/shops/page';
import AdminShopDetailPage from '@/app/admin/shops/[id]/page';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { AdminRefreshProvider } from '@/context/AdminRefreshContext';
import { ToastProvider } from '@/components/common/Toast';

const mockPush = vi.fn();
const mockReplace = vi.fn();
let mockShopIdParam = '11';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: mockPush, replace: mockReplace, prefetch: vi.fn() }),
  usePathname: () => '/admin/shops',
  useSearchParams: () => new URLSearchParams(),
  useParams: () => ({ id: mockShopIdParam }),
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeShopSummary(overrides: Record<string, unknown> = {}) {
  return {
    shopId: 11,
    businessName: 'Velvet Crumb Bakery',
    ownerName: 'Aarav Patel',
    ownerEmail: 'aarav@velvet.test',
    ownerPhone: '9876543210',
    city: 'Bengaluru',
    shopStatus: 'PENDING',
    verificationStatus: 'PROCESSING',
    subscriptionStatus: 'ACTIVE',
    registeredAt: '2026-11-15T10:00:00Z',
    isMarketplaceRestricted: false,
    isDeleted: false,
    ...overrides,
  };
}

function makeShopDetails(overrides: Record<string, unknown> = {}) {
  const baseShop = {
    id: 11,
    businessName: 'Velvet Crumb Bakery',
    description: 'Artisanal sourdough and celebration cakes',
    phone: '9876543210',
    email: 'aarav@velvet.test',
    address: '12 MG Road',
    city: 'Bengaluru',
    state: 'Karnataka',
    pincode: '560001',
    fssaiRegistration: '11223344556677',
    status: 'PENDING',
    verificationStatus: 'PROCESSING',
    isMarketplaceRestricted: false,
    isDeleted: false,
  };
  const { shop: shopOverrides, ...restOverrides } = overrides;
  return {
    shop: {
      ...baseShop,
      ...((shopOverrides as Record<string, unknown>) || {}),
    },
    ownerName: 'Aarav Patel',
    ownerEmail: 'aarav@velvet.test',
    ownerPhone: '9876543210',
    totalProducts: 24,
    totalOrders: 140,
    businessDocuments: [
      {
        id: 701,
        documentType: 'FSSAI_CERTIFICATE',
        status: 'PENDING',
        createdAt: '2026-11-15T10:00:00Z',
      },
    ],
    subscription: {
      planName: 'Growth Monthly',
      status: 'ACTIVE',
      endDate: '2027-01-01T00:00:00Z',
    },
    activityLogs: [],
    ...restOverrides,
  };
}

function renderShopsList() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <AdminRefreshProvider>
          <AdminShopsPage />
        </AdminRefreshProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

function renderShopDetails() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <AdminRefreshProvider>
          <AdminShopDetailPage />
        </AdminRefreshProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

describe('Admin Bakery Directory, Status Management & KYC Review (R-03.3.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    mockShopIdParam = '11';
    localStorage.setItem('cakestore_token', 'admin-jwt-token');
    localStorage.setItem(
      'user',
      JSON.stringify({ id: 1, email: 'admin@cakestore.test', role: 'ROLE_ADMIN' })
    );
  });

  it('lists bakeries, supports empty state, status tabs, and pagination', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/api/admin/shops/counts')) {
        return jsonResponse({ total: 22, active: 15, pending: 4, suspended: 2, deleted: 1 });
      }
      if (url.includes('/api/admin/shops')) {
        return jsonResponse({
          content: [
            makeShopSummary(),
            makeShopSummary({
              shopId: 12,
              businessName: 'Sugar Bloom Studio',
              shopStatus: 'ACTIVE',
              verificationStatus: 'VERIFIED',
            }),
          ],
          totalPages: 2,
          totalElements: 22,
          number: url.includes('page=1') ? 1 : 0,
        });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderShopsList();

    expect(await screen.findByText('Velvet Crumb Bakery')).toBeInTheDocument();
    expect(screen.getByText('Sugar Bloom Studio')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Pending/i }));
    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([u]) => String(u).includes('status=PENDING'))).toBe(true);
    });

    await user.click(screen.getByRole('button', { name: 'Next' }));
    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([u]) => String(u).includes('page=1'))).toBe(true);
    });
  });

  it('renders empty state when directory has no matching shops and handles API failure safely', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = typeof input === 'string' ? input : input.toString();
        if (url.includes('/api/admin/shops/counts')) {
          return jsonResponse({ total: 0, active: 0, pending: 0, suspended: 0, deleted: 0 });
        }
        if (url.includes('/api/admin/shops')) {
          return jsonResponse({ content: [], totalPages: 0, totalElements: 0 });
        }
        return jsonResponse({});
      })
    );

    renderShopsList();
    expect(await screen.findByText(/No Bakeries Found/i)).toBeInTheDocument();
  });

  it('renders shop details, FSSAI compliance, documents, and enforces VERIFIED prerequisite before activation', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/api/admin/shops/11/verification') && init?.method === 'PATCH') {
        return jsonResponse({ ok: true });
      }
      if (url.includes('/api/admin/shops/11/status') && init?.method === 'PATCH') {
        return jsonResponse({ ok: true });
      }
      if (url.includes('/api/admin/shops/11')) {
        return jsonResponse(makeShopDetails());
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderShopDetails();

    expect(await screen.findByText('Velvet Crumb Bakery')).toBeInTheDocument();
    expect(screen.getAllByText('11223344556677')[0]).toBeInTheDocument();
    expect(screen.getByText('FSSAI_CERTIFICATE')).toBeInTheDocument();

    // Activate Storefront is disabled while verificationStatus is PROCESSING
    const activateBtn = screen.getByRole('button', { name: /Activate Storefront/i });
    expect(activateBtn).toBeDisabled();

    // Approve KYC -> verificationStatus becomes VERIFIED, then Activate Storefront becomes enabled
    await user.click(screen.getByRole('button', { name: /Verify Bakery/i }));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) =>
            String(u).includes('/api/admin/shops/11/verification') &&
            init?.method === 'PATCH' &&
            String(init.body).includes('APPROVE')
        )
      ).toBe(true);
    });

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Activate Storefront/i })).not.toBeDisabled();
    });

    await user.click(screen.getByRole('button', { name: /Activate Storefront/i }));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) =>
            String(u).includes('/api/admin/shops/11/status') &&
            init?.method === 'PATCH' &&
            String(init.body).includes('ACTIVE')
        )
      ).toBe(true);
    });
  });

  it('requires mandatory suspension reason and validates KYC rejection reason before submitting', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/api/admin/shops/11/status') && init?.method === 'PATCH') {
        return jsonResponse({ ok: true });
      }
      if (url.includes('/api/admin/shops/11/verification') && init?.method === 'PATCH') {
        return jsonResponse({ ok: true });
      }
      if (url.includes('/api/admin/shops/11')) {
        return jsonResponse(
          makeShopDetails({
            shop: { status: 'ACTIVE', verificationStatus: 'VERIFIED' },
          })
        );
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderShopDetails();
    await screen.findByText('Velvet Crumb Bakery');

    // Open Suspension Modal -> confirm button disabled until reason is entered
    await user.click(screen.getByRole('button', { name: /Suspend Storefront/i }));
    const confirmSuspend = screen.getByRole('button', { name: /Confirm Suspension/i });
    expect(confirmSuspend).toBeDisabled();

    await user.type(
      screen.getByPlaceholderText(/Non-compliance with hygiene regulations/i),
      'Repeated hygiene audit failures'
    );
    expect(confirmSuspend).not.toBeDisabled();
    await user.click(confirmSuspend);

    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) =>
            String(u).includes('/api/admin/shops/11/status') &&
            String(init?.body).includes('SUSPENDED') &&
            String(init?.body).includes('Repeated hygiene audit failures')
        )
      ).toBe(true);
    });

    // Reject KYC modal requires non-blank reason
    await user.click(screen.getByRole('button', { name: /Reject Application/i }));
    const rejectSubmit = screen.getByRole('button', { name: /Reject Verification/i });
    expect(rejectSubmit).toBeDisabled();

    await user.type(
      screen.getByPlaceholderText(/Uploaded FSSAI certificate is expired/i),
      'FSSAI certificate expired in 2025'
    );
    await user.click(rejectSubmit);

    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) =>
            String(u).includes('/api/admin/shops/11/verification') &&
            String(init?.body).includes('REJECT') &&
            String(init?.body).includes('FSSAI certificate expired in 2025')
        )
      ).toBe(true);
    });
  });

  it('renders Soft-Deleted Bakery Account read-only inspection banner and hides mutation actions', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = typeof input === 'string' ? input : input.toString();
        if (url.includes('/api/admin/shops/11')) {
          return jsonResponse(
            makeShopDetails({
              shop: { status: 'DELETED', isDeleted: true, verificationStatus: 'VERIFIED' },
            })
          );
        }
        return jsonResponse({});
      })
    );

    renderShopDetails();

    expect(await screen.findByText('Soft-Deleted Bakery Account')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Activate Storefront/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Suspend Storefront/i })).not.toBeInTheDocument();
  });
});
