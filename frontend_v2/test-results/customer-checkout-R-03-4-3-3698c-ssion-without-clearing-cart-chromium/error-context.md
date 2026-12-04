# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: customer-checkout.spec.ts >> R-03.4.3 Customer COD Checkout & Failure Handling >> shows empty-cart checkout state and validates invalid checkout submission without clearing cart
- Location: e2e\specs\customer-checkout.spec.ts:6:3

# Error details

```
Error: expect(locator).toBeVisible() failed

Locator: getByText(/Your Store Basket is Empty/i)
Expected: visible
Timeout: 15000ms
Error: element(s) not found

Call log:
  - Expect "toBeVisible" getByText(/Your Store Basket is Empty/i) with timeout 15000ms
  - waiting for getByText(/Your Store Basket is Empty/i)

```

```yaml
- img
- paragraph: Loading bakery boutique storefront...
```

# Test source

```ts
  1  | import { test, expect } from '../fixtures/auth.fixture';
  2  | import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
  3  | import { E2E_API_URL } from '../helpers/test-accounts';
  4  | 
  5  | test.describe('R-03.4.3 Customer COD Checkout & Failure Handling', () => {
  6  |   test('shows empty-cart checkout state and validates invalid checkout submission without clearing cart', async ({
  7  |     customerAuth,
  8  |     request,
  9  |   }) => {
  10 |     const seed = await ensureE2eCatalogSeeded(request);
  11 |     const { page } = customerAuth;
  12 | 
  13 |     // 1. Empty cart checkout
  14 |     await page.goto(`/shop/${seed.shopId}?tab=checkout`);
> 15 |     await expect(page.getByText(/Your Store Basket is Empty/i)).toBeVisible();
     |                                                                 ^ Error: expect(locator).toBeVisible() failed
  16 | 
  17 |     // 2. Add item and submit invalid form
  18 |     await page.goto(`/shop/${seed.shopId}`);
  19 |     await page.getByText('E2E Belgian Truffle Cake').first().click();
  20 |     await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();
  21 | 
  22 |     await page.goto(`/shop/${seed.shopId}?tab=checkout`);
  23 |     await expect(page.getByText(/Online payment is currently unavailable for this bakery/i)).toBeVisible();
  24 | 
  25 |     const submitBtn = page.getByRole('button', { name: /Place Bakery Order/i });
  26 |     await page.evaluate(() => {
  27 |       const form = document.querySelector('form');
  28 |       if (form) form.noValidate = true;
  29 |     });
  30 |     await submitBtn.click();
  31 |     await expect(page.getByText('Please enter your full name.')).toBeVisible();
  32 | 
  33 |     // Cart remains intact
  34 |     const cartCount = await page.evaluate(
  35 |       () => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length
  36 |     );
  37 |     expect(cartCount).toBe(1);
  38 |   });
  39 | 
  40 |   test('preserves cart on backend checkout failure and places real COD order cleanly', async ({
  41 |     customerAuth,
  42 |     request,
  43 |   }) => {
  44 |     const seed = await ensureE2eCatalogSeeded(request);
  45 |     const { page, session } = customerAuth;
  46 | 
  47 |     await page.goto(`/shop/${seed.shopId}`);
  48 |     await page.getByText('E2E Belgian Truffle Cake').first().click();
  49 |     await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();
  50 | 
  51 |     await page.goto(`/shop/${seed.shopId}?tab=checkout`);
  52 |     await page.getByPlaceholder('e.g. Priya Sharma').fill('E2E Customer');
  53 |     await page.getByPlaceholder('priya@example.com').fill('e2e-cust@e2e.cakestore.test');
  54 |     await page.getByText('Bakery Store Pickup').click();
  55 | 
  56 |     const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
  57 |     await page.locator('input[type="date"]').fill(futureDate);
  58 | 
  59 |     // 1. Simulate backend failure once -> cart must NOT be cleared
  60 |     await page.route(`**/api/storefront/shops/${seed.shopId}/orders`, async (route) => {
  61 |       await route.fulfill({
  62 |         status: 500,
  63 |         contentType: 'application/json',
  64 |         body: JSON.stringify({ message: 'Simulated E2E checkout failure' }),
  65 |       });
  66 |     });
  67 | 
  68 |     await page.getByRole('button', { name: /Place Bakery Order/i }).click();
  69 |     await expect(page.getByText(/Simulated E2E checkout failure/i)).toBeVisible();
  70 | 
  71 |     const cartAfterFailure = await page.evaluate(
  72 |       () => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length
  73 |     );
  74 |     expect(cartAfterFailure).toBe(1);
  75 | 
  76 |     // 2. Unroute and submit real COD order against cake_platform_e2e
  77 |     await page.unroute(`**/api/storefront/shops/${seed.shopId}/orders`);
  78 |     await page.getByRole('button', { name: /Place Bakery Order/i }).click();
  79 | 
  80 |     await expect(page.getByText(/Order placed successfully with the bakery!/i)).toBeVisible();
  81 | 
  82 |     const cartAfterSuccess = await page.evaluate(
  83 |       () => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length
  84 |     );
  85 |     expect(cartAfterSuccess).toBe(0);
  86 | 
  87 |     // Verify persisted order via customer tracking API
  88 |     const trackingRes = await request.get(`${E2E_API_URL}/api/customer/storefront/tracking/orders`, {
  89 |       headers: { Authorization: `Bearer ${session.token}` },
  90 |     });
  91 |     expect(trackingRes.status()).toBe(200);
  92 |     const trackingBody = (await trackingRes.json()) as {
  93 |       content: Array<{ orderNumber: string; paymentMethod: string; status: string }>;
  94 |     };
  95 |     expect(trackingBody.content.length).toBeGreaterThanOrEqual(1);
  96 |     expect(trackingBody.content[0].paymentMethod).toBe('COD');
  97 |   });
  98 | });
  99 | 
```