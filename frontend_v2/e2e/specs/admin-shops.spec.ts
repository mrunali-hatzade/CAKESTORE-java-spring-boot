import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
import { SYNTHETIC_OWNER } from '../helpers/test-accounts';

test.describe('R-03.4.5 Admin Shop Management & Lifecycle', () => {
  test('lists, filters, inspects, suspends with mandatory reason, reflects in owner UI, and reactivates synthetic shop', async ({
    browser,
    adminAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const { page } = adminAuth;

    await page.goto('/admin/shops');
    await expect(page.getByText(seed.shopName).first()).toBeVisible();

    const searchInput = page.getByPlaceholder(/Search/i).first();
    await searchInput.fill(seed.lifecycleShopName || 'E2E Lifecycle Bakery');
    await expect(page.getByText('E2E Lifecycle Bakery').first()).toBeVisible();

    // Open lifecycle shop details
    await page.goto(`/admin/shops/${seed.lifecycleShopId}`);
    await expect(page.getByText('E2E Lifecycle Bakery').first()).toBeVisible();

    // Suspend requires mandatory reason
    await page.getByRole('button', { name: /Suspend Storefront/i }).click();
    const confirmSuspend = page.getByRole('button', { name: /Confirm Suspension/i });
    await expect(confirmSuspend).toBeDisabled();

    await page
      .getByPlaceholder(/Non-compliance with hygiene regulations/i)
      .fill('E2E hygiene audit pause');
    await expect(confirmSuspend).toBeEnabled();
    await Promise.all([
      page.waitForResponse(
        (res) => res.url().includes(`/api/admin/shops/${seed.lifecycleShopId}/status`) && res.ok()
      ),
      confirmSuspend.click(),
    ]);

    await page.reload();
    await expect(page.getByText(/SUSPENDED/i).first()).toBeVisible();

    // Owner dashboard reflects SUSPENDED status
    const ownerSession = await authenticateOwnerWithCredentials(
      request,
      'e2e-lifecycle-owner@e2e.cakestore.test',
      SYNTHETIC_OWNER.password
    );
    const ownerContext = await browser.newContext();
    const ownerPage = await ownerContext.newPage();
    await applyStaffSessionToPage(ownerPage, ownerSession);
    await ownerPage.goto('/dashboard/owner');
    await expect(ownerPage.getByText(/suspended by administration/i).first()).toBeVisible();
    await ownerContext.close();

    // Reactivate lifecycle shop cleanly
    await Promise.all([
      page.waitForResponse(
        (res) => res.url().includes(`/api/admin/shops/${seed.lifecycleShopId}/status`) && res.ok()
      ),
      page.getByRole('button', { name: /Activate Storefront/i }).click(),
    ]);
    await page.reload();
    await expect(page.getByText(/ACTIVE/i).first()).toBeVisible();
  });

  test('renders soft-deleted bakery in read-only inspection mode without mutation actions', async ({
    adminAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const { page } = adminAuth;

    await page.goto(`/admin/shops/${seed.deletedShopId}`);
    await expect(page.getByText('Soft-Deleted Bakery Account').first()).toBeVisible();
    await expect(page.getByRole('button', { name: /Activate Storefront/i })).toHaveCount(0);
    await expect(page.getByRole('button', { name: /Suspend Storefront/i })).toHaveCount(0);
  });
});
