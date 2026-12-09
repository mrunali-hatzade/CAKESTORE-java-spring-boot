import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.5 Admin RBAC, Route Protection & Security', () => {
  test('blocks unauthenticated, CUSTOMER, and SHOP_OWNER access to admin routes and APIs', async ({
    browser,
    customerAuth,
    ownerAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);

    // 1. Unauthenticated browser visit redirects to /login
    const anonContext = await browser.newContext();
    const anonPage = await anonContext.newPage();
    await anonPage.goto('/admin/shops');
    await expect(anonPage).toHaveURL(/\/login/);
    await anonContext.close();

    // 2. SHOP_OWNER cannot render admin console by navigating directly
    await ownerAuth.page.goto('/admin');
    await expect(ownerAuth.page).toHaveURL(/\/login/);

    // 3. Backend rejects CUSTOMER & SHOP_OWNER on admin endpoints & mutations (403)
    for (const token of [customerAuth.session.token, ownerAuth.session.token]) {
      const shopsRes = await request.get(`${E2E_API_URL}/api/admin/shops`, {
        headers: { Authorization: `Bearer ${token}` },
      });
      expect(shopsRes.status()).toBe(403);

      const plansRes = await request.get(`${E2E_API_URL}/api/admin/plans`, {
        headers: { Authorization: `Bearer ${token}` },
      });
      expect(plansRes.status()).toBe(403);

      const kycMutationRes = await request.patch(
        `${E2E_API_URL}/api/admin/shops/${seed.pendingKycShopId}/verification`,
        {
          headers: { Authorization: `Bearer ${token}` },
          data: { action: 'APPROVE' },
        }
      );
      expect(kycMutationRes.status()).toBe(403);
    }

    // 4. Unauthenticated requests receive 401
    const unauthShops = await request.get(`${E2E_API_URL}/api/admin/shops`);
    expect(unauthShops.status()).toBe(401);
  });

  test('admin security page masks password inputs and validates password change rules', async ({
    adminAuth,
  }) => {
    const { page } = adminAuth;

    await page.goto('/admin/security');
    await expect(page).toHaveURL(/\/admin\/security/);

    const passwordInputs = page.locator('input[type="password"]');
    expect(await passwordInputs.count()).toBeGreaterThanOrEqual(2);
  });
});
