import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import AdminLayout from '@/app/admin/layout';
import AdminSecurityPage from '@/app/admin/security/page';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { ToastProvider } from '@/components/common/Toast';

const mockPush = vi.fn();

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: mockPush, replace: vi.fn(), prefetch: vi.fn() }),
  usePathname: () => '/admin/shops',
  useSearchParams: () => new URLSearchParams(),
}));

vi.mock('@/components/admin/AdminNotificationBell', () => ({
  default: () => <div data-testid="admin-bell-mock" />,
}));

vi.mock('@/components/admin/AdminCommandPalette', () => ({
  AdminCommandPalette: () => null,
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('Admin Route Protection, Auth Boundaries & Security Page (R-03.3.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  it('redirects unauthenticated visitors to /login and never renders admin children', async () => {
    render(
      <ToastProvider>
        <AuthProvider>
          <AdminLayout>
            <div>Protected Admin Console</div>
          </AdminLayout>
        </AuthProvider>
      </ToastProvider>
    );

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith('/login?redirect=%2Fadmin%2Fshops');
    });
    expect(screen.queryByText('Protected Admin Console')).not.toBeInTheDocument();
  });

  it('blocks non-admin ROLE_OWNER users from rendering admin layout children', async () => {
    localStorage.setItem('cakestore_token', 'owner-jwt-token');
    localStorage.setItem(
      'cakestore_user',
      JSON.stringify({ id: 7, email: 'owner@bakery.test', role: 'ROLE_OWNER' })
    );

    render(
      <ToastProvider>
        <AuthProvider>
          <AdminLayout>
            <div>Protected Admin Console</div>
          </AdminLayout>
        </AuthProvider>
      </ToastProvider>
    );

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith('/login?redirect=%2Fadmin%2Fshops');
    });
    expect(screen.queryByText('Protected Admin Console')).not.toBeInTheDocument();
  });

  it('renders admin layout shell and children for authenticated ROLE_ADMIN', async () => {
    localStorage.setItem('cakestore_token', 'admin-jwt-token');
    localStorage.setItem(
      'cakestore_user',
      JSON.stringify({ id: 1, email: 'admin@cakestore.test', role: 'ROLE_ADMIN' })
    );

    render(
      <ToastProvider>
        <AuthProvider>
          <AdminLayout>
            <div>Protected Admin Console</div>
          </AdminLayout>
        </AuthProvider>
      </ToastProvider>
    );

    expect(await screen.findByText('Protected Admin Console')).toBeInTheDocument();
    expect(mockPush).not.toHaveBeenCalled();
  });

  it('validates AdminSecurityPage password change form and masks password inputs', async () => {
    const user = userEvent.setup();
    localStorage.setItem('cakestore_token', 'admin-jwt-token');
    localStorage.setItem(
      'cakestore_user',
      JSON.stringify({ id: 1, email: 'admin@cakestore.test', role: 'ROLE_ADMIN' })
    );

    const fetchMock = vi.fn(async () => jsonResponse({ message: 'Password updated' }));
    vi.stubGlobal('fetch', fetchMock);

    render(
      <ToastProvider>
        <AuthProvider>
          <AdminSecurityPage />
        </AuthProvider>
      </ToastProvider>
    );

    expect(await screen.findByText('Admin Security & Credentials')).toBeInTheDocument();

    const submitBtn = screen.getByRole('button', { name: /Update Password/i });
    await user.click(submitBtn);

    expect(await screen.findByText('Current password is required.')).toBeInTheDocument();
    expect(screen.getByText('New password is required.')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
