import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.4 Owner Product Management (CRUD, Variants & Stock)', () => {
  test('validates, creates with variants, edits, persists across reload, and deletes a synthetic product', async ({
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const { page, session } = ownerAuth;

    const uniqueSuffix = Date.now().toString().slice(-5);
    const createdName = `E2E Praline Cake ${uniqueSuffix}`;
    const editedName = `E2E Praline Deluxe ${uniqueSuffix}`;

    await page.goto('/dashboard/owner/products');
    await expect(page.getByText('E2E Belgian Truffle Cake').first()).toBeVisible();

    // 1. Open modal and verify compare-at price validation
    await page.getByRole('button', { name: /Add Cake/i }).click();
    await page.getByPlaceholder('e.g. Belgian Dark Truffle').fill(createdName);
    await page.getByPlaceholder('e.g. 550 (Optional)').fill('100');
    await page.getByRole('button', { name: 'Publish Cake to Catalog' }).click();
    await expect(
      page.getByText('Original compare-at price must be greater than the selling price to show a discount.')
    ).toBeVisible();

    // Fix compare-at price & add custom variant
    await page.getByPlaceholder('e.g. 550 (Optional)').fill('');
    await page.getByPlaceholder('Variant (e.g. 1.5 kg)').fill('1.5 kg');
    await page.getByPlaceholder('Price (₹)', { exact: true }).fill('1250');
    await page.getByRole('button', { name: '+ Add' }).click();
    await expect(page.getByText('1.5 kg').first()).toBeVisible();

    await page.getByRole('button', { name: 'Publish Cake to Catalog' }).click();
    await expect(page.getByText(createdName).first()).toBeVisible();

    // Reload and confirm persistence in UI and API
    await page.reload();
    await expect(page.getByText(createdName).first()).toBeVisible();

    const listRes = await request.get(`${E2E_API_URL}/api/owner/products?search=${encodeURIComponent(createdName)}`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(listRes.ok()).toBe(true);
    const listBody = (await listRes.json()) as { content: Array<{ id: number; name: string }> };
    const createdProduct = listBody.content.find((p) => p.name === createdName);
    expect(createdProduct).toBeTruthy();

    // 2. Edit product name & remove a variant
    const row = page.locator('tr', { hasText: createdName }).first();
    await row.getByTitle('Edit Cake').click();
    const nameInput = page.getByPlaceholder('e.g. Belgian Dark Truffle');
    await nameInput.fill(editedName);

    const removeVariantBtns = page.getByTitle('Remove variant');
    if ((await removeVariantBtns.count()) > 1) {
      await removeVariantBtns.last().click();
    }

    await page.getByRole('button', { name: 'Save Changes' }).click();
    await expect(page.getByText(editedName).first()).toBeVisible();

    await page.reload();
    await expect(page.getByText(editedName).first()).toBeVisible();

    // 3. Delete product via confirmation dialog and verify storefront blocks purchase
    const editedRow = page.locator('tr', { hasText: editedName }).first();
    await editedRow.getByTitle('Delete Cake').click();
    await expect(page.getByText('Delete Product?')).toBeVisible();
    await page.getByRole('button', { name: 'Confirm Delete' }).click();

    await expect(page.getByText(editedName)).toHaveCount(0);

    await page.goto(`/shop/${seed.shopId}/product/${createdProduct!.id}`);
    await expect(page.getByText(/unavailable|not found|Something went wrong/i).first()).toBeVisible();
  });

  test('toggles stock availability and reflects unavailable status on customer storefront', async ({
    ownerAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const { page, session } = ownerAuth;

    const tempName = `E2E Stock Toggle Cake ${Date.now().toString().slice(-5)}`;
    const createRes = await request.post(`${E2E_API_URL}/api/owner/products`, {
      headers: { Authorization: `Bearer ${session.token}` },
      data: {
        name: tempName,
        description: 'Synthetic product for stock toggle verification',
        price: 600,
        isEggless: true,
        inStock: true,
        availability: true,
      },
    });
    expect(createRes.ok()).toBe(true);
    const created = (await createRes.json()) as { id: number };

    try {
      await page.goto('/dashboard/owner/products');
      const row = page.locator('tr', { hasText: tempName }).first();
      await expect(row).toBeVisible();

      // Toggle stock off
      await row.getByTitle('Click to toggle stock').click();
      await expect(row.getByText(/Out of Stock|Sold Out/i).first()).toBeVisible();

      // Storefront blocks unavailable product
      await page.goto(`/shop/${seed.shopId}/product/${created.id}`);
      await expect(page.getByText(/Product is currently unavailable/i).first()).toBeVisible();
      await expect(page.getByRole('button', { name: /Add to (Basket|Cart)/i })).toHaveCount(0);
    } finally {
      await request.delete(`${E2E_API_URL}/api/owner/products/${created.id}`, {
        headers: { Authorization: `Bearer ${session.token}` },
      });
    }
  });
});
