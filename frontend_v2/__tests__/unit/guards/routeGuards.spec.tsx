import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { OwnerAuthGuard } from '@/components/auth/OwnerAuthGuard';
import AdminLayout from '@/app/admin/layout';

const mockPush = vi.fn();
let mockPathname = '/dashboard/owner/orders';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: mockPush, back: vi.fn(), replace: vi.fn() }),
  usePathname: () => mockPathname,
}));

function seedAuth(role: string) {
  localStorage.setItem('cakestore_token', 'test-jwt');
  localStorage.setItem(
    'cakestore_user',
    JSON.stringify({ id: 1, email: 'user@test.com', role, fullName: 'Test User' })
  );
}

describe('OwnerAuthGuard and AdminLayout route protection', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    mockPush.mockReset();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ unreadCount: 0, content: [] }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
    );
  });

  describe('OwnerAuthGuard', () => {
    it('redirects unauthenticated visitors to login with encoded redirect path', async () => {
      mockPathname = '/dashboard/owner/orders';
      render(
        <AuthProvider>
          <OwnerAuthGuard>
            <div>Owner Protected Content</div>
          </OwnerAuthGuard>
        </AuthProvider>
      );

      await waitFor(() =>
        expect(mockPush).toHaveBeenCalledWith('/login?redirect=%2Fdashboard%2Fowner%2Forders')
      );
      expect(screen.queryByText('Owner Protected Content')).not.toBeInTheDocument();
    });

    it('blocks CUSTOMER and ADMIN roles from OwnerAuthGuard', async () => {
      mockPathname = '/dashboard/owner/refunds';
      seedAuth('CUSTOMER');
      const { unmount } = render(
        <AuthProvider>
          <OwnerAuthGuard>
            <div>Owner Protected Content</div>
          </OwnerAuthGuard>
        </AuthProvider>
      );
      await waitFor(() =>
        expect(mockPush).toHaveBeenCalledWith('/login?redirect=%2Fdashboard%2Fowner%2Frefunds')
      );
      expect(screen.queryByText('Owner Protected Content')).not.toBeInTheDocument();
      unmount();

      mockPush.mockReset();
      seedAuth('ADMIN');
      render(
        <AuthProvider>
          <OwnerAuthGuard>
            <div>Owner Protected Content</div>
          </OwnerAuthGuard>
        </AuthProvider>
      );
      await waitFor(() =>
        expect(mockPush).toHaveBeenCalledWith('/login?redirect=%2Fdashboard%2Fowner%2Frefunds')
      );
      expect(screen.queryByText('Owner Protected Content')).not.toBeInTheDocument();
    });

    it('renders children for authenticated SHOP_OWNER without redirecting', async () => {
      mockPathname = '/dashboard/owner/orders';
      seedAuth('SHOP_OWNER');

      render(
        <AuthProvider>
          <OwnerAuthGuard>
            <div>Owner Protected Content</div>
          </OwnerAuthGuard>
        </AuthProvider>
      );

      expect(await screen.findByText('Owner Protected Content')).toBeInTheDocument();
      expect(mockPush).not.toHaveBeenCalled();
    });
  });

  describe('AdminLayout guard', () => {
    it('redirects unauthenticated, SHOP_OWNER, and CUSTOMER users away from /admin', async () => {
      mockPathname = '/admin/plans';
      const { unmount } = render(
        <AuthProvider>
          <AdminLayout>
            <div>Admin Protected Content</div>
          </AdminLayout>
        </AuthProvider>
      );
      await waitFor(() =>
        expect(mockPush).toHaveBeenCalledWith('/login?redirect=%2Fadmin%2Fplans')
      );
      expect(screen.queryByText('Admin Protected Content')).not.toBeInTheDocument();
      unmount();

      for (const role of ['SHOP_OWNER', 'CUSTOMER']) {
        mockPush.mockReset();
        seedAuth(role);
        const res = render(
          <AuthProvider>
            <AdminLayout>
              <div>Admin Protected Content</div>
            </AdminLayout>
          </AuthProvider>
        );
        await waitFor(() =>
          expect(mockPush).toHaveBeenCalledWith('/login?redirect=%2Fadmin%2Fplans')
        );
        expect(screen.queryByText('Admin Protected Content')).not.toBeInTheDocument();
        res.unmount();
      }
    });

    it('renders children for authenticated ROLE_ADMIN without redirecting', async () => {
      mockPathname = '/admin/plans';
      seedAuth('ROLE_ADMIN');

      render(
        <AuthProvider>
          <AdminLayout>
            <div>Admin Protected Content</div>
          </AdminLayout>
        </AuthProvider>
      );

      expect(await screen.findByText('Admin Protected Content')).toBeInTheDocument();
      expect(mockPush).not.toHaveBeenCalled();
    });
  });
});
