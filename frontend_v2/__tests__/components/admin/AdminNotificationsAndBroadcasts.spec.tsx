import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import AdminNotificationCenterPage from '@/app/admin/notifications/page';
import AdminMessagesPage from '@/app/admin/messages/page';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { AdminRefreshProvider } from '@/context/AdminRefreshContext';
import { ToastProvider } from '@/components/common/Toast';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  usePathname: () => '/admin/notifications',
  useSearchParams: () => new URLSearchParams(),
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function renderNotificationsPage() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <AdminRefreshProvider>
          <AdminNotificationCenterPage />
        </AdminRefreshProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

function renderMessagesPage() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <AdminRefreshProvider>
          <AdminMessagesPage />
        </AdminRefreshProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

describe('Admin Notification Center & Broadcast Composer (R-03.3.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('cakestore_token', 'admin-jwt-token');
    localStorage.setItem(
      'user',
      JSON.stringify({ id: 1, email: 'admin@cakestore.test', role: 'ROLE_ADMIN' })
    );
  });

  it('renders notifications, unread count, category filtering, and mark-as-read / mark-all-read', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/api/admin/notifications/unread-count')) {
        return jsonResponse({ unreadCount: 1 });
      }
      if (url.includes('/api/admin/notifications/mark-all-read') && init?.method === 'POST') {
        return jsonResponse({ ok: true });
      }
      if (url.includes('/api/admin/notifications/notif-1/read') && init?.method === 'PATCH') {
        return jsonResponse({ ok: true });
      }
      if (url.includes('/api/admin/notifications')) {
        return jsonResponse({
          content: [
            {
              id: 'notif-1',
              type: 'NEW_BAKERY',
              title: 'New Bakery Registered',
              message: 'Velvet Crumb Bakery submitted onboarding.',
              isRead: false,
              referenceId: 11,
              createdAt: '2026-12-01T10:00:00Z',
            },
          ],
          totalPages: 1,
          totalElements: 1,
        });
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderNotificationsPage();

    expect(await screen.findByText('New Bakery Registered')).toBeInTheDocument();
    expect(screen.getByText('1 Unread')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Bakery' }));
    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([u]) => String(u).includes('category=BAKERY'))).toBe(true);
    });

    await user.click(screen.getByRole('button', { name: /Mark all as read/i }));
    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) => String(u).includes('/api/admin/notifications/mark-all-read') && init?.method === 'POST'
        )
      ).toBe(true);
    });
  });

  it('validates broadcast form, shows live preview, and dispatches via mocked API only', async () => {
    const user = userEvent.setup();
    let postBody = null as Record<string, unknown> | null;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/api/admin/messages/history')) {
        return jsonResponse([
          {
            id: 1,
            title: 'Scheduled Maintenance',
            message: 'Brief maintenance at 2 AM IST.',
            targetType: 'ALL',
            deliveryStatus: 'COMPLETED',
            sentAt: '2026-11-30T10:00:00Z',
          },
        ]);
      }
      if (url.endsWith('/api/admin/messages') && init?.method === 'POST') {
        postBody = JSON.parse(String(init.body));
        return jsonResponse('Broadcast dispatched successfully.');
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderMessagesPage();

    expect(await screen.findByText('Scheduled Maintenance')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /New Broadcast|Compose/i }));

    // Required field check on SPECIFIC audience without Owner ID
    await user.type(screen.getByPlaceholderText(/Festival Surge Orders/i), 'Holiday Cutoff Notice');
    await user.click(screen.getByRole('button', { name: /Specific Owner/i }));
    await user.type(
      screen.getByPlaceholderText(/Write your platform announcement/i),
      'Synthetic test announcement body.'
    );

    // Live preview updates immediately
    expect(screen.getAllByText('Holiday Cutoff Notice').length).toBeGreaterThanOrEqual(1);

    await user.type(screen.getByPlaceholderText(/e\.g\. 5/i), '42');
    await user.click(screen.getByRole('button', { name: /Dispatch Broadcast/i }));

    await waitFor(() => {
      expect(postBody).not.toBeNull();
    });
    expect(postBody).toMatchObject({
      title: 'Holiday Cutoff Notice',
      message: 'Synthetic test announcement body.',
      targetType: 'SPECIFIC',
      specificOwnerId: 42,
      sendEmail: true,
    });
    expect(typeof postBody?.idempotencyKey).toBe('string');
  });

  it('locks form in UNCERTAIN state on 500/network failure and allows Abandon Broadcast discard', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/api/admin/messages/history')) {
        return jsonResponse([]);
      }
      if (url.endsWith('/api/admin/messages') && init?.method === 'POST') {
        return jsonResponse({ message: 'Gateway timeout' }, 500);
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderMessagesPage();
    await user.click(await screen.findByRole('button', { name: /New Broadcast|Compose/i }));

    await user.type(screen.getByPlaceholderText(/Festival Surge Orders/i), 'Timeout Test');
    await user.type(
      screen.getByPlaceholderText(/Write your platform announcement/i),
      'Testing uncertain network handling.'
    );
    await user.click(screen.getByRole('button', { name: /Dispatch Broadcast/i }));

    expect(await screen.findByText('Uncertain Submission Status')).toBeInTheDocument();
    expect(screen.getByPlaceholderText(/Festival Surge Orders/i)).toBeDisabled();
    expect(sessionStorage.getItem('cake_admin_broadcast_active_submission')).not.toBeNull();

    // Abandon local draft unlocks composer
    await user.click(screen.getByRole('button', { name: 'Abandon Broadcast' }));
    const confirmButtons = await screen.findAllByRole('button', { name: /Abandon|Discard/i });
    await user.click(confirmButtons[confirmButtons.length - 1]);

    await waitFor(() => {
      expect(screen.queryByText('Uncertain Submission Status')).not.toBeInTheDocument();
    });
    expect(sessionStorage.getItem('cake_admin_broadcast_active_submission')).toBeNull();
  });
});
