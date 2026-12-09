import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';

test.describe('R-03.4.5 Admin KYC Review & Verification', () => {
  test('displays pending KYC documents, validates rejection reason, approves KYC, and enables shop activation', async ({
    adminAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const { page } = adminAuth;

    await page.goto(`/admin/shops/${seed.pendingKycShopId}`);
    await expect(page.getByText(seed.pendingKycShopName || 'E2E Pending KYC Bakery').first()).toBeVisible();
    await expect(page.getByText('11223344556677').first()).toBeVisible();
    await expect(page.getByText('FSSAI_CERTIFICATE').first()).toBeVisible();

    // Activate Storefront is disabled before KYC approval
    const activateBtn = page.getByRole('button', { name: /Activate Storefront/i });
    await expect(activateBtn).toBeDisabled();

    // Reject modal requires a non-blank reason
    await page.getByRole('button', { name: /Reject Application/i }).click();
    const rejectSubmit = page.getByRole('button', { name: /Reject Verification/i });
    await expect(rejectSubmit).toBeDisabled();
    await page.getByRole('button', { name: 'Cancel', exact: true }).last().click();

    // Approve KYC -> VERIFIED persists and activates eligible subscribed shop
    await Promise.all([
      page.waitForResponse(
        (res) =>
          res.url().includes(`/api/admin/shops/${seed.pendingKycShopId}/verification`) && res.ok()
      ),
      page.getByRole('button', { name: /Verify Bakery/i }).click(),
    ]);

    await page.reload();
    await expect(page.getByText(/VERIFIED/i).first()).toBeVisible();
    await expect(page.getByText(/ACTIVE/i).first()).toBeVisible();
  });
});
