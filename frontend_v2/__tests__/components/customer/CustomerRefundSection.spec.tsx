import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { CustomerRefundSection } from '@/components/customer/orders/CustomerRefundSection';
import { ToastProvider } from '@/components/common/Toast';
import { CustomerRefundStatusResponse } from '@/types/refund';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeStatusResponse(
  overrides: Partial<CustomerRefundStatusResponse> = {}
): CustomerRefundStatusResponse {
  return {
    orderNumber: 'ORD-1001',
    orderStatus: 'DELIVERED',
    financialStatus: 'PAID',
    totalOrderAmount: 1000,
    settledCollections: 1000,
    settledRefunds: 0,
    refundableCapacity: 1000,
    refundRequests: [],
    ...overrides,
  };
}

function renderSection(props: Partial<React.ComponentProps<typeof CustomerRefundSection>> = {}) {
  return render(
    <ToastProvider>
      <CustomerRefundSection
        orderNumber="ORD-1001"
        isCustomerAuthenticated={true}
        {...props}
      />
    </ToastProvider>
  );
}

describe('CustomerRefundSection', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-jwt-123');
  });

  it('renders loading state, financial summary, and eligible refund state', async () => {
    let resolveStatus!: (r: Response) => void;
    const fetchMock = vi.fn().mockImplementation(
      () =>
        new Promise<Response>((resolve) => {
          resolveStatus = resolve;
        })
    );
    vi.stubGlobal('fetch', fetchMock);

    renderSection();
    expect(screen.getByLabelText('Loading refund status')).toBeInTheDocument();

    resolveStatus(jsonResponse(makeStatusResponse({ settledCollections: 1200, refundableCapacity: 900, settledRefunds: 300 })));

    expect(await screen.findByText('Eligible for Refund Request')).toBeInTheDocument();
    expect(screen.getByText('₹1,200.00')).toBeInTheDocument();
    expect(screen.getByText('₹300.00')).toBeInTheDocument();
    expect(screen.getByText('₹900.00')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Request Refund/i })).toBeInTheDocument();
  });

  it('renders ineligible explanations for uncollected, fully refunded, and active-request states', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(makeStatusResponse({ settledCollections: 0, refundableCapacity: 0 })))
      .mockResolvedValueOnce(jsonResponse(makeStatusResponse({ settledCollections: 1000, settledRefunds: 1000, refundableCapacity: 0 })))
      .mockResolvedValueOnce(
        jsonResponse(
          makeStatusResponse({
            refundRequests: [
              {
                refundRef: 'RFND-ACTIVE',
                requestedAmount: 500,
                status: 'REQUESTED',
                reason: 'Damaged',
                refundMethod: 'CASH',
                createdAt: '2026-12-01T10:00:00Z',
                updatedAt: '2026-12-01T10:00:00Z',
              },
            ],
          })
        )
      );
    vi.stubGlobal('fetch', fetchMock);

    const { unmount } = renderSection();
    expect(
      await screen.findByText(/No verified payment has been collected for this order yet/i)
    ).toBeInTheDocument();
    unmount();

    const second = renderSection();
    expect(
      await screen.findByText(/The full collected amount for this order has already been refunded/i)
    ).toBeInTheDocument();
    second.unmount();

    renderSection();
    expect(
      await screen.findByText(/An active refund request is already in progress/i)
    ).toBeInTheDocument();
  });

  it('renders all refund lifecycle statuses and shows rejectionReason only for REJECTED', async () => {
    const statuses = [
      'REQUESTED',
      'APPROVED',
      'PROCESSING',
      'PARTIALLY_SETTLED',
      'SETTLED',
      'REJECTED',
      'FAILED',
      'CANCELLED',
    ];
    const items = statuses.map((st, idx) => ({
      refundRef: `RFND-${idx + 1}`,
      requestedAmount: 100,
      status: st,
      reason: `Reason ${st}`,
      rejectionReason: st === 'REJECTED' ? 'Delivered on time without damage' : 'Should not render',
      refundMethod: 'CASH',
      createdAt: '2026-12-01T10:00:00Z',
      updatedAt: '2026-12-01T10:05:00Z',
    }));

    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(makeStatusResponse({ refundRequests: items }))));

    renderSection();

    expect(await screen.findByText('Refund Requests (8)')).toBeInTheDocument();
    expect(screen.getByText('Bakery Rejection Explanation')).toBeInTheDocument();
    expect(screen.getByText('Delivered on time without damage')).toBeInTheDocument();
    expect(screen.queryByText('Should not render')).not.toBeInTheDocument();
    expect(screen.getByText('Your refund has been completed and recorded as settled.')).toBeInTheDocument();
  });

  it('displays safe error banner on fetch failure and retries on click', async () => {
    const user = userEvent.setup();
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse({ message: 'Database down' }, 500))
      .mockResolvedValueOnce(jsonResponse(makeStatusResponse()));
    vi.stubGlobal('fetch', fetchMock);

    renderSection();

    expect(
      await screen.findByText(/A server error occurred while processing the refund request/i)
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('Eligible for Refund Request')).toBeInTheDocument();
  });

  it('validates amount/reason, prevents duplicate submit, reuses idempotencyKey on retry, and rotates key on new attempt', async () => {
    const user = userEvent.setup();
    const submittedKeys: string[] = [];
    let resolveInFlight!: (r: Response) => void;

    const fetchMock = vi.fn().mockImplementation((url: string, init?: RequestInit) => {
      if (url.endsWith('/refund-status')) {
        return Promise.resolve(jsonResponse(makeStatusResponse({ refundableCapacity: 500 })));
      }
      const body = JSON.parse((init?.body as string) || '{}');
      submittedKeys.push(body.idempotencyKey);

      if (submittedKeys.length === 1) {
        return Promise.resolve(jsonResponse({ message: 'Transient 503' }, 503));
      }
      if (submittedKeys.length === 2) {
        return new Promise<Response>((resolve) => {
          resolveInFlight = resolve;
        });
      }
      return Promise.resolve(
        jsonResponse(
          makeStatusResponse({
            refundableCapacity: 250,
            refundRequests: [
              {
                refundRef: 'RFND-NEW',
                requestedAmount: 250,
                status: 'REJECTED',
                reason: 'New attempt',
                rejectionReason: 'Declined',
                refundMethod: 'CASH',
                createdAt: '2026-12-02T10:00:00Z',
                updatedAt: '2026-12-02T10:00:00Z',
              },
            ],
          })
        )
      );
    });
    vi.stubGlobal('fetch', fetchMock);

    renderSection();

    await user.click(await screen.findByRole('button', { name: /Request Refund/i }));

    // Invalid amount (> 500) via direct form submit
    const amountInput = screen.getByLabelText(/Refund Amount/i);
    await user.clear(amountInput);
    await user.type(amountInput, '700');
    await user.type(screen.getByLabelText(/Reason for Refund/i), 'Damaged');
    await user.click(screen.getByRole('button', { name: /Review & Submit/i }));
    expect(screen.queryByText('Confirm Refund Request')).not.toBeInTheDocument();

    // Short reason (< 3 chars)
    await user.clear(amountInput);
    await user.type(amountInput, '250');
    const reasonBox = screen.getByLabelText(/Reason for Refund/i);
    await user.clear(reasonBox);
    await user.type(reasonBox, 'ab');
    await user.click(screen.getByRole('button', { name: /Review & Submit/i }));
    expect(screen.queryByText('Confirm Refund Request')).not.toBeInTheDocument();

    // Valid submit -> 503 failure
    await user.clear(reasonBox);
    await user.type(reasonBox, 'Icing melted in transit');
    await user.click(screen.getByRole('button', { name: /Review & Submit/i }));
    await user.click(await screen.findByRole('button', { name: 'Submit Request' }));

    await waitFor(() => expect(submittedKeys).toHaveLength(1));

    // Retry same attempt -> reuses exact same idempotencyKey & blocks duplicate click while in-flight
    await user.click(screen.getByRole('button', { name: /Review & Submit/i }));
    const confirmBtn = await screen.findByRole('button', { name: 'Submit Request' });
    await user.click(confirmBtn);
    await waitFor(() => expect(submittedKeys).toHaveLength(2));
    expect(submittedKeys[1]).toBe(submittedKeys[0]);
    expect(screen.getByRole('button', { name: 'Processing...' })).toBeDisabled();

    resolveInFlight(
      jsonResponse(
        makeStatusResponse({
          refundableCapacity: 250,
          refundRequests: [
            {
              refundRef: 'RFND-DONE',
              requestedAmount: 250,
              status: 'SETTLED',
              reason: 'Icing melted in transit',
              refundMethod: 'CASH',
              createdAt: '2026-12-02T10:00:00Z',
              updatedAt: '2026-12-02T10:00:00Z',
            },
          ],
        })
      )
    );

    await waitFor(() => expect(screen.queryByText('Confirm Refund Request')).not.toBeInTheDocument());

    // Start a genuinely new attempt -> must receive a new idempotencyKey
    await user.click(await screen.findByRole('button', { name: /Request Refund/i }));
    await user.type(screen.getByLabelText(/Reason for Refund/i), 'Second item damaged');
    await user.click(screen.getByRole('button', { name: /Review & Submit/i }));
    await user.click(await screen.findByRole('button', { name: 'Submit Request' }));

    await waitFor(() => expect(submittedKeys).toHaveLength(3));
    expect(submittedKeys[2]).not.toBe(submittedKeys[0]);
  }, 15000);

  it('calls onAuthExpired on 401 and preserves owner localStorage tokens', async () => {
    localStorage.setItem('cakestore_token', 'owner-token-stay');
    const onAuthExpired = vi.fn();

    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse({ message: 'Expired' }, 401)));

    renderSection({ onAuthExpired });

    await waitFor(() => expect(onAuthExpired).toHaveBeenCalledTimes(1));
    expect(
      screen.getByText(/Verify your mobile number via OTP on this order page/i)
    ).toBeInTheDocument();
    expect(localStorage.getItem('cakestore_token')).toBe('owner-token-stay');
  });
});
