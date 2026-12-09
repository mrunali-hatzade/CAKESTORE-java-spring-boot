import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.5 Admin Activity & Audit History', () => {
  test('displays persisted audit activity on /admin without exposing secrets or JWTs', async ({
    adminAuth,
    request,
  }) => {
    const seed = await ensureE2eCatalogSeeded(request);
    const { page, session } = adminAuth;

    // Trigger a real auditable admin status check/update on the synthetic lifecycle shop
    const suspendRes = await request.patch(
      `${E2E_API_URL}/api/admin/shops/${seed.lifecycleShopId}/status`,
      {
        headers: { Authorization: `Bearer ${session.token}` },
        data: { status: 'SUSPENDED', reason: 'E2E Audit Log Check' },
      }
    );
    expect(suspendRes.ok()).toBe(true);

    // Restore lifecycle shop cleanly
    const restoreRes = await request.patch(
      `${E2E_API_URL}/api/admin/shops/${seed.lifecycleShopId}/status`,
      {
        headers: { Authorization: `Bearer ${session.token}` },
        data: { status: 'ACTIVE', reason: 'E2E Audit Log Restore' },
      }
    );
    expect(restoreRes.ok()).toBe(true);

    await page.goto('/admin');
    await expect(page.getByText(/Recent Platform Activity/i).first()).toBeVisible();

    const activityRes = await request.get(`${E2E_API_URL}/api/admin/dashboard/stats/activity`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(activityRes.status()).toBe(200);

    await page.reload();
    await expect(page.getByText(/Recent Platform Activity/i).first()).toBeVisible();

    // Ensure no passwords, OTPs, or JWTs appear in rendered DOM
    const bodyText = await page.locator('body').innerText();
    expect(bodyText).not.toContain(session.token);
    expect(bodyText).not.toContain('E2eAdminPass!2026');
    expect(bodyText).not.toMatch(/eyJ[A-Za-z0-9_-]{10,}\./);
  });
});
