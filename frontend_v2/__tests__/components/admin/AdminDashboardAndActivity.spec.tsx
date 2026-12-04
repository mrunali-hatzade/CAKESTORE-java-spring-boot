import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import AdminOverviewPage from '@/app/admin/page';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { AdminRefreshProvider } from '@/context/AdminRefreshContext';
import { ToastProvider } from '@/components/common/Toast';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  usePathname: () => '/admin',
  useSearchParams: () => new URLSearchParams(),
}));

vi.mock('@/components/admin/AnalyticsCharts', () => ({
  default: () => <div data-testid="analytics-charts-mock">Analytics Charts</div>,
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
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

    if (url.includes('/api/admin/dashboard/stats/activity')) {
      return jsonResponse([
        {
          id: 1,
          shopId: 11,
          action: 'KYC_VERIFIED',
          entityType: 'SHOP',
          entityId: 11,
          metadata: 'Approved FSSAI verification for Velvet Crumb',
          timestamp: new Date().toISOString(),
        },
        {
          id: 2,
          shopId: null,
          action: 'CUSTOM_AUDIT_EVENT',
          entityType: 'SYSTEM',
          metadata: 'Scheduled nightly audit check completed',
          timestamp: new Date(Date.now() - 3600_000 * 2).toISOString(),
        },
      ]);
    }
    if (url.includes('/api/admin/dashboard/stats')) {
      return jsonResponse({
        totalRegisteredBakeries: 18,
        activeBakeries: 12,
        pendingBakeries: 4,
        suspendedBakeries: 2,
        activeSubscribedBakeries: 10,
        pendingPaymentBakeries: 3,
        expiredSubscribedBakeries: 2,
        deletedBakeries: 1,
        totalUsers: 245,
        totalAdmins: 2,
        totalShopOwners: 18,
        totalCustomers: 225,
        totalOrdersToday: 34,
        totalGmv: 125000,
        totalPlatformRevenue: 19980,
        periodOrders: 150,
        periodGmv: 45000,
      });
    }
    if (url.includes('/api/admin/shops')) {
      return jsonResponse({
        content: [
          {
            shopId: 11,
            businessName: 'Velvet Crumb Bakery',
            ownerName: 'Aarav Patel',
            ownerEmail: 'aarav@velvet.test',
            shopStatus: 'ACTIVE',
            verificationStatus: 'VERIFIED',
            subscriptionStatus: 'ACTIVE',
            registeredAt: '2026-11-15T10:00:00Z',
          },
        ],
        totalPages: 1,
        totalElements: 1,
      });
    }
    if (url.includes('/api/admin/communication/summary')) {
      return jsonResponse({
        unreadFeedbackCount: 3,
        unreadEnquiriesCount: 2,
      });
    }
    if (url.includes('/api/admin/settings')) {
      return jsonResponse({ platformCurrency: 'INR' });
    }

    return jsonResponse({});
  });
}

function renderDashboard() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <AdminRefreshProvider>
          <AdminOverviewPage />
        </AdminRefreshProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

describe('Admin Overview Dashboard & Activity Logs (R-03.3.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    localStorage.setItem('cakestore_token', 'admin-jwt-token');
    localStorage.setItem(
      'user',
      JSON.stringify({ id: 1, email: 'admin@cakestore.test', role: 'ROLE_ADMIN' })
    );
  });

  it('shows loading state initially and renders KPI metrics, subscription breakdown, and communication badges', async () => {
    vi.stubGlobal('fetch', defaultFetchRouter());

    renderDashboard();

    expect(screen.getByText(/Loading platform intelligence/i)).toBeInTheDocument();

    expect(await screen.findByText(/Registered Bakeries/i)).toBeInTheDocument();
    expect(screen.getByText('18')).toBeInTheDocument();
    expect(screen.getByText('10 paid')).toBeInTheDocument();
    expect(screen.getByText('3 awaiting payment')).toBeInTheDocument();
    expect(screen.getByText('2 expired')).toBeInTheDocument();
    expect(screen.getByText('1 soft-deleted')).toBeInTheDocument();

    expect(screen.getByText('245')).toBeInTheDocument();
    expect(screen.getByText('225 customers')).toBeInTheDocument();
    expect(screen.getByText('3 Unread')).toBeInTheDocument();
    expect(screen.getByText('2 Unread')).toBeInTheDocument();
    expect(screen.getByText('Velvet Crumb Bakery')).toBeInTheDocument();
  });

  it('renders Recent Platform Activity events, formats known/unknown labels, and links valid shopId only', async () => {
    vi.stubGlobal('fetch', defaultFetchRouter());

    renderDashboard();

    expect(await screen.findByText('Recent Platform Activity')).toBeInTheDocument();
    expect(screen.getByText('KYC Approved')).toBeInTheDocument();
    expect(screen.getByText('Custom Audit Event')).toBeInTheDocument();
    expect(screen.getByText('2 events')).toBeInTheDocument();

    const shopLink = screen.getByRole('link', { name: /View Shop #11/i });
    expect(shopLink).toHaveAttribute('href', '/admin/shops/11');
  });

  it('renders safe empty activity state and missing optional fields without crashing', async () => {
    vi.stubGlobal(
      'fetch',
      defaultFetchRouter((url) => {
        if (url.includes('/api/admin/dashboard/stats/activity')) {
          return jsonResponse([]);
        }
        if (url.includes('/api/admin/dashboard/stats')) {
          return jsonResponse({});
        }
        if (url.includes('/api/admin/communication/summary')) {
          return jsonResponse({ message: 'Unavailable' }, 503);
        }
        return null;
      })
    );

    renderDashboard();

    expect(await screen.findByText('No recent platform events recorded')).toBeInTheDocument();
    expect(screen.getAllByText('Unavailable').length).toBeGreaterThanOrEqual(2);
  });

  it('renders activity stream unavailable fallback when activity API fails and never exposes JWTs in DOM', async () => {
    vi.stubGlobal(
      'fetch',
      defaultFetchRouter((url) => {
        if (url.includes('/api/admin/dashboard/stats/activity')) {
          return jsonResponse({ message: 'Internal Server Error' }, 500);
        }
        return null;
      })
    );

    const { container } = renderDashboard();

    expect(await screen.findByText('Activity stream unavailable')).toBeInTheDocument();
    expect(container.textContent).not.toContain('admin-jwt-token');
  });

  it('handles dashboard stats API failure with error feedback', async () => {
    vi.stubGlobal(
      'fetch',
      defaultFetchRouter((url) => {
        if (url.includes('/api/admin/dashboard/stats')) {
          return jsonResponse({ message: 'Stats unavailable' }, 500);
        }
        return null;
      })
    );

    renderDashboard();

    await waitFor(() => {
      expect(screen.getByText(/Registered Bakeries/i)).toBeInTheDocument();
    });
    expect(screen.getByText('0 paid')).toBeInTheDocument();
  });
});
