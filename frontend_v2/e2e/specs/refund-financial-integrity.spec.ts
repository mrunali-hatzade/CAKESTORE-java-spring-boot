import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.6 Refund Partial Refunds, Idempotency & Financial Integrity', () => {
  test('enforces idempotency, remaining refundable balance across partial refunds, and prevents over-refunding', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    // Paid COD order for ₹550
    const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Integrity Refund Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-integrity-ref@e2e.cakestore.test',
        fulfillmentMethod: 'SELF_PICKUP',
        deliveryDate: futureDate,
        paymentMethod: 'COD',
        items: [{ productId: seed.truffleProductId, quantity: 1 }],
      },
    });
    expect(orderRes.ok()).toBe(true);
    const order = (await orderRes.json()) as { id: number; orderNumber: string };

    await request.patch(`${E2E_API_URL}/api/owner/orders/${order.id}/payment-status`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
      data: { paymentStatus: 'PAID', paymentNote: 'CASH_COLLECTED' },
    });

    // 1. Partial refund #1 (₹200) with idempotency key -> retry returns same record
    const key1 = `e2e-idem-1-${Date.now()}`;
    const firstAttempt = await request.post(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
      {
        headers: { Authorization: `Bearer ${customerAuth.session.token}` },
        data: {
          requestedAmount: 200,
          refundMethod: 'CASH',
          reason: 'Partial damage on frosting',
          idempotencyKey: key1,
        },
      }
    );
    expect(firstAttempt.ok()).toBe(true);

    const retryAttempt = await request.post(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
      {
        headers: { Authorization: `Bearer ${customerAuth.session.token}` },
        data: {
          requestedAmount: 200,
          refundMethod: 'CASH',
          reason: 'Partial damage on frosting',
          idempotencyKey: key1,
        },
      }
    );
    expect(retryAttempt.ok()).toBe(true);

    // Owner approves and settles partial refund #1 (₹200)
    const ownerList1 = await request.get(`${E2E_API_URL}/api/owner/refunds/orders/${order.id}`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    const refunds1 = (await ownerList1.json()) as Array<{ id: number }>;
    expect(refunds1.length).toBe(1);

    await request.post(`${E2E_API_URL}/api/owner/refunds/${refunds1[0].id}/approve`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    const settle1 = await request.post(
      `${E2E_API_URL}/api/owner/refunds/${refunds1[0].id}/dispatch?externalReference=CASH-E2E-1`,
      { headers: { Authorization: `Bearer ${ownerAuth.session.token}` } }
    );
    expect(settle1.ok()).toBe(true);

    // Re-dispatching an already SETTLED refund is idempotent and does not double-settle
    const repeatDispatch = await request.post(
      `${E2E_API_URL}/api/owner/refunds/${refunds1[0].id}/dispatch?externalReference=CASH-E2E-1-DUP`,
      { headers: { Authorization: `Bearer ${ownerAuth.session.token}` } }
    );
    expect(repeatDispatch.ok()).toBe(true);

    // 2. Attempting over-refund (₹400 > ₹350 remaining) is rejected
    const overRefundRes = await request.post(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
      {
        headers: { Authorization: `Bearer ${customerAuth.session.token}` },
        data: {
          requestedAmount: 400,
          refundMethod: 'CASH',
          reason: 'Exceeds remaining refundable balance',
          idempotencyKey: `e2e-over-${Date.now()}`,
        },
      }
    );
    expect([400, 409, 422]).toContain(overRefundRes.status());

    // 3. Second partial refund for exact remaining ₹350 succeeds and settles cleanly
    const secondRefundRes = await request.post(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
      {
        headers: { Authorization: `Bearer ${customerAuth.session.token}` },
        data: {
          requestedAmount: 350,
          refundMethod: 'CASH',
          reason: 'Remaining balance adjustment',
          idempotencyKey: `e2e-idem-2-${Date.now()}`,
        },
      }
    );
    expect(secondRefundRes.ok()).toBe(true);

    const ownerList2 = await request.get(`${E2E_API_URL}/api/owner/refunds/orders/${order.id}`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    const refunds2 = (await ownerList2.json()) as Array<{ id: number; status: string }>;
    const pendingSecond = refunds2.find((r) => r.status === 'REQUESTED')!;

    await request.post(`${E2E_API_URL}/api/owner/refunds/${pendingSecond.id}/approve`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    await request.post(
      `${E2E_API_URL}/api/owner/refunds/${pendingSecond.id}/dispatch?externalReference=CASH-E2E-2`,
      { headers: { Authorization: `Bearer ${ownerAuth.session.token}` } }
    );

    // Customer UI reflects full ₹550.00 settled and ₹0.00 remaining
    await customerAuth.page.goto(`/orders/${order.orderNumber}`);
    await expect(customerAuth.page.getByText('₹0.00').first()).toBeVisible();
    await expect(customerAuth.page.getByRole('button', { name: /Request Refund/i })).toHaveCount(0);
  });
});
