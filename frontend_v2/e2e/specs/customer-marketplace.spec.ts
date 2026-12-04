import { test, expect } from '@playwright/test';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';

test.describe('R-03.4.3 Customer Marketplace & Bakery Discovery', () => {
  test('loads marketplace, displays synthetic bakeries, opens storefront, and reflects sold-out availability', async ({
    page,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);

    await page.goto('/explore');
    await expect(page.getByText(seed.shopName).first()).toBeVisible();
    await expect(page.getByText(seed.secondShopName).first()).toBeVisible();

    await page.goto(`/shop/${seed.shopId}?tab=shop`);
    await expect(page.getByRole('heading', { name: seed.shopName }).first()).toBeVisible();
    await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();

    // Sold-out product is blocked on storefront product detail endpoint
    await page.goto(`/shop/${seed.shopId}/product/${seed.soldOutProductId}`);
    await expect(page.getByText(/Product is currently unavailable/i).first()).toBeVisible();
  });

  test('renders empty marketplace state when search matches no bakeries', async ({ page, request }) => {
    await ensureE2eCatalogSeeded(request);

    await page.goto('/explore?search=NonExistentBakeryXYZ999');
    await expect(page.getByText(/No Bakeries|No matching bakeries|0 bakeries/i).first()).toBeVisible();
  });
});
