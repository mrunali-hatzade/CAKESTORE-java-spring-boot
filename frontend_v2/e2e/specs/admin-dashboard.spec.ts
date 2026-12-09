import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.5 Admin Dashboard & Analytics', () => {
  test('loads /admin with real dashboard stats, shop summaries, and enforces RBAC on stats API', async ({
    adminAuth,
    customerAuth,
    ownerAuth,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    const { page, session } = adminAuth;

    // Verify real stats API returns valid counts
    const statsRes = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(statsRes.status()).toBe(200);
    const stats = (await statsRes.json()) as {
      totalRegisteredBakeries: number;
      activeBakeries: number;
    };
    expect(stats.totalRegisteredBakeries).toBeGreaterThanOrEqual(2);

    await page.goto('/admin');
    await expect(page).toHaveURL(/\/admin/);
    await expect(page.getByText(/Recent Platform Activity/i).first()).toBeVisible();
    await expect(page.getByText(/Bakeries|Registered/i).first()).toBeVisible();

    // Unauthenticated & non-admin roles rejected
    const unauthRes = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`);
    expect(unauthRes.status()).toBe(401);

    const custRes = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`, {
      headers: { Authorization: `Bearer ${customerAuth.session.token}` },
    });
    expect(custRes.status()).toBe(403);

    const ownerRes = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    expect(ownerRes.status()).toBe(403);
  });
});
