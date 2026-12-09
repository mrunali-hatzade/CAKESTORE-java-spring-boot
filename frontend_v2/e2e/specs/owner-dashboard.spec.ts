import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { applyStaffSessionToPage, authenticateOwnerWithCredentials } from '../helpers/owner-auth';
import { E2E_API_URL, SYNTHETIC_EXPIRED_OWNER } from '../helpers/test-accounts';

test.describe('R-03.4.4 Owner Dashboard, Auth Guard & Subscription Enforcement', () => {
  test('owner dashboard loads shop identity, stats, and redirects unauthenticated visitors', async ({
    browser,
    ownerAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const { page } = ownerAuth;

    await page.goto('/dashboard/owner');
    await expect(page).toHaveURL(/\/dashboard\/owner/);
    await expect(page.getByText(seed.shopName).first()).toBeVisible();

    // Unauthenticated API requests are rejected (401)
    const unauthStats = await request.get(`${E2E_API_URL}/api/shops/my-shop/stats`);
    expect(unauthStats.status()).toBe(401);

    const unauthShop = await request.get(`${E2E_API_URL}/api/shops/my-shop`);
    expect(unauthShop.status()).toBe(401);

    // Unauthenticated browser visit redirects to /login
    const anonContext = await browser.newContext();
    const anonPage = await anonContext.newPage();
    await anonPage.goto('/dashboard/owner');
    await expect(anonPage).toHaveURL(/\/login/);
    await anonContext.close();
  });

  test('enforces expired subscription lock on operational owner routes', async ({
    browser,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    const expiredSession = await authenticateOwnerWithCredentials(
      request,
      SYNTHETIC_EXPIRED_OWNER.email,
      SYNTHETIC_EXPIRED_OWNER.password
    );

    const context = await browser.newContext();
    const page = await context.newPage();
    await applyStaffSessionToPage(page, expiredSession);

    await page.goto('/dashboard/owner/products');
    await expect(
      page.getByText(/Subscription Expired|Your subscription is inactive or has expired/i).first()
    ).toBeVisible();
    await expect(page.getByRole('link', { name: /Renew Subscription|Proceed to Billing/i }).first()).toBeVisible();

    // Orders & Subscription remain accessible under Domain 3 & Domain 6 rules
    await page.goto('/dashboard/owner/subscription');
    await expect(page).toHaveURL(/\/dashboard\/owner\/subscription/);

    await context.close();
  });
});
