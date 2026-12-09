import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { authenticateCustomerViaOtp } from '../helpers/customer-auth';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.3 Customer Order Tracking & Security Isolation', () => {
  test('displays newly placed COD order on tracking page, persists across reload, and isolates from other customers', async ({
    customerAuth,
    request,
  }) => {
    test.setTimeout(60_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const { page, session } = customerAuth;

    // Place a real COD order via storefront UI
    await page.goto(`/shop/${seed.shopId}`);
    await page.getByText('E2E Belgian Truffle Cake').first().click();
    await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();
    await expect
      .poll(() =>
        page.evaluate(() => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length)
      )
      .toBe(1);

    await page.goto(`/shop/${seed.shopId}?tab=checkout`);
    await page.getByPlaceholder('e.g. Priya Sharma').fill('E2E Tracker');
    await page.getByPlaceholder('priya@example.com').fill('e2e-track@e2e.cakestore.test');
    await page.getByText('Bakery Store Pickup').click();
    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
    await page.locator('input[type="date"]').fill(futureDate);
    await page.getByRole('button', { name: /Place Bakery Order/i }).click();

    await expect(page.getByText(/Order placed successfully with the bakery!/i)).toBeVisible();

    const trackingRes = await request.get(`${E2E_API_URL}/api/customer/storefront/tracking/orders`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    const trackingBody = (await trackingRes.json()) as {
      content: Array<{ orderNumber: string; totalAmount: number }>;
    };
    const orderNumber = trackingBody.content[0].orderNumber;

    // Open order tracking page directly
    await page.goto(`/orders/${orderNumber}`);
    await expect(page.getByText(orderNumber).first()).toBeVisible();
    await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();

    // Reload preserves order details
    await page.reload();
    await expect(page.getByText(orderNumber).first()).toBeVisible();

    // Invalid/unowned order lookup does not leak order data and gates behind OTP verification
    await page.goto('/orders/ORD-DOES-NOT-EXIST-999');
    await expect(page.getByText(/Verify Phone to Track Order/i).first()).toBeVisible();

    // Second customer session cannot access owner/admin endpoints or first customer's order list
    const otherCustomer = await authenticateCustomerViaOtp(request);
    const otherListRes = await request.get(`${E2E_API_URL}/api/customer/storefront/tracking/orders`, {
      headers: { Authorization: `Bearer ${otherCustomer.token}` },
    });
    expect(otherListRes.status()).toBe(200);
    const otherBody = (await otherListRes.json()) as {
      content: Array<{ orderNumber: string }>;
    };
    expect(otherBody.content.some((o) => o.orderNumber === orderNumber)).toBe(false);

    const custToOwner = await request.get(`${E2E_API_URL}/api/owner/orders`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(custToOwner.status()).toBe(403);
  });
});
