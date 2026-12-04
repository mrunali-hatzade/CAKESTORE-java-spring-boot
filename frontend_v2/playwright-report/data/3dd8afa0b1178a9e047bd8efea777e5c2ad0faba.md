# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: customer-order-tracking.spec.ts >> R-03.4.3 Customer Order Tracking & Security Isolation >> displays newly placed COD order on tracking page, persists across reload, and isolates from other customers
- Location: e2e\specs\customer-order-tracking.spec.ts:7:3

# Error details

```
Test timeout of 60000ms exceeded.
```

```
Error: locator.click: Target page, context or browser has been closed
Call log:
  - waiting for getByText('E2E Belgian Truffle Cake').first()

```

# Page snapshot

```yaml
- generic [active] [ref=f1e1]:
  - generic [ref=f1e3]:
    - heading "Something went wrong" [level=3] [ref=f1e7]
    - paragraph [ref=f1e8]: "Could not write JSON: failed to lazily initialize a collection of role: com.cakeplatform.api.modules.product.Product.images: could not initialize proxy - no Session"
    - button "Try Again" [ref=f1e9] [cursor=pointer]
  - alert [ref=f1e13]
```

# Test source

```ts
  1  | import { test, expect } from '../fixtures/auth.fixture';
  2  | import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
  3  | import { authenticateCustomerViaOtp } from '../helpers/customer-auth';
  4  | import { E2E_API_URL } from '../helpers/test-accounts';
  5  | 
  6  | test.describe('R-03.4.3 Customer Order Tracking & Security Isolation', () => {
  7  |   test('displays newly placed COD order on tracking page, persists across reload, and isolates from other customers', async ({
  8  |     customerAuth,
  9  |     request,
  10 |   }) => {
  11 |     test.setTimeout(60_000);
  12 |     const seed = await ensureE2eCatalogSeeded(request);
  13 |     const { page, session } = customerAuth;
  14 | 
  15 |     // Place a real COD order via storefront UI
  16 |     await page.goto(`/shop/${seed.shopId}`);
> 17 |     await page.getByText('E2E Belgian Truffle Cake').first().click();
     |                                                              ^ Error: locator.click: Target page, context or browser has been closed
  18 |     await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();
  19 |     await expect
  20 |       .poll(() =>
  21 |         page.evaluate(() => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length)
  22 |       )
  23 |       .toBe(1);
  24 | 
  25 |     await page.goto(`/shop/${seed.shopId}?tab=checkout`);
  26 |     await page.getByPlaceholder('e.g. Priya Sharma').fill('E2E Tracker');
  27 |     await page.getByPlaceholder('priya@example.com').fill('e2e-track@e2e.cakestore.test');
  28 |     await page.getByText('Bakery Store Pickup').click();
  29 |     const futureDate = new Date(Date.now() + 3 * 86400_000).toISOString().slice(0, 10);
  30 |     await page.locator('input[type="date"]').fill(futureDate);
  31 |     await page.getByRole('button', { name: /Place Bakery Order/i }).click();
  32 | 
  33 |     await expect(page.getByText(/Order placed successfully with the bakery!/i)).toBeVisible();
  34 | 
  35 |     const trackingRes = await request.get(`${E2E_API_URL}/api/customer/storefront/tracking/orders`, {
  36 |       headers: { Authorization: `Bearer ${session.token}` },
  37 |     });
  38 |     const trackingBody = (await trackingRes.json()) as {
  39 |       content: Array<{ orderNumber: string; totalAmount: number }>;
  40 |     };
  41 |     const orderNumber = trackingBody.content[0].orderNumber;
  42 | 
  43 |     // Open order tracking page directly
  44 |     await page.goto(`/orders/${orderNumber}`);
  45 |     await expect(page.getByText(orderNumber).first()).toBeVisible();
  46 |     await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
  47 | 
  48 |     // Reload preserves order details
  49 |     await page.reload();
  50 |     await expect(page.getByText(orderNumber).first()).toBeVisible();
  51 | 
  52 |     // Invalid order lookup fails safely
  53 |     await page.goto('/orders/ORD-DOES-NOT-EXIST-999');
  54 |     await expect(page.getByText(/not found|could not|unable/i).first()).toBeVisible();
  55 | 
  56 |     // Second customer session cannot access owner/admin endpoints or first customer's order list
  57 |     const otherCustomer = await authenticateCustomerViaOtp(request);
  58 |     const otherListRes = await request.get(`${E2E_API_URL}/api/customer/storefront/tracking/orders`, {
  59 |       headers: { Authorization: `Bearer ${otherCustomer.token}` },
  60 |     });
  61 |     expect(otherListRes.status()).toBe(200);
  62 |     const otherBody = (await otherListRes.json()) as {
  63 |       content: Array<{ orderNumber: string }>;
  64 |     };
  65 |     expect(otherBody.content.some((o) => o.orderNumber === orderNumber)).toBe(false);
  66 | 
  67 |     const custToOwner = await request.get(`${E2E_API_URL}/api/owner/orders`, {
  68 |       headers: { Authorization: `Bearer ${session.token}` },
  69 |     });
  70 |     expect(custToOwner.status()).toBe(403);
  71 |   });
  72 | });
  73 | 
```