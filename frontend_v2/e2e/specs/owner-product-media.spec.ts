import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

// Minimal valid 1x1 PNG (magic bytes 89 50 4E 47 0D 0A 1A 0A + IHDR/IDAT/IEND)
const VALID_PNG_BASE64 =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';

test.describe('R-03.4.4 Owner Product Media Upload & Validation', () => {
  test('validates invalid/oversized files, uploads valid PNG to local storage, and replaces image cleanly', async ({
    ownerAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    await ensureE2eCatalogSeeded(request);
    const { page, session } = ownerAuth;

    const mediaProductName = `E2E Media Cake ${Date.now().toString().slice(-5)}`;
    const createRes = await request.post(`${E2E_API_URL}/api/owner/products`, {
      headers: { Authorization: `Bearer ${session.token}` },
      data: {
        name: mediaProductName,
        description: 'Synthetic product for local media upload E2E checks',
        price: 520,
        isEggless: true,
        inStock: true,
        availability: true,
      },
    });
    expect(createRes.ok()).toBe(true);
    const created = (await createRes.json()) as { id: number };

    try {
      await page.goto('/dashboard/owner/products');
      const row = page.locator('tr', { hasText: mediaProductName }).first();
      await expect(row).toBeVisible();
      await row.getByTitle('Edit Cake').click();

      const mainFileInput = page.locator('input[type="file"]').first();

      // 1. Oversized file (>5MB) rejected locally
      await mainFileInput.setInputFiles({
        name: 'oversized.png',
        mimeType: 'image/png',
        buffer: Buffer.alloc(5 * 1024 * 1024 + 128, 0x89),
      });
      await expect(page.getByText('Image must be under 5MB')).toBeVisible();

      // 2. Invalid magic bytes / file type rejected by backend without corrupting product
      await mainFileInput.setInputFiles({
        name: 'bad-payload.txt',
        mimeType: 'text/plain',
        buffer: Buffer.from('not-an-image'),
      });
      await expect(page.getByText(/Invalid file extension|Failed to upload|Invalid/i).first()).toBeVisible();

      // 3. Valid PNG upload succeeds to local E2E storage
      const pngBuffer = Buffer.from(VALID_PNG_BASE64, 'base64');
      await Promise.all([
        page.waitForResponse((res) => res.url().includes('/api/owner/media/upload') && res.ok()),
        mainFileInput.setInputFiles({
          name: 'e2e-cake-1.png',
          mimeType: 'image/png',
          buffer: pngBuffer,
        }),
      ]);
      await expect(page.getByText('Main photo uploaded!').first()).toBeVisible();

      await Promise.all([
        page.waitForResponse((res) => res.url().includes(`/api/owner/products/${created.id}`) && res.ok()),
        page.getByRole('button', { name: 'Save Changes' }).click(),
      ]);
      await page.reload();

      const updatedRow = page.locator('tr', { hasText: mediaProductName }).first();
      const firstImgSrc = await updatedRow.locator('img').first().getAttribute('src');
      expect(firstImgSrc).toBeTruthy();

      // 4. Replace existing product image with a second valid PNG
      await updatedRow.getByTitle('Edit Cake').click();
      await Promise.all([
        page.waitForResponse((res) => res.url().includes('/api/owner/media/upload') && res.ok()),
        page.locator('input[type="file"]').first().setInputFiles({
          name: 'e2e-cake-2.png',
          mimeType: 'image/png',
          buffer: pngBuffer,
        }),
      ]);
      await Promise.all([
        page.waitForResponse((res) => res.url().includes(`/api/owner/products/${created.id}`) && res.ok()),
        page.getByRole('button', { name: 'Save Changes' }).click(),
      ]);

      await page.reload();
      const replacedImgSrc = await page
        .locator('tr', { hasText: mediaProductName })
        .first()
        .locator('img')
        .first()
        .getAttribute('src');
      expect(replacedImgSrc).toBeTruthy();
      expect(replacedImgSrc).not.toBe(firstImgSrc);
    } finally {
      await request.delete(`${E2E_API_URL}/api/owner/products/${created.id}`, {
        headers: { Authorization: `Bearer ${session.token}` },
      });
    }
  });
});
