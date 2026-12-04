import { test, expect } from '@playwright/test';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';

test.describe('R-03.4.3 Customer Product Details, Variants & Add-ons', () => {
  test('opens product detail modal, updates total on variant & add-on selection, and blocks sold-out add', async ({
    page,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);

    await page.goto(`/shop/${seed.shopId}`);
    await page.getByText('E2E Belgian Truffle Cake').first().click();

    await expect(page.getByText('Rich dark chocolate ganache sponge for E2E testing').first()).toBeVisible();
    await expect(page.getByRole('button', { name: /Add to (Basket|Cart) • ₹550/i })).toBeVisible();

    // Select 1 kg variant (₹950)
    await page.getByRole('button', { name: /1 kg/i }).first().click();
    await expect(page.getByRole('button', { name: /Add to (Basket|Cart) • ₹950/i })).toBeVisible();

    // Select Gold Birthday Topper add-on (+₹99 -> ₹1049)
    await page.getByText('Gold Birthday Topper').first().click();
    await expect(page.getByRole('button', { name: /Add to (Basket|Cart) • ₹1049/i })).toBeVisible();

    // Navigate to sold-out product and confirm unavailable product cannot be added
    await page.goto(`/shop/${seed.shopId}/product/${seed.soldOutProductId}`);
    await expect(page.getByText(/Product is currently unavailable/i).first()).toBeVisible();
    await expect(page.getByRole('button', { name: /Add to (Basket|Cart)/i })).toHaveCount(0);
  });
});
