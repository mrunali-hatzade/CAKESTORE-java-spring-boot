import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.4 Owner Order Management, Lifecycle & Refund Entry Points', () => {
  test('displays real customer COD order, searches, transitions through valid lifecycle, blocks terminal mutation, and reflects in customer tracking', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    // 1. Place a real COD order as an OTP-authenticated customer
    const createRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Owner Lifecycle Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-lifecycle@e2e.cakestore.test',
        fulfillmentMethod: 'SELF_PICKUP',
        deliveryDate: futureDate,
        paymentMethod: 'COD',
        items: [{ productId: seed.truffleProductId, quantity: 2 }],
      },
    });
    expect(createRes.ok()).toBe(true);
    const order = (await createRes.json()) as { id: number; orderNumber: string };

    const { page, session } = ownerAuth;
    await page.goto('/dashboard/owner/orders');

    // Search for the newly created order
    const searchInput = page.getByPlaceholder(/Search by order #, customer, phone/i);
    await searchInput.fill(order.orderNumber);
    await expect(page.getByText(`#${order.orderNumber}`).first()).toBeVisible();
    await expect(page.getByText('Owner Lifecycle Buyer').first()).toBeVisible();

    // Open OrderDetailsModal and verify product, quantity, and pickup info
    await page.getByText(`#${order.orderNumber}`).first().click();
    await expect(page.getByText(`Order #${order.orderNumber}`).first()).toBeVisible();
    await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
    await expect(page.getByText(/Store Pickup|Bakery Store Pickup/i).last()).toBeVisible();

    // Transition NEW -> CONFIRMED -> PREPARING -> READY -> COMPLETED (last() targets modal button, not top filter tab)
    await page.getByRole('button', { name: 'Confirmed', exact: true }).last().click();
    await page.getByRole('button', { name: 'Baking', exact: true }).last().click();
    await page.getByRole('button', { name: 'Ready', exact: true }).last().click();
    await page.getByRole('button', { name: 'Completed', exact: true }).last().click();

    // Terminal COMPLETED state disables modal transition buttons
    await expect(page.getByRole('button', { name: 'Confirmed', exact: true }).last()).toBeDisabled();

    // Reload and confirm COMPLETED persisted
    await page.reload();
    await page.getByPlaceholder(/Search by order #, customer, phone/i).fill(order.orderNumber);
    const completedRow = page.locator('tr', { hasText: `#${order.orderNumber}` }).first();
    await expect(completedRow.getByText(/Completed/i).first()).toBeVisible();

    // Backend rejects invalid transition from terminal COMPLETED state
    const invalidTransitionRes = await request.patch(
      `${E2E_API_URL}/api/owner/orders/${order.id}/status`,
      {
        headers: { Authorization: `Bearer ${session.token}` },
        data: { status: 'NEW' },
      }
    );
    expect([400, 409, 422]).toContain(invalidTransitionRes.status());

    // Customer tracking page reflects owner-driven COMPLETED status
    await customerAuth.page.goto(`/orders/${order.orderNumber}`);
    await expect(customerAuth.page.getByText(order.orderNumber).first()).toBeVisible();
    await expect(customerAuth.page.getByText(/Completed/i).first()).toBeVisible();
  });

  test('requires cancellation confirmation and exposes refund entry points only where eligible', async ({
    customerAuth,
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);

    const createRes = await request.post(`${E2E_API_URL}/api/storefront/shops/${seed.shopId}/orders`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
      data: {
        customerName: 'Owner Cancel Buyer',
        customerPhone: customerAuth.session.phone,
        customerEmail: 'e2e-cancel@e2e.cakestore.test',
        fulfillmentMethod: 'SELF_PICKUP',
        deliveryDate: futureDate,
        paymentMethod: 'COD',
        items: [{ productId: seed.truffleProductId, quantity: 1 }],
      },
    });
    expect(createRes.ok()).toBe(true);
    const order = (await createRes.json()) as { id: number; orderNumber: string };

    const { page } = ownerAuth;
    await page.goto('/dashboard/owner/orders');
    await page.getByPlaceholder(/Search by order #, customer, phone/i).fill(order.orderNumber);
    const row = page.locator('tr', { hasText: `#${order.orderNumber}` }).first();
    await expect(row).toBeVisible();

    // Select CANCELLED -> dialog appears; Cancel aborts without cancelling
    const statusSelect = row.getByRole('combobox').last();
    await statusSelect.selectOption('CANCELLED');
    await expect(page.getByRole('heading', { name: 'Cancel Order' })).toBeVisible();
    await page.getByRole('button', { name: 'Cancel', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Cancel Order' })).toHaveCount(0);

    // Confirm cancellation
    await statusSelect.selectOption('CANCELLED');
    await page.getByRole('button', { name: 'Confirm Cancellation' }).click();
    await expect(row.getByText(/Cancelled/i).first()).toBeVisible();

    // Unpaid (PENDING) cancelled COD order must NOT expose Initiate Refund or Refund Review Required
    await page.getByText(`#${order.orderNumber}`).first().click();
    await expect(page.getByText(/Refund Review Required/i)).toHaveCount(0);
    await expect(page.getByRole('button', { name: /Initiate Refund/i })).toHaveCount(0);

    // Owner Refunds navigation entry point exists in dashboard sidebar
    await page.keyboard.press('Escape');
    const refundsNavLink = page.getByRole('link', { name: /Refunds/i }).first();
    await expect(refundsNavLink).toHaveAttribute('href', '/dashboard/owner/refunds');
  });
});
