import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { InitiateRefundModal } from '@/components/owner/InitiateRefundModal';
import { ToastProvider } from '@/components/common/Toast';
import { Order } from '@/types/order';
import { OwnerRefundResponse } from '@/types/refund';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function makeOrder(overrides: Partial<Order> = {}): Order {
  return {
    id: 501,
    orderNumber: 'ORD-501',
    shopId: 10,
    customerName: 'Aarav Sharma',
    customerPhone: '9876543210',
    totalAmount: 800,
    status: 'DELIVERED',
    orderStatus: 'DELIVERED',
    paymentStatus: 'PAID',
    paymentMethod: 'CASH',
    fulfillmentMethod: 'SELF_PICKUP',
    createdAt: '2026-12-01T10:00:00Z',
    items: [],
    ...overrides,
  };
}

function makeRefund(overrides: Partial<OwnerRefundResponse> = {}): OwnerRefundResponse {
  return {
    id: 77,
    refundRef: 'RFND-77',
    orderId: 501,
    orderNumber: 'ORD-501',
    originalCollectionId: 901,
    requestedAmount: 800,
    currency: 'INR',
    refundMethod: 'MANUAL_UPI',
    status: 'APPROVED',
    reason: 'Order cancelled',
    idempotencyKey: 'OWNER_REFUND_1',
    createdAt: '2026-12-02T10:00:00Z',
    updatedAt: '2026-12-02T10:00:00Z',
    ...overrides,
  };
}

function renderModal(props: Partial<React.ComponentProps<typeof InitiateRefundModal>> = {}) {
  return render(
    <ToastProvider>
      <InitiateRefundModal
        isOpen={true}
        onClose={vi.fn()}
        onCreated={vi.fn()}
        initialOrder={makeOrder()}
        {...props}
      />
    </ToastProvider>
  );
}

describe('InitiateRefundModal', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('cakestore_token', 'owner-jwt');
  });

  it('validates amount/reason/offline-confirmation and creates APPROVED refund with selected method', async () => {
    const user = userEvent.setup();
    const onCreated = vi.fn();
    const onClose = vi.fn();
    let capturedPayload: Record<string, unknown> | null = null;

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((_url: string, init?: RequestInit) => {
        capturedPayload = JSON.parse((init?.body as string) || '{}');
        return Promise.resolve(jsonResponse(makeRefund({ status: 'APPROVED', refundMethod: 'MANUAL_UPI' })));
      })
    );

    renderModal({ onCreated, onClose });

    expect(screen.getByText('Order #ORD-501')).toBeInTheDocument();

    // Exceeding order total fails client validation without calling API
    const amountInput = screen.getByLabelText(/Refund Amount/i);
    await user.clear(amountInput);
    await user.type(amountInput, '950');
    await user.type(screen.getByLabelText(/Refund Reason/i), 'Partial damage');
    await user.click(screen.getByRole('button', { name: /Create Approved Refund/i }));
    expect(capturedPayload).toBeNull();

    // Valid amount + MANUAL_UPI method
    await user.clear(amountInput);
    await user.type(amountInput, '400');
    await user.selectOptions(screen.getByLabelText(/Offline Refund Method/i), 'MANUAL_UPI');
    await user.click(screen.getByRole('button', { name: /Create Approved Refund/i }));

    await waitFor(() => expect(onCreated).toHaveBeenCalledTimes(1));
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(capturedPayload).toMatchObject({
      orderId: 501,
      amount: 400,
      refundMethod: 'MANUAL_UPI',
      reason: 'Partial damage',
    });
    expect(String(capturedPayload?.['idempotencyKey'])).toMatch(/^OWNER_REFUND_/);
  });

  it('recovers from two-step offline dispatch failure without creating a duplicate refund', async () => {
    const user = userEvent.setup();
    const onCreated = vi.fn();
    const onClose = vi.fn();
    let initiateCount = 0;
    let dispatchCount = 0;
    let dispatchUrl = '';

    const approvedRefund = makeRefund({ id: 77, refundRef: 'RFND-77', status: 'APPROVED' });
    const settledRefund = makeRefund({ id: 77, refundRef: 'RFND-77', status: 'SETTLED' });

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((url: string) => {
        if (url.endsWith('/api/owner/refunds')) {
          initiateCount += 1;
          return Promise.resolve(jsonResponse(approvedRefund));
        }
        if (url.includes('/api/owner/refunds/77/dispatch')) {
          dispatchCount += 1;
          dispatchUrl = url;
          if (dispatchCount === 1) {
            return Promise.resolve(jsonResponse({ message: 'Transient ledger timeout' }, 500));
          }
          return Promise.resolve(jsonResponse(settledRefund));
        }
        return Promise.resolve(jsonResponse({}, 404));
      })
    );

    renderModal({ onCreated, onClose });

    await user.type(screen.getByLabelText(/Refund Reason/i), 'Customer cancelled before baking');
    await user.click(screen.getByLabelText(/Record offline disbursement as settled immediately/i));
    await user.type(screen.getByLabelText(/Receipt \/ UPI Reference/i), 'UTR-888111');

    // Must require manual disbursement confirmation checkbox first
    await user.click(screen.getByRole('button', { name: /Initiate & Record Settled/i }));
    expect(initiateCount).toBe(0);

    await user.click(screen.getByLabelText(/I confirm I have already returned this amount/i));
    await user.click(screen.getByRole('button', { name: /Initiate & Record Settled/i }));

    // Step 1 succeeded, Step 2 failed -> banner + Retry Disbursement shown, modal remains open
    expect(await screen.findByText('Refund RFND-77 created (APPROVED)')).toBeInTheDocument();
    expect(initiateCount).toBe(1);
    expect(dispatchCount).toBe(1);
    expect(onCreated).toHaveBeenCalledWith(approvedRefund);
    expect(onClose).not.toHaveBeenCalled();

    // Retry Disbursement -> must NOT call initiateRefund again
    await user.click(screen.getByRole('button', { name: /Retry Disbursement/i }));

    await waitFor(() => expect(dispatchCount).toBe(2));
    expect(initiateCount).toBe(1);
    expect(dispatchUrl).toContain('externalReference=UTR-888111');
    expect(onCreated).toHaveBeenCalledWith(settledRefund);
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('blocks duplicate clicks while in-flight and preserves the same attempt idempotencyKey on retry', async () => {
    const user = userEvent.setup();
    const keys: string[] = [];
    let resolveSecond!: (r: Response) => void;

    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((_url: string, init?: RequestInit) => {
        const body = JSON.parse((init?.body as string) || '{}');
        keys.push(body.idempotencyKey);
        if (keys.length === 1) {
          return Promise.resolve(jsonResponse({ message: 'Network hiccup' }, 503));
        }
        return new Promise<Response>((resolve) => {
          resolveSecond = resolve;
        });
      })
    );

    renderModal();

    await user.type(screen.getByLabelText(/Refund Reason/i), 'Duplicate click test');
    const submitBtn = screen.getByRole('button', { name: /Create Approved Refund/i });
    await user.click(submitBtn);
    await waitFor(() => expect(keys).toHaveLength(1));

    // Retry -> button disables while in-flight and reuses exact same key
    await user.click(submitBtn);
    await waitFor(() => expect(keys).toHaveLength(2));
    expect(keys[1]).toBe(keys[0]);
    expect(submitBtn).toBeDisabled();

    await user.click(submitBtn);
    expect(keys).toHaveLength(2);

    resolveSecond(jsonResponse(makeRefund()));
    await waitFor(() => expect(submitBtn).not.toBeDisabled());
  });
});
