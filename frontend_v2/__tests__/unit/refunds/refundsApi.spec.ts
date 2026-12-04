import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '@/lib/api/client';
import { getRefundErrorMessage, refundsApi } from '@/lib/api/refunds';

describe('lib/api/refunds', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  it('submits customer refund request with encoded orderNumber and preserves idempotencyKey across retries', async () => {
    sessionStorage.setItem('cakeStoreGuestToken', 'guest-token-abc');
    const payload = {
      amount: 500,
      reason: 'Cake arrived damaged',
      idempotencyKey: 'CUST_REFUND_ORD-101_fixed-uuid',
    };

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ message: 'Temporary error' }), {
          status: 503,
          headers: { 'Content-Type': 'application/json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            orderNumber: 'ORD/101',
            orderStatus: 'DELIVERED',
            financialStatus: 'PAID',
            totalOrderAmount: 500,
            settledCollections: 500,
            settledRefunds: 0,
            refundableCapacity: 500,
            refundRequests: [
              {
                refundRef: 'RFND-55',
                requestedAmount: 500,
                status: 'REQUESTED',
                reason: 'Cake arrived damaged',
                refundMethod: 'CASH',
                createdAt: '2026-12-02T10:00:00Z',
                updatedAt: '2026-12-02T10:00:00Z',
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      );
    vi.stubGlobal('fetch', fetchMock);

    await expect(refundsApi.submitCustomerRefundRequest('ORD/101', payload)).rejects.toMatchObject({
      status: 503,
    });

    const retryResult = await refundsApi.submitCustomerRefundRequest('ORD/101', payload);
    expect(retryResult.refundRequests[0]?.refundRef).toBe('RFND-55');

    expect(fetchMock).toHaveBeenCalledTimes(2);
    for (const [url, init] of fetchMock.mock.calls) {
      expect(url).toBe('http://localhost:8080/api/storefront/orders/ORD%2F101/refund-request');
      expect(init.method).toBe('POST');
      expect(JSON.parse(init.body as string)).toEqual(payload);
    }
  });

  it('executes owner refund endpoints and dispatchRefund query params accurately', async () => {
    localStorage.setItem('cakestore_token', 'owner-jwt');
    const mockRefund = { id: 12, refundRef: 'RFND-12', status: 'APPROVED' };

    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(
        new Response(JSON.stringify(mockRefund), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    await refundsApi.initiateRefund({
      orderId: 99,
      amount: 250,
      reason: 'Wrong flavor',
      refundMethod: 'CASH',
      idempotencyKey: 'OWNER_REFUND_key-1',
    });
    expect(fetchMock.mock.calls[0][0]).toBe('http://localhost:8080/api/owner/refunds');

    await refundsApi.dispatchRefund(12, 'UPI-UTR-999');
    expect(fetchMock.mock.calls[1][0]).toBe(
      'http://localhost:8080/api/owner/refunds/12/dispatch?externalReference=UPI-UTR-999'
    );

    await refundsApi.rejectRefund(12, { rejectionReason: 'Already delivered intact' });
    expect(fetchMock.mock.calls[2][0]).toBe('http://localhost:8080/api/owner/refunds/12/reject');

    await refundsApi.reconcileRefund(12);
    expect(fetchMock.mock.calls[3][0]).toBe('http://localhost:8080/api/owner/refunds/12/reconcile');
  });

  it('maps refund ApiErrors cleanly and masks internal Java exception strings', () => {
    expect(getRefundErrorMessage(new ApiError(401, 'Unauthorized'))).toContain('session has expired');
    expect(getRefundErrorMessage(new ApiError(403, 'Forbidden'))).toContain('do not have permission');
    expect(getRefundErrorMessage(new ApiError(404, 'Not Found'))).toContain('not found');
    expect(getRefundErrorMessage(new ApiError(500, 'Boom'))).toContain('server error');
    expect(
      getRefundErrorMessage(new ApiError(409, 'Conflict', { error: 'Duplicate active refund request' }))
    ).toBe('Duplicate active refund request');
    expect(
      getRefundErrorMessage(
        new ApiError(409, 'Conflict', { error: 'java.lang.IllegalStateException: internal' })
      )
    ).toBe('This refund state has already changed. Please refresh and try again.');
  });
});
