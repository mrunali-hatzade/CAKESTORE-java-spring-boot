import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';
import { E2E_API_URL } from '../helpers/test-accounts';

test.describe('R-03.4.5 Admin Notifications & Safe Broadcasts', () => {
  test('loads admin notifications, supports category filtering, and enforces RBAC on notifications API', async ({
    adminAuth,
    ownerAuth,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    const { page, session } = adminAuth;

    await page.goto('/admin/notifications');
    await expect(page).toHaveURL(/\/admin\/notifications/);

    // Category filter button works
    await page.getByRole('button', { name: 'Bakery' }).first().click();

    const notifRes = await request.get(`${E2E_API_URL}/api/admin/notifications`, {
      headers: { Authorization: `Bearer ${session.token}` },
    });
    expect(notifRes.status()).toBe(200);

    // Non-admin cannot access admin notifications
    const ownerNotifRes = await request.get(`${E2E_API_URL}/api/admin/notifications`, {
      headers: { Authorization: `Bearer ${ownerAuth.session.token}` },
    });
    expect(ownerNotifRes.status()).toBe(403);
  });

  test('validates broadcast composer, shows live preview, and intercepts dispatch safely without sending real emails', async ({
    adminAuth,
    request,
  }) => {
    await ensureE2eCatalogSeeded(request);
    const { page } = adminAuth;

    await page.goto('/admin/messages');
    await expect(page).toHaveURL(/\/admin\/messages/);

    await page.getByRole('button', { name: /New Broadcast|Compose/i }).first().click();

    await page.getByPlaceholder(/Festival Surge Orders/i).fill('E2E Synthetic Maintenance Notice');
    await page.getByRole('button', { name: /Specific Owner/i }).click();
    await page
      .getByPlaceholder(/Write your platform announcement/i)
      .fill('Synthetic E2E broadcast preview check.');

    // Live preview updates immediately
    await expect(page.getByText('E2E Synthetic Maintenance Notice').last()).toBeVisible();

    // Intercept POST /api/admin/messages so no real email/WhatsApp/broadcast is ever dispatched
    const captured: { payload: Record<string, unknown> | null } = { payload: null };
    await page.route('**/api/admin/messages', async (route) => {
      if (route.request().method() === 'POST') {
        captured.payload = JSON.parse(route.request().postData() || '{}') as Record<string, unknown>;
        await route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify('E2E mocked broadcast recorded without external dispatch.'),
        });
        return;
      }
      await route.continue();
    });

    await page.getByPlaceholder(/e\.g\. 5/i).fill('2');
    await page.getByRole('button', { name: /Dispatch Broadcast/i }).click();

    await expect.poll(() => captured.payload).not.toBeNull();
    expect(captured.payload).toMatchObject({
      title: 'E2E Synthetic Maintenance Notice',
      message: 'Synthetic E2E broadcast preview check.',
      targetType: 'SPECIFIC',
      specificOwnerId: 2,
    });
    expect(typeof captured.payload?.idempotencyKey).toBe('string');
  });
});
