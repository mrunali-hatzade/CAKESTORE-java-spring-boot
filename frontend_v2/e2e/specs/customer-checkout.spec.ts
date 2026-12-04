import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.3 Customer COD Checkout & Failure Handling', () => {
  test('shows empty-cart checkout state and validates invalid checkout submission without clearing cart', async ({
    customerAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const { page } = customerAuth;

    // 1. Empty cart checkout
    await page.goto(`/shop/${seed.shopId}?tab=checkout`);
    await expect(page.getByText(/Your Store Basket is Empty/i)).toBeVisible();

    // 2. Add item and submit invalid form
    await page.goto(`/shop/${seed.shopId}`);
    await page.getByText('E2E Belgian Truffle Cake').first().click();
    await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();

    await page.goto(`/shop/${seed.shopId}?tab=checkout`);
    await expect(page.getByText(/Online payment is currently unavailable for this bakery/i)).toBeVisible();

    const submitBtn = page.getByRole('button', { name: /Place Bakery Order/i });
    await page.evaluate(() => {
      const form = document.querySelector('form');
      if (form) form.noValidate = true;
    });
    await submitBtn.click();
    await expect(page.getByText('Please enter your full name.')).toBeVisible();

    // Cart remains intact
    const cartCount = await page.evaluate(
      () => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length
    );
    expect(cartCount).toBe(1);
  });

  test('preserves cart on backend checkout failure and places real COD order cleanly', async ({
    customerAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const { page, session } = customerAuth;

    await page.goto(`/shop/${seed.shopId}`);
    await page.getByText('E2E Belgian Truffle Cake').first().click();
    await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();

    await page.goto(`/shop/${seed.shopId}?tab=checkout`);
    await page.getByPlaceholder('e.g. Priya Sharma').fill('E2E Customer');
    await page.getByPlaceholder('priya@example.com').fill('e2e-cust@e2e.cakestore.test');
    await page.getByText('Bakery Store Pickup').click();

    const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
    await page.locator('input[type="date"]').fill(futureDate);

    // 1. Simulate backend failure once -> cart must NOT be cleared
    await page.route(`**/api/storefront/shops/${seed.shopId}/orders`, async (route) => {
      await route.fulfill({
        status: 500,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'Simulated E2E checkout failure' }),
      });
    });

    await page.getByRole('button', { name: /Place Bakery Order/i }).click();
    await expect(page.getByText(/Simulated E2E checkout failure/i)).toBeVisible();

    const cartAfterFailure = await page.evaluate(
      () => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length
    );
    expect(cartAfterFailure).toBe(1);

    // 2. Unroute and submit real COD order against cake_platform_e2e
    await page.unroute(`**/api/storefront/shops/${seed.shopId}/orders`);
    await page.getByRole('button', { name: /Place Bakery Order/i }).click();

    await expect(page.getByText(/Order placed successfully with the bakery!/i)).toBeVisible();

    const cartAfterSuccess = await page.evaluate(
      () => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length
    );
    expect(cartAfterSuccess).toBe(0);

    // Verify persisted order via customer tracking API
    const trackingRes = await request.get(`${E2E_API_URL}/api/customer/storefront/tracking/orders`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(trackingRes.status()).toBe(200);
    const trackingBody = (await trackingRes.json()) as {
      content: Array<{ orderNumber: string; paymentMethod: string; status: string }>;
    };
    expect(trackingBody.content.length).toBeGreaterThanOrEqual(1);
    expect(trackingBody.content[0].paymentMethod).toBe('COD');
  });
});
