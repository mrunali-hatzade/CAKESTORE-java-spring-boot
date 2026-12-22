import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import OwnerSubscriptionPage from '@/app/dashboard/owner/subscription/page';
import { ownerApi } from '@/lib/api/owner';
import { apiClient } from '@/lib/api/client';
import { plansApi } from '@/lib/api/plans';

const mockToast = { success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() };
const mockRefreshShop = vi.fn().mockResolvedValue(null);
const mockRefreshDashboard = vi.fn().mockResolvedValue(undefined);
const mockRefreshSubscription = vi.fn().mockResolvedValue(null);
const mockRefreshQueuedSubscriptions = vi.fn().mockResolvedValue([]);

let mockOwnerState: any = {};

vi.mock('next/link', () => ({
  default: ({ href, children }: { href: string; children: React.ReactNode }) => (
    <a href={href}>{children}</a>
  ),
}));

vi.mock('@/components/common/Toast', () => ({
  useToast: () => mockToast,
}));

vi.mock('@/lib/auth/AuthContext', () => ({
  useAuth: () => ({
    user: { id: 10, email: 'owner@cake.test', role: 'ROLE_SHOP_OWNER', fullName: 'Baker' },
    isAuthenticated: true,
    isLoading: false,
  }),
}));

vi.mock('@/context/OwnerContext', () => ({
  useOwner: () => mockOwnerState,
}));

vi.mock('@/lib/api/plans', () => ({
  plansApi: {
    getActivePlans: vi.fn(),
  },
}));

describe('OwnerSubscriptionPage & ownerApi M4.4', () => {
  const activeSub = {
    id: 11,
    status: 'ACTIVE' as const,
    autoRenew: false,
    amount: 350,
    startDate: '2026-12-01T10:00:00',
    expiryDate: '2026-12-31T10:00:00',
    cancelledAt: null,
    cancellationReason: null,
    createdAt: '2026-12-01T10:00:00',
    updatedAt: '2026-12-01T10:00:00',
    plan: {
      id: 1,
      name: 'Pro Baker Monthly',
      description: 'Monthly studio plan',
      price: 350,
      currency: 'INR',
      durationDays: 30,
      isActive: true,
    },
  };

  const samplePlans = [
    {
      planId: 1,
      name: 'Pro Baker Monthly',
      description: 'Monthly studio plan',
      price: 350,
      currency: 'INR',
      durationDays: 30,
      billingCycle: 'monthly' as const,
      features: '["Unlimited catalog"]',
    },
    {
      planId: 2,
      name: 'Pro Baker Yearly',
      description: 'Yearly studio plan',
      price: 3500,
      currency: 'INR',
      durationDays: 365,
      billingCycle: 'yearly' as const,
      features: '["Priority support"]',
    },
  ];

  beforeEach(() => {
    vi.restoreAllMocks();
    vi.clearAllMocks();
    mockOwnerState = {
      shop: { id: 101, businessName: 'Velvet Crumbs', status: 'ACTIVE' },
      registerRefreshHandler: () => () => {},
      refreshShop: mockRefreshShop,
      refreshDashboard: mockRefreshDashboard,
      refreshSubscription: mockRefreshSubscription,
      refreshQueuedSubscriptions: mockRefreshQueuedSubscriptions,
    };
    vi.mocked(plansApi.getActivePlans).mockResolvedValue(samplePlans);
    vi.spyOn(ownerApi, 'getCurrentSubscription').mockResolvedValue(activeSub);
    vi.spyOn(ownerApi, 'getQueuedSubscriptions').mockResolvedValue([]);
    vi.spyOn(ownerApi, 'getPayments').mockResolvedValue({
      content: [],
      pageable: {},
      totalElements: 0,
      totalPages: 0,
      last: true,
      size: 10,
      number: 0,
      sort: {},
      numberOfElements: 0,
      first: true,
      empty: true,
    });
  });

  it('normalizes 204 empty object {} response to null in ownerApi.getCurrentSubscription', async () => {
    vi.restoreAllMocks();
    const getSpy = vi.spyOn(apiClient, 'get').mockResolvedValueOnce({} as any);
    const res = await ownerApi.getCurrentSubscription();
    expect(res).toBeNull();
    getSpy.mockRestore();
  });

  it('renders current subscription dates, queued plans in order, and aria-pressed billing toggle', async () => {
    vi.spyOn(ownerApi, 'getQueuedSubscriptions').mockResolvedValue([
      {
        id: 22,
        planId: 2,
        planName: 'Pro Baker Yearly',
        price: 3500,
        billingCycle: 'YEARLY',
        startDate: '2026-12-31T10:00:00',
        expiryDate: '2027-12-31T10:00:00',
        status: 'PENDING',
      },
    ]);

    render(<OwnerSubscriptionPage />);

    expect((await screen.findAllByText('Pro Baker Monthly')).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText(/Started:/i)).toBeInTheDocument();
    expect(screen.getByText(/Expires:/i)).toBeInTheDocument();
    expect(screen.getByText('Upcoming Scheduled Plan')).toBeInTheDocument();
    expect(screen.getByText('Pro Baker Yearly')).toBeInTheDocument();
    expect(screen.getByText('Scheduled')).toBeInTheDocument();

    const monthlyBtn = screen.getByRole('button', { name: 'Monthly' });
    const yearlyBtn = screen.getByRole('button', { name: 'Yearly' });
    expect(monthlyBtn).toHaveAttribute('aria-pressed', 'true');
    expect(yearlyBtn).toHaveAttribute('aria-pressed', 'false');
    fireEvent.click(yearlyBtn);
    expect(yearlyBtn).toHaveAttribute('aria-pressed', 'true');
  });

  it('supports Resume Subscription with duplicate-click protection and refreshes OwnerContext', async () => {
    const cancelledSub = {
      ...activeSub,
      cancelledAt: '2026-12-10T08:00:00',
      cancellationReason: 'Temporary pause',
    };
    vi.spyOn(ownerApi, 'getCurrentSubscription').mockResolvedValue(cancelledSub);

    let resolveResume!: (val: any) => void;
    const resumeSpy = vi.spyOn(ownerApi, 'resumeSubscription').mockImplementation(
      () => new Promise((resolve) => { resolveResume = resolve; })
    );

    render(<OwnerSubscriptionPage />);

    const resumeButtons = await screen.findAllByRole('button', { name: /Resume Subscription/i });
    fireEvent.click(resumeButtons[0]);
    fireEvent.click(resumeButtons[0]); // duplicate click ignored while in-flight

    expect(resumeSpy).toHaveBeenCalledTimes(1);

    resolveResume(activeSub);

    await waitFor(() => {
      expect(screen.getByText(/scheduled cancellation has been reversed/i)).toBeInTheDocument();
    });
    expect(mockRefreshSubscription).toHaveBeenCalled();
    expect(mockRefreshQueuedSubscriptions).toHaveBeenCalled();
    expect(mockRefreshDashboard).toHaveBeenCalled();
  });

  it('displays error notice when Resume Subscription fails', async () => {
    vi.spyOn(ownerApi, 'getCurrentSubscription').mockResolvedValue({
      ...activeSub,
      cancelledAt: '2026-12-10T08:00:00',
    });
    vi.spyOn(ownerApi, 'resumeSubscription').mockRejectedValue(new Error('Cannot resume expired plan'));

    render(<OwnerSubscriptionPage />);

    const resumeButtons = await screen.findAllByRole('button', { name: /Resume Subscription/i });
    fireEvent.click(resumeButtons[0]);

    expect(await screen.findByText('Cannot resume expired plan')).toBeInTheDocument();
    expect(mockToast.error).toHaveBeenCalledWith('Cannot resume expired plan');
  });

  it('handles SUSPENDED shop by disabling payment/renewal while keeping cancellation available', async () => {
    mockOwnerState.shop = { id: 101, businessName: 'Velvet Crumbs', status: 'SUSPENDED' };

    render(<OwnerSubscriptionPage />);

    expect(await screen.findByText('Bakery Account Suspended by Administration')).toBeInTheDocument();
    const blockedRenewBtn = screen.getByRole('button', { name: /Renewal Blocked \(Suspended\)/i });
    expect(blockedRenewBtn).toBeDisabled();

    const cancelBtn = screen.getByRole('button', { name: 'Cancel Subscription' });
    expect(cancelBtn).not.toBeDisabled();
    fireEvent.click(cancelBtn);

    const dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveAttribute('aria-modal', 'true');
    expect(screen.getByRole('button', { name: 'Close dialog' })).toBeInTheDocument();
  });

  it('displays payment history error with retry and renders failureReason for FAILED payments', async () => {
    const paymentsSpy = vi.spyOn(ownerApi, 'getPayments')
      .mockRejectedValue(new Error('Payment ledger timeout'));

    render(<OwnerSubscriptionPage />);

    expect(await screen.findByText('Payment ledger timeout')).toBeInTheDocument();
    paymentsSpy.mockResolvedValue({
      content: [
        {
          id: 501,
          amount: 350,
          currency: 'INR',
          provider: 'RAZORPAY',
          providerOrderId: 'order_fail_1',
          status: 'FAILED',
          failureReason: 'Insufficient funds in UPI account',
          createdAt: '2026-12-10T10:00:00',
          subscriptionPlanName: 'Pro Baker Monthly',
          invoiceAvailable: false,
        },
      ],
      pageable: {},
      totalElements: 1,
      totalPages: 1,
      last: true,
      size: 10,
      number: 0,
      sort: {},
      numberOfElements: 1,
      first: true,
      empty: false,
    });
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('Insufficient funds in UPI account')).toBeInTheDocument();
    expect(screen.getByText('Failed')).toBeInTheDocument();
  });
});
