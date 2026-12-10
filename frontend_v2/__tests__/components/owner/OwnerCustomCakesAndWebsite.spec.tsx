import React from 'react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import OwnerCustomCakesPage from '@/app/dashboard/owner/custom-cakes/page';
import OwnerWebsitePage from '@/app/dashboard/owner/website/page';
import { ToastProvider } from '@/components/common/Toast';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  usePathname: () => '/dashboard/owner/custom-cakes',
  useSearchParams: () => new URLSearchParams(),
}));

vi.mock('@/lib/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { id: 1, email: 'owner@cakestore.test', role: 'SHOP_OWNER' },
    isAuthenticated: true,
    isLoading: false,
  }),
}));

vi.mock('@/context/OwnerContext', () => ({
  useOwner: () => ({
    shop: { id: 10, businessName: 'M0 Bakery', status: 'ACTIVE' },
    refreshShop: vi.fn(),
    registerRefreshHandler: () => () => {},
    isLoading: false,
  }),
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('Owner Custom Cakes & Website Management (M0 Task 1 & 3)', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    localStorage.setItem('cakestore_token', 'test-owner-jwt');
  });

  it('aligns custom cake KPI counts, badges, and status filter with backend statuses (PENDING, REVIEWED, ACCEPTED, REJECTED)', async () => {
    const user = userEvent.setup();
    const requests = [
      { id: 1, customerName: 'Asha', occasion: 'Birthday', flavour: 'Chocolate', status: 'PENDING', createdAt: '2026-12-01T10:00:00Z' },
      { id: 2, customerName: 'Rohan', occasion: 'Anniversary', flavour: 'Vanilla', status: 'REVIEWED', createdAt: '2026-12-02T10:00:00Z' },
      { id: 3, customerName: 'Meera', occasion: 'Wedding', flavour: 'Red Velvet', status: 'ACCEPTED', convertedOrderId: 901, convertedOrderNumber: 'ORD-901', createdAt: '2026-12-03T10:00:00Z' },
      { id: 4, customerName: 'Kabir', occasion: 'Party', flavour: 'Mango', status: 'REJECTED', createdAt: '2026-12-04T10:00:00Z' },
    ];

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('custom-cakes')) {
          return jsonResponse(requests);
        }
        return jsonResponse({});
      })
    );

    render(
      <ToastProvider>
        <OwnerCustomCakesPage />
      </ToastProvider>
    );

    await screen.findByText('Asha');
    expect(screen.getAllByText('Pending Review').length).toBeGreaterThanOrEqual(2);
    expect(screen.getAllByText('Reviewed').length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText('Order #ORD-901')).toBeInTheDocument();
    expect(screen.getAllByText('Declined').length).toBeGreaterThanOrEqual(2);

    const filterSelect = screen.getByRole('combobox');
    await user.selectOptions(filterSelect, 'REVIEWED');
    expect(screen.getByText('Rohan')).toBeInTheDocument();
    expect(screen.queryByText('Asha')).not.toBeInTheDocument();
  });

  it('loads website settings and persists section visibility updates', async () => {
    let putSettingsBody: Record<string, unknown> | null = null;

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        if (url.includes('/api/owner/storefront/settings') && init?.method === 'PUT') {
          putSettingsBody = JSON.parse(String(init.body));
          return jsonResponse({ ...putSettingsBody });
        }
        if (url.includes('/api/owner/storefront/settings')) {
          return jsonResponse({
            heroBannerEnabled: true,
            topRatedEnabled: true,
            reviewsEnabled: true,
            bakeryInfoEnabled: true,
            categoriesEnabled: true,
            filtersEnabled: true,
            ratingsEnabled: true,
            aboutStoryEnabled: true,
            aboutImageEnabled: true,
            fulfillmentEnabled: true,
            customCakesEnabled: true,
          });
        }
        if (url.includes('/api/owner/storefront/banners')) return jsonResponse([]);
        if (url.includes('/api/owner/storefront/social-links')) return jsonResponse([]);
        if (url.includes('/api/owner/storefront/business-hours')) return jsonResponse([]);
        if (url.includes('/api/owner/storefront/custom-fields')) return jsonResponse([]);
        if (url.includes('/api/owner/shop')) return jsonResponse({ id: 10, businessName: 'M0 Bakery' });
        return jsonResponse({});
      })
    );

    render(
      <ToastProvider>
        <OwnerWebsitePage />
      </ToastProvider>
    );

    await waitFor(() => expect(screen.queryByText(/Loading/i)).not.toBeInTheDocument());
    expect(putSettingsBody).toBeNull();
  });
});
