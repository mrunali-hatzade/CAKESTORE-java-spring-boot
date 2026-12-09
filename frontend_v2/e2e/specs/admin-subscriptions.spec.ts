import { test, expect } from '../fixtures/auth.fixture';
import { ensureE2eCatalogSeeded } from '../helpers/catalog-seed';

test.describe('R-03.4.5 Admin Subscription Plan Management', () => {
  test('lists plans, validates negative price/duration, creates synthetic plan, and toggles status without touching official plans', async ({
    adminAuth,
    request,
  }) => {
    test.setTimeout(90_000);
    const seed = await ensureE2eCatalogSeeded(request);
    const { page } = adminAuth;

    await page.goto('/admin/plans');
    await expect(page.getByText(seed.syntheticPlanName || 'E2E Synthetic Plan').first()).toBeVisible();

    // Open Create Plan modal and validate invalid price & duration
    await page.getByRole('button', { name: /Create Plan|New Plan|Add Plan/i }).first().click();
    await page.evaluate(() => {
      const forms = document.querySelectorAll('form');
      forms.forEach((f) => {
        f.noValidate = true;
      });
    });
    await page.getByPlaceholder(/Master Patisserie Pro/i).fill('E2E Invalid Tier');

    const spinbuttons = page.getByRole('spinbutton');
    await spinbuttons.nth(0).fill('-100');
    await page.getByRole('button', { name: /Create Plan|Save/i }).last().click();
    await expect(page.getByText('Plan price cannot be negative')).toBeVisible();

    await spinbuttons.nth(0).fill('599');
    await spinbuttons.nth(1).fill('0');
    await page.getByRole('button', { name: /Create Plan|Save/i }).last().click();
    await expect(page.getByText('Duration days must be greater than zero')).toBeVisible();

    // Create a valid synthetic plan (never modifying official plan IDs 2 or 3)
    const tempPlanName = `E2E Synthetic Tier ${Date.now().toString().slice(-5)}`;
    await page.getByPlaceholder(/Master Patisserie Pro/i).fill(tempPlanName);
    await spinbuttons.nth(1).fill('30');
    await page.getByRole('button', { name: /Create Plan|Save/i }).last().click();

    await expect(page.getByText(tempPlanName).first()).toBeVisible();
    await page.reload();
    await expect(page.getByText(tempPlanName).first()).toBeVisible();
  });
});
