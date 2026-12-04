# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: customer-cart.spec.ts >> R-03.4.3 Customer Cart, Persistence & Single-Shop Restriction >> adds item, updates quantity, persists across reload, removes item, and recovers from malformed cart
- Location: e2e\specs\customer-cart.spec.ts:5:3

# Error details

```
Test timeout of 60000ms exceeded.
```

```
Error: locator.click: Test timeout of 60000ms exceeded.
Call log:
  - waiting for getByText('E2E Belgian Truffle Cake').first()

```

# Page snapshot

```yaml
- paragraph [ref=f1e6]: Loading bakery boutique storefront...
```

# Test source

```ts
  1  | import { test, expect } from '@playwright/test';
  2  | import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
  3  | 
  4  | test.describe('R-03.4.3 Customer Cart, Persistence & Single-Shop Restriction', () => {
  5  |   test('adds item, updates quantity, persists across reload, removes item, and recovers from malformed cart', async ({
  6  |     page,
  7  |     request,
  8  |   }) => {
  9  |     const seed = await ensureE2eCatalogSeeded(request);
  10 | 
  11 |     // Malformed localStorage cart recovers safely
  12 |     await page.goto('/');
  13 |     await page.evaluate(() => {
  14 |       localStorage.setItem('cakestore_v2_cart', '{invalid-json');
  15 |     });
  16 | 
  17 |     await page.goto(`/shop/${seed.shopId}`);
> 18 |     await page.getByText('E2E Belgian Truffle Cake').first().click();
     |                                                              ^ Error: locator.click: Test timeout of 60000ms exceeded.
  19 |     await page.getByRole('button', { name: /1 kg/i }).first().click();
  20 |     await page.getByRole('button', { name: /Add to (Basket|Cart) • ₹950/i }).click();
  21 |     await expect
  22 |       .poll(() =>
  23 |         page.evaluate(() => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length)
  24 |       )
  25 |       .toBe(1);
  26 | 
  27 |     const increaseBtn = page.getByRole('button', { name: /Increase quantity/i }).first();
  28 |     const drawerBackdrop = page.locator('.fixed.inset-0.z-50').first();
  29 |     if (!(await drawerBackdrop.isVisible().catch(() => false))) {
  30 |       await page.getByRole('button', { name: /Open cart/i }).first().click();
  31 |     }
  32 |     await expect(increaseBtn).toBeVisible();
  33 |     await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
  34 |     await expect(page.getByText('₹950').first()).toBeVisible();
  35 | 
  36 |     // Increase quantity -> ₹1900
  37 |     await increaseBtn.click();
  38 |     await expect(page.getByText(/₹1,?900/).first()).toBeVisible();
  39 | 
  40 |     // Reload page -> cart persists
  41 |     await page.reload();
  42 |     await page.getByRole('button', { name: /Open cart/i }).first().click();
  43 |     await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
  44 |     await expect(page.getByText(/₹1,?900/).first()).toBeVisible();
  45 | 
  46 |     // Remove item -> empty cart
  47 |     await page.getByRole('button', { name: /Remove/i }).first().click();
  48 |     await expect(page.getByText(/empty/i).first()).toBeVisible();
  49 |   });
  50 | 
  51 |   test('enforces single-shop cart restriction when adding from a second bakery', async ({
  52 |     page,
  53 |     request,
  54 |   }) => {
  55 |     const seed = await ensureE2eCatalogSeeded(request);
  56 | 
  57 |     // Add item from primary bakery
  58 |     await page.goto(`/shop/${seed.shopId}`);
  59 |     await page.getByText('E2E Belgian Truffle Cake').first().click();
  60 |     await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();
  61 |     await expect.poll(() =>
  62 |       page.evaluate(() => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length)
  63 |     ).toBe(1);
  64 | 
  65 |     // Visit second bakery and attempt to add its product
  66 |     await page.goto(`/shop/${seed.secondShopId}`);
  67 |     await page.getByText('E2E Mango Mousse Cake').first().click();
  68 |     await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();
  69 | 
  70 |     await expect(page.getByText(/Your cart currently contains items from/i)).toBeVisible();
  71 |     await page.getByRole('button', { name: /Clear Cart & Order from/i }).click();
  72 | 
  73 |     // Cart now holds second bakery item
  74 |     await expect
  75 |       .poll(() =>
  76 |         page.evaluate(() => {
  77 |           const items = JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]');
  78 |           return items[0]?.shopId;
  79 |         })
  80 |       )
  81 |       .toBe(seed.secondShopId);
  82 |   });
  83 | });
  84 | 
```