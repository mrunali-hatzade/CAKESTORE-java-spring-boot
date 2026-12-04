import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { RefundDetailsModal } from '@/components/owner/RefundDetailsModal';
import { ToastProvider } from '@/components/common/Toast';
import { OwnerRefundResponse } from '@/types/refund';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeRefund(overrides: Partial<OwnerRefundResponse> = {}): OwnerRefundResponse {
  return {
    id: 30,
    refundRef: 'RFND-30',
    orderId: 501,
    orderNumber: 'ORD-501',
    originalCollectionId: 901,
    requestedAmount: 650,
    currency: 'INR',
    refundMethod: 'CASH',
    status: 'REQUESTED',
    reason: 'Customer requested cancellation',
    idempotencyKey: 'KEY-30',
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:05:00Z',
    ...overrides,
  };
}

function renderDetails(
  refund: OwnerRefundResponse,
  onUpdated = vi.fn(),
  onClose = vi.fn()
) {
  return render(
    <ToastProvider>
      <RefundDetailsModal
        refund={refund}
        isOpen={true}
        onClose={onClose}
        onUpdated={onUpdated}
      />
    </ToastProvider>
  );
}

describe('RefundDetailsModal', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('cakestore_token', 'owner-jwt');
  });

  it('approves a REQUESTED refund via confirmation dialog and invokes onUpdated', async () => {
    const user = userEvent.setup();
    const onUpdated = vi.fn();
    const approved = makeRefund({ status: 'APPROVED' });

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/api/owner/orders/501')) {
          return Promise.resolve(jsonResponse({ id: 501, customerName: 'Riya', financialStatus: 'PAID' }));
        }
        if (url.endsWith('/api/owner/refunds/30/approve')) {
          return Promise.resolve(jsonResponse(approved));
        }
        return Promise.resolve(jsonResponse({}, 404));
      })
    );

    renderDetails(makeRefund({ status: 'REQUESTED' }), onUpdated);

    expect(await screen.findByText('Refund RFND-30')).toBeInTheDocument();
    expect(screen.getByText('₹650.00')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Approve Request/i }));
    expect(await screen.findByText('Approve Refund Request')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Approve Refund' }));

    await waitFor(() => expect(onUpdated).toHaveBeenCalledWith(approved));
  });

  it('validates rejection reason and submits reject payload for REQUESTED refund', async () => {
    const user = userEvent.setup();
    const onUpdated = vi.fn();
    const rejected = makeRefund({ status: 'REJECTED', rejectionReason: 'Cake already delivered' });
    let capturedBody: Record<string, unknown> | null = null;

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string, init?: RequestInit) => {
        if (url.includes('/api/owner/orders/501')) {
          return Promise.resolve(jsonResponse({ id: 501, customerName: 'Riya' }));
        }
        if (url.endsWith('/api/owner/refunds/30/reject')) {
          capturedBody = JSON.parse((init?.body as string) || '{}');
          return Promise.resolve(jsonResponse(rejected));
        }
        return Promise.resolve(jsonResponse({}, 404));
      })
    );

    renderDetails(makeRefund({ status: 'REQUESTED' }), onUpdated);

    await user.click(await screen.findByRole('button', { name: /^Reject$/i }));
    await user.type(screen.getByLabelText(/Rejection Reason/i), 'No');
    await user.click(screen.getByRole('button', { name: /Confirm Rejection/i }));
    expect(capturedBody).toBeNull();

    const reasonInput = screen.getByLabelText(/Rejection Reason/i);
    await user.clear(reasonInput);
    await user.type(reasonInput, 'Cake already delivered');
    await user.click(screen.getByRole('button', { name: /Confirm Rejection/i }));

    await waitFor(() => expect(onUpdated).toHaveBeenCalledWith(rejected));
    expect(capturedBody).toEqual({ rejectionReason: 'Cake already delivered' });
  });

  it('supports offline dispatch and cancel on APPROVED offline refund, and hides dispatch for GATEWAY_REFUND', async () => {
    const user = userEvent.setup();
    const onUpdated = vi.fn();
    const settled = makeRefund({ status: 'SETTLED' });
    let dispatchUrl = '';

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/api/owner/orders/501')) {
          return Promise.resolve(jsonResponse({ id: 501 }));
        }
        if (url.includes('/api/owner/refunds/30/dispatch')) {
          dispatchUrl = url;
          return Promise.resolve(jsonResponse(settled));
        }
        return Promise.resolve(jsonResponse({}, 404));
      })
    );

    const { unmount } = renderDetails(
      makeRefund({ status: 'APPROVED', refundMethod: 'MANUAL_UPI' }),
      onUpdated
    );

    await user.type(
      await screen.findByLabelText(/External Reference \/ Receipt or UPI UTR/i),
      'UTR-12345'
    );
    await user.click(screen.getByRole('button', { name: /Record Offline Disbursement/i }));
    await user.click(await screen.findByRole('button', { name: 'Confirm & Record Settled' }));

    await waitFor(() => expect(onUpdated).toHaveBeenCalledWith(settled));
    expect(dispatchUrl).toContain('externalReference=UTR-12345');
    unmount();

    // Gateway APPROVED refund must NOT expose Record Offline Disbursement
    renderDetails(makeRefund({ status: 'APPROVED', refundMethod: 'GATEWAY_REFUND' }));
    expect(await screen.findByText('Online Gateway Refunds Disabled')).toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: /Record Offline Disbursement/i })
    ).not.toBeInTheDocument();
  });

  it('exposes reconcile only for PROCESSING gateway refunds and blocks actions in terminal states', async () => {
    const user = userEvent.setup();
    const onUpdated = vi.fn();
    const reconciled = makeRefund({ status: 'SETTLED', refundMethod: 'GATEWAY_REFUND' });

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.includes('/api/owner/orders/501')) {
          return Promise.resolve(jsonResponse({ id: 501 }));
        }
        if (url.endsWith('/api/owner/refunds/30/reconcile')) {
          return Promise.resolve(jsonResponse(reconciled));
        }
        return Promise.resolve(jsonResponse({}, 404));
      })
    );

    const { unmount } = renderDetails(
      makeRefund({ status: 'PROCESSING', refundMethod: 'GATEWAY_REFUND' }),
      onUpdated
    );
    await user.click(await screen.findByRole('button', { name: /Check Gateway Status/i }));
    await waitFor(() => expect(onUpdated).toHaveBeenCalledWith(reconciled));
    unmount();

    for (const terminal of ['SETTLED', 'REJECTED', 'CANCELLED', 'FAILED', 'PARTIALLY_SETTLED']) {
      const res = renderDetails(makeRefund({ status: terminal, refundMethod: 'CASH' }));
      expect(await res.findByText(`Refund RFND-30`)).toBeInTheDocument();
      expect(res.queryByRole('button', { name: /Approve Request/i })).not.toBeInTheDocument();
      expect(res.queryByRole('button', { name: /^Reject$/i })).not.toBeInTheDocument();
      expect(res.queryByRole('button', { name: /Cancel Request/i })).not.toBeInTheDocument();
      expect(res.queryByRole('button', { name: /Record Offline Disbursement/i })).not.toBeInTheDocument();
      expect(res.queryByRole('button', { name: /Check Gateway Status/i })).not.toBeInTheDocument();
      res.unmount();
    }
  });
});
