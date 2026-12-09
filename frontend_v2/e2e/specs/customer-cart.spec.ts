import { test, expect } from '@playwright/test';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';

test.describe('R-03.4.3 Customer Cart, Persistence & Single-Shop Restriction', () => {
  test('adds item, updates quantity, persists across reload, removes item, and recovers from malformed cart', async ({
    page,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);

    // Malformed localStorage cart recovers safely
    await page.goto('/');
    await page.evaluate(() => {
      localStorage.setItem('cakestore_v2_cart', '{invalid-json');
    });

    await page.goto(`/shop/${seed.shopId}`);
    await page.getByText('E2E Belgian Truffle Cake').first().click();
    await page.getByRole('button', { name: /1 kg/i }).first().click();
    await page.getByRole('button', { name: /Add to (Basket|Cart) • ₹950/i }).click();
    await expect
      .poll(() =>
        page.evaluate(() => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length)
      )
      .toBe(1);

    const drawerBackdrop = page.locator('.fixed.inset-0.z-50').first();
    if (!(await drawerBackdrop.isVisible().catch(() => false))) {
      await page.getByRole('button', { name: /Open cart/i }).first().click();
    }
    const removeBtn = page.getByRole('button', { name: 'Remove item' }).first();
    const increaseBtn = removeBtn.locator('xpath=preceding::button[1]');
    await expect(removeBtn).toBeVisible();
    await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
    await expect(page.getByText('₹950').first()).toBeVisible();

    // Increase quantity -> ₹1900
    await increaseBtn.click();
    await expect(page.getByText(/₹1,?900/).first()).toBeVisible();

    // Reload page -> cart persists
    await page.reload();
    await page.getByRole('button', { name: /Open cart/i }).first().click();
    await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();
    await expect(page.getByText(/₹1,?900/).first()).toBeVisible();

    // Remove item -> empty cart
    await page.getByRole('button', { name: 'Remove item' }).first().click();
    await expect(page.getByText(/empty/i).first()).toBeVisible();
  });

  test('enforces single-shop cart restriction when adding from a second bakery', async ({
    page,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);

    // Add item from primary bakery
    await page.goto(`/shop/${seed.shopId}`);
    await page.getByText('E2E Belgian Truffle Cake').first().click();
    await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();
    await expect.poll(() =>
      page.evaluate(() => JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]').length)
    ).toBe(1);

    // Visit second bakery and attempt to add its product
    await page.goto(`/shop/${seed.secondShopId}`);
    await page.getByText('E2E Mango Mousse Cake').first().click();
    await page.getByRole('button', { name: /Add to (Basket|Cart)/i }).click();

    await expect(page.getByText(/Your cart currently contains items from/i)).toBeVisible();
    await page.getByRole('button', { name: /Clear Cart & Order from/i }).click();

    // Cart now holds second bakery item
    await expect
      .poll(() =>
        page.evaluate(() => {
          const items = JSON.parse(localStorage.getItem('cakestore_v2_cart') || '[]');
          return items[0]?.shopId;
        })
      )
      .toBe(seed.secondShopId);
  });
});
