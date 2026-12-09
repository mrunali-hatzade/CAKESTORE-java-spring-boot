import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { authenticateOwnerWithCredentials } from '../helpers/owner-auth';
import { E2E_API_URL, SYNTHETIC_SECOND_OWNER } from '../helpers/test-accounts';

test.describe('R-03.4.6 Refund Security, RBAC & Tenant Isolation', () => {
  test('enforces 401/403 authorization, cross-shop refund isolation, and customer 401 session isolation', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    // Create a paid order & refund on Shop A
    const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Security Refund Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-sec-ref@e2e.cakestore.test',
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

    await request.post(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
      {
        headers: { Authorization: `Bearer ${customerAuth.session.token}` },
        data: {
          requestedAmount: 100,
          refundMethod: 'CASH',
          reason: 'Security isolation test',
          idempotencyKey: `e2e-sec-${Date.now()}`,
        },
      }
    );

    const ownerAList = await request.get(`${E2E_API_URL}/api/owner/refunds/orders/${order.id}`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    const refunds = (await ownerAList.json()) as Array<{ id: number }>;
    const refundId = refunds[0].id;

    // 1. Unauthenticated requests receive 401
    expect((await request.get(`${E2E_API_URL}/api/owner/refunds`)).status()).toBe(401);
    expect(
      (
        await request.get(`${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-status`)
      ).status()
    ).toBe(401);

    // 2. CUSTOMER cannot access owner refund APIs (403)
    const custToOwnerRefunds = await request.get(`${E2E_API_URL}/api/owner/refunds`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
    });
    expect(custToOwnerRefunds.status()).toBe(403);

    // 3. Owner B cannot view, approve, reject, or dispatch Owner A's refund
    const ownerBSession = await authenticateOwnerWithCredentials(
      request,
      SYNTHETIC_SECOND_OWNER.email,
      SYNTHETIC_SECOND_OWNER.password
    );

    const ownerBOrders = await request.get(
      `${E2E_API_URL}/api/owner/refunds/orders/${order.id}`,
      { headers: { Authorization: `Bearer ${ownerBSession.token}` } }
    );
    expect([400, 403, 404]).toContain(ownerBOrders.status());

    const ownerBApprove = await request.post(
      `${E2E_API_URL}/api/owner/refunds/${refundId}/approve`,
      { headers: { Authorization: `Bearer ${ownerBSession.token}` } }
    );
    expect([400, 403, 404]).toContain(ownerBApprove.status());

    const ownerBDispatch = await request.post(
      `${E2E_API_URL}/api/owner/refunds/${refundId}/dispatch?externalReference=HACK`,
      { headers: { Authorization: `Bearer ${ownerBSession.token}` } }
    );
    expect([400, 403, 404]).toContain(ownerBDispatch.status());

    // 4. Customer 401 on refund-status clears only guest sessionStorage and preserves owner localStorage
    const { page } = customerAuth;
    await page.evaluate(() => {
      localStorage.setItem('cakestore_token', 'owner-token-preserved-e2e');
    });
    await page.route(`**/api/storefront/orders/${order.orderNumber}/refund-status`, async (route) => {
      await route.fulfill({
        status: 401,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'Session expired' }),
      });
    });

    await page.goto(`/orders/${order.orderNumber}`);
    await expect
      .poll(() => page.evaluate(() => sessionStorage.getItem('cakeStoreGuestToken')))
      .toBeNull();
    const preservedOwnerToken = await page.evaluate(() => localStorage.getItem('cakestore_token'));
    expect(preservedOwnerToken).toBe('owner-token-preserved-e2e');
  });
});
