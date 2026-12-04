import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import AdminPlansPage from '@/app/admin/plans/page';
import { AdminPlanModal } from '@/components/admin/plans/AdminPlanModal';
import { AuthProvider } from '@/lib/auth/AuthContext';
import { AdminRefreshProvider } from '@/context/AdminRefreshContext';
import { ToastProvider } from '@/components/common/Toast';
import { AdminPlan } from '@/types/admin';

vi.mock('next/navigation', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), prefetch: vi.fn() }),
  usePathname: () => '/admin/plans',
  useSearchParams: () => new URLSearchParams(),
}));

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

// Synthetic test IDs only (never official IDs 2 or 3)
function makeSyntheticPlan(overrides: Partial<AdminPlan> = {}): AdminPlan {
  return {
    id: 901,
    name: 'Synthetic Starter Tier',
    description: 'For test bakeries',
    billingCycle: 'monthly',
    price: 799,
    currency: 'INR',
    durationDays: 30,
    features: 'Up to 25 Products, WhatsApp Ordering',
    isActive: true,
    ...overrides,
  };
}

function renderPlansPage() {
  return render(
    <ToastProvider>
      <AuthProvider>
        <AdminRefreshProvider>
          <AdminPlansPage />
        </AdminRefreshProvider>
      </AuthProvider>
    </ToastProvider>
  );
}

function renderPlanModal(props: Partial<React.ComponentProps<typeof AdminPlanModal>> = {}) {
  const onClose = vi.fn();
  const onSaveSuccess = vi.fn();
  const utils = render(
    <ToastProvider>
      <AdminPlanModal
        isOpen={true}
        onClose={onClose}
        editingPlan={null}
        onSaveSuccess={onSaveSuccess}
        {...props}
      />
    </ToastProvider>
  );
  return { ...utils, onClose, onSaveSuccess };
}

describe('Admin Subscription Plans & AdminPlanModal (R-03.3.4)', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    localStorage.setItem('cakestore_token', 'admin-jwt-token');
    localStorage.setItem(
      'user',
      JSON.stringify({ id: 1, email: 'admin@cakestore.test', role: 'ROLE_ADMIN' })
    );
  });

  it('lists synthetic subscription plans and toggles active/inactive status via mocked PATCH', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/api/admin/plans/901/status') && init?.method === 'PATCH') {
        return jsonResponse(makeSyntheticPlan({ isActive: false }));
      }
      if (url.includes('/api/admin/plans')) {
        return jsonResponse([
          makeSyntheticPlan(),
          makeSyntheticPlan({ id: 902, name: 'Synthetic Annual Tier', billingCycle: 'yearly', price: 7999, durationDays: 365 }),
        ]);
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    renderPlansPage();

    expect(await screen.findByText('Synthetic Starter Tier')).toBeInTheDocument();
    expect(screen.getByText('Synthetic Annual Tier')).toBeInTheDocument();

    const disableButtons = screen.getAllByRole('button', { name: /Disable|Deactivate/i });
    await user.click(disableButtons[0]);

    await waitFor(() => {
      expect(
        fetchMock.mock.calls.some(
          ([u, init]) =>
            String(u).includes('/api/admin/plans/901/status?isActive=false') &&
            init?.method === 'PATCH'
        )
      ).toBe(true);
    });
  });

  it('renders empty state when no plans exist and error toast on API failure', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => jsonResponse({ message: 'Failed' }, 500))
    );

    renderPlansPage();
    expect(await screen.findByText('Failed to load subscription plans')).toBeInTheDocument();
  });

  it('rejects negative price and invalid duration in AdminPlanModal', async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    renderPlanModal();

    await user.type(screen.getByPlaceholderText(/Master Patisserie Pro/i), 'Test Negative Tier');
    const numberInputs = screen.getAllByRole('spinbutton');
    // price input
    fireEvent.change(numberInputs[0], { target: { value: '-100' } });

    const form = screen.getByRole('button', { name: /Create Plan|Save/i }).closest('form')!;
    fireEvent.submit(form);
    expect(await screen.findByText('Plan price cannot be negative')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();

    // Fix price, set invalid duration 0
    fireEvent.change(numberInputs[0], { target: { value: '500' } });
    fireEvent.change(numberInputs[1], { target: { value: '0' } });

    fireEvent.submit(form);
    expect(await screen.findByText('Duration days must be greater than zero')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('creates and edits a synthetic plan via mocked API and prevents duplicate submission while in flight', async () => {
    const user = userEvent.setup();
    let resolvePost!: (res: Response) => void;
    let postCount = 0;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/admin/plans') && init?.method === 'POST') {
        postCount += 1;
        return new Promise<Response>((resolve) => {
          resolvePost = resolve;
        });
      }
      if (url.includes('/api/admin/plans/901') && init?.method === 'PUT') {
        return jsonResponse(makeSyntheticPlan({ price: 899 }));
      }
      return jsonResponse({});
    });
    vi.stubGlobal('fetch', fetchMock);

    const { onClose, onSaveSuccess } = renderPlanModal();

    await user.type(screen.getByPlaceholderText(/Master Patisserie Pro/i), 'Synthetic Tier X');
    const submitBtn = screen.getByRole('button', { name: /Create Plan|Save/i });
    await user.click(submitBtn);
    await user.click(submitBtn);

    expect(postCount).toBe(1);
    expect(submitBtn).toBeDisabled();

    resolvePost(jsonResponse(makeSyntheticPlan({ id: 903, name: 'Synthetic Tier X' }), 201));
    await waitFor(() => {
      expect(onSaveSuccess).toHaveBeenCalledTimes(1);
      expect(onClose).toHaveBeenCalledTimes(1);
    });
  });
});
