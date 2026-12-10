import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.6 Owner Refund Review & Offline Dispatch', () => {
  test('approves customer refund, records manual UPI offline dispatch, persists SETTLED, and updates customer tracking', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    // Setup: paid COD order + customer MANUAL_UPI refund request
    const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Owner Refund Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-own-ref@e2e.cakestore.test',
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

    const refRes = await request.post(
      `${E2E_API_URL}/api/storefront/orders/${order.orderNumber}/refund-request`,
      {
        headers: { Authorization: `Bearer ${customerAuth.session.token}` },
        data: {
          amount: 200,
          reason: 'Box crushed during pickup',
          idempotencyKey: `e2e-own-ref-${Date.now()}`,
        },
      }
    );
    expect(refRes.ok()).toBe(true);

    const { page } = ownerAuth;
    await page.goto('/dashboard/owner/refunds');

    const searchInput = page.getByPlaceholder(/Search/i).first();
    await searchInput.fill(order.orderNumber);
    const row = page.locator('tr', { hasText: order.orderNumber }).first();
    await expect(row).toBeVisible();

    // Open RefundDetailsModal via Review button
    await row.getByRole('button', { name: 'Review' }).click();
    await expect(page.getByText('₹200.00').first()).toBeVisible();
    await expect(page.getByText('Box crushed during pickup').first()).toBeVisible();

    // Approve Request
    await page.getByRole('button', { name: /Approve Request/i }).click();
    await expect(page.getByRole('heading', { name: 'Approve Refund Request' })).toBeVisible();
    await page.getByRole('button', { name: 'Approve Refund' }).click();
    await expect(row).toContainText(/APPROVED/i);

    // Reload and confirm APPROVED persisted
    await page.reload();
    await page.getByPlaceholder(/Search/i).first().fill(order.orderNumber);
    await page.locator('tr', { hasText: order.orderNumber }).first().getByRole('button', { name: 'Review' }).click();

    // Record Offline Disbursement (MANUAL_UPI) with synthetic UTR reference
    await page
      .getByLabel(/External Reference \/ Receipt or UPI UTR/i)
      .fill('UTR-E2E-998811');
    await page.getByRole('button', { name: /Record Offline Disbursement/i }).click();
    await page.getByRole('button', { name: 'Confirm & Record Settled' }).click();

    await expect(page.locator('tr', { hasText: order.orderNumber }).first()).toContainText(/SETTLED/i);
    await expect(page.getByRole('button', { name: /Record Offline Disbursement/i })).toHaveCount(0);

    // Customer sees SETTLED and updated remaining balance (₹350.00)
    await customerAuth.page.goto(`/orders/${order.orderNumber}`);
    await expect(customerAuth.page.getByText(/SETTLED/i).first()).toBeVisible();
    await expect(customerAuth.page.getByText('₹350.00').first()).toBeVisible();
  });

  test('validates rejection reason before rejecting a refund request', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    const orderRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Owner Reject Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-own-rej@e2e.cakestore.test',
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
          amount: 150,
          reason: 'Changed mind after pickup',
          idempotencyKey: `e2e-own-rej-${Date.now()}`,
        },
      }
    );

    const { page } = ownerAuth;
    await page.goto('/dashboard/owner/refunds');
    await page.getByPlaceholder(/Search/i).first().fill(order.orderNumber);
    await page.locator('tr', { hasText: order.orderNumber }).first().getByRole('button', { name: 'Review' }).click();

    await page.getByRole('button', { name: /^Reject$/i }).click();
    const reasonInput = page.getByLabel(/Rejection Reason/i);
    await reasonInput.fill('No');
    await page.getByRole('button', { name: /Confirm Rejection/i }).click();
    // Modal stays open when reason is too short
    await expect(page.getByRole('button', { name: /Confirm Rejection/i })).toBeVisible();

    await reasonInput.fill('Item already consumed cleanly');
    await page.getByRole('button', { name: /Confirm Rejection/i }).click();
    await expect(page.locator('tr', { hasText: order.orderNumber }).first()).toContainText(/REJECTED/i);

    await page.reload();
    await page.getByPlaceholder(/Search/i).first().fill(order.orderNumber);
    await expect(page.locator('tr', { hasText: order.orderNumber }).first()).toContainText(/REJECTED/i);
  });
});
